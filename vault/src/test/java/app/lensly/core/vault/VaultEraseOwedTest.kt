package app.lensly.core.vault

import java.io.File
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The owed erase (#2231, PR #2900): a saved count above the erase count erases before any password or key is tried, in this process or
 * after a restart, and a count at the erase count gets one verdict, so a right last try that a crash or an unsaved reset cut short
 * still opens.
 */
class VaultEraseOwedTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val memory = MemoryKeystore()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault
    private lateinit var probe: Probe
    private val denied = mutableListOf<File>()

    /** A process kill, which nothing in the vault catches. */
    private class Killed : Error("killed")

    private class ProbeKeys(val inner: MemoryKeystore) : VaultKeys by inner {
        var deleteAlls = 0
        var refuseMacKeys = false
        var killAtEndOfNextSave = false
        private var killSeq: Long? = null

        override fun deleteAll() {
            deleteAlls++
            inner.deleteAll()
        }

        override fun createFailureMacKey(seq: Long): SecretKey {
            if (refuseMacKeys) throw VaultException("refused")
            if (killAtEndOfNextSave) {
                killAtEndOfNextSave = false
                killSeq = seq
            }
            return inner.createFailureMacKey(seq)
        }

        override fun deleteFailureMacKeysExcept(keepSeq: Long?) {
            inner.deleteFailureMacKeysExcept(keepSeq)
            if (keepSeq != null && keepSeq == killSeq) {
                killSeq = null
                throw Killed()
            }
        }
    }

    private inner class Probe {
        val keys = ProbeKeys(memory)
        var stretches = 0
        var erased = 0
        var atNextStretch: (() -> Unit)? = null

        init {
            vault = Vault(layout, keys, clock, KDF, onErased = { erased++ }, argon2 = { password, salt, params ->
                stretches++
                atNextStretch?.let { atNextStretch = null; it() }
                Argon2Kdf.derive(password, salt, params)
            })
        }
    }

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"))
        probe = Probe()
    }

    @After
    fun giveBack() {
        denied.forEach { it.setWritable(true) }
    }

    /** A new process: the vault object and every in-memory state are gone. */
    private fun restart() {
        FailureStore.forget(layout.root)
        probe = Probe()
    }

    private fun failStorage() {
        memory.failDeleteAll = true
        (layout.root.listFiles().orEmpty().filter { it.isFile } + layout.root).forEach {
            denied += it
            it.setWritable(false)
            assumeFalse(it.canWrite())
        }
    }

    private fun giveBackStorage() {
        memory.failDeleteAll = false
        denied.forEach { it.setWritable(true) }
    }

    /** Creates the vault, keeps its Vault Key and side for a biometric unlock, and sets the erase count to 3 with two wrong tries made. */
    private fun twoTriesLeftOfThree(): Pair<ByteArray, Int> {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val session = unlocked(attempt(APP))
        val key = session.copyOfVaultKey() to session.side
        session.close()
        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(APP.toCharArray(), null, 3) })
        repeat(2) { assertRejected(attempt(WRONG)) }
        return key
    }

    // C1. The right last try is counted, then the process dies before its verdict.
    @Test
    fun aRightLastTryCutShortByACrashOpensAfterARestart() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { throw Killed() }
        assertFailsWith<Killed> { attempt(APP) }
        restart()
        assertEquals(3, vault.failureCountForTesting())
        // The gate's first step erases nothing: the vault is whole.
        assertTrue(runBlocking { vault.finishPendingWipe() })
        unlocked(attempt(APP)).close()
        assertEquals(1, probe.stretches)
        assertEquals(0, probe.erased)
        assertEquals(0, vault.failureCountForTesting())
        assertTrue(vault.exists())
    }

    // C7. The same restart, and a wrong password is the one verdict: it erases.
    @Test
    fun aWrongPasswordAtTheEraseCountAfterARestartErases() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { throw Killed() }
        assertFailsWith<Killed> { attempt(APP) }
        restart()
        assertEquals(UnlockResult.Erased, attempt(WRONG))
        assertEquals(1, probe.erased)
        assertFalse(layout.root.exists())
    }

    // C2. The right last try opens, but its reset cannot be saved.
    @Test
    fun aRightLastTryWhoseResetWasNotSavedOpensAfterARestart() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { probe.keys.refuseMacKeys = true }
        unlocked(attempt(APP)).close()
        probe.keys.refuseMacKeys = false
        restart()
        assertEquals(3, vault.failureCountForTesting())
        unlocked(attempt(APP)).close()
        assertEquals(0, probe.erased)
        assertTrue(vault.exists())
    }

    // C3. A biometric unlock after a restart that follows a killed right last try.
    @Test
    fun aBiometricUnlockAfterACrashOnTheRightLastTryOpens() {
        val (vaultKey, side) = twoTriesLeftOfThree()
        probe.atNextStretch = { throw Killed() }
        assertFailsWith<Killed> { attempt(APP) }
        restart()
        val session = runBlocking { vault.unlockWithVaultKey(vaultKey, side) }
        assertNotNull(session).close()
        assertEquals(0, probe.erased)
        assertEquals(0, probe.keys.deleteAlls)
    }

    // C8. The wrong last try saved its erase as owed, and the process died before the erase. A restart erases first.
    @Test
    fun aWrongLastTryKilledAfterItsOwedCountErasesFirstAfterARestart() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { probe.keys.killAtEndOfNextSave = true }
        assertFailsWith<Killed> { attempt(WRONG) }
        assertFalse(layout.wipeMarker.exists())
        assertTrue(layout.vaultKey.exists())
        restart()
        assertEquals(UnlockResult.Erased, attempt(APP))
        assertEquals(0, probe.stretches)
        assertEquals(1, probe.erased)
        assertFalse(layout.root.exists())
    }

    // C9. The same state as C8: a biometric unlock erases too.
    @Test
    fun aBiometricUnlockOnAnOwedCountErases() {
        val (vaultKey, side) = twoTriesLeftOfThree()
        probe.atNextStretch = { probe.keys.killAtEndOfNextSave = true }
        assertFailsWith<Killed> { attempt(WRONG) }
        restart()
        assertNull(runBlocking { vault.unlockWithVaultKey(vaultKey, side) })
        assertEquals(1, probe.keys.deleteAlls)
        assertEquals(1, probe.erased)
        assertFalse(layout.root.exists())
    }

    // C12. Bound: every write fails right after the last try's count, so not even the owed count is saved. A restart gives that try's one
    // verdict, as after a crash; once that try is counted the saved count is above the erase count, and the next restart erases first.
    @Test
    fun withEveryWriteFailingARestartGivesOneMoreVerdictOnly() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { failStorage() }
        assertRejected(attempt(WRONG))
        assertEquals(0, probe.erased)
        giveBackStorage()
        restart()
        assertEquals(3, vault.failureCountForTesting())
        probe.atNextStretch = { failStorage() }
        assertRejected(attempt(WRONG))
        assertEquals(1, probe.stretches)
        giveBackStorage()
        restart()
        assertEquals(UnlockResult.Erased, attempt(APP))
        assertEquals(0, probe.stretches)
        assertEquals(1, probe.erased)
    }

    // C5. An explicit wipe that succeeds, then a create: the new vault owes no erase.
    @Test
    fun aWipeAndACreateClearAnOwedErase() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { failStorage() }
        assertRejected(attempt(WRONG))
        giveBackStorage()
        runBlocking { vault.wipe() }
        // No vault is left: a try is refused as with no vault, and the explicit wipe's caller already knows the vault is gone.
        assertRejected(attempt(APP))
        assertEquals(0, probe.erased)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        unlocked(attempt(APP)).close()
        assertTrue(vault.exists())
        assertEquals(0, probe.erased)
    }

    // C6. The explicit wipe removes every file but throws on its Keystore delete; the create still owes nothing.
    @Test
    fun aWipeThatFailsOnlyOnItsKeysLeavesTheNextVaultOwingNothing() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { failStorage() }
        assertRejected(attempt(WRONG))
        giveBackStorage()
        memory.failDeleteAll = true
        assertFailsWith<VaultException> { runBlocking { vault.wipe() } }
        memory.failDeleteAll = false
        assertFalse(layout.root.exists())
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        unlocked(attempt(APP)).close()
        assertTrue(vault.exists())
    }

    // C8b. The owed erase runs before the delay could refuse the try.
    @Test
    fun theOwedEraseRunsBeforeARunningDelayRefusesTheTry() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { probe.keys.killAtEndOfNextSave = true }
        assertFailsWith<Killed> { attempt(WRONG) }
        restart()
        assertTrue(runBlocking { vault.waitRemainingMs() } > 0)
        assertEquals(UnlockResult.Erased, runBlocking { vault.unlock(APP.toCharArray()) })
        assertEquals(0, probe.stretches)
        assertFalse(layout.root.exists())
    }

    // C10. The limits gate erases first on the owed count too.
    @Test
    fun theLimitsGateErasesFirstOnAnOwedCount() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { probe.keys.killAtEndOfNextSave = true }
        assertFailsWith<Killed> { attempt(WRONG) }
        restart()
        clock.advance(MAX_WAIT)
        assertEquals(FailureCapResult.Erased, runBlocking { vault.setFailureLimits(APP.toCharArray(), null, 5) })
        assertEquals(0, probe.stretches)
        assertFalse(layout.root.exists())
    }

    // C11. An erase whose cause is not a wrong try (the hardware key is gone) is owed across a restart too, after its cause is gone.
    @Test
    fun anEraseOfAnotherCauseIsOwedAcrossARestart() {
        twoTriesLeftOfThree()
        memory.hardwareKeyInvalidated = true
        probe.atNextStretch = { probe.keys.killAtEndOfNextSave = true }
        assertFailsWith<Killed> { attempt(APP) }
        memory.hardwareKeyInvalidated = false
        restart()
        assertEquals(UnlockResult.Erased, attempt(APP))
        assertEquals(0, probe.stretches)
        assertFalse(layout.root.exists())
    }

    // C4. After the crash restart, the gate's finishPendingWipe erases nothing, verify gives its verdict, and so do the limits.
    @Test
    fun atTheEraseCountVerifyAndTheLimitsGiveTheirVerdict() {
        twoTriesLeftOfThree()
        probe.atNextStretch = { throw Killed() }
        assertFailsWith<Killed> { attempt(APP) }
        restart()
        assertTrue(runBlocking { vault.finishPendingWipe() })
        clock.advance(MAX_WAIT)
        unlocked(runBlocking { vault.verify(APP.toCharArray()) }).close()
        repeat(2) { assertRejected(attempt(WRONG)) }
        probe.atNextStretch = { throw Killed() }
        assertFailsWith<Killed> { attempt(APP) }
        restart()
        clock.advance(MAX_WAIT)
        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(APP.toCharArray(), null, 5) })
        assertEquals(0, probe.erased)
        assertTrue(vault.exists())
    }

    private fun attempt(password: String): UnlockResult {
        clock.advance(MAX_WAIT)
        return runBlocking { vault.unlock(password.toCharArray()) }
    }

    private fun unlocked(result: UnlockResult): VaultSession {
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return (result as UnlockResult.Unlocked).session
    }

    private fun assertRejected(result: UnlockResult) {
        assertTrue(result is UnlockResult.Rejected, "Expected Rejected but was $result")
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val MAX_WAIT = FailureDelay.MAX_CAP_MS + 1
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
