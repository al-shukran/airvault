package app.lumio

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
            mismatchNotes("0.25 MON", "FelixStone"),
        )
    }
}
