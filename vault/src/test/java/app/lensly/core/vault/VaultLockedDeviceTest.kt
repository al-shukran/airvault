package app.lensly.core.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.spec.SecretKeySpec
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
    private val clock = FakeClock()
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1))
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
        assertFailsWith<VaultDeviceLockedException> { refusingWhileLocked({ false }) { throw UserNotAuthenticatedException() } }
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

    /** A lock at the promotion's marker or at its Delay State save is no wrong password, and the next try promotes. */
    @Test
    fun aLockDuringADuressPromotionCommitIsNotAWrongPassword() {
        setDuress()

        keys.lockedMessage = "lensly-promote-v1|pending"
        assertFailsWith<VaultDeviceLockedException> { runBlocking { vault.unlock(DURESS.toCharArray()) } }
        keys.lockedMessage = null
        // Each try here is counted before the lock, as any cut-short try is, so its Failure Delay is served first.
        clock.advance(FailureDelay.MAX_CAP_MS)

        keys.lockNewDelayKeysAfter = "lensly-promote-v1|pending"
        assertFailsWith<VaultDeviceLockedException> { runBlocking { vault.unlock(DURESS.toCharArray()) } }
        keys.lockNewDelayKeys = false
        clock.advance(FailureDelay.MAX_CAP_MS)

        assertOpens(DURESS)
    }

    @Test
    fun aLockBeforeThePromotionMarkerIsReadOpensNothing() {
        keys.lockedMessage = "lensly-promote-v1|pending"

        assertFailsWith<VaultDeviceLockedException> { runBlocking { vault.unlock(APP.toCharArray()) } }

        keys.lockedMessage = null
        assertOpens(APP)
    }

    /** A lock while a failed Duress setup drops its decoy erases nothing and is not reported as a setup that changed nothing. */
    @Test
    fun aLockDuringTheDropOfADecoyErasesNothingAndIsNotAFailedResult() {
        val opened = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) })
        for (lock in listOf<() -> Unit>({ keys.locked = setOf(Key.DELAY) }, { keys.lockNewDelayKeys = true })) {
            assertFailsWith<VaultDeviceLockedException> {
                runBlocking {
                    vault.setDuress(opened.session, DURESS.toCharArray(), { it.createWallet() }) {
                        lock()
                        throw IOException("the decoy's records cannot be written")
                    }
                }
            }
            keys.locked = emptySet()
            keys.lockNewDelayKeys = false
            assertTrue(vault.exists())
        }
        opened.session.close()
        assertOpens(APP)
    }

    /** The specs that the production key creation hands to the Keystore, not only what [VaultKeystore.hmacKeySpec] says on its own. */
    @Test
    fun theKeysTheKeystoreCreatesNeedAnUnlockedDevice() {
        CapturingKeystore.specs.clear()
        Security.insertProviderAt(CapturingKeystore(), 1)
        try {
            // The capturing Keystore makes no KeyInfo, so each call fails after it has handed over its spec.
            runCatching { VaultKeystore.createSlotKey() }
            runCatching { VaultKeystore.createHeaderKey() }
            runCatching { VaultKeystore.createFailureMacKey(4) }
            runCatching { VaultKeystore.createRegistryMacKey(1) }
        } finally {
            Security.removeProvider("AndroidKeyStore")
        }

        val bound = CapturingKeystore.specs.map { it.keystoreAlias to it.isUnlockedDeviceRequired }
        assertEquals(listOf("k2" to true, "k3" to true, "k7.4" to true, "k9.1" to false), bound)
    }

    private fun setDuress() {
        val opened = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) })
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(opened.session, DURESS.toCharArray()) { it.createWallet() } })
        opened.session.close()
    }

    private fun assertOpens(password: String) {
        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(password.toCharArray()) }).session.close()
    }

    private enum class Key { SLOT, HEADER, DELAY }

    private class LockableKeystore(private val inner: MemoryKeystore) : VaultKeys by inner {
        var locked = emptySet<Key>()

        /** A slot key message prefix that finds the device locked, so a test can lock it at one step. */
        var lockedMessage: String? = null

        /** While true, a Delay State key made now refuses its MAC, so a load works and the next save does not. */
        var lockNewDelayKeys = false

        /** A slot key message prefix after which [lockNewDelayKeys] turns on. */
        var lockNewDelayKeysAfter: String? = null

        override fun slotMac(message: ByteArray): ByteArray {
            if (Key.SLOT in locked || lockedMessage?.let { String(message).startsWith(it) } == true) refuse()
            if (lockNewDelayKeysAfter?.let { String(message).startsWith(it) } == true) {
                lockNewDelayKeysAfter = null
                lockNewDelayKeys = true
            }
            return inner.slotMac(message)
        }

        override fun headerMac(message: ByteArray): ByteArray = if (Key.HEADER in locked) refuse() else inner.headerMac(message)

        override fun createFailureMacKey(seq: Long): SecretKey {
            val key = inner.createFailureMacKey(seq)
            if (!lockNewDelayKeys) return delayKey(key)
            return object : SecretKey by key {
                override fun getEncoded(): ByteArray = throw UserNotAuthenticatedException()
            }
        }

        override fun failureMacKey(seq: Long): SecretKey? = inner.failureMacKey(seq)?.let { delayKey(it) }

        /** As the Keystore does: the key is there on a locked device, and the MAC is refused when it starts. */
        private fun delayKey(key: SecretKey): SecretKey = object : SecretKey by key {
            override fun getEncoded(): ByteArray = if (Key.DELAY in locked) throw UserNotAuthenticatedException() else key.encoded
        }

        private fun refuse(): Nothing = refusingWhileLocked({ false }) { throw UserNotAuthenticatedException() }
    }

    /** Stands in as the AndroidKeyStore provider, and keeps every spec a key is made with. */
    class CapturingKeystore : Provider("AndroidKeyStore", 1.0, "test") {
        init {
            put("KeyStore.AndroidKeyStore", EmptyStore::class.java.name)
            put("KeyGenerator.HmacSHA256", Generator::class.java.name)
        }

        class EmptyStore : KeyStoreSpi() {
            override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
            override fun engineContainsAlias(alias: String?): Boolean = false
            override fun engineGetKey(alias: String?, password: CharArray?): java.security.Key? = null
            override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
            override fun engineDeleteEntry(alias: String?) = Unit
            override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
            override fun engineGetCertificate(alias: String?): Certificate? = null
            override fun engineGetCreationDate(alias: String?): Date? = null
            override fun engineSetKeyEntry(alias: String?, key: java.security.Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
            override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
            override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
            override fun engineSize(): Int = 0
            override fun engineIsKeyEntry(alias: String?): Boolean = false
            override fun engineIsCertificateEntry(alias: String?): Boolean = false
            override fun engineGetCertificateAlias(cert: Certificate?): String? = null
            override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        }

        class Generator : KeyGeneratorSpi() {
            override fun engineInit(random: SecureRandom?) = Unit
            override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
                specs += params as KeyGenParameterSpec
            }
            override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
            override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(32), "HmacSHA256")
        }

        companion object {
            val specs = mutableListOf<KeyGenParameterSpec>()
        }
    }

    private companion object {
        const val APP = "TEST_ONLY_q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "TEST_ONLY_Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val DURESS = "TEST_ONLY_Hj3&Kp9!Ds6^Fg1*Lm8@Qz"
    }
}
