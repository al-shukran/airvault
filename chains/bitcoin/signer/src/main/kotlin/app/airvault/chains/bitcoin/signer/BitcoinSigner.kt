package app.airvault.chains.bitcoin.signer

import app.airvault.chains.bitcoin.BitcoinAddressCodec
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.core.model.AddressCodec
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.ChainManifest
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.RequestParser
import app.airvault.core.signer.SignResponse
import app.airvault.core.signer.SignerApp
import app.airvault.core.signer.SignerRef
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcSigner
import app.lensly.core.btc.ScriptType
import fr.acinq.bitcoin.psbt.Psbt

/**
 * The Lensly side of the Bitcoin chain app: its manifest, its request parser, its address codec and the signing of an approved request.
 *
 * The owner's Bitcoin policies are the signer's own, so a signature is made under the policies its review was made under. An instance built
 * with the core defaults is the one the installed list holds. The one sign flow signs with an instance built from the owner's settings.
 */
/** The levels of an account path m/purpose'/coin'/account'. A request names its accounts at this depth. */
internal const val ACCOUNT_DEPTH = 3

class BitcoinSigner(
    private val inputPolicy: InputVerificationPolicy = InputVerificationPolicy.STRICT,
    private val sourcePolicy: SigningSourcePolicy = SigningSourcePolicy.ANY,
    private val feeThresholds: BtcFeeThresholds = BtcFeeThresholds.DEFAULT,
) : SignerApp<BitcoinDecoded> {
    override val manifest: ChainManifest = bitcoinManifest

    override val parser: RequestParser = BitcoinRequestParser

    override val addresses: AddressCodec = BitcoinAddressCodec

    /** A Bitcoin request names the one account it spends from, so it is for a wallet only when that wallet stores the Bitcoin Account. */
    override fun namesStoredAccount(signer: SignerRef, storedAccountPaths: List<Path>): Boolean =
        storedAccountPaths.any { it.steps == signer.path.take(ACCOUNT_DEPTH) }

    /**
     * Reads the request before any key is opened: the UR type it was sent under, the PSBT its body holds, the scripts of that PSBT that the
     * signer reads as bytes, and the cancel the PSBT carries (#2806), if any. A body that does not read as a PSBT is refused as unreadable.
     */
    override fun decode(request: AppRequest): BitcoinDecoded {
        val psbt = BtcPsbt.parse(BtcPsbt.requestPsbt(request.body))
        return BitcoinDecoded(request, BtcPsbt.requestUrType(request.body), psbt, BtcParsedScripts.of(psbt), BtcCancelShape.read(psbt))
    }

    /**
     * Signs the approved PSBT that [decoded] holds with the keys of the one account the request's header names, and answers with the signed PSBT
     * under the UR type the request used. The approval must be for the request's chain. The signer reviews the PSBT against that account, signs the
     * inputs the account owns, and refuses the request as the review does, under this signer's policies. A request that names no account, or more
     * than one, is refused.
     *
     * A PSBT that carries a cancel (#2806) gets the cancel signed with the same keys, in the same answer, only when [BtcCancelShape.of] finds it to
     * be the cancel of this send and the approved review shows it; otherwise the whole request is refused before any signature is made. The answer
     * carries the signed cancel under [BtcCancelShape.KEY].
     */
    override fun sign(decoded: BitcoinDecoded, approval: Approval, keys: KeyAccess): SignResponse {
        val request = decoded.request
        require(approval.review.chain == request.header.chain) { "The approval is for another chain." }
        val account = accountOf(request.header.signers)
        require(chainIdOf(account.network) == request.header.chain) { ACCOUNT_CHAIN_REFUSED }
        val signer = BtcSigner(account.network, account.scriptType, account.accountIndex, account.fingerprint, keys, inputPolicy, sourcePolicy, feeThresholds)
        val confirmed = UNVERIFIED_CHECK in approval.acknowledged
        val cancel = cancelOf(decoded, signer, approval)
        val signed = signer.sign(decoded.psbt, decoded.scripts, keys, unverifiedAmountsConfirmed = confirmed)
        val answer = cancel?.let { read ->
            val signedCancel = signer.sign(read.psbt, read.scripts, keys, unverifiedAmountsConfirmed = confirmed)
            BtcCancelShape.answerWith(signed.psbt, BtcCancelShape.signedTransactionOf(signedCancel.psbt))
        } ?: signed.psbt
        return SignResponse(decoded.urType, BtcPsbt.cborOf(answer))
    }
}

/**
 * The cancel that [decoded] carries (#2806), checked before any signature is made, or null when it carries none. [BitcoinSigner.decode] read it
 * before any key was opened, so no byte is read here (#1910). It must be the cancel of the send that [signer] reviews ([BtcCancelShape.of]), and
 * [approval]'s review must show it, or the whole request is refused with the reader's fallback sentence.
 */
private fun cancelOf(decoded: BitcoinDecoded, signer: BtcSigner, approval: Approval): BtcCancelShape.Read? {
    if (!BtcCancelShape.carries(decoded.psbt)) return null
    val read = decoded.cancel ?: throw BtcRefusedException(BtcRefusal.NotItsCancel)
    val send = signer.review(decoded.psbt, decoded.scripts)
    val cancel = try {
        signer.review(read.psbt, read.scripts)
    } catch (e: BtcRefusedException) {
        throw BtcRefusedException(BtcRefusal.NotItsCancel)
    }
    val shaped = BtcCancelShape.of(send, cancel) ?: throw BtcRefusedException(BtcRefusal.NotItsCancel)
    if (!BtcCancelShape.isShownIn(approval.review, shaped)) throw BtcRefusedException(BtcRefusal.NotItsCancel)
    return read
}

/**
 * A Bitcoin request read before any key is opened: the request, the UR type it was sent under, the PSBT its body holds, the scripts of that PSBT,
 * and the cancel the PSBT carries (#2806), or null when it carries none or one that does not read.
 */
class BitcoinDecoded(
    val request: AppRequest,
    val urType: String,
    val psbt: Psbt,
    val scripts: BtcParsedScripts,
    val cancel: BtcCancelShape.Read? = null,
)

/** The reason for a signer that is not the master fingerprint of an account path m/purpose'/coin'/account' of a Bitcoin script type. */
private const val ACCOUNT_REFUSED = "The request does not name a Bitcoin account of the form m/purpose'/coin'/account'."

/** The reason for an account whose network is not the network of the request's chain. */
private const val ACCOUNT_CHAIN_REFUSED = "The account's network is not the request's chain."

/** The mask of an unsigned 32-bit value, which a master fingerprint is. */
private const val UNSIGNED_INT_MASK = 0xFFFF_FFFFL

/** The account a request names: the master fingerprint of its signer, and the purpose, network and index of its account path. */
private class NamedAccount(val fingerprint: Long, val network: BtcNetwork, val scriptType: ScriptType, val accountIndex: Int)

/**
 * The one account [signers] names. A request names none when no input claims a key, and several when its inputs claim several accounts. The app
 * narrows [signers] to the routed wallet's fingerprint first (`VaultSignPorts.bitcoinPrepare`), so another party's input that carries its own
 * derivation is not a second account here (#1954).
 */
private fun accountOf(signers: List<SignerRef>): NamedAccount {
    val signer = when (signers.size) {
        0 -> throw BtcRefusedException(BtcRefusal.NothingToSign)
        1 -> signers.single()
        else -> throw BtcRefusedException(BtcRefusal.SeveralAccounts)
    }
    val fingerprint = signer.fingerprint ?: throw IllegalArgumentException(ACCOUNT_REFUSED)
    val path = signer.path
    require(path.size == ACCOUNT_DEPTH && path.all { it.hardened }) { ACCOUNT_REFUSED }
    val scriptType = ScriptType.entries.firstOrNull { it.purpose == path[0].index } ?: throw IllegalArgumentException(ACCOUNT_REFUSED)
    val network = BtcNetwork.entries.firstOrNull { it.coinType == path[1].index } ?: throw IllegalArgumentException(ACCOUNT_REFUSED)
    return NamedAccount(fingerprint.toLong() and UNSIGNED_INT_MASK, network, scriptType, path[2].index)
}

/** The chain ID of [network], as the manifest names it. */
private fun chainIdOf(network: BtcNetwork): ChainId = bitcoinManifest.networks.single { it.slip44 == network.coinType }.chainId
