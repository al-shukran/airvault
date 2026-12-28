package app.lumio.ui.update

import app.lumio.update.LenslyPairing
import app.lumio.update.LenslyVersion
import app.lumio.update.WarningStage
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** The words of the warning for one wallet, another wallet and several, with a version and without. */
class LenslyUpdateTextTest {
    private val safe = LenslyVersion(2, 1, 0)

    private fun air(number: Int, version: String?) = LenslyPairing("air-$number", "Air $number", LenslyVersion.parse(version))

    private fun body(stage: WarningStage, vararg affected: LenslyPairing) = warningBody(stage, affected.toList(), selectedId = "air-1")

    @Test
    fun theFirstWarningNamesWhoIsAffected() {
        val tail = "Until it is updated, your funds could be at risk."
        assertEquals("The Lensly that paired this wallet lacks a security fix. $tail", body(WarningStage.FIRST, air(1, "2.0.0")))
        assertEquals("The Lensly that paired Air 2 lacks a security fix. $tail", body(WarningStage.FIRST, air(2, "2.0.0")))
        assertEquals("Air 1 and Air 2 were paired with a Lensly that lacks a security fix. $tail", body(WarningStage.FIRST, air(1, "2.0.0"), air(2, "2.0.0")))
        assertEquals(
            "Air 1, Air 2 and Air 3 were paired with a Lensly that may lack a security fix. Your funds could be at risk.",
            body(WarningStage.FIRST, air(1, "2.0.0"), air(2, null), air(3, null)),
        )
        assertEquals(
            "Lumio has no version for the Lensly that paired this wallet, so it may lack a security fix. Your funds could be at risk.",
            body(WarningStage.FIRST, air(1, null)),
        )
    }

    @Test
    fun theSecondWarningSaysWhatComesNext() {
        val tail = "Check your recovery words first. At the next warning, your wallet waits until you type KEEP."
        assertEquals("The Lensly that paired this wallet still lacks a security fix. $tail", body(WarningStage.SECOND, air(1, "2.0.0")))
        assertEquals("Air 1 and Air 2 were paired with a Lensly that still lacks a security fix. $tail", body(WarningStage.SECOND, air(1, "2.0.0"), air(2, "2.0.1")))
        assertEquals("Air 1 and Air 2 were paired with a Lensly that may lack a security fix. $tail", body(WarningStage.SECOND, air(1, "2.0.0"), air(2, null)))
        assertEquals("Lumio still has no version for the Lensly that paired Air 2. $tail", body(WarningStage.SECOND, air(2, null)))
    }

    @Test
    fun theLastWarningAsksForTheRecoveryWordsFirst() {
        val tail = "Check your recovery words before you update."
        assertEquals("The Lensly that paired this wallet still lacks a security fix. $tail", body(WarningStage.GATE, air(1, "2.0.0")))
        assertEquals("Lumio still has no version for the Lensly that paired this wallet. $tail", body(WarningStage.GATE, air(1, null)))
        assertEquals("Air 1 and Air 2 were paired with a Lensly that still lacks a security fix. $tail", body(WarningStage.GATE, air(1, "2.0.0"), air(2, "2.0.0")))
    }

    @Test
    fun theBannerListsEachVersionOnce() {
        assertEquals("A Paired Lensly Is Not Safe" to "Paired version 2.0.0. Safe: 2.1.0 or newer.", keptText(listOf(air(1, "2.0.0"), air(2, "2.0.0")), safe))
        assertEquals("Paired versions 2.0.0 and 2.0.1. Safe: 2.1.0 or newer.", keptText(listOf(air(1, "2.0.1"), air(2, "2.0.0")), safe).second)
        assertEquals("Paired versions 2.0.0 and unknown. Safe: 2.1.0 or newer.", keptText(listOf(air(1, null), air(2, "2.0.0")), safe).second)
        assertEquals("A Paired Lensly May Not Be Safe" to "Version unknown. Safe: 2.1.0 or newer.", keptText(listOf(air(1, null)), safe))
    }

    @Test
    fun theReviewLineShowsOnlyForACodeBelowAKnownFix() {
        assertNull(outdatedLine(null, safe = null))
        assertNull(outdatedLine(safe, safe))
        assertEquals("Version 2.0.0. Safe: 2.1.0 or newer.", outdatedLine(LenslyVersion(2, 0, 0), safe))
        assertEquals("Too old to send its version. Safe: 2.1.0 or newer.", outdatedLine(null, safe))
    }

    @Test
    fun aLoneWalletIsCalledPairedLenslyAndSeveralGoByName() {
        assertEquals(listOf("Paired Lensly" to "2.0.0"), pairedRows(listOf(air(2, "2.0.0"))))
        assertEquals(listOf<Pair<String, String?>>("Air 1" to "2.0.0", "Air 2" to null), pairedRows(listOf(air(1, "2.0.0"), air(2, null))))
    }
}
