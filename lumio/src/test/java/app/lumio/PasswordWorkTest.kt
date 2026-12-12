package app.lumio

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.junit.Assert.assertEquals
import org.junit.Test

/** A password page's fields end their life with the page: the view model clears them when its back stack entry goes (#3602). */
class PasswordWorkTest {

    @Test
    fun leavingThePageClearsItsPasswords() {
        val store = ViewModelStore()
        val work = ViewModelProvider.create(store, viewModelFactory { initializer { PasswordWork<PasswordChange, PasswordChange>("current", "new one", "new one") } })
            .get(PasswordWork::class)
        assertEquals(listOf("current", "new one", "new one"), listOf(work.current, work.password, work.repeat))

        store.clear()
        assertEquals(listOf("", "", ""), listOf(work.current, work.password, work.repeat))
    }
}
