package app.lumio.market.positions

import app.lumio.portfolio.ChainFamily
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PositionBoardTest {
    private val account = PositionAccount("Demo 0", "0x1020")
    private val accounts = mapOf(ChainFamily.EVM to listOf(account))
    private val supplied = Position.Supplied(account, "WETH", BigDecimal("3"), 12857.1)

    private class FakeReader(override val app: String, override val family: ChainFamily = ChainFamily.EVM) : PositionReader {
        var next: suspend () -> PositionRead = { PositionRead.Read(emptyList(), 0) }
        var reads = 0
        var off = emptyList<String>()

        override fun switchedOff() = off

        override suspend fun read(accounts: List<PositionAccount>): PositionRead {
            reads++
            return next()
        }
    }

    private val aave = FakeReader("Aave")
    private val lido = FakeReader("Lido")
    private val board = PositionBoard(listOf(aave, lido))

    private fun state(app: String) = board.positions.value.of(app)

    /** Before the first read, a reader's app is being read: its first frame never says that it is not read. */
    @Test
    fun beforeTheFirstReadEveryAppWithAReaderIsLoading() {
        assertEquals(PositionState.Loading, state("Aave"))
        assertEquals(PositionState.Loading, state("Lido"))
        assertEquals(PositionState.NotRead, state("Morpho"))
    }

    @Test
    fun eachAnswerHasItsState() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        assertEquals(PositionState.Has(listOf(supplied), 7), state("Aave"))
        assertEquals(PositionState.None, state("Lido"))
        assertEquals(PositionState.NotRead, state("Morpho"))

        lido.next = { PositionRead.NotSupported }
        board.read(accounts)
        assertEquals(PositionState.NotRead, state("Lido"))

        lido.next = { error("down") }
        board.read(accounts)
        assertEquals(PositionState.Failed, state("Lido"))
    }

    @Test
    fun resultsArePublishedInOneStepWhenEveryReadHasEnded() = runTest {
        val slow = CompletableDeferred<PositionRead>()
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        lido.next = { slow.await() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { board.read(accounts) }
        testScheduler.runCurrent()
        assertEquals(PositionState.Loading, state("Aave"))
        assertEquals(PositionState.Loading, state("Lido"))
        slow.complete(PositionRead.Failed)
        job.join()
        assertEquals(PositionState.Has(listOf(supplied), 7), state("Aave"))
        assertEquals(PositionState.Failed, state("Lido"))
    }

    @Test
    fun aFailedReadKeepsEarlierFiguresMarkedButNeverAnEarlierNothing() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        aave.next = { PositionRead.Failed }
        lido.next = { PositionRead.Failed }
        board.read(accounts)
        assertEquals(PositionState.Has(listOf(supplied), 7, readAgainFailed = true), state("Aave"))
        assertEquals(PositionState.Failed, state("Lido"))
    }

    @Test
    fun aReaderThatNeverReturnsDoesNotBlockThePage() = runTest {
        aave.next = { awaitCancellation() }
        lido.next = { PositionRead.Read(listOf(supplied), 7) }
        val job = launch { board.read(accounts) }
        testScheduler.advanceUntilIdle()
        assertEquals(PositionState.Failed, state("Aave"))
        assertEquals(PositionState.Has(listOf(supplied), 7), state("Lido"))
        job.cancel()
    }

    @Test
    fun aReadersOwnTimeoutIsAFailureOfThatAppOnly() = runTest {
        aave.next = { withTimeout(1) { awaitCancellation() } }
        lido.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        assertEquals(PositionState.Failed, state("Aave"))
        assertEquals(PositionState.Has(listOf(supplied), 7), state("Lido"))
    }

    @Test
    fun offlineAsksNoReader() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        board.read(accounts, offline = true)
        assertEquals(PositionState.Has(listOf(supplied), 7, readAgainFailed = true), state("Aave"))
        assertEquals(PositionState.Failed, state("Lido"))
        assertEquals(1, aave.reads)
    }

    @Test
    fun anotherWalletNeverSeesTheFiguresOfTheFirst() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        aave.next = { PositionRead.Failed }
        board.read(mapOf(ChainFamily.EVM to listOf(PositionAccount("Other", "0x99"))))
        assertEquals(PositionState.Failed, state("Aave"))
    }

    @Test
    fun anOlderReadThatEndsLastPublishesNothing() = runTest {
        val slow = CompletableDeferred<PositionRead>()
        aave.next = { slow.await() }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { board.read(accounts) }
        testScheduler.runCurrent()
        aave.next = { PositionRead.Read(emptyList(), 9) }
        board.read(mapOf(ChainFamily.EVM to listOf(PositionAccount("Other", "0x99"))))
        slow.complete(PositionRead.Read(listOf(supplied), 7))
        first.join()
        assertEquals(PositionState.None, state("Aave"))
    }

    @Test
    fun aWalletWithNoAccountOfTheFamilyIsNotRead() = runTest {
        board.read(mapOf(ChainFamily.SOL to listOf(account)))
        assertEquals(PositionState.NotRead, state("Aave"))
        assertEquals(0, aave.reads)
    }

    @Test
    fun aReReadPublishesTheFinishedStatesUntilEveryReadHasEnded() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        val finished = board.positions.value
        val apps = listOf("Lido", "Aave")
        val slow = CompletableDeferred<PositionRead>()
        aave.next = { PositionRead.Read(emptyList(), 9) }
        lido.next = { slow.await() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { board.read(accounts) }
        testScheduler.runCurrent()
        val during = board.positions.value
        assertEquals(Positions(finished.states, reading = true), during)
        assertEquals(PositionFigures.sorted(apps, finished) { it }, PositionFigures.sorted(apps, during) { it })
        assertEquals(PositionFigures.summary(apps, finished), PositionFigures.summary(apps, during))
        slow.complete(PositionRead.Failed)
        job.join()
        assertEquals(Positions(mapOf("Aave" to PositionState.None, "Lido" to PositionState.Failed)), board.positions.value)
    }

    @Test
    fun aCancelledReReadEndsWithTheFinishedStatesAndNotReading() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        val finished = board.positions.value
        aave.next = { awaitCancellation() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { board.read(accounts) }
        testScheduler.runCurrent()
        assertEquals(true, board.positions.value.reading)
        job.cancel()
        job.join()
        assertEquals(finished, board.positions.value)
    }

    @Test
    fun aReReadAfterAnOfflineReadKeepsWhatItShowed() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        board.read(accounts, offline = true)
        val offline = board.positions.value
        aave.next = { awaitCancellation() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { board.read(accounts) }
        testScheduler.runCurrent()
        assertEquals(Positions(offline.states, reading = true, inUseOrder = true), board.positions.value)
        job.cancel()
        job.join()
        assertEquals(offline, board.positions.value)
    }

    @Test
    fun aReReadAfterAnOfflineReadKeepsTheOrderOfUseUntilItEnds() = runTest {
        val apps = listOf("Lido", "Aave")
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        board.read(accounts, offline = true)
        val slow = CompletableDeferred<PositionRead>()
        lido.next = { slow.await() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { board.read(accounts) }
        testScheduler.runCurrent()
        assertEquals(apps, PositionFigures.sorted(apps, board.positions.value) { it })
        slow.complete(PositionRead.Failed)
        job.join()
        assertEquals(listOf("Aave", "Lido"), PositionFigures.sorted(apps, board.positions.value) { it })
    }

    @Test
    fun aReReadNamesOnlyTheNetworksThatAreStillOff() = runTest {
        aave.next = { PositionRead.NetworkOff(listOf("Ethereum")) }
        lido.next = { PositionRead.NetworkOff(listOf("Arbitrum One", "Avalanche")) }
        board.read(accounts)
        lido.off = listOf("Avalanche")
        aave.next = { awaitCancellation() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { board.read(accounts) }
        testScheduler.runCurrent()
        assertEquals(PositionState.NotRead, state("Aave"))
        assertEquals(PositionState.NetworkOff(listOf("Avalanche")), state("Lido"))
        job.cancel()
    }

    @Test
    fun aReadOfOtherAccountsDropsTheFiguresWhileItRuns() = runTest {
        aave.next = { PositionRead.Read(listOf(supplied), 7) }
        board.read(accounts)
        aave.next = { awaitCancellation() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { board.read(mapOf(ChainFamily.EVM to listOf(PositionAccount("Other", "0x99")))) }
        testScheduler.runCurrent()
        assertEquals(PositionState.Loading, state("Aave"))
        assertEquals(false, board.positions.value.reading)
        job.cancel()
    }

    @Test
    fun aSwitchedOffNetworkIsNamedInTheState() = runTest {
        aave.next = { PositionRead.NetworkOff(listOf("Ethereum")) }
        board.read(accounts)
        assertEquals(PositionState.NetworkOff(listOf("Ethereum")), state("Aave"))
    }

    @Test
    fun twoReadersForOneAppAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { PositionBoard(listOf(FakeReader("Aave"), FakeReader("Aave"))) }
    }
}
