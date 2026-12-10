package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.AlgoTxn
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.lensly.core.ur.PathStep

/** A warning the review shows beside an Algorand request. The owner reads each one before the request can be signed. */
enum class AlgorandWarning {
    /** The transaction closes the account or the asset holding, and sends what is left to a close-to address. */
    CLOSE_TO,

    /**
     * The transfer is of an asset the catalog does not name. Lensly does not know its name or decimals, so it shows the amount in base
     * units.
     */
    UNKNOWN_ASSET,

    /** The transaction is part of a group. Lensly shows only this transaction, not the others in the group. */
    GROUP,

    /**
     * The transaction carries a lease, which holds the sender's transaction with that lease until its last valid round, and its valid window is
     * longer than [ORDINARY_LEASE_WINDOW_ROUNDS]. A lease on an ordinary window, as on every send Lumio builds, shows no caution (#2798).
     */
    LEASE,

    /** The fee is above [HIGH_FEE_MICRO_ALGOS] (0.1 ALGO). A fee of exactly that much is not warned about. */
    HIGH_FEE,

    /**
     * The transaction has the shape of a cancel ([AlgorandRequestReview.isCancel], #2798): it sends 0 ALGO from this account to itself with a lease.
     * Offline, Lensly cannot see whether a pending transaction holds that lease, so the warning says only what can happen. It takes the place of
     * [LEASE] and names the same round, as the approved frame lensly-algo draws it. The review shows this at CAUTION.
     */
    CANCEL,
}

/**
 * The longest valid window, lastValid - firstValid in rounds, of an ordinary leased send: the window Lumio gives every send (1,000 rounds).
 * Decision (2026-12-10, #2798): a leased transaction whose window is this long or shorter shows no lease caution; a longer one shows it.
 */
const val ORDINARY_LEASE_WINDOW_ROUNDS: ULong = 1_000UL

/** The fee above which the review warns: 100,000 microAlgos (0.1 ALGO). Exactly this fee does not warn (#1955). */
const val HIGH_FEE_MICRO_ALGOS: ULong = 100_000UL

/**
 * An Algorand request as Lensly reviews it before it signs. [accountIndex] is N of the account `m/44'/283'/N'/0/0` that signs, and
 * [signer] is its 32-byte public key, which is also the key of the sender. [txn] is the payment or asset transfer decoded from [signData],
 * the canonical msgpack the owner reviewed. The signature covers "TX" followed by [signData]. [requestId] is the request's 16-byte ID, or
 * null, to echo in the signature. [asset] is the asset an asset transfer moves, when the catalog names it on [network]. It is null for a
 * payment and for an asset the catalog does not name. [origin] is the origin the wallet names, which the review shows as the wallet's
 * claim, or null when the request names none.
 */
class AlgorandRequestReview internal constructor(
    val accountIndex: Int,
    val signer: ByteArray,
    val txn: AlgoTxn,
    val network: AlgorandNetwork,
    val signData: ByteArray,
    val requestId: ByteArray?,
    val asset: Asa? = null,
    val origin: String? = null,
) {
    /** The address of the signing account: the 58 base32 characters of [signer]. */
    val signerAddress: String get() = AlgoAddress.encode(signer)

    /** The close-to address, which takes what is left of the sender's balance or holding. Null when the transaction does not close it. */
    val closeTo: ByteArray?
        get() = when (val t = txn) {
            is Payment -> t.closeTo
            is AssetTransfer -> t.closeTo
        }

    /** Every warning this review shows, in a fixed order. */
    val warnings: List<AlgorandWarning>
        get() = buildList {
            if (closeTo != null) add(AlgorandWarning.CLOSE_TO)
            if (txn.fee > HIGH_FEE_MICRO_ALGOS) add(AlgorandWarning.HIGH_FEE)
            if (txn is AssetTransfer && asset == null) add(AlgorandWarning.UNKNOWN_ASSET)
            if (txn.group != null) add(AlgorandWarning.GROUP)
            if (txn.lease != null) {
                if (isCancel) add(AlgorandWarning.CANCEL) else if (!hasOrdinaryWindow) add(AlgorandWarning.LEASE)
            }
        }

    /**
     * Whether the valid window, lastValid - firstValid, is [ORDINARY_LEASE_WINDOW_ROUNDS] rounds or fewer. Rounds out of order, which the decoder
     * refuses, count as a longer window, so the lease caution shows.
     */
    private val hasOrdinaryWindow: Boolean
        get() = txn.lastValid >= txn.firstValid && txn.lastValid - txn.firstValid <= ORDINARY_LEASE_WINDOW_ROUNDS

    /**
     * Whether the transaction has the shape of a cancel (#2798), as Lumio builds one (#2797): a payment of 0 microAlgos from the signing account to
     * the signing account, with a lease, and with no close-to, rekey, group or note. Any other shape is reviewed as before: a replacement (same
     * lease, another recipient or amount) is an ordinary leased payment to Lensly, which cannot see the transaction it replaces.
     */
    val isCancel: Boolean
        get() {
            val t = txn as? Payment ?: return false
            return t.lease != null &&
                t.amount == 0UL &&
                t.sender.contentEquals(signer) &&
                t.receiver.contentEquals(signer) &&
                t.closeTo == null &&
                t.rekeyTo == null &&
                t.group == null &&
                t.note.isEmpty()
        }
}

/**
 * Checks an Algorand signing request against the Algorand accounts of its wallet, and builds the review the owner reads. Nothing here
 * signs, and nothing here reads a key. The caller passes the public keys of the wallet's Algorand accounts, in account order.
 */
object AlgorandRequestCheck {
    /** The outcome of [check]: a review to show, or the reason the request is refused. Nothing is signed for a refusal. */
    sealed interface Result {
        class Ok(val review: AlgorandRequestReview) : Result

        class Refused(val reason: String) : Result
    }

    /** The reason for a path that is not m/44'/283'/N'/0/0. */
    const val PATH_REFUSED = "The derivation path is not m/44'/283'/N'/0/0."

    /** The reason for an account N that the wallet does not have. */
    const val UNKNOWN_ACCOUNT = "This wallet has no such Algorand account."

    /** The reason for a sender that is not the account the request signs with. */
    const val NOT_THIS_SENDER = "The sender is not the account this request signs with."

    /** The reason for a transaction that rekeys the sender. */
    const val REKEY_REFUSED = "This transaction would give another address control of the account (rekey). Lensly refuses to sign it."

    /** The reason for an asset transfer that takes assets from another account. */
    const val CLAWBACK_REFUSED = "This asset transfer takes assets from another account (clawback). Lensly refuses to sign it."

    /** The reason for a genesis ID other than the testnet and mainnet ones, or, without a genesis ID, a genesis hash other than theirs. */
    const val UNKNOWN_NETWORK = "This transaction is for a network Lensly does not sign for. Lensly signs for Algorand testnet and mainnet."

    /** The reason for a genesis hash that is not the one its genesis ID names. Such a transaction is for another network. */
    const val GENESIS_HASH_MISMATCH = "The genesis hash does not match the network. Lensly refuses to sign it."

    /**
     * The reason for a payment of an amount above zero to the Algorand zero address. A payment without a receiver names the zero address, and
     * only one of no amount, such as a close-out, is signed.
     */
    const val ZERO_ADDRESS_PAYMENT =
        "This payment sends ALGO to the Algorand zero address. Funds sent there cannot be spent again. Lensly does not sign it."

    /** The reason for an asset transfer of an amount above zero to the Algorand zero address, as for [ZERO_ADDRESS_PAYMENT]. */
    const val ZERO_ADDRESS_TRANSFER =
        "This transfer sends tokens to the Algorand zero address. Tokens sent there cannot be spent again. Lensly does not sign it."

    /** The reason for a request to sign a message. Lensly signs only transactions. */
    const val NOT_A_TRANSACTION = "Lensly signs Algorand transactions only. This request is a message."

    /** The reason for an address the request names that is not the signing account's. */
    const val DIFFERENT_ADDRESS = "This request is for a different address."

    private const val PURPOSE = 44
    private const val ALGORAND_COIN_TYPE = 283

    /** The account number N of an Algorand derivation path, m/44'/283'/N'/0/0, or null for any other path. */
    fun accountIndexOf(path: List<PathStep>): Int? {
        if (path.size != 5) return null
        val (purpose, coin, account, change, address) = path
        if (purpose != PathStep(PURPOSE, true) || coin != PathStep(ALGORAND_COIN_TYPE, true)) return null
        if (!account.hardened || change != PathStep(0, false) || address != PathStep(0, false)) return null
        return account.index
    }

    /**
     * The public key of the address [address] that a request names, or null when it names none (empty). An address that does not decode gives an
     * empty array, which matches no key.
     */
    fun namedKey(address: String): ByteArray? {
        if (address.isEmpty()) return null
        return try {
            AlgoAddress.decode(address)
        } catch (e: IllegalArgumentException) {
            ByteArray(0)
        }
    }

    /**
     * Checks a request to sign [signData] with the account at [derivationPath], for the request [requestId]. [signData] is the canonical
     * msgpack of the transaction without the "TX" tag: Lensly adds the tag when it signs, as the Ledger app does. A request is refused when
     * its path is not m/44'/283'/N', when the wallet has no account N, when [signData] is not a payment or an asset transfer that Lensly
     * can read, when it rekeys the sender, when the sender is not account N's key, when it is a clawback, when it sends an amount above zero
     * to the zero address (which a transaction without a receiver names), when its genesis ID is not the testnet or the mainnet one, or when
     * its genesis hash is not that network's. A transaction without a genesis ID is on the network its genesis hash names, if any. [assets]
     * only names the asset of an asset transfer for the review: an asset it does not name is warned about, not refused. [origin] is the
     * origin the request names, shown as a claim.
     */
    fun check(
        signData: ByteArray,
        derivationPath: List<PathStep>,
        requestId: ByteArray?,
        accountKeys: List<ByteArray>,
        assets: AsaCatalog = AsaCatalog.EMPTY,
        origin: String? = null,
    ): Result {
        val index = accountIndexOf(derivationPath) ?: return Result.Refused(PATH_REFUSED)
        val signer = accountKeys.getOrNull(index) ?: return Result.Refused(UNKNOWN_ACCOUNT)
        return checkSigner(signData, index, signer, requestId, assets, origin)
    }

    /**
     * The rules of [check] that apply once the account is known: [signData] must read, must not rekey or clawback, must be sent by [signer]
     * (the key of account [index]), and must be for a network Lensly signs for, with its genesis hash. The signer runs these again on the
     * bytes it signs, so a request is refused at signing for what the review refused it for.
     */
    fun checkSigner(
        signData: ByteArray,
        index: Int,
        signer: ByteArray,
        requestId: ByteArray? = null,
        assets: AsaCatalog = AsaCatalog.EMPTY,
        origin: String? = null,
    ): Result {
        val txn = try {
            AlgoTxnDecoder.decode(signData)
        } catch (e: AlgoTxnException) {
            // The decoder's text can hold a value read from the transaction, so only a fixed sentence of the closed list is shown (#2021).
            return Result.Refused(AlgorandRefusals.shown(e.message))
        }
        return checkSigner(signData, txn, index, signer, requestId, assets, origin)
    }

    /**
     * [checkSigner] for [txn], the transaction that [signData] reads to, which the caller decoded before any key was opened. The rules are the
     * same as for [signData] read here, so a signer that checks [txn] refuses what the review refused. The rules of [requestOnlyRefusal] run
     * first, so a request that breaks one of them and also names another sender gives that rule's reason.
     */
    fun checkSigner(
        signData: ByteArray,
        txn: AlgoTxn,
        index: Int,
        signer: ByteArray,
        requestId: ByteArray? = null,
        assets: AsaCatalog = AsaCatalog.EMPTY,
        origin: String? = null,
    ): Result {
        requestOnlyRefusal(txn)?.let { return Result.Refused(it) }
        if (!txn.sender.contentEquals(signer)) return Result.Refused(NOT_THIS_SENDER)
        val network = networkOf(txn) ?: return Result.Refused(UNKNOWN_NETWORK)
        val asset = (txn as? AssetTransfer)?.let { assets.lookup(network, it.assetId) }
        return Result.Ok(AlgorandRequestReview(index, signer, txn, network, signData, requestId, asset, origin))
    }

    /**
     * The refusal of [txn] by the rules whose input is the transaction alone, or null when none of them refuses it: a rekey, a clawback, an
     * amount sent to the zero address, a network Lensly does not sign for, or a genesis hash that is not its network's. These rules read no
     * key, so [AlgorandSigner.decode] runs them before any key is opened, and [checkSigner] runs them first (#2887). The rules that read the
     * wallet's keys or the signing key ([UNKNOWN_ACCOUNT], [NOT_THIS_SENDER], [DIFFERENT_ADDRESS]) are not here.
     */
    fun requestOnlyRefusal(txn: AlgoTxn): String? {
        if (txn.rekeyTo != null) return REKEY_REFUSED
        if (txn is AssetTransfer && txn.assetSender != null) return CLAWBACK_REFUSED
        zeroAddressRefusal(txn)?.let { return it }
        val network = networkOf(txn) ?: return UNKNOWN_NETWORK
        if (!txn.genesisHash.contentEquals(network.genesisHash)) return GENESIS_HASH_MISMATCH
        return null
    }

    /**
     * The network [txn] names, or null for one Lensly does not sign for. A transaction without a genesis ID names its network by the genesis
     * hash alone; one with an ID must name a known network.
     */
    private fun networkOf(txn: AlgoTxn): AlgorandNetwork? =
        if (txn.genesisId.isEmpty()) AlgorandNetwork.ofGenesisHash(txn.genesisHash) else AlgorandNetwork.ofGenesisId(txn.genesisId)

    /**
     * The refusal of an amount above zero sent to the zero address, or null. The decoder reads an omitted receiver as the zero address, so a
     * close-out or any other transaction of no amount without a receiver is signed, and one of an amount is refused.
     */
    private fun zeroAddressRefusal(txn: AlgoTxn): String? {
        val (receiver, amount, refusal) = when (txn) {
            is Payment -> Triple(txn.receiver, txn.amount, ZERO_ADDRESS_PAYMENT)
            is AssetTransfer -> Triple(txn.receiver, txn.amount, ZERO_ADDRESS_TRANSFER)
        }
        return refusal.takeIf { amount > 0UL && receiver.all { it == 0.toByte() } }
    }

    /**
     * Checks a decoded [request] against [accountKeys], as [check] does for its signData, path and request ID. It also refuses a message,
     * and an address the request names that is not the signing account's. An empty address names none.
     */
    fun check(request: AlgoSignRequest, accountKeys: List<ByteArray>, assets: AsaCatalog = AsaCatalog.EMPTY): Result {
        if (request.signType != AlgoSignType.TRANSACTION) return Result.Refused(NOT_A_TRANSACTION)
        val checked = check(request.signData, request.derivationPath, request.requestId, accountKeys, assets, request.origin)
        if (checked is Result.Ok && request.address.isNotEmpty() && request.address != checked.review.signerAddress) {
            return Result.Refused(DIFFERENT_ADDRESS)
        }
        return checked
    }
}
