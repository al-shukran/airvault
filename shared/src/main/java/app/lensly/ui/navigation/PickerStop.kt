package app.lensly.ui.navigation

import android.os.SystemClock
import androidx.compose.runtime.mutableIntStateOf

/**
 * The launches that the app makes itself. The system document picker runs in its own activity, so this app stops while it is
 * open. [arm] is called before such a launch, and the next stop it causes does not lock the vault, or the import could never
 * finish. Under a policy that locks on a stop, the App Password is asked again after it (see [LockRules.confirmAfterStop]). [takeStop] is
 * consulted on every stop and disarms at once, so any later stop locks as usual. [disarm] runs when the launch returns, in case its stop
 * was never seen.
 *
 * A launch counts as open from [arm] until [disarm], and a prompt that the system shows over the app, such as the camera
 * permission prompt, counts from [hold] until [release]. Both end at the latest when the app shows again ([endAll]). A scanner screen itself is not a launch: the idle lock runs while it is shown. An open launch keeps a policy's idle countdown waiting, see [LockRules]. The return of a launch is recorded as
 * [lastReturnMs], which counts as activity. The count is observable, so a composable that reads [openCount] restarts with it.
 */
object PickerStop {
    private var armed = false
    private var returnedAt = 0L
    private val openLaunches = mutableIntStateOf(0)

    /** How many launches are open. Read in composition, so a change restarts the idle countdown. */
    val openCount: Int @Synchronized get() = openLaunches.intValue

    /** The clock time of the last return of a launch, or 0 before the first. A thread that sees a launch closed in [openCount] sees its return here. */
    val lastReturnMs: Long @Synchronized get() = returnedAt

    /**
     * Called before a launch that stops the app. The next stop it causes does not lock the vault. False, and nothing changes, while an earlier
     * launch is still on its way to that stop: a second tap in that time must not open a second picker over the first.
     */
    @Synchronized
    fun arm(): Boolean {
        if (armed) return false
        armed = true
        openLaunches.intValue++
        return true
    }

    /** Called when the launch returns. A return counts as activity, at [now]. */
    @Synchronized
    fun disarm(now: Long = SystemClock.elapsedRealtime()) {
        armed = false
        release(now)
    }

    /** Called when a system prompt, such as the camera permission prompt, opens. Its stop, if any, still locks: only the idle countdown waits. */
    @Synchronized
    fun hold() {
        openLaunches.intValue++
    }

    /** Called when that prompt is answered or its screen goes. The return counts as activity, at [now]. */
    @Synchronized
    fun release(now: Long = SystemClock.elapsedRealtime()) {
        if (openLaunches.intValue > 0) {
            openLaunches.intValue--
            returnedAt = now
        }
    }

    /** True once after [arm], for the stop that the launch causes. [endAll] takes it when a rotation hid that stop. */
    @Synchronized
    fun takeStop(): Boolean = armed.also { armed = false }

    /**
     * Called when the app shows again: every launch is over, also one whose result never arrives. An open launch that ends here counts as
     * activity, at [now]. True when a launch was still armed, because a rotation hid its stop.
     */
    @Synchronized
    fun endAll(now: Long = SystemClock.elapsedRealtime()): Boolean {
        if (openLaunches.intValue > 0) {
            openLaunches.intValue = 0
            returnedAt = now
        }
        return takeStop()
    }

    /** Clears every launch. Tests use it between cases. */
    @Synchronized
    fun reset() {
        armed = false
        returnedAt = 0L
        openLaunches.intValue = 0
    }
}
