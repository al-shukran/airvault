package app.lensly.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState

/**
 * The wait an App Password step shows after a try made during a Failure Delay (#4339): read through [waitRemainingMs] once the last try is
 * [delayed], also by a screen that a rotation recreated, then counted down each second. It is null while [delayed] is false and once the wait is
 * over. A try refused in the last second of the wait can find it over when the step reads it here; it still shows the shortest wait for a second,
 * "Next try in 1 s", so the try is shown and announced instead of nothing (#4358).
 */
@Composable
fun rememberDelayLeft(delayed: Boolean, waitRemainingMs: suspend () -> Long): Long? {
    if (!delayed) return null
    val remaining by produceState<Long?>(initialValue = null) { value = waitRemainingMs().coerceAtLeast(SHORTEST_WAIT_MS) }
    return key(remaining) { rememberWaitLeft(remaining).value }
}

/** The shortest wait shown, and how long it stays, for a try refused just before the Failure Delay ended (#4358). */
private const val SHORTEST_WAIT_MS = 1_000L
