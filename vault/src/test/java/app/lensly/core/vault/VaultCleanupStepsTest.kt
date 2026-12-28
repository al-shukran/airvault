package app.lensly.core.vault

import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.SecretKey
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The cleanup that follows a promotion overwrites files for a long time. The reads that an app makes as it opens wait for no overwrite, no
 * unlock or password check waits for more than the step under way, and a closed session means that the cleanup has stopped. A test stops the
 * cleanup inside one overwrite, so no clock decides a result: every wait has the bound [HANG_MINUTES], which only a hang reaches.
 */
class VaultCleanupStepsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val memory = MemoryKeystore()
    private val layout by lazy { VaultLayout(File(tmp.root, "vault"), File(tmp.root, "vault-photos")) }

    /** Runs at the start of each deletion of a wallet folder's key, which is the first thing the release of a folder does. */
    @Volatile
    private var onFolderKeyDelete: () -> Unit = {}

    /** Runs at the start of each read of a wallet folder's key, which writing the key file of a new wallet starts with. */
    @Volatile
    private var onFolderKeyRead: () -> Unit = {}

    /** Runs at the start of each listing of the wallet folders' keys, which an unlock makes once it has read which key each folder names. */
    @Volatile
    private var onFolderKeysListed: () -> Unit = {}
    private val keys = object : VaultKeys by memory {
        override fun folderKeyIds(): List<String> {
            onFolderKeysListed()
            return memory.folderKeyIds()
        }

        override fun folderKey(keyId: String): SecretKey? {
            onFolderKeyRead()
            return memory.folderKey(keyId)
        }

        override fun deleteFolderKey(keyId: String) {
            onFolderKeyDelete()
            memory.deleteFolderKey(keyId)
        }
    }
    private val vault by lazy { Vault(layout, keys, clock, KDF) }

    @Volatile
    private var releasesAfterClose = 0
    private val threads = Executors.newCachedThreadPool()

    /** Completed once the cleanup has stopped. It then waits for [goOn]. */
    private val stopped = CompletableFuture<Unit>()
    private val goOn = CountDownLatch(1)

    @Before
    fun setUp() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(P1.toCharArray()) })
    }

    @After
    fun tearDown() {
        goOn.countDown()
        shredOverwriteForTesting = null
        threads.shutdownNow()
    }

    @Test
    fun aReadDoesNotWaitWhileAWalletFolderIsOverwritten() {
        setUpSecondVault()
        onFolderKeyDelete = ::stopOnce
        assertTheSessionAnswersWhileTheCleanupIsStopped()
    }

    @Test
    fun aReadDoesNotWaitWhileAPoolFileIsOverwritten() {
        setUpSecondVault()
        shredOverwriteForTesting = { file ->
            if (file.parentFile == layout.reviewPool) stopOnce()
            overwriteInPlace(file)
        }
        assertTheSessionAnswersWhileTheCleanupIsStopped()
    }

    @Test
    fun aReadDoesNotWaitWhileTheStoreIsTrimmed() {
        // With every slot in use the setup grows the store, so the cleanup has folders to trim.
        setUpSecondVault(wallets = WALLET_SLOT_STEP)
        onFolderKeyDelete = { if (Throwable().stackTrace.any { it.methodName == "trim" }) stopOnce() }
        assertTheSessionAnswersWhileTheCleanupIsStopped()
        assertEquals(WALLET_SLOT_STEP, layout.wallets.list().orEmpty().size)
    }

    @Test
    fun aReadDoesNotWaitWhileARecordFileIsOverwritten() {
        setUpSecondVault()
        val cleanup = CompletableFuture<Thread>()
        vault.cleanupStartForTesting = {
            cleanup.complete(Thread.currentThread())
            stopOnce()
        }
        val session = unlock(P2)
        // The overwrite of a record file needs the folder's lock, so the cleanup stops there while this thread holds it.
        VaultRecordNames.underFolderLock {
            goOn.countDown()
            val thread = cleanup.get(HANG_MINUTES, TimeUnit.MINUTES)
            await("the cleanup never reached a record file") {
                thread.state == Thread.State.BLOCKED && thread.stackTrace.any { it.methodName.startsWith("retireRecordFiles") }
            }
            assertAnswers(session)
        }
        runBlocking { vault.awaitCleanup() }
        assertFalse(promotionMarkedIn(layout, memory))
        session.close()
    }

    @Test
    fun aCloseWaitsForTheStepUnderWayAndTheNextUnlockFinishesTheCleanup() {
        setUpSecondVault()
        onFolderKeyDelete = ::stopOnce
        val session = unlock(P2)
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)

        val closer = Thread {
            session.close()
            onFolderKeyDelete = { releasesAfterClose++ }
        }.apply { start() }
        await("the close neither waited nor ended") { closer.state == Thread.State.BLOCKED || !closer.isAlive }
        assertTrue(closer.isAlive, "the close returned while the cleanup was overwriting a folder")
        goOn.countDown()
        closer.join(TimeUnit.MINUTES.toMillis(HANG_MINUTES))
        assertFalse(closer.isAlive, "the close never returned")
        runBlocking { vault.awaitCleanup() }

        assertEquals(0, releasesAfterClose, "the cleanup went on after the session had closed")
        assertTrue(promotionMarkedIn(layout, memory), "an unfinished cleanup keeps its marker")

        val again = unlock(P2)
        runBlocking { vault.awaitCleanup() }
        assertFalse(promotionMarkedIn(layout, memory))
        assertEquals(1, again.listWallets().size)
        assertEquals(WALLET_SLOT_STEP, layout.wallets.list().orEmpty().size)
        again.close()
    }

    @Test
    fun aWalletMadeWhileAFolderIsReleasedNeverTakesThatFolder() {
        setUpSecondVault()
        vault.skipCleanupForTesting = true
        val session = unlock(P2)
        val key = session.copyOfVaultKey()
        // The folder a new wallet would take over first.
        val first = layout.wallets.list().orEmpty().sorted().first { !ownsWallet(memory, layout, key, it) }
        onFolderKeyDelete = ::stopOnce

        val released = threads.submit { session.releaseOldFolder(first) }
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)
        val made = session.createWallet()
        goOn.countDown()
        released.get(HANG_MINUTES, TimeUnit.MINUTES)

        assertNotEquals(first, made)
        assertTrue(ownsWallet(memory, layout, key, made), "the new wallet survived the release")
        assertTrue(WalletFolder.isUnused(layout.walletDir(first)))
        assertEquals(WALLET_SLOT_STEP, layout.wallets.list().orEmpty().size)
        key.fill(0)
        session.close()
    }

    @Test
    fun aReviewRecordSavedAfterTheCleanupListedThePoolReadsBack() {
        setUpSecondVault()
        vault.skipCleanupForTesting = true
        val writer = unlock(P2)
        val cleaning = unlock(P2)
        leaveAnUnfinishedBatch(writer)
        var shredding = false
        var saved = false
        shredOverwriteForTesting = { file ->
            if (file.parentFile == layout.reviewPool) shredding = true
            overwriteInPlace(file)
        }

        runBlocking {
            vault.finishPromotion(cleaning) { step ->
                // The cleanup has shredded the first file of its list, and the save makes the rest of the unfinished batch the vault's own.
                if (shredding && !saved) {
                    saved = true
                    writer.putReview(writer.listWallets().single(), LATE_REVIEW, LATE_BYTES)
                }
                cleaning.cleanupStep(step)
            }
        }

        assertTrue(saved, "the cleanup shredded no pool file")
        assertTheLateReviewReadsBack(writer)
        assertFalse(promotionMarkedIn(layout, memory), "the cleanup did not end")
        assertEquals(2 * POOL_BATCH, layout.reviewPool.listFiles().orEmpty().size, "the old vault's pool files are gone and both batches are whole")
        cleaning.close()
        writer.close()
    }

    @Test
    fun aReviewRecordSavedWhileTheCleanupShredsItsPoolFileReadsBack() {
        setUpSecondVault()
        vault.skipCleanupForTesting = true
        assertALateReviewSurvives(P2) { cleaning -> vault.finishPromotion(cleaning) { step -> cleaning.cleanupStep(step) } }
    }

    @Test
    fun aReviewRecordSavedWhileTheDuressPasswordIsSetReadsBack() {
        setUpSecondVault()
        assertALateReviewSurvives(P1) { other ->
            assertEquals(DuressResult.Enabled, vault.setDuress(other, P3.toCharArray()) { it.createWallet() })
        }
    }

    @Test
    fun aReviewRecordSavedWhileTheDuressPasswordIsRemovedReadsBack() {
        setUpSecondVault()
        assertALateReviewSurvives(P1) { other -> vault.removeDuress(other) }
    }

    @Test
    fun everyPasswordThatOpensTheVaultRunsTheSameHookBeforeAPromotion() {
        val calls = mutableListOf<ByteArray>()
        val hooked = Vault(layout, keys, clock, KDF, beforeOpen = {
            calls += layout.vaultKey.readBytes()
            throw IllegalStateException("The app's hook failed.")
        })
        setUpSecondVault()
        val keyFile = layout.vaultKey.readBytes()

        assertEquals(UnlockResult.Rejected, unlockResult("Gh5%Rt8!Yu2#Pk6@Ws3Fn", hooked))
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        (runBlocking { hooked.verify(P1.toCharArray()) } as UnlockResult.Unlocked).session.close()
        assertEquals(0, calls.size, "a refused password and a check open nothing")

        unlock(P1, hooked).close()
        unlock(P2, hooked).close()

        assertEquals(2, calls.size)
        calls.forEach { assertContentEquals(keyFile, it, "the hook runs before a promotion changes the key file") }
        runBlocking { hooked.awaitCleanup() }
    }

    @Test
    fun aSessionCarriesWhatTheHookReturnedLastWhenItOpened() {
        var mark = 0
        val hooked = Vault(layout, keys, clock, KDF, beforeOpen = { ++mark })
        val first = unlock(P1, hooked)
        val second = unlock(P1, hooked)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val checked = (runBlocking { hooked.verify(P1.toCharArray()) } as UnlockResult.Unlocked).session
        val byKey = assertNotNull(runBlocking { hooked.unlockWithVaultKey(first.copyOfVaultKey(), 0) })

        assertEquals(listOf(1, 2, 2, 2), listOf(first, second, checked, byKey).map { it.openMark })
        listOf(first, second, checked, byKey).forEach { it.close() }
    }

    @Test
    fun theDeviceCheckWaitsForNoMoreThanTheStepUnderWay() {
        val session = callWhileTheCleanupRuns {
            assertTrue(vault.deviceCheck())
            vault.spendDeviceCheckKeyUse()
        }
        assertTheCleanupEndsWith(session)
    }

    @Test
    fun aPasswordCheckWaitsForNoMoreThanTheStepUnderWay() {
        val session = callWhileTheCleanupRuns { (vault.verify(P2.toCharArray()) as UnlockResult.Unlocked).session.close() }
        assertTheCleanupEndsWith(session)
    }

    @Test
    fun aRefusedUnlockWaitsForNoMoreThanTheStepUnderWay() {
        val session = callWhileTheCleanupRuns { assertEquals(UnlockResult.Rejected, vault.unlock(P1.toCharArray())) }
        assertTheCleanupEndsWith(session)
    }

    @Test
    fun anUnlockWaitsForNoMoreThanTheStepUnderWayAndGoesOnWithTheCleanup() {
        val closed = CopyOnWriteArrayList<VaultSession>()
        vault.sessionClosedForTesting = { closed += it }
        var next: VaultSession? = null
        // The first session is one that is only read, as the gallery's is: it closes once its cleanup has ended.
        val first = callWhileTheCleanupRuns(opened = { vault.closeAfterCleanup(it) }) {
            next = (vault.unlock(P2.toCharArray()) as UnlockResult.Unlocked).session
        }

        val second = assertNotNull(next)
        assertTheCleanupEndsWith(second)
        await("the first session stayed open") { closed.isNotEmpty() }
        assertEquals(listOf(first), closed.toList())
        assertFailsWith<VaultSessionClosed> { first.listWallets() }
    }

    @Test
    fun anUnlockWithTheVaultKeyWaitsForNoMoreThanTheStepUnderWay() {
        var marked = true
        lateinit var promoted: VaultSession
        val session = callWhileTheCleanupRuns(opened = { promoted = it }) {
            marked = vault.promotionMarkerPresent()
            assertNotNull(vault.unlockWithVaultKey(promoted.copyOfVaultKey(), 1)).close()
        }
        assertFalse(marked, "the sealed key was sealed again before the cleanup began")
        assertTheCleanupEndsWith(session)
    }

    @Test
    fun theVaultsPasswordsCanChangeWhileTheCleanupRuns() {
        setUpSecondVault()
        onFolderKeyDelete = ::stopOnce
        val session = unlock(P2)
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)
        val changed = threads.submit<List<Any>> {
            runBlocking {
                listOf(vault.rekey(session, P3.toCharArray()), vault.setDuress(session, P1.toCharArray()) { it.createWallet() })
            }
        }
        goOn.countDown()

        assertEquals(listOf(CreateResult.Created, DuressResult.Enabled), changed.get(HANG_MINUTES, TimeUnit.MINUTES))
        assertEquals(1, session.listWallets().size)
        session.close()
        assertSecondVaultOpens(P1)
    }

    @Test
    fun aCleanupLeavesTheFilesOfASecondVaultThatIsMadeAfterThePromotionWasFinishedElsewhere() {
        setUpSecondVault()
        vault.cleanupStartForTesting = {
            if (stopped.complete(Unit)) {
                goOn.await()
                throw IOException("The first cleanup fails.")
            }
        }
        val first = unlock(P2)
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)
        // The unlock is queued before the setup, which waits for the first cleanup. So the setup finishes the promotion itself, before the
        // cleanup of the second session gets a step.
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val unlocking = threads.submit<UnlockResult> { runBlocking { vault.unlock(P2.toCharArray()) } }
        val setup = threads.submit<DuressResult> { runBlocking { vault.setDuress(first, P1.toCharArray()) { it.createWallet() } } }
        Thread.sleep(QUEUE_MS)
        goOn.countDown()

        val second = (unlocking.get(HANG_MINUTES, TimeUnit.MINUTES) as UnlockResult.Unlocked).session
        assertEquals(DuressResult.Enabled, setup.get(HANG_MINUTES, TimeUnit.MINUTES))
        runBlocking { vault.awaitCleanup() }
        // The second session fills the store: it takes unused slots and then grows the store, and never a folder of the new second vault.
        repeat(WALLET_SLOT_STEP) { second.createWallet() }
        first.close()
        second.close()
        assertSecondVaultOpens(P1)
    }

    @Test
    fun aSessionWhosePromotionAnotherSessionFinishedTakesNoFolderOfASecondVault() {
        setUpSecondVault()
        onFolderKeyDelete = ::stopOnce
        val held = unlock(P2)
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val unlocking = threads.submit<UnlockResult> { runBlocking { vault.unlock(P2.toCharArray()) } }
        Thread.sleep(QUEUE_MS)
        goOn.countDown()
        val other = (unlocking.get(HANG_MINUTES, TimeUnit.MINUTES) as UnlockResult.Unlocked).session
        runBlocking { vault.awaitCleanup() }
        assertFalse(promotionMarkedIn(layout, memory))
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(other, P1.toCharArray()) { it.createWallet() } })

        // More wallets than the store has unused slots, so it grows. An old folder is taken first only while the promotion is pending.
        repeat(WALLET_SLOT_STEP) { held.createWallet() }
        held.close()
        other.close()
        assertSecondVaultOpens(P1)
    }

    @Test
    fun aCleanupThatMayNotGoOnTriesNoFurtherStep() {
        setUpSecondVault()
        vault.skipCleanupForTesting = true
        val session = unlock(P2)
        val marker = layout.promotionMarker.readBytes()

        /** How many steps a cleanup asks for when [event] comes at the third one, the release of the second folder. */
        fun stepsWhen(event: () -> Unit): Int {
            var steps = 0
            assertFails {
                runBlocking {
                    vault.finishPromotion(session) { step ->
                        if (++steps == 3) event()
                        session.cleanupStep(step)
                    }
                }
            }
            return steps
        }

        assertTrue(stepsWhen { throw IOException("A folder fails.") } > WALLET_SLOT_STEP, "a folder that fails stops no other")
        assertEquals(3, stepsWhen { throw CancellationException("A later unlock took over.") })
        assertEquals(3, stepsWhen { layout.promotionMarker.writeBytes(ByteArray(marker.size)) })
        layout.promotionMarker.writeBytes(marker)
        assertEquals(3, stepsWhen { session.close() })
    }

    @Test
    fun aCleanupStopsOnceAPasswordChangeHasFinishedThePromotion() {
        setUpSecondVault()
        // Late in the first cleanup, so it is over soon after the unlock below has taken it over, and the setup gets the lock while the second
        // cleanup still has folders on its list.
        val deletes = AtomicInteger()
        onFolderKeyDelete = { if (deletes.incrementAndGet() == WALLET_SLOT_STEP - 4) stopOnce() }
        val first = unlock(P2)
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val unlocking = threads.submit<UnlockResult> { runBlocking { vault.unlock(P2.toCharArray()) } }
        val setup = threads.submit<DuressResult> {
            runBlocking { vault.setDuress(first, P1.toCharArray()) { decoy -> repeat(WALLET_SLOT_STEP / 2) { decoy.createWallet() } } }
        }
        Thread.sleep(QUEUE_MS)
        goOn.countDown()

        val second = (unlocking.get(HANG_MINUTES, TimeUnit.MINUTES) as UnlockResult.Unlocked).session
        assertEquals(DuressResult.Enabled, setup.get(HANG_MINUTES, TimeUnit.MINUTES))
        runBlocking { vault.awaitCleanup() }
        first.close()
        second.close()
        assertSecondVaultOpens(P1, wallets = WALLET_SLOT_STEP / 2)
    }

    @Test
    fun aWipeEndsTheCleanupOfASessionThatIsStillOpen() {
        setUpSecondVault()
        onFolderKeyDelete = ::stopOnce
        val session = unlock(P2)
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)

        val asked = CompletableFuture<Unit>()
        val wiper = threads.submit {
            runBlocking {
                // Undispatched: when launch returns, the wipe waits for the vault's lock, held by the cleanup step.
                launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) { vault.wipe() }
                asked.complete(Unit)
            }
        }
        asked.get(HANG_MINUTES, TimeUnit.MINUTES)
        assertFalse(wiper.isDone, "the wipe ran beside a step of the cleanup")
        assertTrue(vault.exists(), "the wipe ended beside a step of the cleanup")
        goOn.countDown()
        wiper.get(HANG_MINUTES, TimeUnit.MINUTES)
        runBlocking { vault.awaitCleanup() }

        assertFalse(layout.root.exists(), "a file was written after the wipe")
        assertEquals(emptyList(), memory.folderKeyIds(), "a key was made after the wipe")
        session.close()
    }

    @Test
    fun aVaultThatErasesItselfWhileTheCleanupRunsLeavesNothing() {
        val session = callWhileTheCleanupRuns(opened = { layout.header.writeBytes(ByteArray(8)) }, markerStays = false) {
            assertEquals(UnlockResult.Erased, vault.unlock(P2.toCharArray()))
        }
        runBlocking { vault.awaitCleanup() }
        assertFalse(layout.root.exists())
        assertEquals(emptyList(), memory.folderKeyIds())
        session.close()
    }

    @Test
    fun aWalletThatAnotherSessionIsMakingIsNotReleased() {
        setUpSecondVault()
        vault.skipCleanupForTesting = true
        val cleaned = unlock(P2)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val other = (runBlocking { vault.verify(P2.toCharArray()) } as UnlockResult.Unlocked).session
        val key = other.copyOfVaultKey()
        // The only unused slot, so the new wallet takes it.
        val slot = layout.wallets.list().orEmpty().first { !ownsWallet(memory, layout, key, it) }
        cleaned.releaseOldFolder(slot)
        // The other session stops where its new wallet has taken the slot and has no key file of its own yet.
        val making = CompletableFuture<Unit>()
        onFolderKeyRead = {
            if (Throwable().stackTrace.any { it.methodName == "writeKeyFile" }) {
                making.complete(Unit)
                goOn.await()
            }
        }
        val made = threads.submit<String> { other.createWallet() }
        making.get(HANG_MINUTES, TimeUnit.MINUTES)
        onFolderKeyRead = {}

        // A release that took the slot for an old folder would overwrite it once the wallet is there.
        val released = CompletableFuture<Unit>()
        onFolderKeyDelete = {
            released.complete(Unit)
            made.get(HANG_MINUTES, TimeUnit.MINUTES)
        }
        val cleaner = Thread { cleaned.releaseOldFolder(slot) }.apply { start() }
        await("the release neither waited nor ended") { cleaner.state == Thread.State.BLOCKED || released.isDone || !cleaner.isAlive }
        goOn.countDown()
        val id = made.get(HANG_MINUTES, TimeUnit.MINUTES)
        cleaner.join(TimeUnit.MINUTES.toMillis(HANG_MINUTES))

        assertEquals(slot, id)
        assertTrue(ownsWallet(memory, layout, key, id), "the new wallet was released as an old one")
        key.fill(0)
        cleaned.close()
        other.close()
    }

    @Test
    fun theCleanupOfARemovalWaitsForANewWallet() {
        setUpSecondVault()
        val other = unlock(P1)
        val writer = unlock(P1)
        assertTheCleanupWaitsForANewWallet(writer, step = "purgeUnowned") { vault.removeDuress(other) }
        other.close()
    }

    @Test
    fun theCleanupOfAStoppedSetupWaitsForANewWallet() {
        val writer = unlock(P1)
        assertFails { runBlocking { vault.setDuress(writer, P2.toCharArray()) { throw Error("the process stopped") } } }
        assertTheCleanupWaitsForANewWallet(writer, step = "releaseUncommittedCandidates") { unlock(P1).close() }
    }

    @Test
    fun theFolderKeyCheckAndANewWalletRunOneAfterTheOther() {
        val writer = unlock(P1)
        // Every slot is in use, so the next wallet adds folders, each with a key of its own.
        repeat(WALLET_SLOT_STEP) { writer.createWallet() }
        val other = unlock(P1)
        val made = CompletableFuture<String>()
        val making = Thread { made.complete(writer.createWallet()) }
        onFolderKeysListed = {
            if (making.state == Thread.State.NEW) {
                making.start()
                await("the new wallet neither waited nor ended") { making.state == Thread.State.BLOCKED || !making.isAlive }
            }
        }

        other.ensurePadded()

        assertTheWalletOpens(writer, made.get(HANG_MINUTES, TimeUnit.MINUTES))
        other.close()
        writer.close()
    }

    /**
     * [writer] makes a wallet and stops where the wallet has taken its slot and has no key file of its own yet. [cleanUp] then runs until its
     * [step] waits for the wallet, and both end. The wallet must still open.
     */
    private fun assertTheCleanupWaitsForANewWallet(writer: VaultSession, step: String, cleanUp: suspend () -> Unit) {
        val making = CompletableFuture<Unit>()
        onFolderKeyRead = {
            if (Throwable().stackTrace.any { it.methodName == "writeKeyFile" }) {
                making.complete(Unit)
                goOn.await()
            }
        }
        val made = threads.submit<String> { writer.createWallet() }
        making.get(HANG_MINUTES, TimeUnit.MINUTES)
        onFolderKeyRead = {}

        val cleaning = threads.submit { runBlocking { cleanUp() } }
        await("$step never waited for the new wallet") {
            Thread.getAllStackTraces().any { (thread, frames) ->
                thread.state == Thread.State.BLOCKED && frames.any { step in it.className || step in it.methodName }
            }
        }
        goOn.countDown()

        val id = made.get(HANG_MINUTES, TimeUnit.MINUTES)
        cleaning.get(HANG_MINUTES, TimeUnit.MINUTES)
        assertTheWalletOpens(writer, id)
        writer.close()
    }

    private fun assertTheWalletOpens(session: VaultSession, id: String) {
        val key = session.copyOfVaultKey()
        assertTrue(ownsWallet(memory, layout, key, id), "the new wallet does not open")
        key.fill(0)
    }

    /**
     * Opens the second vault, whose cleanup then runs one step each time this thread lets it, and makes [call] on another thread. The call
     * must end while the cleanup still has steps left ([markerStays]), so it waited for the steps it met and not for the cleanup. Returns
     * the session that the cleanup began for, which [opened] gets first.
     */
    private fun callWhileTheCleanupRuns(opened: (VaultSession) -> Unit = {}, markerStays: Boolean = true, call: suspend () -> Unit): VaultSession {
        setUpSecondVault()
        val reached = Semaphore(0)
        val next = Semaphore(0)
        onFolderKeyDelete = {
            reached.release()
            next.acquire()
        }
        val session = unlock(P2)
        assertTrue(reached.tryAcquire(HANG_MINUTES, TimeUnit.MINUTES), "the cleanup never began")
        opened(session)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val made = threads.submit { runBlocking { call() } }
        Thread.sleep(QUEUE_MS)
        next.release()
        // The key of the last old folder goes long before the cleanup ends, so the marker says whether steps are left.
        while (!made.isDone && markedOr(true)) {
            if (reached.tryAcquire(5, TimeUnit.MILLISECONDS)) next.release()
        }
        val stepsLeft = markedOr(false)
        onFolderKeyDelete = {}
        next.release(Int.MAX_VALUE / 2)
        made.get(HANG_MINUTES, TimeUnit.MINUTES)
        if (markerStays) assertTrue(stepsLeft, "the call waited until the cleanup had ended")
        return session
    }

    /**
     * [cleanUp] runs for one session of the vault that [password] opens. As it overwrites the pool file that the next Review Record goes to,
     * a second session saves that record. The save has ended or waits for the pool's lock before the overwrite goes on (#4364).
     */
    private fun assertALateReviewSurvives(password: String, cleanUp: suspend (VaultSession) -> Unit) {
        val writer = unlock(password)
        val cleaning = unlock(password)
        val next = leaveAnUnfinishedBatch(writer)
        val wallet = writer.listWallets().single()
        val save = Thread { writer.putReview(wallet, LATE_REVIEW, LATE_BYTES) }
        shredOverwriteForTesting = { file ->
            if (file == next && save.state == Thread.State.NEW) {
                save.start()
                await("the save neither waited nor ended") { save.state == Thread.State.BLOCKED || !save.isAlive }
            }
            overwriteInPlace(file)
        }

        runBlocking { cleanUp(cleaning) }

        assertNotEquals(Thread.State.NEW, save.state, "the cleanup never overwrote the file")
        save.join(TimeUnit.MINUTES.toMillis(HANG_MINUTES))
        assertFalse(save.isAlive, "the save never ended")
        assertTheLateReviewReadsBack(writer)
        cleaning.close()
        writer.close()
    }

    /**
     * Fills the first pool batch of [session] and leaves the second as it is while it is being made: its record slots exist and its index page
     * does not. Returns the slot that the next Review Record goes to.
     */
    private fun leaveAnUnfinishedBatch(session: VaultSession): File {
        val wallet = session.listWallets().single()
        repeat(POOL_BATCH) { session.putReview(wallet, "review-$it", byteArrayOf(1)) }
        val key = session.copyOfVaultKey()
        // The names come batch by batch, the index page of each first.
        val second = ReviewPool(layout.reviewPool, key).use { it.ownedNames() }.drop(POOL_BATCH).map { File(layout.reviewPool, it) }
        key.fill(0)
        assertEquals(POOL_BATCH, second.size)
        assertTrue(second[0].delete())
        return second[1]
    }

    private fun assertTheLateReviewReadsBack(session: VaultSession) =
        assertContentEquals(LATE_BYTES, session.getReview(session.listWallets().single(), LATE_REVIEW), "the saved Review Record is lost")

    /** Whether the promotion is marked, or [erased] while an erase has removed what says so. */
    private fun markedOr(erased: Boolean): Boolean = try {
        promotionMarkedIn(layout, memory)
    } catch (e: IOException) {
        erased
    } catch (e: VaultException) {
        erased
    }

    /** The cleanup ends by itself, whatever ran beside it, and leaves the vault of [session] whole. */
    private fun assertTheCleanupEndsWith(session: VaultSession) {
        runBlocking { vault.awaitCleanup() }
        assertFalse(promotionMarkedIn(layout, memory), "the cleanup did not end")
        assertEquals(1, session.listWallets().size)
        assertEquals(WALLET_SLOT_STEP, layout.wallets.list().orEmpty().size)
        session.close()
    }

    /** The second vault that [password] opens still holds its [wallets]. */
    private fun assertSecondVaultOpens(password: String, wallets: Int = 1) {
        val promoted = unlock(password)
        runBlocking { vault.awaitCleanup() }
        assertEquals(wallets, promoted.listWallets().size, "the cleanup took a wallet of the second vault")
        assertEquals(WALLET_SLOT_STEP, layout.wallets.list().orEmpty().size)
        promoted.close()
    }

    /** Unlocks, waits until the cleanup has stopped, reads through the session, and lets the cleanup end. */
    private fun assertTheSessionAnswersWhileTheCleanupIsStopped() {
        val session = unlock(P2)
        stopped.get(HANG_MINUTES, TimeUnit.MINUTES)
        assertAnswers(session)
        goOn.countDown()
        runBlocking { vault.awaitCleanup() }
        assertFalse(promotionMarkedIn(layout, memory))
        session.close()
    }

    /** Makes the calls that an app makes as it opens, on another thread. They end only if none of them waits for the stopped cleanup. */
    private fun assertAnswers(session: VaultSession) {
        val wallets = threads.submit<Int> {
            session.deriveKey("test").fill(0)
            session.getVaultRecord("address-book")
            session.listWallets().size
        }
        assertEquals(1, wallets.get(HANG_MINUTES, TimeUnit.MINUTES))
    }

    /** Stops the first thread that calls it until [goOn]. */
    private fun stopOnce() {
        if (stopped.complete(Unit)) goOn.await()
    }

    private fun await(message: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.MINUTES.toNanos(HANG_MINUTES)
        while (!condition()) {
            assertTrue(System.nanoTime() < end, message)
            Thread.sleep(5)
        }
    }

    /** Gives the vault [wallets] wallets, and a second password that opens a vault with one wallet. */
    private fun setUpSecondVault(wallets: Int = 1) {
        val session = unlock(P1)
        repeat(wallets) { session.createWallet() }
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(session, P2.toCharArray()) { it.createWallet() } })
        session.close()
    }

    private fun unlock(password: String, of: Vault = vault): VaultSession = (unlockResult(password, of) as UnlockResult.Unlocked).session

    private fun unlockResult(password: String, of: Vault): UnlockResult {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return runBlocking { of.unlock(password.toCharArray()) }
    }

    private companion object {
        const val HANG_MINUTES = 2L

        /** Lets a call that was just made join the queue for the vault's lock. A call that joins later meets a later step, and nothing fails. */
        const val QUEUE_MS = 200L

        /** The files of one batch of the Review Pool. */
        const val POOL_BATCH = 64
        const val LATE_REVIEW = "review-late"
        val LATE_BYTES = byteArrayOf(4, 3, 6, 4)
        const val P1 = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val P2 = "Hj3\$kP9wQz!Lm6Tn2Ysd"
        const val P3 = "Vk8#Rw2!Lq6Zn4Tp9Xb"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
