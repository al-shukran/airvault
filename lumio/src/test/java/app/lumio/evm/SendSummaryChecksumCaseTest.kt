package app.lumio.evm

import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.addressEnds
import app.lensly.ui.components.groupAddress
import app.lumio.fromRowOf
import app.lumio.nameOrAddress
import app.lumio.nameWithAddress
import app.lumio.nameWithEnds
import kotlin.test.assertEquals
import org.junit.Test

/**
 * The EVM send summary shows every address in its EIP-55 case (#1799), whatever case the address was stored in. The sender comes from the account
 * record, and a stored address can be in lowercase.
 */
class SendSummaryChecksumCaseTest {
    private val checksum = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private val stored = checksum.lowercase()

    @Test
    fun theFromRowOfAnAccountWithoutANameShowsTheChecksumAddress() {
        assertEquals("\u2068Account 1\u2069 (" + groupAddress(checksum) + ")", fromRowOf(stored, null, "Account 1", 0, "Wallet").value)
    }

    @Test
    fun theRecipientTitlesShowTheChecksumAddress() {
        assertEquals(groupAddress(checksum), nameOrAddress(null, stored))
        assertEquals(groupAddress(checksum), nameWithAddress(null, stored))
        assertEquals(groupAddress(checksum), nameWithEnds(null, stored).text)
    }

    @Test
    fun aNamedRecipientWithItsEndsShowsTheChecksumAddress() {
        val alice = AddressBookEntry(id = "1", address = stored, name = "Alice", label = null)
        val bidi1 = "\u2068"
        val bidi2 = "\u2069"
        assertEquals(bidi1 + "Alice" + bidi2 + " (" + addressEnds(checksum) + ")", nameWithEnds(AddressNotes(null, alice), stored).text)
    }
}
