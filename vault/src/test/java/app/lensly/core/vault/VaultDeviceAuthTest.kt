package app.lensly.core.vault

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The hardware key's device authentication. A key that needs one asks the owner once, after the password checks out. A cancel
 * stops the step, and a key that Android has deleted is reported as such. [MemoryKeystore] stands in for the Keystore.
 */
// One test unlocks with an NFD password, which reaches android.icu: only Robolectric provides it on the JVM.
@RunWith(RobolectricTestRunner::class)
class VaultDeviceAuthTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private var asked = 0
    private var answer = true
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KDF, authorize = {
            asked++
            if (answer) keys.hardwareAuthRequired = false
            answer
        })
    }

    @Test
    fun aStaleKeyAsksOnceAndThenOpensTheVault() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        keys.hardwareAuthRequired = true

        val opened = runBlocking { vault.unlock(APP.toCharArray()) }
        assertIs<UnlockResult.Unlocked>(opened)
        opened.session.close()
        assertEquals(1, asked)

        val again = runBlocking { vault.unlock(APP.toCharArray()) }
        assertIs<UnlockResult.Unlocked>(again)
        again.session.close()
        assertEquals(1, asked, "A fresh key is used without asking again")
    }

    @Test
    fun aWrongPasswordAtTheUnlockAsksOnceAndIsThenRejected() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        keys.hardwareAuthRequired = true

        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(WRONG.toCharArray()) })
        assertEquals(1, asked)
    }

    @Test
    fun aDeclinedPromptEndsTheUnlockAlikeForEveryPassword() {
        createWithDuress()
        answer = false

        for (password in listOf(WRONG, APP, DURESS)) {
            keys.hardwareAuthRequired = true
            asked = 0
            assertFailsWith<VaultAuthRequiredException>(password) { runBlocking { vault.unlock(password.toCharArray()) } }
            assertEquals(1, asked, password)
            assertTrue(vault.exists(), password)
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
        }
        // No try promoted the decoy or cleared the count: each one stayed a counted try.
        assertEquals(3, vault.failureCountForTesting())
    }

    @Test
    fun aDeclinedPromptOnTheLastTryOfAnUnlockErasesForEveryPassword() {
        for (password in listOf(WRONG, DURESS, APP)) {
            answer = true
            val own = lastTryVault("unlock-$password")
            keys.hardwareAuthRequired = true
            answer = false
            asked = 0

            assertEquals(UnlockResult.Erased, runBlocking { own.unlock(password.toCharArray()) }, password)
            assertEquals(1, asked, password)
            assertFalse(own.exists(), password)
        }
    }

    @Test
    fun theDeviceCheckAsksWhenTheHardwareKeyWould() {
        assertTrue(runBlocking { vault.deviceCheck() })
        assertEquals(0, asked, "A fresh authentication is not asked for again")

        keys.hardwareAuthRequired = true
        answer = false
        assertFalse(runBlocking { vault.deviceCheck() })
        assertEquals(1, asked)

        answer = true
        assertTrue(runBlocking { vault.deviceCheck() })
        assertEquals(2, asked)
    }

    @Test
    fun aDeviceThatRefusesTheDeviceCheckKeyGoesOnWithoutAsking() {
        keys.deviceCheckKeyRefused = true
        keys.hardwareAuthRequired = true

        assertTrue(runBlocking { vault.deviceCheck() })
        assertEquals(0, asked)
    }

    @Test
    fun aTryRefusedByADelayCallsTheCheckKeyAsOftenAsACheckedOneUsesTheHardwareKeyAndNeverAsks() {
        createWithDuress()
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(WRONG.toCharArray()) })
        keys.hardwareAuthRequired = true
        asked = 0

        for (password in listOf(APP, DURESS, WRONG)) {
            val before = keys.deviceCheckKeyUses
            assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(password.toCharArray()) }, password)
            assertEquals(UnlockResult.Rejected, runBlocking { vault.verify(password.toCharArray()) }, password)
            // Three for each of the two tries.
            assertEquals(6, keys.deviceCheckKeyUses - before, password)
        }
        assertEquals(0, asked)
        assertEquals(1, vault.failureCountForTesting())
    }

    @Test
    fun aCheckKeyThatFailsDuringADelayChangesNothing() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(WRONG.toCharArray()) })

        for (failure in listOf(VaultException("refused"), VaultKeyInvalidatedException("gone"), GeneralSecurityException("boom"), ProviderException("boom"))) {
            val failing = object : VaultKeys by keys {
                override fun useDeviceCheckKey() = throw failure
            }
            val own = Vault(VaultLayout(File(tmp.root, "vault")), failing, clock, KDF)

            assertEquals(UnlockResult.Rejected, runBlocking { own.unlock(APP.toCharArray()) }, "$failure")
            assertEquals(UnlockResult.Rejected, runBlocking { own.verify(APP.toCharArray()) }, "$failure")
            assertTrue(own.exists(), "$failure")
            assertEquals(1, own.failureCountForTesting(), "$failure")
        }
    }

    @Test
    fun aWipeRemovesTheDeviceCheckKey() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        assertTrue(runBlocking { vault.deviceCheck() })
        assertTrue(keys.deviceCheckKeyPresent)

        runBlocking { vault.wipe() }

        assertFalse(keys.deviceCheckKeyPresent)
    }

    @Test
    fun aCheckAsksTheSameForADuressPasswordAsForAWrongPassword() {
        createWithDuress()

        for (password in listOf(DURESS, WRONG)) {
            keys.hardwareAuthRequired = true
            asked = 0
            assertEquals(UnlockResult.Rejected, runBlocking { vault.verify(password.toCharArray()) })
            assertEquals(1, asked, password)
            clock.advance(FailureDelay.MAX_CAP_MS + 1)

            keys.hardwareAuthRequired = true
            asked = 0
            assertEquals(FailureCapResult.Rejected, runBlocking { vault.setFailureLimits(password.toCharArray(), null, null) })
            assertEquals(1, asked, password)
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
        }
    }

    @Test
    fun aCancelledAuthenticationStopsACheckOfAnyPassword() {
        createWithDuress()
        answer = false

        for (password in listOf(APP, DURESS, WRONG)) {
            keys.hardwareAuthRequired = true
            asked = 0
            assertFailsWith<VaultAuthRequiredException>(password) { runBlocking { vault.verify(password.toCharArray()) } }
            assertEquals(1, asked, password)
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
        }
    }

    @Test
    fun aCancelledPromptOnTheLastTryErasesForEveryPassword() {
        for (password in listOf(WRONG, DURESS, APP)) {
            answer = true
            val own = lastTryVault(password)
            keys.hardwareAuthRequired = true
            answer = false
            asked = 0

            assertEquals(UnlockResult.Erased, runBlocking { own.verify(password.toCharArray()) }, password)
            assertEquals(1, asked, password)
            assertFalse(own.exists(), password)
        }
    }

    @Test
    fun aProcessThatEndsUnderTheLastPromptGetsOneMoreCheckAndNoMore() {
        // An Error passes every handler, as the end of the process does.
        val layout = VaultLayout(File(tmp.root, "killed"))
        lastTryVault("killed")
        val dying = Vault(layout, keys, clock, KDF, authorize = { throw ProcessEnded() })
        keys.hardwareAuthRequired = true

        repeat(2) {
            assertFailsWith<ProcessEnded> { runBlocking { dying.verify(WRONG.toCharArray()) } }
            assertTrue(dying.exists())
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
        }
        keys.hardwareAuthRequired = false
        assertEquals(UnlockResult.Erased, runBlocking { Vault(layout, keys, clock, KDF).unlock(APP.toCharArray()) })
    }

    @Test
    fun theAppPasswordOnTheLastTryClearsTheCountAfterThePrompt() {
        val own = lastTryVault("app")
        keys.hardwareAuthRequired = true
        asked = 0

        val opened = assertIs<UnlockResult.Unlocked>(runBlocking { own.verify(APP.toCharArray()) })
        opened.session.close()
        assertEquals(1, asked)
        // Cleared: the next wrong try is the first one, not the one that erases.
        assertEquals(UnlockResult.Rejected, runBlocking { own.verify(WRONG.toCharArray()) })
        assertTrue(own.exists())
    }

    /** #4341: the prompt comes before the key file is written, so a declined one leaves the old App Password and counts no try. */
    @Test
    fun aDeclinedPromptAtAPasswordChangeChangesNothing() {
        createWithDuress()
        val session = opened(APP)
        val before = keyFile().readBytes()
        declineFromNow()

        assertFailsWith<VaultAuthRequiredException> { runBlocking { vault.rekey(session, NEW.toCharArray()) } }

        assertEquals(1, asked)
        assertContentEquals(before, keyFile().readBytes())
        assertEquals(0, vault.failureCountForTesting())
        session.close()
        keys.hardwareAuthRequired = false
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(NEW.toCharArray()) })
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        opened(APP).close()
        assertEquals(1, opened(DURESS).also { it.close() }.side, "the Duress Password still opens its decoy")
    }

    /** #4341: a declined prompt at a Duress Password set keeps the earlier Duress Password with its decoy, and leaves nothing of the new decoy. */
    @Test
    fun aDeclinedPromptAtADuressSetKeepsTheEarlierDecoyAndLeavesNoNewOne() {
        createWithDuress()
        val session = opened(APP)
        val before = keyFile().readBytes()
        val realKey = session.copyOfVaultKey()
        val layout = VaultLayout(File(tmp.root, "vault"))
        val free = WalletPad(layout, keys, realKey, session.side).freeSlots()
        var decoyKey = ByteArray(0)
        var decoyWallet = ""
        declineFromNow()

        val result = runBlocking {
            vault.setDuress(session, NEW.toCharArray()) {
                decoyKey = it.copyOfVaultKey()
                decoyWallet = it.createWallet()
            }
        }

        assertEquals(DuressResult.Declined, result)
        assertEquals(1, asked)
        assertContentEquals(before, keyFile().readBytes())
        assertEquals(0, vault.failureCountForTesting())
        assertNull(WalletFolder.walletKeyOf(keys, layout.walletDir(decoyWallet), decoyKey, decoyWallet), "the new decoy's wallet is gone")
        assertEquals(free, WalletPad(layout, keys, realKey, session.side).freeSlots(), "the real vault has its spare slots back")
        session.close()
        keys.hardwareAuthRequired = false
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(NEW.toCharArray()) })
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        opened(APP).close()
        val decoy = opened(DURESS)
        assertEquals(1, decoy.side)
        assertEquals(1, decoy.listWallets().size, "the earlier decoy keeps its wallet")
        decoy.close()
    }

    /** #4341: once the new decoy's slot is written nothing asks again, so no prompt can make the drop of that decoy fail and erase the vault. */
    @Test
    fun aDuressSetThatFailsAfterItsSlotIsWrittenDropsTheDecoyWithoutAsking() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val session = opened(APP)

        val result = runBlocking {
            vault.setDuress(session, DURESS.toCharArray(), populate = { it.createWallet() }, fillRecords = {
                declineFromNow()
                throw VaultException("The records cannot be written.")
            })
        }

        assertEquals(DuressResult.Failed, result)
        assertEquals(0, asked)
        assertTrue(vault.exists())
        session.close()
        keys.hardwareAuthRequired = false
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(DURESS.toCharArray()) })
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        opened(APP).close()
    }

    /** The authentication of the last check has run out, and the owner cancels every prompt from here on. */
    private fun declineFromNow() {
        keys.hardwareAuthRequired = true
        answer = false
        asked = 0
    }

    private fun keyFile(): File = VaultLayout(File(tmp.root, "vault")).vaultKey

    private fun opened(password: String): VaultSession = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(password.toCharArray()) }).session

    private class ProcessEnded : Error()

    /** A vault with a Duress Password and erase count 3, two wrong tries made, so the next check is the last allowed one. */
    private fun lastTryVault(name: String): Vault {
        val own = Vault(VaultLayout(File(tmp.root, name)), keys, clock, KDF, authorize = {
            asked++
            if (answer) keys.hardwareAuthRequired = false
            answer
        })
        vault = own
        keys.hardwareAuthRequired = false
        createWithDuress()
        assertEquals(FailureCapResult.Saved, runBlocking { own.setFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER) })
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(UnlockResult.Rejected, runBlocking { own.verify(WRONG.toCharArray()) })
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return own
    }

    private fun createWithDuress() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val opened = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) })
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(opened.session, DURESS.toCharArray()) { it.createWallet() } })
        opened.session.close()
    }

    @Test
    fun aCancelledAuthenticationStopsTheUnlock() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        keys.hardwareAuthRequired = true
        answer = false

        assertFailsWith<VaultAuthRequiredException> { runBlocking { vault.unlock(APP.toCharArray()) } }
        assertEquals(1, asked)
    }

    @Test
    fun aCreateAsksBeforeTheVaultKeyIsSealed() {
        keys.hardwareAuthRequired = true

        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        assertEquals(1, asked)
        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }.also { closeIfOpen(it) })
    }

    @Test
    fun aDeletedKeyErasesTheVaultWithoutAsking() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        keys.hardwareKeyInvalidated = true

        assertEquals(UnlockResult.Erased, runBlocking { vault.unlock(APP.toCharArray()) })
        assertFalse(vault.exists())
        assertEquals(0, asked)
    }

    @Test
    fun aSlotKeyLostWhileTheNfcFormIsDerivedErasesTheVault() {
        val lossy = LosesSlotKeyOnSecondUse(keys)
        val own = Vault(VaultLayout(File(tmp.root, "nfc")), lossy, clock, KDF)
        assertEquals(CreateResult.Created, runBlocking { own.create(APP.toCharArray()) })
        lossy.armed = true

        // A password that is not in NFC derives two keys, the typed text's first and then its NFC form's.
        assertEquals(UnlockResult.Erased, runBlocking { own.unlock(DECOMPOSED.toCharArray()) })
        assertFalse(own.exists())
    }

    private class LosesSlotKeyOnSecondUse(private val inner: MemoryKeystore) : VaultKeys by inner {
        var armed = false
        private var uses = 0

        override fun slotMac(message: ByteArray): ByteArray {
            if (armed && ++uses > 1) throw VaultKeyInvalidatedException("The vault's slot key is missing from the Keystore.")
            return inner.slotMac(message)
        }
    }

    private fun closeIfOpen(result: UnlockResult) {
        if (result is UnlockResult.Unlocked) result.session.close()
    }

    private companion object {
        const val APP = "TEST_ONLY_q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DECOMPOSED = "TEST_ONLY_e\u0301q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "TEST_ONLY_m4Kp!9Sd#Lf2Hj6Gt1Yx"
        const val NEW = "TEST_ONLY_Hj3!kP9wQz#Lm6Tn2Ysd"
        const val WRONG = "TEST_ONLY_Zx8#Vb2!Nm5\$Qw7%Ld4"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}

/** The Keystore errors that the vault turns into an auth request or a lost key. Robolectric supplies the framework classes. */
@RunWith(RobolectricTestRunner::class)
class KeystoreFailureTest {

    @Test
    fun aMissingDeviceAuthenticationIsAnAuthRequest() {
        assertIs<VaultAuthRequiredException>(keystoreFailure("message", UserNotAuthenticatedException()))
    }

    @Test
    fun aPermanentlyInvalidatedKeyIsReportedAsLost() {
        assertIs<VaultKeyInvalidatedException>(keystoreFailure("message", KeyPermanentlyInvalidatedException()))
    }

    @Test
    fun anyOtherKeystoreErrorIsTransientKeystoreUnavailable() {
        val mapped = keystoreFailure("message", GeneralSecurityException("boom"))
        assertEquals(VaultKeystoreUnavailableException::class, mapped::class)
    }
}
