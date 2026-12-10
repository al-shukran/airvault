package app.airvault.chains.bitcoin.signer

import app.airvault.core.islands.Islands
import app.lensly.core.parse.READER_FALLBACK
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.OutPoint

/**
 * What the owner sees before a Bitcoin request is signed: every input and every output, the fee, and which output is the
 * user's own Change Output. The fee is the verified input total minus the output total.
 */
data class BtcReview(
    val inputPolicy: InputVerificationPolicy,
    val inputs: List<BtcReviewInput>,
    val outputs: List<BtcReviewOutput>,
    /**
     * The input total minus the output total, in satoshis. Null while any input amount is unverified, because a fee is never
     * computed from amounts that the request declares alone.
     */
    val feeSats: Long?,
    /** True when the policy needs an explicit confirmation before signing, which is the case for unverified segwit amounts. */
    val requiresConfirmation: Boolean,
    /** The virtual size of the request once signed, estimated from the unsigned transaction. See [BtcFeeRate]. */
    val estimatedVsize: Long,
    /** The transaction's nLockTime: 0 for none, a block height below [LOCK_TIME_THRESHOLD], otherwise a Unix time. */
    val lockTime: Long,
    /** The fee WARN notices, against the owner's [BtcFeeThresholds]. Empty while the fee is unknown. */
    val feeWarnings: List<BtcWarning> = emptyList(),
    /**
     * The transaction's version. [BtcSigner.review] sets it from the request, and the signer refuses a transaction that [signedFields] does not
     * rebuild exactly. The default serves reviews built by hand in tests.
     */
    val version: Long = DEFAULT_VERSION,
) {
    /** True when every input amount was verified against its previous transaction. */
    val allInputsVerified: Boolean
        get() = inputs.all { it.amountVerified }

    /**
     * True when the locktime holds the transaction back: it is set, and at least one input is not final. An input with the final
     * sequence makes the locktime ignored. Offline, the review cannot see the current block or time, so it does not judge the lock.
     */
    val lockTimeEnforced: Boolean
        get() = lockTime != 0L && inputs.any { it.sequence != FINAL_SEQUENCE }

    /**
     * The fee rate in tenths of a satoshi per vbyte, rounded up by the island, or null while the fee is unknown. It divides by
     * [estimatedVsize], so it is an estimate.
     */
    val feeRateTenths: Long?
        get() = feeSats?.let { Islands.feeRateTenths(it, estimatedVsize) }
}

/** A locktime below this is a block height, and a locktime from it up is a Unix time (BIP65). */
const val LOCK_TIME_THRESHOLD = 500_000_000L

/** The sequence of an input that is final: with it, the transaction's locktime is not enforced. */
const val FINAL_SEQUENCE = 0xFFFFFFFFL

/** The version of a review built by hand. */
const val DEFAULT_VERSION = 2L

/** The first sequence that does not signal replace-by-fee (BIP125). */
internal const val NO_RBF_SEQUENCE = 0xFFFFFFFEL

/** The first transaction version whose inputs can hold a relative lock (BIP68). Bitcoin compares the version as unsigned, as this Long is. */
internal const val RELATIVE_LOCK_VERSION = 2L

/** Bit 31 of a sequence: set, the sequence holds no relative lock (BIP68). */
internal const val SEQUENCE_LOCK_DISABLE_BIT = 1L shl 31

/** Bit 22 of a sequence: set, the relative lock counts units of [SEQUENCE_LOCK_UNIT_SECONDS] seconds; clear, it counts blocks (BIP68). */
internal const val SEQUENCE_LOCK_TYPE_BIT = 1L shl 22

/** The low 16 bits of a sequence: the length of its relative lock (BIP68). */
internal const val SEQUENCE_LOCK_MASK = 0xFFFFL

/** The seconds one unit of a time relative lock stands for (BIP68). */
internal const val SEQUENCE_LOCK_UNIT_SECONDS = 512L

/** A relative lock (BIP68): the transaction cannot confirm until this long after the coin its input spends confirmed. */
sealed class RelativeLock {
    data class Blocks(val blocks: Long) : RelativeLock()

    data class Time(val seconds: Long) : RelativeLock()
}

/**
 * The relative lock a [sequence] holds in a transaction of [version] (BIP68), or null for none: the version is 2 or higher, bit 31 is clear,
 * and the low 16 bits n are above 0. Bit 22 clear is n blocks; set is n x 512 seconds.
 */
internal fun relativeLock(version: Long, sequence: Long): RelativeLock? {
    if (version < RELATIVE_LOCK_VERSION || (sequence and SEQUENCE_LOCK_DISABLE_BIT) != 0L) return null
    val n = sequence and SEQUENCE_LOCK_MASK
    if (n == 0L) return null
    return if ((sequence and SEQUENCE_LOCK_TYPE_BIT) != 0L) RelativeLock.Time(n * SEQUENCE_LOCK_UNIT_SECONDS) else RelativeLock.Blocks(n)
}

/**
 * One input of the request. [outPoint] is the output it spends. [ownerPath] is the full path of the key that signs it, or null for an input
 * this Account does not own. [sequence] is the input's nSequence, which says whether it signals replace-by-fee and whether the locktime holds
 * it back. [riskMarked] is true when the online side marked the input as carrying an inscription or a rune (see [BtcPsbt.RISK_MARK]).
 */
data class BtcReviewInput(
    val index: Int,
    val outPoint: OutPoint,
    val amountSats: Long,
    val amountVerified: Boolean,
    val ownerPath: KeyPath?,
    val sequence: Long,
    val riskMarked: Boolean = false,
    /** The script of the output the input spends, with the address it pays when it pays one. [BtcSigner.review] sets it; the default serves reviews built by hand in tests. */
    val spentScript: BtcOutputScript = BtcOutputScript.Raw(ByteVector.empty),
    /** The sighash type the input names, or null when it names none. */
    val sighash: Int? = null,
) {
    /** True when the sequence signals replace-by-fee, so the owner can bump the fee of the request after it is sent. */
    val replaceableByFee: Boolean
        get() = sequence < NO_RBF_SEQUENCE

    /** The relative lock this input's sequence holds in a transaction of [version], or null for none. */
    fun relativeLock(version: Long): RelativeLock? = relativeLock(version, sequence)
}

/** One output of the request. Only a change-path address of this Account within the known index range is the user's own. */
data class BtcReviewOutput(
    val index: Int,
    /** The output's locking script, with the address it pays when it pays one. The review shows it, and the signed transaction carries it. */
    val output: BtcOutputScript,
    val amountSats: Long,
    val isOwnChange: Boolean,
    /** The change index when [isOwnChange] is true. */
    val changeIndex: Int?,
    /** True when the output's derivation names a key of this wallet, so the PSBT claims it as this wallet's own output. */
    val claimsOwnKey: Boolean = false,
) {
    /** The address the output pays, or null for a script shown as itself, such as OP_RETURN. */
    val address: String?
        get() = (output as? BtcOutputScript.Paid)?.address

    /** The output's locking script. */
    val script: ByteArray
        get() = output.script.toByteArray()
}

/** Why a Bitcoin request was refused. Each reason names the input it concerns, where one does. */
sealed class BtcRefusal {
    abstract val reason: String

    /**
     * The Signing Source Policy is Lumio Mark Only, and this request does not carry Lumio's mark. The mark is public, so the policy
     * is a filter on a public mark, not a check of the source.
     */
    data object SourceExcluded : BtcRefusal() {
        override val reason: String = "This request does not carry Lumio's mark. Lensly is set to sign only Bitcoin requests that carry it."
    }

    /** The input has no previous transaction, or under the active policy its amount cannot be verified. */
    data class MissingPreviousTransaction(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex has no previous transaction, so its amount cannot be verified."
    }

    /** The previous transaction, or the witness_utxo, does not match the outpoint the input spends. */
    data class PreviousTransactionMismatch(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex's previous transaction does not match the output it spends."
    }

    /** The input spends a script type that this Account does not use. */
    data class ScriptTypeNotUsed(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex spends a script type this Account does not use."
    }

    /** The input gives only its previous transaction, and it spends a segwit output. Lensly signs a segwit input from its witness UTXO. */
    data class SegwitWithoutWitness(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex spends a segwit output but gives only its previous transaction. " +
                "Lensly signs a segwit input from its witness UTXO."
    }

    /** The input's derivation names this wallet's key outside this Account. */
    data class InputOutsideAccount(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex belongs to a different account or branch of this wallet."
    }

    /** The input's derivation names this wallet's key, but the key at that path does not produce the spent script. */
    data class InconsistentOwnership(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex names a key of this wallet that does not produce the output it spends."
    }

    /** An input this Account signs uses a sighash type other than ALL, so outputs could change after signing. */
    data class SighashNotAll(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex is signed with a sighash type other than ALL."
    }

    /** An input this Account would sign is already finalized. */
    data class AlreadyFinalized(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex is already finalized."
    }

    /** The policy needs an explicit confirmation of unverified input amounts before signing. */
    data object ConfirmationRequired : BtcRefusal() {
        override val reason: String = "Some input amounts are unverified. Confirm them before signing."
    }

    /** The outputs add up to more than the verified inputs. */
    data object OutputsExceedInputs : BtcRefusal() {
        override val reason: String = "The outputs are worth more than the inputs."
    }

    /** An amount is below zero or above all the Bitcoin there is, or the amounts of the request add up to more than that. */
    data object AmountOutOfRange : BtcRefusal() {
        override val reason: String = "An amount in this request is outside the range of Bitcoin amounts."
    }

    /** The input spends an output that an earlier input of the request already spends. */
    data class DuplicateInput(val inputIndex: Int) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex spends an output that an earlier input already spends."
    }

    /** No input of the request belongs to this Account. */
    data object NothingToSign : BtcRefusal() {
        override val reason: String = "No input of this request belongs to this Account."
    }

    /** No input of the request belongs to a Bitcoin account of the wallet. */
    data object NoStoredAccount : BtcRefusal() {
        override val reason: String = "No input of this request belongs to a Bitcoin account of this wallet."
    }

    /** The inputs name this wallet's key on a network that the wallet holds no Bitcoin account on. */
    data object NetworkMismatch : BtcRefusal() {
        override val reason: String = "This request is for a Bitcoin network that this wallet has no account on."
    }

    /** The inputs belong to more than one Bitcoin account of the wallet, and one request signs from one account only. */
    data object SeveralAccounts : BtcRefusal() {
        override val reason: String = "The inputs belong to more than one Bitcoin account of this wallet."
    }

    /** The signing library refused an input that the review accepted. [detail] is a run-time text of the library, so it is not shown (#2021). */
    data class SigningFailed(val inputIndex: Int, val detail: String) : BtcRefusal() {
        override val reason: String
            get() = "Input $inputIndex could not be signed."
    }

    /**
     * The island refused the key paths that the inputs name, and the review gave no refusal of its own. The island names no input, so the
     * reason names none (#2195).
     */
    data object KeyOutsideAccount : BtcRefusal() {
        override val reason: String = "An input of this request names a key that is not in this Bitcoin account."
    }

    /** The request's body is not a PSBT that the signer can read. */
    data object NotAPsbt : BtcRefusal() {
        override val reason: String = NOT_A_PSBT
    }

    /**
     * The request carries a cancel ([BtcCancelShape]) that is not the cancel of its send, or that does not read. The whole request is refused with
     * the reader's fallback sentence, as an EVM request with such a cancel is (#2806).
     */
    data object NotItsCancel : BtcRefusal() {
        override val reason: String = READER_FALLBACK
    }
}

/** Thrown when a rule refuses a Bitcoin request. Nothing is signed when it is thrown. */
class BtcRefusedException(val refusal: BtcRefusal) : Exception(refusal.reason)
