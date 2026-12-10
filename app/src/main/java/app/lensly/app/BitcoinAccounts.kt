package app.lensly.app

import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.signer.Path
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.airvault.chains.bitcoin.signer.BtcOutputScript
import app.airvault.chains.bitcoin.signer.BtcReview
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.btc.ScriptType
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.PublicKey

/**
 * A Bitcoin request reviewed against a wallet: the Bitcoin account it spends from, as its stored record, and the review the owner
 * reads before signing. It holds public data only.
 */
data class BitcoinReviewed(
    val account: BitcoinAccountRecord,
    val review: BtcReview,
    /** The account that signs, as the review names it: its name, its wallet's name and its first receive address. */
    val signer: SigningAccount,
    /** The island's acceptance of the request, from [RequestAcceptance.decideForPaths].[WalletStore.bitcoinReview] gives one only for an accepted request. */
    val acceptance: RequestAcceptance,
    /** What the Address Book and the wallet's own Bitcoin accounts say of each output address, keyed by [addressKeyOf]. */
    val addressNotes: Map<String, AddressNotes> = emptyMap(),
    /** The review of the cancel the request carries with its send (#2806), which `BtcCancelShape.of` found to be its cancel, or null for none. */
    val cancel: BtcReview? = null,
)

/**
 * A Bitcoin account of a wallet, as the wallet's `bitcoin` record keeps it: its network, its Script Type, its account index and its
 * [accountKey], and the first receive address, m/.../0/0, which the owner checks against the online wallet that imports the account. Every
 * field is public.
 *
 * The record stores the account key and no address. [firstReceiveAddress] is derived from [accountKey] when the record is built, so the
 * address the vault shows and names an account by is always the address of the account's key (#3103). Only test fixtures pass it.
 *
 * An account is unique inside its wallet by its Script Type, network and index. The same index on two networks is two keys, since
 * each network has its own coin type in the path.
 *
 * [profile] is the name, colour, icon, label and group the owner gave the account, as an Ethereum account has them. A null field is the
 * default, and it is stored inside the wallet's Bitcoin record with the account.
 */
data class BitcoinAccountRecord(
    val network: BtcNetwork,
    val scriptType: ScriptType,
    val index: Int,
    /** The account's public key (33 bytes, compressed) and its chain code (32 bytes): the BIP32 key at [storedPath]. */
    val accountKey: ByteVector,
    val firstReceiveAddress: String = firstReceiveAddressOf(network, scriptType, index, accountKey),
    val profile: AccountProfile = AccountProfile(),
) {
    /** The identity of the account inside its wallet. */
    val key: Triple<ScriptType, BtcNetwork, Int>
        get() = Triple(scriptType, network, index)

    /** The derivation path m/purpose'/coin'/account' of this account, which a request names when it spends from the account. */
    val storedPath: Path
        get() = Path(
            listOf(
                PathStep(scriptType.purpose, hardened = true),
                PathStep(network.coinType, hardened = true),
                PathStep(index, hardened = true),
            ),
        )
}

/**
 * What a wallet's `bitcoin` record holds: its [accounts], and the [kept] profiles of accounts that were uninstalled, by
 * [BitcoinAccountRecord.key]. An account that returns takes its kept profile back, so uninstalling the Bitcoin app does not lose a name, label
 * or group. Only a profile that is not the default is kept, and the oldest are dropped when more than 100 are kept or the record is full.
 * Every field is public.
 */
data class BitcoinRecord(
    val accounts: List<BitcoinAccountRecord> = emptyList(),
    val kept: Map<Triple<ScriptType, BtcNetwork, Int>, AccountProfile> = emptyMap(),
)

/** The bytes of a stored Bitcoin account key: the compressed public key, then the chain code. */
internal const val BITCOIN_ACCOUNT_KEY_BYTES = 65
private const val PUBLIC_KEY_BYTES = 33
private const val ACCOUNT_DEPTH = 3

/** The account key of [account] as a Bitcoin record stores it: its public key, then its chain code. */
internal fun accountKeyOf(account: BtcAccount): ByteVector = account.xpub.publickeybytes.concat(account.xpub.chaincode)

/**
 * The first receive address, m/.../0/0, of the Bitcoin account of [scriptType] on [network] at [index] whose account key is [accountKey],
 * derived from the key alone.
 *
 * @throws IllegalArgumentException if [accountKey] is not 65 bytes, or its first 33 are not a compressed public key on the curve.
 */
internal fun firstReceiveAddressOf(network: BtcNetwork, scriptType: ScriptType, index: Int, accountKey: ByteVector): String {
    require(accountKey.size() == BITCOIN_ACCOUNT_KEY_BYTES) { "A Bitcoin account key is $BITCOIN_ACCOUNT_KEY_BYTES bytes." }
    val publicKey = accountKey.take(PUBLIC_KEY_BYTES)
    require(PublicKey(publicKey).isValid()) { "A Bitcoin account key holds a public key." }
    val path = scriptType.accountPath(network, index)
    val xpub = DeterministicWallet.ExtendedPublicKey(
        publickeybytes = publicKey,
        chaincode = ByteVector32(accountKey.drop(PUBLIC_KEY_BYTES).toByteArray()),
        depth = ACCOUNT_DEPTH,
        path = path,
        parent = 0L,
    )
    // An address does not depend on the master fingerprint, and the record does not hold it.
    return BtcWatchOnlyAccount(network, scriptType, masterFingerprint = 0L, path = path, xpub = xpub).receiveAddress(0)
}

/**
 * The records of the Bitcoin accounts of [scriptType] on [network] at [indices], derived from [seed]. Each one carries its account key
 * and the first receive address of that key. [onProgress] receives the number of accounts derived so far, so a long run can show how far it
 * has got.
 */
internal fun bitcoinAccountRecords(
    seed: ByteArray,
    network: BtcNetwork,
    scriptType: ScriptType,
    indices: IntRange,
    onProgress: (Int) -> Unit = {},
): List<BitcoinAccountRecord> = indices.mapIndexed { position, index ->
    val key = accountKeyOf(BtcAccount.fromSeed(seed, network, scriptType, index))
    onProgress(position + 1)
    BitcoinAccountRecord(network, scriptType, index, key)
}

/** The index of the next Bitcoin account of [scriptType] on [network]: one past the highest one held, or 0 when there is none. */
internal fun nextBitcoinIndex(existing: List<BitcoinAccountRecord>, scriptType: ScriptType, network: BtcNetwork): Int =
    existing.filter { it.scriptType == scriptType && it.network == network }
        .maxOfOrNull { it.index }
        ?.plus(1)
        ?: 0

/** Why a Single Key wallet refuses a Bitcoin account. It has no seed to derive one from. */
internal const val SINGLE_KEY_NO_BITCOIN = "A Single Key wallet has no seed, so it cannot hold Bitcoin accounts."

/**
 * The addresses the inputs of this review spend from, in input order. An input whose spent script pays no address adds none. The
 * Address Book and the wallet's own accounts name them as they name the outputs' addresses.
 */
fun BtcReview.inputAddresses(): List<String> = inputs.mapNotNull { (it.spentScript as? BtcOutputScript.Paid)?.address }
