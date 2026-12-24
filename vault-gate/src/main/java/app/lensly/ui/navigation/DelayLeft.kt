package app.lensly.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState

/**
 * The wait an App Password step shows after a try made during a Failure Delay (#4339): read through [waitRemainingMs] once the last try is
 * [delayed], also by a screen that a rotation recreated, then counted down each second. It is null while [delayed] is false and once the wait is
 * over.
 */
@Composable
fun rememberDelayLeft(delayed: Boolean, waitRemainingMs: suspend () -> Long): Long? {
    if (!delayed) return null
    val remaining by produceState<Long?>(initialValue = null) { value = waitRemainingMs().takeIf { it > 0 } }
    return key(remaining) { rememberWaitLeft(remaining).value }
}
