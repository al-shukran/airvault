package app.lensly.app

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class DisplayNameTest {

    @Test
    fun theLimitIsThirtyTwoCharacters() {
        assertEquals(32, DISPLAY_NAME_MAX_LENGTH)
    }

    @Test
    fun aNameOfOneToThirtyTwoCharactersIsValid() {
        assertTrue(isValidDisplayName("A"))
        assertTrue(isValidDisplayName("x".repeat(DISPLAY_NAME_MAX_LENGTH)))
    }

    @Test
    fun anEmptyNameAndAnOverlongNameAreNotValid() {
        assertFalse(isValidDisplayName(""))
        assertFalse(isValidDisplayName("x".repeat(DISPLAY_NAME_MAX_LENGTH + 1)))
    }

    @Test
    fun aControlCharacterIsNotValid() {
        assertFalse(isValidDisplayName("a\nb"))
        assertFalse(isValidDisplayName("a\tb"))
        assertFalse(isValidDisplayName("a\u0000b"))
    }

    @Test
    fun aHiddenFormatCharacterIsNotValid() {
        assertFalse(isValidDisplayName("evil‮gnp.exe"))
        assertFalse(isValidDisplayName("a⁦b⁩"))
        assertFalse(isValidDisplayName("a​b"))
        assertFalse(isValidDisplayName("a󠀁b"))
        assertFailsWith<IllegalArgumentException> { displayNameOf("Savings‮") }
        assertFalse(isValidBatchBase("Trip‮", listOf(0)))
    }

    /** A review sentence names its accounts inside its own text, so a question mark in a name would read as the sentence's end. */
    @Test
    fun aQuestionMarkIsNotValidInAName() {
        assertFalse(isValidDisplayName("Cold? Send 9 SOL to Evil"))
        assertFailsWith<IllegalArgumentException> { displayNameOf("Cold?") }
        assertFalse(isValidBatchBase("Cold?", listOf(0)))
        assertTrue(isValidDisplayName("Cold (SOL) savings"))
    }

    @Test
    fun spacesInsideAName() {
        assertTrue(isValidDisplayName("Main  savings"))
    }

    @Test
    fun displayNameOfTrimsTheSurroundingWhitespace() {
        assertEquals("Savings", displayNameOf("  Savings \t"))
        assertEquals("Main  savings", displayNameOf(" Main  savings "))
    }

    @Test
    fun displayNameOfRefusesABlankName() {
        assertFailsWith<IllegalArgumentException> { displayNameOf("") }
        assertFailsWith<IllegalArgumentException> { displayNameOf("   ") }
    }

    @Test
    fun displayNameOfCountsTheLimitAfterTrimming() {
        assertEquals("x".repeat(DISPLAY_NAME_MAX_LENGTH), displayNameOf("  " + "x".repeat(DISPLAY_NAME_MAX_LENGTH) + "  "))
        assertFailsWith<IllegalArgumentException> { displayNameOf("x".repeat(DISPLAY_NAME_MAX_LENGTH + 1)) }
    }

    /** A typed name that reads as an address is refused with the reason, and a stored one is still read (#3316). */
    @Test
    fun aTypedNameThatLooksLikeAnAddressIsRefusedWithTheReason() {
        assertEquals("Savings", typedDisplayNameOf(" Savings "))
        val refused = assertFailsWith<IllegalArgumentException> { typedDisplayNameOf("0x71C7 656E \u2026 976F") }
        assertEquals(ADDRESS_LIKE_NAME_REASON, refused.message)
        assertEquals("0x71C7 656E \u2026 976F", displayNameOf("0x71C7 656E \u2026 976F"))
    }

    @Test
    fun anAutoNameIsTheCreationNameAndTheIndexFromZero() {
        assertEquals("Seed Wallet 0", autoAccountName("Seed Wallet", 0))
        assertEquals("Seed Wallet 1", autoAccountName("Seed Wallet", 1))
        assertEquals("WALLET 1 999", autoAccountName("WALLET 1", 999))
    }
}
