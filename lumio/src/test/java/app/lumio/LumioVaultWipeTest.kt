package app.lumio

import app.lensly.app.VaultHolder
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.VaultSessionClosed
import app.lumio.btc.AddressReading
import app.lumio.btc.remember
import app.lumio.data.cache.CachePolicy
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.sched.Priority
import app.lumio.data.scan.ScanJob
import app.lumio.data.scan.ScanQueue
import app.lumio.data.scan.ScanRunner
import app.lumio.pair.FirstSync
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.pair.SyncRow
import app.lumio.pair.SyncStep
import app.lumio.send.Landing
import app.lumio.send.SendArrivals
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A lock wipes the vault's attachment, and with it the paired wallets that the session kept, so no read of them outlives the lock. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class LumioVaultWipeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun wipeDropsThePairedWalletsTheSessionKept() {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
        val vault = LumioVault(session, LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "wipe.db")))
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"))), nowMs = 100L)
        val listed = PairedWallets.list(session)
        assertTrue("A list keeps the wallets for the session.", PairedWallets.isKept(session))

        vault.wipe()

        assertFalse("A lock drops them.", PairedWallets.isKept(session))
        assertEquals("The next list reads them again.", listed, PairedWallets.list(session))
    }

    /** #3660: the wipe zeroes the keys derived from the session, so no store of the locked vault reads or writes with them. */
    @Test
    fun wipeLeavesNoDerivedKeyToReadOrWriteWith() = runBlocking {
        val vault = vaultIn("derived")
        vault.cache.put(CachePolicy.LastKnown, "balance", byteArrayOf(1))
        vault.txs.setComment("tx-1", "rent", updatedAt = 1L)
        val queue = ScanQueue { vault.scanRows }
        queue.enqueue(ScanJob(walletId = "wallet-1", net = arrivalNet, accountRef = "account-a", priority = Priority.FOREGROUND))

        vault.wipe()

        assertClosed("A cache read") { vault.cache.get(CachePolicy.LastKnown, "balance") }
        assertClosed("A cache write") { vault.cache.put(CachePolicy.LastKnown, "other", byteArrayOf(2)) }
        assertClosed("A comment read") { vault.txs.comment("tx-1") }
        assertClosed("A comment write") { vault.txs.setComment("tx-2", "food", updatedAt = 2L) }
        assertClosed("A broadcast attempt read") { vault.attempts.attempts("send-1") }
        assertClosed("A scan queue read") { queue.pending() }
    }

    /** #3660: a drop that fails during the wipe still zeroes the derived keys; the failure reaches the caller. */
    @Test
    fun aWipeWhoseDropFailsStillZeroesTheDerivedKeys() = runBlocking {
        val vault = vaultIn("failed-drop")
        vault.cache.put(CachePolicy.LastKnown, "balance", byteArrayOf(1))
        vault.txs.setComment("tx-1", "rent", updatedAt = 1L)
        val queue = ScanQueue { vault.scanRows }
        queue.enqueue(ScanJob(walletId = "wallet-1", net = arrivalNet, accountRef = "account-a", priority = Priority.FOREGROUND))
        // The first drop, the cancel of the scan scope, fails.
        vault.scans.coroutineContext.job.invokeOnCompletion { error("drop failed") }

        assertTrue("The failed drop reaches the caller.", runCatching { vault.wipe() }.isFailure)

        assertClosed("A cache read") { vault.cache.get(CachePolicy.LastKnown, "balance") }
        assertClosed("A comment read") { vault.txs.comment("tx-1") }
        assertClosed("A broadcast attempt read") { vault.attempts.attempts("send-1") }
        assertClosed("A scan queue read") { queue.pending() }
    }

    private suspend fun assertClosed(what: String, use: suspend () -> Unit) {
        val failure = runCatching { use() }.exceptionOrNull()
        assertTrue("$what after the wipe fails as a closed session, not with $failure.", failure is VaultSessionClosed)
    }

    @Test
    fun aNewVaultSessionStartsWithAnEmptyAddressMemo() {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
        val database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "memo.db"))
        val net = NetworkId(Networks.BTC_MAINNET, testnet = false)
        val first = LumioVault(session, database)
        first.addressStats.forNetwork(net).remember("bc1qaddress", AddressReading(used = true, confirmedSats = 0L, unconfirmedSats = 0L), nowMs = 1L)
        assertEquals(1, first.addressStats.forNetwork(net).size)

        val second = LumioVault(session, database)

        assertTrue("The next session reads none of the last one's readings.", second.addressStats.forNetwork(net).isEmpty())
    }

    @Test
    fun aLockCancelsAScanPassAndTheNextPassRunsItsJobs() = runBlocking {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
        val database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "scan.db"))
        val vault = LumioVault(session, database)
        val net = NetworkId(Networks.BTC_MAINNET, testnet = false)
        // The queue reads the rows of the vault that is open, as the app's queue does: the wiped vault's keys are zeroed, so the next pass runs in the next one.
        var rows = vault.scanRows
        val queue = ScanQueue { rows }
        queue.enqueue(ScanJob(walletId = "wallet-1", net = net, accountRef = "account-a", priority = Priority.FOREGROUND))
        queue.enqueue(ScanJob(walletId = "wallet-1", net = net, accountRef = "account-b", priority = Priority.VISIBLE))
        val ran = mutableListOf<String>()
        var hang = true
        val started = CompletableDeferred<Unit>()
        val runner = ScanRunner(queue, parallelism = 1) { job, _ ->
            if (hang) {
                started.complete(Unit)
                awaitCancellation()
            }
            ran += job.job.accountRef
        }
        val pass = vault.scans.launch { runner.pass(net) }
        started.await()

        vault.wipe()
        pass.join()

        assertTrue("The lock cancels the pass.", pass.isCancelled)
        assertTrue("The scan scope takes no new pass.", vault.scans.launch { runner.pass(net) }.also { it.join() }.isCancelled)
        assertTrue("No job ran after the lock.", ran.isEmpty())
        hang = false
        rows = LumioVault(session, database).scanRows
        assertEquals("The next pass finds both jobs released.", 2, runner.pass(net))
        assertEquals(listOf("account-a", "account-b"), ran)
    }

    @Test
    fun aLockCancelsTheFirstSyncAndItsLaterStepsDoNotRun() = runBlocking {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
        val vault = LumioVault(session, LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "sync.db")))
        val started = CompletableDeferred<Unit>()
        var later = false
        val sync = FirstSync(
            listOf(
                SyncStep(listOf(SyncRow.EVM)) {
                    started.complete(Unit)
                    awaitCancellation()
                },
                SyncStep(listOf(SyncRow.PRICES)) {
                    later = true
                    emptySet()
                },
            ),
        )
        val running = vault.startFirstSync(sync)
        started.await()

        vault.wipe()
        withTimeout(10_000) { running.join() }

        assertTrue("The lock cancels the first sync.", running.isCancelled)
        assertFalse("No step ran after the lock.", later)
    }

    private fun vaultIn(dir: String): LumioVault {
        val layout = VaultLayout(File(tmp.root, dir).apply { mkdirs() })
        val session = VaultSession(layout, MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() })
        return LumioVault(session, LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "$dir.db")))
    }

    private val arrivalNet = NetworkId(Networks.BTC_MAINNET, testnet = false)

    @Test
    fun aLockEndsAnArrivalWatchAndADecoyUnlockIsNeverReadThrough() = runBlocking {
        val real = vaultIn("real")
        var live = real
        val readThrough = mutableListOf<LumioVault>()
        val firstRead = CompletableDeferred<Unit>()
        real.arrivals.watch(arrivalNet, "txid", notify = true) {
            readThrough += live
            firstRead.complete(Unit)
            Landing.PENDING
        }
        firstRead.await()

        real.wipe()
        live = vaultIn("decoy")
        withTimeout(10_000) { real.scans.coroutineContext.job.children.toList().joinAll() }
        // The vault's scope runs on a real dispatcher, so the wait is real: past the first backoff, where a poll that survived the lock would read the decoy.
        delay(SendArrivals.FIRST_DELAY_MS + 500)

        assertTrue("The lock cancels the poll.", real.scans.coroutineContext.job.children.none { it.isActive })
        assertEquals("The watch read once, through the vault that started it, and never after the lock.", listOf(real), readThrough)
    }

    @Test
    fun aLockCancelsAReadThatIsInFlight() = runBlocking {
        val vault = vaultIn("real")
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        vault.arrivals.watch(arrivalNet, "txid", notify = true) {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        started.await()

        vault.wipe()

        withTimeout(10_000) { cancelled.await() }
    }

    @Test
    fun aJobThatMeetsTheClosedSessionAfterALockEndsQuietly() = runBlocking {
        val holder = VaultHolder { LumioVault(it, LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "late.db"))) }
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
        holder.adopt(session, holder.unlockEpoch())
        val vault = holder.sessionAttachment() as LumioVault
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var wrote = false
        val uncaught = catchingUncaught {
            val job = vault.scans.launch {
                entered.countDown()
                // Blocked outside any suspension point, as a network read is, so the cancel cannot stop it before it reads the session.
                release.await(10, TimeUnit.SECONDS)
                session.putVaultRecord("late", byteArrayOf(1))
                wrote = true
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))

            holder.lock()

            assertFalse("The lock returns without waiting for the job.", job.isCompleted)
            assertTrue("The session is closed when the lock returns.", runCatching { session.deriveKey("probe") }.isFailure)
            release.countDown()
            withTimeout(10_000) { job.join() }
            assertTrue("The job ends as cancelled.", job.isCancelled)
        }

        assertFalse("Nothing is written through the closed session.", wrote)
        assertEquals("No uncaught closed-session failure.", emptyList<Throwable>(), uncaught.filter { it.message == "The VaultSession is closed." })
    }

    @Test
    fun aClosedSessionFailureOutsideALockIsNotHidden() = runBlocking {
        val vault = vaultIn("real")
        vault.session.close()

        val uncaught = catchingUncaught {
            withTimeout(10_000) { vault.scans.launch { vault.session.deriveKey("probe") }.join() }
        }

        assertEquals("A closed-session failure in a scope that still runs reaches the uncaught-exception handler.", 1, uncaught.size)
        assertEquals("The VaultSession is closed.", uncaught.single().message)
    }

    @Test
    fun anotherFailureAfterALockIsNotHidden() = runBlocking {
        val vault = vaultIn("real")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)

        val uncaught = catchingUncaught {
            val job = vault.scans.launch {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
                error("a defect")
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            vault.wipe()
            release.countDown()
            withTimeout(10_000) { job.join() }
        }

        assertEquals("Only the closed-session failure is dropped after a lock.", listOf("a defect"), uncaught.map { it.message })
    }

    /** Runs [block] and returns what reached the default uncaught-exception handler meanwhile, where a failed launch on [LumioVault.scans] ends. */
    private suspend fun catchingUncaught(block: suspend () -> Unit): List<Throwable> {
        val caught = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> caught += failure }
        try {
            block()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        return caught.toList()
    }

    @Test
    fun noPendingWatchSurvivesAWipe() = runBlocking {
        val vault = vaultIn("real")
        val started = CompletableDeferred<Unit>()
        val before = vault.arrivals.watch(arrivalNet, "txid", notify = true) {
            started.complete(Unit)
            awaitCancellation()
        }
        started.await()
        assertSame("Until the lock, the same transaction has one watch.", before, vault.arrivals.watch(arrivalNet, "txid", notify = true) { Landing.LANDED })

        vault.wipe()

        assertNotSame("The lock forgets the pending watch.", before, vault.arrivals.watch(arrivalNet, "txid", notify = true) { Landing.LANDED })
    }
}
