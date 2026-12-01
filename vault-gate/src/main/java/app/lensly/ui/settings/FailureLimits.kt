package app.lensly.ui.settings

import app.lensly.core.vault.FailureDelay

/**
 * The Failure Delay and erase limits that the settings screens show, read from the vault's own policy, [FailureDelay]. `:app` cannot name
 * [FailureDelay] (FS-655 property 3), so it reads them here. Nothing here reads or changes a vault.
 */
object FailureLimits {
    const val DEFAULT_CAP_MS = FailureDelay.DEFAULT_CAP_MS
    const val MIN_WIPE_AFTER = FailureDelay.MIN_WIPE_AFTER
    const val MAX_WIPE_AFTER = FailureDelay.MAX_WIPE_AFTER
    const val DEFAULT_WIPE_AFTER = FailureDelay.DEFAULT_WIPE_AFTER
    const val WARN_TRIES_LEFT = FailureDelay.WARN_TRIES_LEFT

    /** The wait that follows [failures] wrong tries in a row under the cap [capMs], outside the learning week. */
    fun delayFor(failures: Int, capMs: Long): Long =
        FailureDelay(vaultCreatedWallMs = 0L, configuredCapMs = capMs).delayFor(failures, learningWeek = false)
}
