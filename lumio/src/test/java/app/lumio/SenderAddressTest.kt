package app.lumio

import app.lensly.app.InternalAccount
import app.lensly.app.isolated
import app.lensly.ui.components.groupAddress
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class SenderAddressTest {
    private val address = "0x1020304050607080901112131415161718192021"
    private val named = InternalAccount(displayName = "PulsarNova", autoName = "Air 1 5", label = null, walletName = "Air 1", index = 5)

    /** The From row of a named sender keeps its name line and shows the full address under it. */
    @Test
    fun theFromRowOfANamedSenderShowsItsFullAddressUnderTheName() {
        val row = fromRowOf(address, named, "PulsarNova", 5, "Air 1")
        assertEquals("${isolated("PulsarNova")} #5 · ${isolated("Air 1")}", row.value)
        assertEquals(groupAddress(address), row.detail)
    }

    /** An unnamed sender keeps "Name (address)" as its value, with no detail line. */
    @Test
    fun theFromRowOfAnUnnamedSenderKeepsItsAddressInTheValue() {
        val row = fromRowOf(address, named.copy(displayName = null), "Account 6", 5, "Air 1")
        assertEquals("${isolated("Account 6")} (${groupAddress(address)})", row.value)
        assertNull(row.detail)
    }
}
