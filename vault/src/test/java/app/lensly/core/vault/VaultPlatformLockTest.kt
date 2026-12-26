package app.lensly.core.vault

import android.app.KeyguardManager
import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.InvalidKeyException
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.ProviderException
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.MacSpi
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * A locked device refuses the slot key, the header key and the Delay State keys with the platform's own exception, which is not a
 * [UserNotAuthenticatedException] ([LockedDeviceRefusal]). Every use of those keys then answers [VaultDeviceLockedException], or the
 * caller's value for a vault that cannot be read: nothing is erased, counted or marked as tampered, and the right password opens the
 * vault once the device is unlocked. Another Keystore fault on an unlocked device stays the fault it was.
 */
@RunWith(RobolectricTestRunner::class)
class VaultPlatformLockTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun thePlatformRefusalIsTheOneALockedAndroidDeviceGives() {
        val refusal = LockedDeviceRefusal.atInit()
        assertEquals("Keystore operation failed", refusal.message)
        val cause = assertIs<android.security.KeyStoreException>(refusal.cause)
        assertTrue(cause.message!!.startsWith("Device locked (internal Keystore code: -72 message: "), cause.message)
        assertEquals(android.security.KeyStoreException.ERROR_USER_AUTHENTICATION_REQUIRED, cause.numericErrorCode)
        assertEquals("Device locked", LockedDeviceRefusal.keyStoreExceptionOfAndroid12().message)
        for ((form, make) in LockedDeviceRefusal.all()) {
            assertTrue(generateSequence<Throwable>(make()) { it.cause }.none { it is UserNotAuthenticatedException }, form)
        }
    }

    @Test
    fun everyFormOfThePlatformRefusalIsALockedDevice() {
        for ((form, make) in LockedDeviceRefusal.all()) {
            assertFailsWith<VaultDeviceLockedException>(form) { refusingWhileLocked({ false }) { throw make() } }
        }
    }

    @Test
    fun anotherKeystoreFaultOnAnUnlockedDeviceIsNotALockedDevice() {
        // KM_ERROR_INVALID_KEY_BLOB and the Keystore's SYSTEM_ERROR, in each form, and a message that only looks like the refusal.
        val faults = listOf(-33, 4).flatMap { code ->
            listOf(
                LockedDeviceRefusal.atInit(LockedDeviceRefusal.keyStoreException(code)),
                LockedDeviceRefusal.atInit(LockedDeviceRefusal.keyStoreExceptionOfAndroid12(code)),
                LockedDeviceRefusal.atFinish(LockedDeviceRefusal.keyStoreException(code)),
            )
        } + InvalidKeyException("Keystore operation failed", IllegalStateException("Device locked"))
        for (fault in faults) {
            assertSame(fault, assertFailsWith<Exception>("$fault") { refusingWhileLocked({ false }) { throw fault } })
        }
    }

    @Test
    fun anyFailureWhileTheDeviceIsLockedIsALockedDevice() {
        var asked = 0
        assertFailsWith<VaultDeviceLockedException> {
            refusingWhileLocked({ asked++ == 0 }) { throw ProviderException("A failure the platform does not explain.") }
        }
        // The lock state is read after a failure only.
        assertEquals(7, refusingWhileLocked({ asked++ == 0 }) { 7 })
        assertEquals(1, asked)
    }

    /** The app's own backend, down to the JCA call, with [RefusingKeystore] standing in for the AndroidKeyStore provider. */
    @Test
    fun theAppsBackendAnswersLockedForEveryKeyThatNeedsAnUnlockedDevice() {
        val context = RuntimeEnvironment.getApplication()
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        val backend = AndroidKeystoreBackend(context)
        Security.insertProviderAt(RefusingKeystore(), 1)
        try {
            for ((form, make) in LockedDeviceRefusal.all()) {
                RefusingKeystore.refusal = make
                assertFailsWith<VaultDeviceLockedException>(form) { backend.slotMac(ByteArray(1)) }
                assertFailsWith<VaultDeviceLockedException>(form) { backend.headerMac(ByteArray(1)) }
                assertFailsWith<VaultDeviceLockedException>(form) { backend.createFailureMacKey(4) }
                val delayKey = checkNotNull(backend.failureMacKey(4))
                assertFailsWith<VaultDeviceLockedException>(form) { refusingWhileLocked(backend::deviceLocked) { macOf(delayKey, ByteArray(1)) } }
            }
            // A fault the platform does not explain is the fault it was on an unlocked device, and a locked device while the screen is locked.
            RefusingKeystore.refusal = { InvalidKeyException("Keystore operation failed") }
            keyguard.setIsDeviceLocked(false)
            assertFailsWith<InvalidKeyException> { backend.slotMac(ByteArray(1)) }
            assertFailsWith<InvalidKeyException> { backend.headerMac(ByteArray(1)) }
            assertFailsWith<ProviderException> { backend.createFailureMacKey(4) }
            keyguard.setIsDeviceLocked(true)
            assertFailsWith<VaultDeviceLockedException> { backend.slotMac(ByteArray(1)) }
            assertFailsWith<VaultDeviceLockedException> { backend.headerMac(ByteArray(1)) }
            assertFailsWith<VaultDeviceLockedException> { backend.createFailureMacKey(4) }
        } finally {
            Security.removeProvider("AndroidKeyStore")
            keyguard.setIsDeviceLocked(false)
        }
    }

    /**
     * Each vault call on a locked device, for each form of the refusal: the answer is the locked one, nothing is erased or marked as
     * tampered, the count is what it was (a try that was counted before the lock stays counted), and the right password then opens.
     */
    @Test
    fun aLockedDeviceErasesNothingAndTheRightPasswordThenOpens() {
        for ((form, make) in LockedDeviceRefusal.all()) {
            for (case in CASES) {
                val label = "${case.name}, $form"
                val rig = Rig(File(tmp.root, "v${rigs++}"), make)
                val session = rig.open()
                rig.locked = case.locked
                val answer = try {
                    runBlocking { case.act(rig, session) }
                } catch (e: VaultDeviceLockedException) {
                    LOCKED
                }
                rig.release()
                session.close()

                assertEquals(case.answer, answer, label)
                assertTrue(rig.vault.exists(), label)
                assertEquals(0, rig.erased, label)
                assertEquals(case.counted, rig.vault.failureCountForTesting(), label)
                rig.clock.advance(FailureDelay.MAX_CAP_MS + 1)
                rig.open().close()
                assertEquals(0, rig.vault.failureCountForTesting(), label)
            }
        }
    }

    /** The unlock page reads the tries left and the wait again after a device check that a lock cancelled. */
    @Test
    fun theReadsAfterADeviceCheckThatALockCancelledChangeNothing() {
        for ((form, make) in LockedDeviceRefusal.all()) {
            val rig = Rig(File(tmp.root, "v${rigs++}"), make)
            rig.inner.hardwareAuthRequired = true
            assertFailsWith<VaultAuthRequiredException>(form) { runBlocking { rig.vault.unlock(APP.toCharArray()) } }
            rig.locked = Lock.entries.toSet()

            assertEquals(null, runBlocking { rig.vault.triesBeforeErase() }, form)
            assertEquals(0L, runBlocking { rig.vault.waitRemainingMs() }, form)

            rig.release()
            rig.inner.hardwareAuthRequired = false
            assertEquals(1, rig.vault.failureCountForTesting(), "$form: the cancelled try is the only one counted")
            rig.clock.advance(FailureDelay.MAX_CAP_MS + 1)
            rig.open().close()
            assertEquals(0, rig.erased, form)
        }
    }

    private var rigs = 0

    private enum class Lock { SLOT, HEADER, DELAY, NEW_DELAY }

    private class Case(
        val name: String,
        val locked: Set<Lock>,
        val answer: Any? = LOCKED,
        val counted: Int = 0,
        val act: suspend (Rig, VaultSession) -> Any?,
    )

    /** A vault whose keys refuse as a locked device does, with [refusal], for the keys in [locked]. */
    private class Rig(dir: File, private val refusal: () -> Exception) {
        val inner = MemoryKeystore()
        val clock = FakeClock()
        var locked = emptySet<Lock>()
        var erased = 0

        private val keys = object : VaultKeys by inner {
            override fun slotMac(message: ByteArray): ByteArray = if (Lock.SLOT in locked) refuse() else inner.slotMac(message)

            override fun headerMac(message: ByteArray): ByteArray = if (Lock.HEADER in locked) refuse() else inner.headerMac(message)

            override fun createFailureMacKey(seq: Long): SecretKey = delayKey(inner.createFailureMacKey(seq), Lock.NEW_DELAY)

            override fun failureMacKey(seq: Long): SecretKey? = inner.failureMacKey(seq)?.let { delayKey(it, Lock.DELAY) }
        }

        val vault = Vault(VaultLayout(dir), keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1), onErased = { erased++ })

        init {
            check(runBlocking { vault.create(APP.toCharArray()) } == CreateResult.Created)
        }

        fun open(): VaultSession = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session

        fun release() {
            locked = emptySet()
        }

        /** As [VaultKeystore] does for the slot key and the header key: the Keystore's exception goes through [refusingWhileLocked]. */
        private fun refuse(): Nothing = refusingWhileLocked({ false }) { throw refusal() }

        /** As the Keystore does: the key is there on a locked device, and its MAC is refused. [FailureStore] makes that MAC itself. */
        private fun delayKey(key: SecretKey, lock: Lock): SecretKey = object : SecretKey by key {
            override fun getEncoded(): ByteArray = if (lock in locked || Lock.DELAY in locked) throw refusal() else key.encoded
        }
    }

    /** Stands in as the AndroidKeyStore provider: it holds every key, and each use or creation of an HMAC key fails with [refusal]. */
    class RefusingKeystore : Provider("AndroidKeyStore", 1.0, "test") {
        init {
            put("KeyStore.AndroidKeyStore", Store::class.java.name)
            put("Mac.HmacSHA256", RefusingMac::class.java.name)
            put("KeyGenerator.HmacSHA256", RefusingGenerator::class.java.name)
        }

        class StoredKey : SecretKey {
            override fun getAlgorithm(): String = "HmacSHA256"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }

        class Store : KeyStoreSpi() {
            override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
            override fun engineContainsAlias(alias: String?): Boolean = true
            override fun engineGetKey(alias: String?, password: CharArray?): Key = StoredKey()
            override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
            override fun engineDeleteEntry(alias: String?) = Unit
            override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
            override fun engineGetCertificate(alias: String?): Certificate? = null
            override fun engineGetCreationDate(alias: String?): Date? = null
            override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
            override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
            override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
            override fun engineSize(): Int = 0
            override fun engineIsKeyEntry(alias: String?): Boolean = true
            override fun engineIsCertificateEntry(alias: String?): Boolean = false
            override fun engineGetCertificateAlias(cert: Certificate?): String? = null
            override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        }

        /** Refuses at the start with an [InvalidKeyException], as `Mac.init` does, and at the end with any other exception. */
        class RefusingMac : MacSpi() {
            private var atFinish: RuntimeException? = null

            override fun engineInit(key: Key?, params: AlgorithmParameterSpec?) {
                if (key !is StoredKey) throw InvalidKeyException("Not a key of this Keystore.")
                when (val failure = refusal()) {
                    is InvalidKeyException -> throw failure
                    else -> atFinish = failure as RuntimeException
                }
            }

            override fun engineGetMacLength(): Int = 32
            override fun engineUpdate(input: Byte) = Unit
            override fun engineUpdate(input: ByteArray?, offset: Int, len: Int) = Unit
            override fun engineDoFinal(): ByteArray = throw checkNotNull(atFinish)
            override fun engineReset() = Unit
        }

        class RefusingGenerator : KeyGeneratorSpi() {
            override fun engineInit(random: SecureRandom?) = Unit
            override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
            override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
            override fun engineGenerateKey(): SecretKey = throw ProviderException("Keystore key generation failed", refusal())
        }

        companion object {
            @Volatile
            var refusal: () -> Exception = { InvalidKeyException("Keystore operation failed") }
        }
    }

    private companion object {
        const val APP = "TEST_ONLY_q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val NEW = "TEST_ONLY_Hj3&Kp9!Ds6^Fg1*Lm8@Qz"
        const val LOCKED = "locked"
        val ALL = setOf(Lock.SLOT, Lock.HEADER, Lock.DELAY)

        val CASES = listOf(
            Case("unlock, locked from the start", ALL) { rig, _ -> rig.vault.unlock(APP.toCharArray()) },
            Case("unlock, locked at the header", setOf(Lock.HEADER)) { rig, _ -> rig.vault.unlock(APP.toCharArray()) },
            Case("unlock, locked at the Delay State read", setOf(Lock.DELAY)) { rig, _ -> rig.vault.unlock(APP.toCharArray()) },
            Case("unlock, locked at the count's save", setOf(Lock.NEW_DELAY)) { rig, _ -> rig.vault.unlock(APP.toCharArray()) },
            // The try is counted and saved before the password is stretched, so a lock after it leaves that one try counted.
            Case("unlock, locked at the slot key", setOf(Lock.SLOT), counted = 1) { rig, _ -> rig.vault.unlock(APP.toCharArray()) },
            Case("verify, locked from the start", ALL) { rig, _ -> rig.vault.verify(APP.toCharArray()) },
            Case("verify, locked at the header", setOf(Lock.HEADER)) { rig, _ -> rig.vault.verify(APP.toCharArray()) },
            Case("biometric open, locked at the header", setOf(Lock.HEADER)) { rig, s -> rig.vault.unlockWithVaultKey(s.copyOfVaultKey(), s.side) },
            Case("biometric open, locked at the Delay State read", setOf(Lock.DELAY)) { rig, s -> rig.vault.unlockWithVaultKey(s.copyOfVaultKey(), s.side) },
            Case("promotionMarkerPresent", setOf(Lock.DELAY)) { rig, _ -> rig.vault.promotionMarkerPresent() },
            Case("triesBeforeErase", ALL, answer = null) { rig, _ -> rig.vault.triesBeforeErase() },
            Case("failureDelayCapMs", ALL) { rig, _ -> rig.vault.failureDelayCapMs() },
            Case("failureEraseAfter", ALL) { rig, _ -> rig.vault.failureEraseAfter() },
            Case("waitRemainingMs", ALL, answer = 0L) { rig, _ -> rig.vault.waitRemainingMs() },
            Case("setFailureLimits, locked from the start", ALL) { rig, _ -> rig.vault.setFailureLimits(APP.toCharArray(), null, 5) },
            Case("setFailureLimits, locked at the header", setOf(Lock.HEADER)) { rig, _ -> rig.vault.setFailureLimits(APP.toCharArray(), null, 5) },
            Case("rekey, locked at the header", setOf(Lock.HEADER)) { rig, s -> rig.vault.rekey(s, NEW.toCharArray()) },
            Case("rekey, locked at the slot key", setOf(Lock.SLOT)) { rig, s -> rig.vault.rekey(s, NEW.toCharArray()) },
            Case("rekey, locked at the Delay State read", setOf(Lock.DELAY)) { rig, s -> rig.vault.rekey(s, NEW.toCharArray()) },
            Case("rekey, locked at the Delay State save", setOf(Lock.NEW_DELAY)) { rig, s -> rig.vault.rekey(s, NEW.toCharArray()) },
            Case("setDuress, locked at the commit", setOf(Lock.DELAY)) { rig, s -> rig.vault.setDuress(s, NEW.toCharArray()) { it.createWallet() } },
            Case("setDuress, locked while the decoy's records fail", emptySet()) { rig, s ->
                rig.vault.setDuress(s, NEW.toCharArray(), { it.createWallet() }) {
                    rig.locked = setOf(Lock.DELAY)
                    throw IOException("The decoy's records cannot be written.")
                }
            },
            Case("removeDuress", setOf(Lock.DELAY)) { rig, s -> rig.vault.removeDuress(s) },
        )
    }
}
