package app.lumio.ui.send

import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.isolated
import app.lensly.ui.components.groupAddress
import app.lumio.sendSummary
import org.junit.Test
import kotlin.test.assertEquals

class SendOnItsWaySummaryTest {

    private val checksum = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private val felix = AddressBookEntry(id = "1", address = checksum, name = "FelixStone", label = null)

    @Test
    fun aNamedRecipientIsTheAmountToTheNameAndTheFullAddressInChecksumCase() {
        val notes = AddressNotes(internal = null, entry = felix)
        assertEquals("0.25 MON to " + isolated("FelixStone") + " · " + groupAddress(checksum), sendSummary("0.25 MON", notes, checksum.lowercase()))
    }

    @Test
    fun anUnnamedRecipientIsTheAmountToTheFullAddress() {
        assertEquals("0.25 MON to " + groupAddress(checksum), sendSummary("0.25 MON", null, checksum.lowercase()))
    }
}
