package app.airvault.core.islands

import java.io.File
import java.nio.file.Files

/**
 * The Rust islands in islands/ (crate `airvault-islands`), called through hand-written JNI. Each island holds one decision that Kani
 * proves, in its own file under islands/src/ (fee.rs, solana_fee.rs, solana_offchain.rs, transport.rs, vault.rs, scope.rs, steps.rs and
 * coverage.rs). This object only passes the inputs across and reads the answer back. The native library is packaged by each app's
 * build, and the JVM unit tests load the host build.
 */
object Islands {
    /** Bit 0 of [btcFeeWarnings]: the fee rate is above the limit. */
    const val HIGH_FEE_RATE = 1

    /** Bit 1 of [btcFeeWarnings]: the fee share is above the limit. */
    const val HIGH_FEE_SHARE = 2

    /**
     * The result of the request rules ([acceptKeyRequest], [acceptAddressRequest], [acceptPathRequest]) and [acceptResponse] for an
     * accepted message: no reason is set.
     */
    const val ACCEPT = 0

    /**
     * Bit 0 of the request rules ([acceptKeyRequest], [acceptAddressRequest], [acceptPathRequest]): the request names another wallet
     * than this one.
     */
    const val DIFFERENT_WALLET = 1

    /**
     * Bit 1 of the request rules ([acceptKeyRequest], [acceptAddressRequest], [acceptPathRequest]): the derivation path names no
     * account of this wallet.
     */
    const val UNKNOWN_ACCOUNT = 2

    /**
     * Bit 2 of the request rules ([acceptKeyRequest], [acceptAddressRequest], [acceptPathRequest]): the address the request names is
     * not the address of its account.
     */
    const val ADDRESS_MISMATCH = 4

    /** Bit 0 of [acceptResponse]: the signature answers another request. */
    const val OTHER_REQUEST = 1

    /** Bit 1 of [acceptResponse]: the signature does not verify over the bytes it signs. */
    const val BAD_SIGNATURE = 2

    /** Bit 2 of [acceptResponse]: the signer is not the paired account. */
    const val NOT_PAIRED_ACCOUNT = 4

    /** Bit 0 of [solanaOffchainSigners]: the first signer is not this account. */
    const val OFFCHAIN_NOT_FIRST = 1

    /** Bit 1 of [solanaOffchainSigners]: this account is named after the first position. */
    const val OFFCHAIN_NAMED_LATER = 2

    /** Bit 2 of [solanaOffchainSigners]: no signer is this account. */
    const val OFFCHAIN_NOT_NAMED = 4

    /** The answer of [beforePassword] and [afterWrongTry] that lets the attempt go on. */
    const val PROCEED = 0

    /** The answer of [beforePassword] and [afterWrongTry] that erases the vault. */
    const val ERASE = 1

    /** The result of [cborCheck] for an item it accepts. */
    const val CBOR_OK = 0

    /** The refusal codes of [cborCheck], one for each rule the item can break. They are the constants of islands/src/cbor.rs. */
    const val CBOR_NOT_SHORTEST = 1
    const val CBOR_KEY_ORDER = 2
    const val CBOR_UNSUPPORTED_TYPE = 3
    const val CBOR_INDEFINITE = 4
    const val CBOR_UINT_TOO_LARGE = 5
    const val CBOR_TRUNCATED = 6
    const val CBOR_TRAILING = 7
    const val CBOR_DEPTH = 8
    const val CBOR_ITEMS = 9
    const val CBOR_BAD_UTF8 = 10
    const val CBOR_BAD_ARGUMENT = 11

    /** The result of [approvalVerdict] for an approved request: the two digests are equal byte for byte. */
    const val APPROVED = 0

    /** Bit 0 of [approvalVerdict]: the request is not the one the owner approved, so its digest differs from the approved one. */
    const val NOT_APPROVED_REQUEST = 1

    /**
     * The JVM binds a native library to one class loader; Robolectric's sandbox and the test loader each define Islands, so JVM tests
     * load a private copy per loader. Android never sets this property.
     */
    init {
        val testLibDir = System.getProperty("airvault.islands.testLibDir")
        if (testLibDir == null) {
            System.loadLibrary("airvault_islands")
        } else {
            val source = File(testLibDir, System.mapLibraryName("airvault_islands"))
            val copy = Files.createTempFile("airvault_islands", "." + source.extension).toFile()
            copy.deleteOnExit()
            source.copyTo(copy, overwrite = true)
            System.load(copy.absolutePath)
        }
    }

    /**
     * The fee warnings of a Bitcoin review, as the bits [HIGH_FEE_RATE] and [HIGH_FEE_SHARE]. The rules are those of
     * `BtcFeeThresholds.warnings`; the proof in islands/src/fee.rs holds for every input.
     */
    @JvmStatic
    external fun btcFeeWarnings(rate: Int, share: Int, fee: Long, paid: Long, vsize: Long): Int

    /**
     * Whether a Solana or Algorand sign request on Lensly is accepted: [ACCEPT], or the reasons [DIFFERENT_WALLET], [UNKNOWN_ACCOUNT] and
     * [ADDRESS_MISMATCH]. The island decides the account and address facts: [account] is the account number the path names, or -1 for a
     * path not of the chain's form; [keys] the wallet's stored 32-byte public keys, in account order, back to back; [named] the public key
     * of the address the request names, or null when it names none. The rule is `accept_key_request` in islands/src/transport.rs.
     */
    @JvmStatic
    external fun acceptKeyRequest(walletMatches: Boolean, account: Long, keys: ByteArray, named: ByteArray?): Int

    /**
     * Whether an Ethereum sign request on Lensly is accepted: [ACCEPT], or the reasons [DIFFERENT_WALLET], [UNKNOWN_ACCOUNT] and
     * [ADDRESS_MISMATCH]. The island decides the account and address facts: [account] is the number the path names in one of the wallet's
     * two key forms, or -1 for neither (0 for a Single Key); [accountCount] the wallet's account count (1 for a Single Key); [address] the
     * 20-byte address Lensly derives for that key, or null when it derives none; [named] the 20-byte address the request names, or null when
     * it names none. The rule is `accept_address_request` in islands/src/transport.rs.
     */
    @JvmStatic
    external fun acceptAddressRequest(walletMatches: Boolean, account: Long, accountCount: Long, address: ByteArray?, named: ByteArray?): Int

    /**
     * Whether a Bitcoin sign request (a PSBT) on Lensly is accepted: [ACCEPT], or the reasons [DIFFERENT_WALLET], [UNKNOWN_ACCOUNT] and
     * [ADDRESS_MISMATCH]. The island decides all three facts from the key paths the inputs name: [fingerprint] is the wallet's master
     * fingerprint, as the Int of its 32 bits; [accounts] the path of each stored Bitcoin account, 3 child numbers each; [claims] every
     * (fingerprint, key path) an input names, 7 words each: the fingerprint, the path's length and its first 5 child numbers, 0 past its
     * end. Every word is the Int of its 32 bits. The rule is `accept_path_request` in islands/src/transport.rs.
     */
    @JvmStatic
    external fun acceptPathRequest(fingerprint: Int, accounts: IntArray, claims: IntArray): Int

    /**
     * Whether a signature that answers a request on Lumio is accepted: [ACCEPT], or the reasons [OTHER_REQUEST], [BAD_SIGNATURE] and
     * [NOT_PAIRED_ACCOUNT]. The rule is in islands/src/transport.rs. A fact that does not apply to a chain is passed as true.
     */
    @JvmStatic
    external fun acceptResponse(answersThisRequest: Boolean, signatureVerifies: Boolean, signerIsPairedAccount: Boolean): Int

    /**
     * Before the password is checked: [ERASE] when the header or the key file does not verify, or when [failures] is the tamper count;
     * otherwise [PROCEED]. The rules are those of `FailureDelay`; the proof in islands/src/vault.rs holds for every input.
     */
    @JvmStatic
    external fun beforePassword(headerVerified: Boolean, keyFileVerified: Boolean, failures: Int): Int

    /**
     * After a wrong try that brings the count to [failures]: [ERASE] when the count has reached [wipeAfter], or when [wipeAfter] is
     * outside the range the owner may choose; otherwise [PROCEED]. The proof in islands/src/vault.rs holds for every input.
     */
    @JvmStatic
    external fun afterWrongTry(failures: Int, wipeAfter: Int): Int

    /** The count after one more wrong try: [previous] plus one, never above the most counted. The proof in islands/src/vault.rs holds. */
    @JvmStatic
    external fun nextFailures(previous: Int): Int

    /**
     * The wait that the last failure starts, in milliseconds, for the decision packed in [input] (13 longs, laid out as `FailureDelay`
     * packs them and islands/src/delay.rs unpacks them). A malformed input gives `Long.MAX_VALUE`. The rules are in islands/src/delay.rs.
     */
    @JvmStatic
    external fun failureWaitMs(input: LongArray): Long

    /**
     * The part of the wait served since the last failure, in milliseconds, for the decision packed in [input] (islands/src/delay.rs). A
     * malformed input gives `Long.MIN_VALUE`, which reads as a clock set back.
     */
    @JvmStatic
    external fun failureElapsedMs(input: LongArray): Long

    /**
     * The wait still to run, in milliseconds, for the decision packed in [input] (islands/src/delay.rs): zero when the attempt is not blocked.
     * A malformed input gives `Long.MAX_VALUE`.
     */
    @JvmStatic
    external fun failureRemainingMs(input: LongArray): Long

    /**
     * The reboot latch for the decision packed in [input] (islands/src/delay.rs): true when a reboot shows now or an earlier save latched
     * one. A save writes it, and it never goes back. A malformed input gives true, which keeps the full wait.
     */
    @JvmStatic
    external fun failureRebootLatch(input: LongArray): Boolean

    /** The cap in force, in milliseconds: the learning cap while [learningWeek] holds, otherwise [configuredCapMs] (islands/src/delay.rs). */
    @JvmStatic
    external fun failureCapMs(learningWeek: Boolean, configuredCapMs: Long): Long

    /** The delay after [failures] consecutive failed checks, in milliseconds (islands/src/delay.rs). */
    @JvmStatic
    external fun failureDelayFor(failures: Int, learningWeek: Boolean, configuredCapMs: Long): Long

    /**
     * Whether some key scope on the curve covers the path, as `ScopedKeyAccess` decides it. [curve] is the curve's code, [path] the
     * steps in BIP-32 form (bit 31 set when hardened), and [scopes] the prefixes in the flat form of islands/src/scope.rs. The proof
     * there states its bounds.
     */
    @JvmStatic
    external fun keyScopeAllows(curve: Int, path: IntArray, scopes: LongArray): Boolean

    /**
     * The canonical check of the CBOR item that fills [bytes]: [CBOR_OK], or the code of the first rule it breaks. Every argument
     * must be in its shortest form. With [strictKeyOrder], every map's keys must be strictly increasing by their encodings. The
     * proof in islands/src/cbor.rs holds for every input.
     */
    @JvmStatic
    external fun cborCheck(bytes: ByteArray, maxDepth: Int, maxItems: Int, strictKeyOrder: Boolean): Int

    /**
     * Whether the steps of one whitelisted call may be shown, as islands/src/steps.rs decides it (FS-660 POST-1 to POST-4). [decoded]
     * holds the id of every value the call decodes, [consumed] the ids its steps read, [exempt] the ids its steps leave unshown with a
     * reason, [lineCount] the number of step lines, and [warningCount] the number of their warnings. [described] is false when no
     * describer produced the steps. The proofs there hold for lists of any length and every count, and those in islands/src/jni.rs that
     * the export passes these arguments to the island unchanged.
     */
    fun stepsVerdict(
        decoded: IntArray,
        consumed: IntArray,
        exempt: IntArray,
        lineCount: Int,
        warningCount: Int,
        described: Boolean,
    ): StepsVerdict = StepsVerdict.of(stepsCheck(decoded, consumed, exempt, lineCount, warningCount, described))

    /** The island's answer for [stepsVerdict]: 0 when the steps may be shown, and otherwise the bits of the reasons they may not. */
    @JvmStatic
    private external fun stepsCheck(
        decoded: IntArray,
        consumed: IntArray,
        exempt: IntArray,
        lineCount: Int,
        warningCount: Int,
        described: Boolean,
    ): Int

    /**
     * The fee rate of a Bitcoin review in tenths of a satoshi per vbyte, rounded up: the ceiling of `10 * fee / vsize`. The review shows
     * this value, so the rate it shows is never below the real one (islands/src/fee.rs).
     */
    @JvmStatic
    external fun feeRateTenths(fee: Long, vsize: Long): Long

    /** The fee share of a Bitcoin review in tenths of a per cent, rounded up: the ceiling of `1000 * fee / paid` (islands/src/fee.rs). */
    @JvmStatic
    external fun feeShareTenths(fee: Long, paid: Long): Long

    /**
     * The base fee of a Solana transaction in lamports: [signatures] times [lamportsPerSignature], capped at the largest u64
     * (islands/src/solana_fee.rs). A u64 travels as the Long with the same bits, here and in the results of the three Solana functions.
     */
    @JvmStatic
    external fun solanaBaseFee(signatures: Long, lamportsPerSignature: Long): Long

    /** The priority fee in lamports of [units] compute units at [microLamportsPerUnit], rounded up to a whole lamport and capped at u64. */
    @JvmStatic
    external fun solanaPriorityFee(units: Long, microLamportsPerUnit: Long): Long

    /** The most a Solana transaction can cost in fees: the base fee plus the priority fee, capped at u64 (islands/src/solana_fee.rs). */
    @JvmStatic
    external fun solanaMaxFee(signatures: Long, lamportsPerSignature: Long, units: Long, microLamportsPerUnit: Long): Long

    /**
     * Whether a Solana off-chain message may be signed by the account whose public key is [account]: [ACCEPT], or the reasons
     * [OFFCHAIN_NOT_FIRST], [OFFCHAIN_NAMED_LATER] and [OFFCHAIN_NOT_NAMED]. [signers] holds the message's 32-byte signer keys, in its
     * order, back to back. It is accepted only when this account is the first signer and no later one. The rule is in
     * islands/src/solana_offchain.rs.
     */
    @JvmStatic
    external fun solanaOffchainSigners(account: ByteArray, signers: ByteArray): Int

    /**
     * The number of fields a review leaves unaccounted for: each id in [decoded] that is in neither [shown] nor [excluded], counted once.
     * Zero means every decoded field is shown or excluded. Kotlin numbers the fields of one review. The proof in islands/src/coverage.rs
     * holds for lists of up to four numbers each.
     */
    @JvmStatic
    external fun coverageUncovered(decoded: IntArray, shown: IntArray, excluded: IntArray): Int

    /**
     * Whether the digest of the request being signed, [requested], is the digest the owner approved, [approved]: [APPROVED] when the two
     * are equal byte for byte, otherwise [NOT_APPROVED_REQUEST]. Both are SHA-256 digests, computed in Kotlin. The proof in
     * islands/src/approval.rs holds for digests of up to 32 bytes.
     */
    @JvmStatic
    external fun approvalVerdict(approved: ByteArray, requested: ByteArray): Int

    /**
     * The first rule of spec 2.2 that one app breaks, among rules 1 to 4, 7 and 8, as islands/src/registry.rs decides it: 0 when
     * none does, otherwise the rule number, or 11 to 14 when the app is beyond one of its size limits. [words] is the app's encoding, and
     * [at] (four longs) receives where the rule breaks: the global index of the prefix for rules 1 to 4 and 7, and for rule 8 the scope
     * (-1 for an unknown namespace) and the network. The proof there states its bounds (FS-657).
     */
    @JvmStatic
    external fun registryManifestRule(words: LongArray, at: LongArray): Int

    /**
     * The first overlap of two apps that do not link their keys, which is spec 2.2 rule 5, as islands/src/registry.rs decides it: 0
     * when there is none, 5 for the overlap, 9 for a malformed encoding, or 10 when the set has more apps than the island decides. [at]
     * (four longs) receives the two apps, and the global indexes of the two overlapping prefixes. [words] is the set's encoding, and the
     * proof there states its bounds (FS-657).
     */
    @JvmStatic
    external fun registrySharedRule(words: LongArray, at: LongArray): Int

    /**
     * The report of the router ledger for one call, as islands/src/router.rs decides it (FS-660 POST-5 and POST-6). [kinds], [tokens] and
     * [flags] hold one entry per op in describe order, with [flags] 0 or 1, and [amounts] holds each op's amount as 32 big-endian bytes, one
     * after another. [queryAmount] is 32 big-endian bytes. A log the island refuses (a token or a sum overflowed, or the input was
     * malformed) is [RouterReport.Refused], so the call is refused.
     */
    fun routerLogReport(
        native: Int,
        kinds: IntArray,
        tokens: IntArray,
        flags: IntArray,
        amounts: ByteArray,
        queryToken: Int,
        queryAmount: ByteArray,
    ): RouterReport = RouterReport.of(routerReport(native, kinds, tokens, flags, amounts, queryToken, queryAmount))

    /**
     * The island's answer for [routerLogReport], a bit set: [RouterReport.PRESENT], [RouterReport.KNOWN_AT_LEAST], [RouterReport.LEFTOVER],
     * [RouterReport.OVERFLOW], [RouterReport.MALFORMED] and [RouterReport.MAY_STAY]. Malformed input is reported with the leftover bit and the
     * malformed bit.
     */
    @JvmStatic
    private external fun routerReport(
        native: Int,
        kinds: IntArray,
        tokens: IntArray,
        flags: IntArray,
        amounts: ByteArray,
        queryToken: Int,
        queryAmount: ByteArray,
    ): Int

    /**
     * Whether the 32-byte big-endian amounts in [values] (one after another) sum exactly to [total], as islands/src/router.rs decides it:
     * [BatchSum.Equal] when they do. A sum that does not fit in 320 bits, and malformed input, are [BatchSum.NotEqual], so the batch is
     * refused.
     */
    fun routerBatchSum(values: ByteArray, total: ByteArray): BatchSum = BatchSum.of(routerSumsTo(values, total))

    /** The island's answer for [routerBatchSum]. It is private, so Kotlin reads it only as a [BatchSum] (FS-660 property 3). */
    @JvmStatic
    private external fun routerSumsTo(values: ByteArray, total: ByteArray): Boolean

    /**
     * Whether [next] continues the run that starts at [head], as islands/src/pairing.rs decides it. Fields 0 to 7 of each are the chain id,
     * the curve code, the kind code, the purpose, the coin type, the suffix id, the key length and the chain-code presence (0 or 1), and
     * field 8 is the account index. Equal chains and equal suffixes have equal numbers. [runLen] is the number of accounts in the run so
     * far. The proof there holds for every input.
     */
    @JvmStatic
    external fun continuesRun(head: LongArray, runLen: Long, next: LongArray): Boolean

    /**
     * Whether a run of [count] accounts from index [first] fits the codec's range (islands/src/pairing.rs): the count is from 1 to 512, and
     * the first and the last index are at most 2^31 - 1. The proof there states its bounds.
     */
    @JvmStatic
    external fun runFits(first: Long, count: Long): Boolean

    /**
     * Whether [text], the UTF-8 bytes of an entry id, is a lower-case UUID in its 36-character form (islands/src/pairing.rs). The proof there
     * holds for ids of up to 40 bytes.
     */
    @JvmStatic
    external fun isCanonicalUuid(text: ByteArray): Boolean

    /**
     * Whether Lumio's wallet record holds the names of a pairing, as islands/src/pairing.rs decides it (FS-661 P1): [walletName] and [base]
     * are the UTF-8 bytes of the wallet name and of the stored Auto-Name base (0 when the base is the wallet name), and [names] holds the
     * UTF-8 bytes of each Bitcoin, Solana and Algorand name the record stores, 0 for one it does not. The proof there shows that every
     * pairing Lensly can make fits.
     */
    @JvmStatic
    external fun pairingNamesFit(walletName: Int, base: Int, names: IntArray): Boolean
}

/**
 * The island's answer for the steps of one call ([Islands.stepsVerdict], islands/src/steps.rs). The island's answer reaches Kotlin only
 * through [of], so every answer is one of these two cases, and every answer but 0 refuses.
 */
sealed interface StepsVerdict {
    /** The island answered 0: the steps may be shown. */
    data object Shown : StepsVerdict

    /** The island answered the bits of the [reasons] the steps may not be shown, so the call is shown as unreadable. */
    data class Refused(val reasons: Int) : StepsVerdict

    companion object {
        internal fun of(answer: Int): StepsVerdict = if (answer == 0) Shown else Refused(answer)
    }
}

/**
 * The island's answer for the sum of a batch's values ([Islands.routerBatchSum], islands/src/router.rs). The island's answer reaches Kotlin
 * only through [of], so every answer is one of these two cases, and only an exact sum is [Equal].
 */
sealed interface BatchSum {
    /** The amounts sum exactly to the total. */
    data object Equal : BatchSum

    /** The amounts do not sum exactly to the total, their sum does not fit in 320 bits, or the input is malformed: the batch is refused. */
    data object NotEqual : BatchSum

    companion object {
        internal fun of(equal: Boolean): BatchSum = if (equal) Equal else NotEqual
    }
}

/**
 * The island's report of a router log ([Islands.routerLogReport], islands/src/router.rs). The island's answer reaches Kotlin only through
 * [of], so every answer is one of these two cases: it is [Read] only when it holds no bit but [PRESENT], [KNOWN_AT_LEAST], [LEFTOVER]
 * and [MAY_STAY], and every other answer, [OVERFLOW], [MALFORMED] or a bit the island never sets, is [Refused].
 */
sealed interface RouterReport {
    /** The island refused the log, with the [bits] it answered: the call is shown as unreadable. */
    data class Refused(val bits: Int) : RouterReport

    /**
     * The island read the log: the query token has an entry ([present]), it is held as a known amount that is at least the query amount
     * ([knownAtLeast]), some entry is surely left in the router ([leftover]), and, when none is, some part of a swap the pool may fill in
     * part may stay there ([mayStay]).
     */
    data class Read(val present: Boolean, val knownAtLeast: Boolean, val leftover: Boolean, val mayStay: Boolean) : RouterReport

    companion object {
        /** Bit 0 of the island's answer: the query token has an entry in the router. */
        const val PRESENT = 1

        /** Bit 1: the query token is held as a known amount that is at least the query amount. */
        const val KNOWN_AT_LEAST = 2

        /** Bit 2: some entry is surely left in the router. */
        const val LEFTOVER = 4

        /** Bit 3: the log needs more distinct tokens than the island holds, or a sum does not fit in 320 bits. */
        const val OVERFLOW = 8

        /** Bit 4: the log is malformed. */
        const val MALFORMED = 16

        /** Bit 5: no entry is surely left in the router, but part of a swap the pool may fill in part may stay there. */
        const val MAY_STAY = 32

        internal fun of(bits: Int): RouterReport = if ((bits and (PRESENT or KNOWN_AT_LEAST or LEFTOVER or MAY_STAY).inv()) != 0) {
            Refused(bits)
        } else {
            Read(
                present = (bits and PRESENT) != 0,
                knownAtLeast = (bits and KNOWN_AT_LEAST) != 0,
                leftover = (bits and LEFTOVER) != 0,
                mayStay = (bits and MAY_STAY) != 0,
            )
        }
    }
}
