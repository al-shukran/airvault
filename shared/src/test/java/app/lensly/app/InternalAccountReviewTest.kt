package app.lensly.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InternalAccountReviewTest {
    @Test
    fun aNamedAccountNamesItsWalletAndItsPlace() {
        val account = InternalAccount(displayName = "FelixStone", autoName = "Air 1 0", label = null, walletName = "Air 1", index = 0)
        assertEquals("Your account · Air 1", account.reviewDetail())
        assertEquals("#0", account.placeMark())
    }

    @Test
    fun anUnnamedAccountKeepsTheReleasedDetailAndDrawsNoPlace() {
        val account = InternalAccount(displayName = null, autoName = "Air 1 5", label = null, walletName = "Air 1", index = 5)
        assertEquals("Your account", account.reviewDetail())
        assertNull(account.placeMark())
    }

    @Test
    fun aBlankNameCountsAsUnnamed() {
        val account = InternalAccount(displayName = "​", autoName = "Air 1 5", label = null, walletName = "Air 1", index = 5)
        assertEquals("Your account", account.reviewDetail())
        assertNull(account.placeMark())
    }

    @Test
    fun aSignerAccountWithoutAWalletNameKeepsTheDetailAndItsPlace() {
        val account = InternalAccount(displayName = "Savings", autoName = "Seed 2", label = null, index = 2)
        assertEquals("Your account", account.reviewDetail())
        assertEquals("#2", account.placeMark())
    }

    @Test
    fun aPlaceIsNullWhenItIsNotCarried() {
        assertNull(InternalAccount(displayName = "Savings", autoName = "Seed 2", label = null).placeMark())
    }
}
