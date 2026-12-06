package app.lumio.ui.send

import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lumio.notesDetail
import org.junit.Test
import kotlin.test.assertEquals

class SendReviewAccountTest {
    @Test
    fun aNamedOwnAccountReadsItsWalletOnTheReview() {
        val account = InternalAccount(displayName = "FelixStone", autoName = "Air 1 0", label = null, walletName = "Air 1", index = 0)
        assertEquals("Your account · Air 1", notesDetail(AddressNotes(account, null)))
    }

    @Test
    fun anUnnamedOwnAccountKeepsTheReleasedDetail() {
        val account = InternalAccount(displayName = null, autoName = "Air 1 0", label = null, walletName = "Air 1", index = 0)
        assertEquals("Your account", notesDetail(AddressNotes(account, null)))
    }
}
