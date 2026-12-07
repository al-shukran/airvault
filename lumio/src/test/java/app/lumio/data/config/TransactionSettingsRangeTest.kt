package app.lumio.data.config

import kotlin.test.assertEquals
import org.junit.Test

/** The Last Chance range the Transactions page offers: 0 to 300 seconds, with 60 seconds as the default. */
class TransactionSettingsRangeTest {
    @Test
    fun theLastChanceRangeIsZeroToThreeHundredSecondsWithSixtySecondsByDefault() {
        assertEquals(0, TransactionSettings.LAST_CHANCE_CHOICES.first())
        assertEquals(300, TransactionSettings.LAST_CHANCE_CHOICES.last())
        assertEquals(60, TransactionSettings.DEFAULT_LAST_CHANCE_SECONDS)
        assertEquals(60, TransactionSettings().lastChanceSeconds)
    }
}
