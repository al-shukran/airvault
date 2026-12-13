package app.lensly.core.vault

import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
 * The slot key, the header key and the Delay State keys work only while the device is unlocked (#3812). A refusal on a locked device
 * is no verdict: it counts no try and erases nothing. [LockableKeystore] stands in for the Keystore.
 */
@RunWith(RobolectricTestRunner::class)
class VaultLockedDeviceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = LockableKeystore(MemoryKeystore())
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    @Test
    fun theKeysOfAPasswordCheckNeedAnUnlockedDevice() {
        for (alias in listOf("k2", "k3", "k7.4")) {
            assertTrue(VaultKeystore.hmacKeySpec(alias, strongBox = false).isUnlockedDeviceRequired, alias)
        }
        // The cover tags photo key files with k12, and the registry keys are no part of a password check.
        for (alias in listOf("k12", "k9.1", "k10.abc")) {
            assertFalse(VaultKeystore.hmacKeySpec(alias, strongBox = false).isUnlockedDeviceRequired, alias)
        }
    }

    @Test
    fun aKeystoreRefusalOnALockedDeviceIsNotAWrongPassword() {
        assertFailsWith<VaultDeviceLockedException> { refusingWhileLocked { throw UserNotAuthenticatedException() } }
    }

    @Test
    fun aLockedDeviceCountsNoTryAndErasesNothing() {
        // Each key alone, then all of them: the header check, the Delay State check and the password check each refuse.
        for (locked in listOf(setOf(Key.HEADER), setOf(Key.DELAY), setOf(Key.HEADER, Key.DELAY, Key.SLOT))) {
            keys.locked = locked
            repeat(FailureDelay.MAX_WIPE_AFTER + 1) {
                for (password in listOf(APP, WRONG)) {
                    assertFailsWith<VaultDeviceLockedException>("$locked") { runBlocking { vault.unlock(password.toCharArray()) } }
                }
            }
            assertEquals(0L, runBlocking { vault.waitRemainingMs() })
            runBlocking { vault.triesBeforeErase() }
            keys.locked = emptySet()
            assertTrue(vault.exists(), "$locked")
            assertEquals(0, vault.failureCountForTesting(), "$locked")
        }
        assertOpens(APP)
    }

    @Test
    fun aBiometricOpenOnALockedDeviceErasesNothing() {
        val opened = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) })
        val vaultKey = opened.session.copyOfVaultKey()
        val side = opened.session.side
        opened.session.close()

        for (locked in listOf(setOf(Key.HEADER), setOf(Key.DELAY))) {
            keys.locked = locked
            assertFailsWith<VaultDeviceLockedException>("$locked") { runBlocking { vault.unlockWithVaultKey(vaultKey.copyOf(), side) } }
        }
        keys.locked = emptySet()
        assertOpens(APP)
    }

    @Test
    fun aLockBetweenADuressPromotionAndItsClaimErasesNothing() {
        val opened = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) })
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(opened.session, DURESS.toCharArray()) { it.createWallet() } })
        opened.session.close()

        keys.lockedMessage = "lensly-promote-v1|claimed"
        assertFailsWith<VaultDeviceLockedException> { runBlocking { vault.unlock(DURESS.toCharArray()) } }
        assertTrue(vault.exists())
        keys.lockedMessage = null
        assertOpens(DURESS)
    }

    private fun assertOpens(password: String) {
        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(password.toCharArray()) }).session.close()
    }

    private enum class Key { SLOT, HEADER, DELAY }

    private class LockableKeystore(private val inner: MemoryKeystore) : VaultKeys by inner {
        var locked = emptySet<Key>()

        /** A slot key message prefix that finds the device locked, so a test can lock it at one step. */
        var lockedMessage: String? = null

        override fun slotMac(message: ByteArray): ByteArray {
            if (Key.SLOT in locked || lockedMessage?.let { String(message).startsWith(it) } == true) refuse()
            return inner.slotMac(message)
        }

        override fun headerMac(message: ByteArray): ByteArray = if (Key.HEADER in locked) refuse() else inner.headerMac(message)

        override fun createFailureMacKey(seq: Long): SecretKey = delayKey(inner.createFailureMacKey(seq))

        override fun failureMacKey(seq: Long): SecretKey? = inner.failureMacKey(seq)?.let { delayKey(it) }

        /** As the Keystore does: the key is there on a locked device, and the MAC is refused when it starts. */
        private fun delayKey(key: SecretKey): SecretKey = object : SecretKey by key {
            override fun getEncoded(): ByteArray = if (Key.DELAY in locked) throw UserNotAuthenticatedException() else key.encoded
        }

        private fun refuse(): Nothing = refusingWhileLocked { throw UserNotAuthenticatedException() }
    }

    private companion object {
        const val APP = "TEST_ONLY_q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "TEST_ONLY_Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val DURESS = "TEST_ONLY_Hj3&Kp9!Ds6^Fg1*Lm8@Qz"
    }
}
