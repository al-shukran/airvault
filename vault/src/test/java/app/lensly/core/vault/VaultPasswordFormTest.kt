package app.lensly.core.vault

import java.io.File
import java.text.Normalizer as JavaNormalizer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The same visible password, typed as NFC or as NFD, opens the same vault. Every password is stored from its NFC form, and an unlock derives
 * that form only, once, whichever form is typed.
 */
// Passwords not in NFC or NFD reach android.icu, which only Robolectric provides on the JVM.
@RunWith(RobolectricTestRunner::class)
class VaultPasswordFormTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private val kdfRuns = Counter()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    private class Counter {
        var runs = 0
    }

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"))
        // Every Argon2 derivation of a vault asks the slot key once, so the count of those calls is the count of derivations.
        val counting = object : VaultKeys by keys {
            override fun slotMac(message: ByteArray): ByteArray {
                // The promotion marker's check is a Keystore MAC too, but it is not a derivation, so it is not counted.
                if (!String(message, Charsets.ISO_8859_1).startsWith("lensly-promote-v1|")) kdfRuns.runs++
                return keys.slotMac(message)
            }
        }
        vault = Vault(layout, counting, clock, KDF)
    }

    @Test
    fun anNfdPasswordOpensAVaultMadeWithTheNfcText() {
        create(APP_NFC)

        unlocked(APP_NFD).close()
    }

    @Test
    fun anNfcPasswordOpensAVaultMadeWithTheNfdText() {
        create(APP_NFD)

        unlocked(APP_NFC).close()
    }

    @Test
    fun aWrongPasswordCountsOnceWhateverFormIsTyped() {
        create(APP_NFC)

        assertEquals(UnlockResult.Rejected, attempt(WRONG_NFD))
        assertEquals(1, vault.failureCountForTesting())
        assertEquals(UnlockResult.Rejected, attempt(WRONG_NFC))
        assertEquals(2, vault.failureCountForTesting())
    }

    @Test
    fun anNfdPasswordThatOpensOnTheSecondFormClearsTheCountOnce() {
        create(APP_NFC)
        assertEquals(UnlockResult.Rejected, attempt(WRONG_NFC))
        assertEquals(1, vault.failureCountForTesting())

        unlocked(APP_NFD).close()

        assertEquals(0, vault.failureCountForTesting())
    }

    @Test
    fun theLastAllowedTryErasesOnceWithAnNfdWrongPassword() {
        create(APP_NFC)
        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(APP_NFC.toCharArray(), null, wipeAfter = 3) })
        assertEquals(UnlockResult.Rejected, attempt(WRONG_NFD))
        assertEquals(2, runBlocking { vault.triesBeforeErase() }, "one NFD try counts once, not twice")
        clock.advance(FailureDelay.DEFAULT_CAP_MS)
        assertEquals(UnlockResult.Rejected, attempt(WRONG_NFD))
        clock.advance(FailureDelay.DEFAULT_CAP_MS)

        assertEquals(UnlockResult.Erased, attempt(WRONG_NFD))
        assertFalse(layout.exists())
    }

    @Test
    fun theDuressPasswordPromotesTheDecoyInEitherForm() {
        for (typed in listOf(DURESS_NFC, DURESS_NFD)) {
            create(APP_NFC)
            setDuress(APP_NFC, DURESS_NFD)

            val promoted = unlocked(typed)
            assertEquals(1, promoted.side)
            promoted.close()
            runBlocking { vault.wipe() }
        }
    }

    @Test
    fun everyPasswordInEitherFormCostsOneDerivation() {
        create(APP_NFC)
        setDuress(APP_NFC, DURESS_NFC)

        assertEquals(1, derivationsOf(WRONG_NFC), "wrong, NFC")
        assertEquals(1, derivationsOf(WRONG_NFD), "wrong, NFD")
        assertEquals(1, derivationsOf(APP_NFC), "real, NFC")
        assertEquals(1, derivationsOf(APP_NFD), "real, NFD")
        // A Duress Password unlock promotes the decoy, so it goes last.
        assertEquals(1, derivationsOf(DURESS_NFD), "decoy, NFD")
        assertEquals(1, derivationsOf(DURESS_NFC), "promoted, NFC")
    }

    @Test
    fun aNewPasswordCostsOneDerivationWhenItIsStored() {
        create(APP_NFC)
        val real = unlocked(APP_NFC)

        assertEquals(1, derivations { assertEquals(DuressResult.Enabled, duress(real, DURESS_NFC)) }, "Duress Password")
        assertEquals(1, derivations { assertEquals(CreateResult.Created, runBlocking { vault.rekey(real, NEW_NFC.toCharArray()) }) }, "App Password")
        real.close()
    }

    @Test
    fun aRefusedAttemptDuringADelayCostsTheSameAsACheckedOne() {
        create(APP_NFC)

        for (typed in listOf(WRONG_NFD, WRONG_NFC)) {
            clock.advance(FailureDelay.LEARNING_CAP_MS)
            val checked = derivations { runBlocking { vault.unlock(typed.toCharArray()) } }
            assertTrue(runBlocking { vault.waitRemainingMs() } > 0L, "a wrong try starts a delay")

            val blocked = derivations { runBlocking { vault.unlock(typed.toCharArray()) } }

            assertEquals(1, checked, typed)
            assertEquals(checked, blocked, typed)
        }
    }

    @Test
    fun aChangedPasswordIsStoredFromItsNfcForm() {
        create(ASCII)
        val session = unlocked(ASCII)
        assertEquals(CreateResult.Created, runBlocking { vault.rekey(session, APP_NFD.toCharArray()) })
        session.close()

        unlocked(APP_NFC).close()
        unlocked(APP_NFD).close()
    }

    @Test
    fun aNewPasswordThatIsTheDecoysPasswordInAnotherFormIsRefused() {
        create(APP_NFC)
        setDuress(APP_NFC, DURESS_NFC)
        val real = unlocked(APP_NFC)

        assertEquals(CreateResult.PolicyRejected(PolicyReason.WEAK_SCORE), runBlocking { vault.rekey(real, DURESS_NFD.toCharArray()) })
        real.close()
        assertEquals(1, unlocked(DURESS_NFC).also { it.close() }.side)
    }

    @Test
    fun aDuressPasswordThatIsTheAppPasswordInAnotherFormIsRefused() {
        create(APP_NFC)
        val real = unlocked(APP_NFC)

        assertEquals(DuressResult.SameAsAppPassword, duress(real, APP_NFD))
        real.close()
    }

    @Test
    fun theFailureLimitsAcceptEitherFormOfTheAppPassword() {
        create(APP_NFC)

        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(APP_NFD.toCharArray(), 30_000L) })
    }

    @Test
    fun theCodePointCountIsOfTheNfcForm() {
        // Eleven code points as NFC, twelve as NFD.
        val nfc = "Qx7!Rb9Tm4\u00e9"
        val nfd = JavaNormalizer.normalize(nfc, JavaNormalizer.Form.NFD)
        assertEquals(11, nfc.codePointCount(0, nfc.length))
        assertEquals(12, nfd.codePointCount(0, nfd.length))

        assertEquals(PolicyResult.Refused(PolicyReason.TOO_SHORT), PasswordPolicy.check(nfd.toCharArray()))
    }

    @Test
    fun sameTextComparesUpToUnicodeForm() {
        assertTrue(PasswordForm.sameText(APP_NFC.toCharArray(), APP_NFD.toCharArray()))
        assertTrue(PasswordForm.sameText(APP_NFD.toCharArray(), APP_NFC.toCharArray()))
        assertFalse(PasswordForm.sameText(APP_NFC.toCharArray(), WRONG_NFC.toCharArray()))
    }

    private fun create(password: String) {
        assertEquals(CreateResult.Created, runBlocking { vault.create(password.toCharArray()) })
    }

    private fun attempt(password: String): UnlockResult {
        clock.advance(FailureDelay.LEARNING_CAP_MS)
        return runBlocking { vault.unlock(password.toCharArray()) }
    }

    private fun unlocked(password: String): VaultSession = assertIs<UnlockResult.Unlocked>(attempt(password)).session

    /** The Argon2 derivations of one unlock of [password], after the delay has passed. */
    private fun derivationsOf(password: String): Int {
        clock.advance(FailureDelay.LEARNING_CAP_MS)
        return derivations { (runBlocking { vault.unlock(password.toCharArray()) } as? UnlockResult.Unlocked)?.session?.close() }
    }

    private fun derivations(unlock: () -> Unit): Int {
        kdfRuns.runs = 0
        unlock()
        return kdfRuns.runs
    }

    private fun duress(session: VaultSession, password: String): DuressResult =
        runBlocking {
            vault.setDuress(session, password.toCharArray()) { decoy -> decoy.createWallet() }
        }

    /** Sets the Duress Password from the real vault, which [realPassword] opens. */
    private fun setDuress(realPassword: String, password: String) {
        val real = unlocked(realPassword)
        assertEquals(DuressResult.Enabled, duress(real, password))
        real.close()
    }

    private companion object {
        /** An NFC form and an NFD form of the same visible text, each with an accented letter. */
        const val APP_NFC = "Qx7!Rb9Tm4Wc8Zp-Caf\u00e9"
        const val APP_NFD = "Qx7!Rb9Tm4Wc8Zp-Cafe\u0301"
        const val DURESS_NFC = "Hj3\$kP9wQz!Lm6-Cr\u00e8me"
        const val DURESS_NFD = "Hj3\$kP9wQz!Lm6-Cre\u0300me"
        const val WRONG_NFC = "Zx8#Vb2!Nm5\$Qw7-Th\u00e9"
        const val WRONG_NFD = "Zx8#Vb2!Nm5\$Qw7-The\u0301"
        const val NEW_NFC = "Vb6!Tn3Rk8Yd2Lq-Na\u00efve"
        const val ASCII = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
