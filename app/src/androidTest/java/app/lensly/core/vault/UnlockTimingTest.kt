package app.lensly.core.vault

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measurement (#1937): how long [Vault.unlock] takes to return for the App Password, the Duress Password and a wrong password, on the
 * device's real files and Keystore with the production key derivation. Each of [RUNS] rounds builds a fresh vault with a Duress Password,
 * then times one unlock of each kind; the Duress unlock promotes the Decoy Vault, so the next round needs a new vault. The median and the
 * 90th percentile of each kind are logged under the tag `UnlockTiming`, with the time until the cleanup of the promotion ends. There is no
 * pass or fail threshold: the numbers are recorded in docs/auditing-airvault.md (Stage 6), not checked here.
 */
@RunWith(AndroidJUnit4::class)
class UnlockTimingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = FakeClock()
    private val vault = instrumentedVault(context, clock, null)

    @Before
    fun startFromNoVault() {
        runBlocking { vault.wipe() }
    }

    @After
    fun removeVault() {
        runBlocking { vault.wipe() }
    }

    @Test
    fun unlockTimesOfTheThreePasswords() {
        val real = mutableListOf<Long>()
        val duress = mutableListOf<Long>()
        val cleanup = mutableListOf<Long>()
        val wrong = mutableListOf<Long>()
        repeat(RUNS) {
            runBlocking { vault.wipe() }
            createVaultWithDuress()

            real += timed(APP) { result -> assertTrue(result is UnlockResult.Unlocked) }
            wrong += timed(WRONG) { result -> assertEquals(UnlockResult.Rejected, result) }
            val started = System.nanoTime()
            duress += timed(DURESS) { result -> assertTrue(result is UnlockResult.Unlocked) }
            runBlocking { vault.awaitCleanup() }
            cleanup += (System.nanoTime() - started) / NANOS_PER_MS
        }
        log("App Password", real)
        log("Duress Password (unlock returns)", duress)
        log("Duress Password (cleanup ends)", cleanup)
        log("wrong password", wrong)
    }

    /** Times one unlock with [password] after the Failure Delay has passed, checks its result and closes any session it opened. */
    private fun timed(password: String, check: (UnlockResult) -> Unit): Long {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val started = System.nanoTime()
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        val ms = (System.nanoTime() - started) / NANOS_PER_MS
        check(result)
        if (result is UnlockResult.Unlocked) result.session.close()
        return ms
    }

    private fun createVaultWithDuress() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val session = (runBlocking { vault.unlock(APP.toCharArray()) } as UnlockResult.Unlocked).session
        session.createWallet()
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(session, DURESS.toCharArray()) { it.createWallet() } })
        runBlocking { vault.awaitPhotoCopies() }
        session.close()
    }

    /** Logs the median and the 90th percentile (nearest rank) of [times]. */
    private fun log(kind: String, times: List<Long>) {
        val sorted = times.sorted()
        val median = sorted[(sorted.size - 1) / 2]
        val p90 = sorted[(sorted.size * 9 + 9) / 10 - 1]
        Log.i(TAG, "$kind: ${sorted.size} unlocks, median $median ms, 90th percentile $p90 ms, min ${sorted.first()} ms, max ${sorted.last()} ms")
    }

    private companion object {
        const val TAG = "UnlockTiming"
        const val RUNS = 30
        const val NANOS_PER_MS = 1_000_000L
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
    }
}
