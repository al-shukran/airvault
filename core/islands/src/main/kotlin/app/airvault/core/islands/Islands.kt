package app.airvault.core.islands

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

    init {
        System.loadLibrary("airvault_islands")
    }

    /**
     * The fee warnings of a Bitcoin review, as the bits [HIGH_FEE_RATE] and [HIGH_FEE_SHARE]. The rules are those of
     * `BtcFeeThresholds.warnings`; the proof in islands/src/fee.rs holds for every input.
     */
    @JvmStatic
    external fun btcFeeWarnings(rate: Int, share: Int, fee: Long, paid: Long, vsize: Long): Int
}
