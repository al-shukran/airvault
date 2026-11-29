package app.airvault.core.islands

import java.io.File
import java.nio.file.Files

/**
 * The Rust islands in islands/ (crate `airvault-islands`), called through hand-written JNI. Each island holds one decision that Kani
 * proves, in its own file under islands/src/ (fee.rs, vault.rs and scope.rs). This object only passes the inputs across and reads the
 * answer back. The native library is packaged by each app's build, and the JVM unit tests load the host build.
 */
object Islands {
    /** Bit 0 of [btcFeeWarnings]: the fee rate is above the limit. */
    const val HIGH_FEE_RATE = 1

    /** Bit 1 of [btcFeeWarnings]: the fee share is above the limit. */
    const val HIGH_FEE_SHARE = 2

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
}
