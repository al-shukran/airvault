package app.lensly.ui.navigation

import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The wallet name screen's own check, which runs before a save or a write-down starts. */
class WalletNameRefusalTest {

    /** A name that reads as an address is refused on the name screen with the reason, not left to a failed save (#3316). */
    @Test
    fun anAddressLikeNameIsRefusedOnTheNameScreenWithTheReason() {
        assertEquals(ADDRESS_LIKE_NAME_REASON, nameRefusal("0x71C7 656E \u2026 976F"))
        assertNull(nameRefusal("Savings"))
    }
}
