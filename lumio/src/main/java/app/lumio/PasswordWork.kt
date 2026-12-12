package app.lumio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumio.ui.kit.TypedPassword
import kotlinx.coroutines.launch

/**
 * The fields and the running work of a Lumio password page: Change Password and the Duress Password set in Settings, and the first run's Create
 * Password and Duress Password steps. It is a view model of the page's back stack entry, so a configuration change (rotation) recreates the page
 * with its fields, the work still running, and the outcome shown or routed when it ends (#3602). The work runs on the view model scope, which is
 * cancelled only when the page is left. A session end leaves the page for the gate, which removes the entry, so its outcome is never shown.
 * [P] is the kind of problem the page shows on its fields. Each field holds its password in a zeroable buffer, never in a String (#3720); the
 * arrays given to the constructor are taken and zeroed.
 */
internal class PasswordWork<T, P>(current: CharArray = CharArray(0), password: CharArray = CharArray(0), repeat: CharArray = CharArray(0)) : ViewModel() {
    val current = TypedPassword(current)
    val password = TypedPassword(password)
    val repeat = TypedPassword(repeat)

    /** What the last submit found and left on the page. It lives with the fields, so a rotation keeps both or neither. */
    var problem by mutableStateOf<P?>(null)

    /** The work runs, or its outcome waits in [ended] for the page. Back and the lock icon wait for it. */
    var busy by mutableStateOf(false)
        private set

    /** The outcome of the work, until the page has shown or routed it. */
    var ended by mutableStateOf<Ended<T>?>(null)
        private set

    /** Runs [work] unless work already runs. */
    fun start(work: suspend () -> T) {
        if (busy) return
        busy = true
        viewModelScope.launch { ended = Ended(work()) }
    }

    /** The page has shown or routed [ended]. */
    fun taken() {
        ended = null
        busy = false
    }

    /** Zeroes the three fields. */
    fun clearFields() {
        current.clear()
        password.clear()
        repeat.clear()
    }

    /** The page was left: its passwords go with it. */
    override fun onCleared() = clearFields()
}

/** An outcome of [PasswordWork], boxed so that a null outcome still counts as one. */
internal class Ended<T>(val value: T)

/** Runs [block], then zeroes [copies], the copies of the fields a submit hands on, on every path. */
internal inline fun <R> zeroingAfter(vararg copies: CharArray, block: () -> R): R = try {
    block()
} finally {
    copies.forEach { it.fill(Char(0)) }
}
