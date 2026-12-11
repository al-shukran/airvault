package app.lumio

import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.isolated
import kotlin.test.assertEquals
import org.junit.Test

class SendMismatchCopyTest {

    @Test
    fun theBodySaysNothingWasSentAndTheAmountIsStillInTheAccount() {
        assertEquals("Nothing was sent, and your 0.25 MON is still in ${isolated("PulsarNova")}.", mismatchBody("0.25 MON", "PulsarNova"))
    }

    @Test
    fun theNotesSayLumioNeverSendsASignatureThatDoesNotMatch() {
        assertEquals(
            listOf(
                "What Happened" to "Lensly's reply doesn't match this send. Lumio never sends a signature that doesn't match.",
                "What You Can Do" to "On Lensly, check that it shows 0.25 MON to FelixStone, then scan its reply again.",
            ),
            mismatchNotes("0.25 MON", "FelixStone", nameDropped = false),
        )
    }

    /** #3423: the note that names the recipient starts with why its name is not shown. */
    @Test
    fun theNoteThatNamesTheRecipientSaysWhyItsNameIsNotShown() {
        val grouped = "0x1020 0000 0000 0000 0000 0000 0000 0000 0000 1234"
        assertEquals(
            "What You Can Do" to "$ADDRESS_LIKE_NAME_REASON\nOn Lensly, check that it shows 0.25 MON to $grouped, then scan its reply again.",
            mismatchNotes("0.25 MON", grouped, nameDropped = true)[1],
        )
    }
}
