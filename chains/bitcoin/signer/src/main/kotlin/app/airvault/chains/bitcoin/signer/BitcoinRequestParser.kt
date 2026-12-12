package app.airvault.chains.bitcoin.signer

import app.airvault.chains.bitcoin.TESTNET_COIN_TYPE
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.core.model.ChainId
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.RequestParser
import app.airvault.core.signer.SignerRef
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.PathStep
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.psbt.Psbt

/**
 * The limits Bitcoin asks for. The payload cap stays the one Lensly 1.3.0 reads with: the core's grew for the EVM cancel (#2806), which a PSBT
 * does not carry beside its data. The parser lowers the core's limits to these, so it reads no more than either allows.
 */
internal val BITCOIN_LIMITS = ParserLimits(
    maxSignDataBytes = ParserLimits.MAX_SIGN_DATA_BYTES,
    maxPayloadBytes = ParserLimits.MAX_SIGN_DATA_BYTES + 4096,
)

/** The refusal of a PSBT request whose PSBT does not parse. */
const val NOT_A_PSBT = "The Bitcoin request is not a valid PSBT."

/** Clears the hardened bit of a BIP32 child number, which a coin type carries in a path as 0x80000000 plus its value. */
private const val UNHARDENED_MASK = 0x7FFF_FFFFL

/**
 * The chain a PSBT names before Lensly knows which wallet signs it: the chain of the first account its inputs claim, the first entry of
 * [accountRefsOf]. A path shorter than an account path, or a path on an output, does not decide it, and a PSBT that claims no account is
 * mainnet. Once the request is routed to a wallet, the app names the chain of that wallet's own account path with [chainOfAccount].
 */
private fun chainOf(psbt: Psbt): ChainId =
    accountRefsOf(psbt).firstOrNull()?.let(::chainOfAccount) ?: bitcoinManifest.networks.first { !it.testnet }.chainId

/**
 * The chain account [ref] is on: the coin type, the second level of its account path, gives the network. Coin type 1 is testnet4, and any
 * other coin type, or a path too short to have one, is mainnet.
 */
fun chainOfAccount(ref: SignerRef): ChainId {
    val testnet = ref.path.getOrNull(1)?.index == TESTNET_COIN_TYPE
    return bitcoinManifest.networks.first { it.testnet == testnet }.chainId
}

/** The most accounts one request may name. The Parser Sandbox's wire carries at most this many signer references in a header. */
private const val MAX_ACCOUNTS = 16

/**
 * The accounts the inputs of [psbt] claim, in input order, each once: the master fingerprint of a key path with the account path, the first
 * [ACCOUNT_DEPTH] levels of that path. Outputs are left out, since a request asks for signatures on its inputs only.
 */
private fun accountRefsOf(psbt: Psbt): List<SignerRef> = psbt.inputs
    .flatMap { input ->
        input.derivationPaths.values.map { it.masterKeyFingerprint to it.keyPath } +
            input.taprootDerivationPaths.values.map { it.masterKeyFingerprint to it.keyPath }
    }
    .filter { (_, keyPath) -> keyPath.path.size >= ACCOUNT_DEPTH }
    .map { (fingerprint, keyPath) ->
        SignerRef(fingerprint.toInt(), keyPath.path.take(ACCOUNT_DEPTH).map { child -> pathStep(child) })
    }
    .distinct()

/** The path step of a BIP32 child number: a hardened child carries bit 31, and its index is the other bits. */
private fun pathStep(child: Long): PathStep =
    PathStep(index = (child and UNHARDENED_MASK).toInt(), hardened = DeterministicWallet.isHardened(child))

/**
 * The parser of a PSBT request (spec 3.2), under the registry name `psbt` or the retired `crypto-psbt`. The body keeps the UR type the request
 * used and the PSBT in its serialized form, which the app reads. The header names the network of the first account the inputs claim, and
 * mainnet when they claim none. It also names the accounts the inputs claim, and the wallet is found from those accounts, not from the PSBT alone.
 */
object BitcoinRequestParser : RequestParser {
    /** The refusal of a scanned UR of another type. */
    const val WRONG_UR_TYPE = "This QR code is not a Bitcoin signing request."

    /** The refusal of a PSBT whose inputs claim more accounts than one request may name. */
    const val TOO_MANY_ACCOUNTS = "The PSBT claims more than $MAX_ACCOUNTS Bitcoin accounts."

    override val refusals: Set<String> get() = BitcoinRefusals.LIST

    override fun parse(urType: String, cbor: ByteArray, limits: ParserLimits): ParseOutcome {
        if (urType !in BtcPsbt.REQUEST_UR_TYPES) {
            return ParseOutcome.Refused(WRONG_UR_TYPE)
        }
        val effective = limits.lowerTo(BITCOIN_LIMITS)
        // The size is checked before the PSBT is decoded, as the other parsers do, so an oversized payload is never read.
        if (cbor.size > effective.maxPayloadBytes) return ParseOutcome.Refused("payload exceeds ${effective.maxPayloadBytes} bytes")
        val psbt = try {
            BtcPsbt.fromUr(UR(urType, cbor))
        } catch (e: IllegalArgumentException) {
            return ParseOutcome.Refused(NOT_A_PSBT)
        }
        val body = Psbt.write(psbt).toByteArray()
        if (body.size > effective.maxSignDataBytes) {
            return ParseOutcome.Refused("The PSBT is larger than ${effective.maxSignDataBytes} bytes.")
        }
        val accounts = accountRefsOf(psbt)
        if (accounts.size > MAX_ACCOUNTS) return ParseOutcome.Refused(TOO_MANY_ACCOUNTS)
        val header = RequestHeader(
            app = bitcoinManifest.id,
            chain = chainOf(psbt),
            kind = RequestKind.TRANSACTION,
            signers = accounts,
            requestId = null,
        )
        return ParseOutcome.Parsed(AppRequest(header, BtcPsbt.requestBody(urType, body)))
    }
}
