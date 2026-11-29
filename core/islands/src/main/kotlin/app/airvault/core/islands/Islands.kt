package app.airvault.core.islands

import java.io.File
import java.nio.file.Files

/**
 * The Rust islands in islands/ (crate `airvault-islands`), called through hand-written JNI. Each island holds one decision that is
 * proved for every input. The decision is proved in islands/src/fee.rs with Kani; this object only passes the inputs across and
 * reads the answer back. The native library is packaged by each app's build, and the JVM unit tests load the host build.
 */
object Islands {
    /** Bit 0 of [btcFeeWarnings]: the fee rate is above the limit. */
    const val HIGH_FEE_RATE = 1

    /** Bit 1 of [btcFeeWarnings]: the fee share is above the limit. */
    const val HIGH_FEE_SHARE = 2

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
}
