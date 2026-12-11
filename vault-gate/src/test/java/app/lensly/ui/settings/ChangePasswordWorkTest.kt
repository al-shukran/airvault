package app.lensly.ui.settings

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * ChangePasswordWork holds the first new password between the New and Confirm steps, past a rotation (#3596). Leaving the screen clears its
 * view model store, and that zeroes the password.
 */
class ChangePasswordWorkTest {

    @Test
    fun leavingTheScreenZeroesTheFirstNewPassword() {
        val store = ViewModelStore()
        val work = ViewModelProvider(store, viewModelFactory { initializer { ChangePasswordWork() } })[ChangePasswordWork::class.java]
        val first = "w9bx4vgs2ntq7e".toCharArray()
        work.first = first

        store.clear()

        assertTrue(first.all { it == Char(0) }, "the first new password is zeroed when the screen is left")
        assertNull(work.first, "the work no longer holds the first new password")
    }
}
