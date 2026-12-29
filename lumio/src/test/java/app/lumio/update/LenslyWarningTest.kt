package app.lumio.update

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.FakeClock
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.db.LumioDatabase
import app.lumio.update.SafeVersionFixtures.file
import app.lumio.update.SafeVersionFixtures.payload
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The three warnings over the days, across visits, on a real sealed cache: each [visit] is a new object that knows only what the vault kept. */
@RunWith(RobolectricTestRunner::class)
class LenslyWarningTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock(START)
    private val database by lazy { LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "lumio.db")) }
    private val cache by lazy { Cache(database.kv(), CacheKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })), clock) }
    private var wallets: List<LenslyPairing>? = listOf(air(1, "2.0.0"))
    private var published: () -> ByteArray = { file(payload("2.1.0" to "high")) }
    private var fetches = 0
    private lateinit var warning: LenslyWarning

    @After
    fun close() = database.close()

    private fun air(number: Int, version: String?) = LenslyPairing("air-$number", "Air $number", LenslyVersion.parse(version))

    /** Unlocks the wallet on [day], and says what shows. */
    private fun visit(day: Double, keys: List<app.lensly.core.registry.update.TrustedKey> = listOf(SafeVersionFixtures.key)): WarningStage? {
        clock.now = START + (day * DAY).toLong()
        warning = LenslyWarning(cache, keys, { clock.now }, { wallets ?: throw IOException("unread") }, { fetches++; published() })
        runBlocking { warning.open() }
        return stage()
    }

    private fun visit(day: Int) = visit(day.toDouble())

    private fun stage() = warning.view.value?.stage

    @Test
    fun theWarningsComeOnDaysZeroThreeAndSeven() {
        assertEquals(WarningStage.FIRST, visit(0))
        assertEquals(WarningStage.FIRST, visit(2.99))
        assertEquals(WarningStage.SECOND, visit(3))
        assertEquals(WarningStage.SECOND, visit(6.99))
        assertEquals(WarningStage.GATE, visit(7))
        assertEquals(WarningStage.GATE, visit(30))
    }

    @Test
    fun aDismissedWarningIsQuietUntilTheNextOneIsDue() {
        visit(0)
        runBlocking { warning.dismiss() }
        assertEquals(WarningStage.NONE, stage())
        assertEquals(WarningStage.NONE, visit(2))
        assertEquals(WarningStage.SECOND, visit(3))
        runBlocking { warning.dismiss() }
        assertEquals(WarningStage.NONE, visit(5))
        assertEquals(WarningStage.GATE, visit(7))
        runBlocking { warning.dismiss() }
        assertEquals(WarningStage.GATE, stage(), "Only KEEP or an updated pairing opens the last warning")
    }

    @Test
    fun aLongAbsenceSkipsNoWarning() {
        visit(0)
        assertEquals(WarningStage.SECOND, visit(40))
        assertEquals(WarningStage.SECOND, visit(43))
        assertEquals(WarningStage.GATE, visit(44))
    }

    @Test
    fun aClockThatWasTurnedBackMakesNoWaitLonger() {
        visit(0)
        visit(-300)
        assertEquals(WarningStage.SECOND, visit(-297))
        visit(-600)
        assertEquals(WarningStage.GATE, visit(-596))
    }

    @Test
    fun keepLeavesTheBannerAndANewerFixStartsOver() {
        visit(0)
        visit(3)
        visit(7)
        runBlocking { warning.keep() }
        assertEquals(WarningStage.KEPT, stage())
        assertEquals(WarningStage.KEPT, visit(60))

        published = { file(payload("2.1.0" to "high", "2.2.0" to "medium", sequence = 2)) }
        assertEquals(WarningStage.KEPT, visit(61))
        published = { file(payload("2.1.0" to "high", "2.2.0" to "critical", sequence = 3)) }
        assertEquals(WarningStage.FIRST, visit(62))
        assertEquals(WarningStage.SECOND, visit(65))
    }

    @Test
    fun aNewerFixBeforeKeepLetsTheCountGoOn() {
        visit(0)
        published = { file(payload("2.2.0" to "high", sequence = 2)) }
        assertEquals(WarningStage.FIRST, visit(1))
        assertEquals("2.2.0", warning.view.value?.safe.toString())
        assertEquals(WarningStage.SECOND, visit(3))
    }

    @Test
    fun onlyAnUpdatedPairingClearsTheLastWarning() {
        visit(0)
        visit(3)
        visit(7)
        wallets = listOf(air(1, "2.0.9"), air(2, null))
        runBlocking { warning.refresh() }
        assertEquals(WarningStage.GATE, stage())
        wallets = listOf(air(1, "2.1.0"), air(2, null))
        runBlocking { warning.refresh() }
        assertEquals(listOf("Air 2"), warning.view.value?.affected?.map { it.name })
        assertEquals(WarningStage.GATE, stage())
        wallets = listOf(air(1, "2.1.0"), air(2, "2.2.0"))
        runBlocking { warning.refresh() }
        assertEquals(WarningStage.NONE, stage())
        assertEquals(WarningStage.NONE, visit(8))
    }

    @Test
    fun aPairingWithoutAVersionIsWarnedOnceAFixCounts() {
        wallets = listOf(air(1, null))
        published = { file(payload("2.1.0" to "medium")) }
        assertEquals(WarningStage.NONE, visit(0))
        published = { file(payload("2.0.0" to "critical", sequence = 2)) }
        assertEquals(WarningStage.NONE, visit(1))
        published = { file(payload("2.1.0" to "high", sequence = 3)) }
        assertEquals(WarningStage.FIRST, visit(2))
    }

    @Test
    fun aFileThatDoesNotComeOrVerifyRaisesNoWarningAndEndsNone() {
        val bad = listOf<() -> ByteArray>(
            { throw IOException("offline") },
            { file(payload("2.1.0" to "high")).also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() } },
            { "<html>".encodeToByteArray() },
        )
        bad.forEach { published = it; assertEquals(WarningStage.NONE, visit(0)) }
        published = { file(payload("2.1.0" to "high")) }
        assertEquals(WarningStage.FIRST, visit(0))
        bad.forEach { published = it; assertEquals(WarningStage.FIRST, visit(1)) }
        assertEquals(WarningStage.SECOND, visit(3), "A running warning goes on without the network")
    }

    @Test
    fun anOlderFileThatIsServedAgainTakesNoFixBack() {
        published = { file(payload("2.1.0" to "high", sequence = 5)) }
        visit(0)
        published = { file(payload(sequence = 4)) }
        assertEquals(WarningStage.FIRST, visit(1))
        published = { file(payload(sequence = 6)) }
        assertEquals(WarningStage.NONE, visit(2))
    }

    @Test
    fun withoutATrustedKeyNothingIsFetchedAndNothingShows() {
        assertEquals(WarningStage.NONE, visit(0.0, keys = emptyList()))
        assertEquals(0, fetches)
        assertNull(warning.view.value?.safe)
    }

    @Test
    fun walletsThatCannotBeReadLeaveTheCountAsItWas() {
        visit(0)
        visit(3)
        wallets = null
        visit(5)
        wallets = listOf(air(1, "2.0.0"))
        assertEquals(WarningStage.GATE, visit(7))
    }

    @Test
    fun aVisitAsksForTheFileOnceAndReadsTheFirstCardOutOnce() {
        visit(0)
        runBlocking { warning.refresh() }
        assertEquals(1, fetches)
        assertTrue(warning.announce())
        assertFalse(warning.announce())
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
        const val START = 1_800_000_000_000L
    }
}
