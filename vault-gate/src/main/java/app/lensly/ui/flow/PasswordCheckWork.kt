package app.lensly.ui.flow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/**
 * The App Password check of Export Account, of the pairing code and of the step after a file picker, and its result. It is a view model of
 * the screen's back stack entry, so a configuration change (rotation) recreates the screen with the check still running, and the recreated
 * screen routes the result when it ends (#3608). The check runs on the view model scope, which is cancelled only when the screen is left.
 */
class PasswordCheckWork : ViewModel() {
    /** The check runs, or its result waits in [result] to be routed. */
    var checking by mutableStateOf(false)
        private set

    /** The result of the check, until the screen has routed it. */
    var result by mutableStateOf<PasswordCheck?>(null)
        private set

    /**
     * What the last try left on the password step: [PasswordCheck.Rejected], [PasswordCheck.Delayed] or [PasswordCheck.Cancelled], or null. It is
     * held here, so a rotation keeps it (#4339), and it is cleared when the next check starts.
     */
    var left by mutableStateOf<PasswordCheck?>(null)

    // Counts the stops. A check that began before a stop must not unlock, even when the app is started again before it ends.
    private var stops = 0
    private var stopsAtCheck = 0

    /** True when the app has not left the foreground since the check began. */
    val noStopSinceCheck: Boolean get() = stops == stopsAtCheck

    /** The app left the foreground. */
    fun stopped() {
        stops++
    }

    /** Checks [password] with [checkPassword]. [password] is zeroed when the check ends. */
    fun check(checkPassword: suspend (CharArray) -> PasswordCheck, password: CharArray) {
        checking = true
        left = null
        stopsAtCheck = stops
        viewModelScope.launch {
            result = try {
                checkPassword(password)
            } finally {
                password.fill(NUL)
            }
        }
    }

    /** The screen routed [result]. */
    fun routed() {
        result = null
        checking = false
    }

    private companion object {
        const val NUL = 0.toChar()
    }
}
