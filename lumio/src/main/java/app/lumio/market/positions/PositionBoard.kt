package app.lumio.market.positions

import app.lumio.portfolio.ChainFamily
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/** What a row shows for one app. */
sealed interface PositionState {
    /** Being read, with no earlier figures. */
    data object Loading : PositionState

    /** Positions read at [atMs]. [readAgainFailed] is true when a later read failed, so these are earlier figures. */
    data class Has(val positions: List<Position>, val atMs: Long, val readAgainFailed: Boolean = false) : PositionState

    /** Not read, and there are no earlier figures. */
    data object Failed : PositionState

    /** Read, and nothing was found. */
    data object None : PositionState

    /** Lumio does not read this app. */
    data object NotRead : PositionState

    /** Not read, because [networks] are switched off. */
    data class NetworkOff(val networks: List<String>) : PositionState
}

/**
 * The state of every app that has a reader. An app with no state, such as one without a reader, or any app when nothing is read, is [PositionState.NotRead]. While [reading], the accounts are being read again and
 * [states] are those of the last finished read. [inUseOrder] is true when that read was made offline, so lists stay in order of use.
 */
data class Positions(
    val states: Map<String, PositionState> = emptyMap(),
    val offline: Boolean = false,
    val reading: Boolean = false,
    val inUseOrder: Boolean = false,
) {
    fun of(app: String): PositionState = states[app] ?: PositionState.NotRead
}

/** How long one app's read may take before it counts as failed, so one app that never answers leaves the others their results. */
private const val READ_TIMEOUT_MS = 30_000L

/**
 * Collects the positions of all accounts of the current wallet. A read publishes its results in one step, when every reader has ended, so a list
 * sorted from them moves once. Call it from one thread.
 */
class PositionBoard(private val readers: List<PositionReader>) {
    init {
        require(readers.map { it.app }.toSet().size == readers.size) { "An app has two position readers" }
    }

    // Before the first read every app is being read, so a first frame never says that an app is not read.
    private val mutable = MutableStateFlow(Positions(readers.associate { it.app to PositionState.Loading }))
    val positions: StateFlow<Positions> = mutable.asStateFlow()

    private var readFor: Map<ChainFamily, List<PositionAccount>>? = null
    private var latest = 0

    /** The last published result for [readFor]. */
    private var finished: Positions? = null

    /**
     * Reads every app for [accounts]. Figures of other accounts are dropped first, and only the latest call publishes. A read of the same accounts
     * keeps the last finished states until it ends, also when it is cancelled. A network named as switched off that is on again is no longer named.
     */
    suspend fun read(accounts: Map<ChainFamily, List<PositionAccount>>, offline: Boolean = false) {
        val call = ++latest
        if (accounts != readFor) finished = null
        readFor = accounts
        val earlier = finished?.states.orEmpty()
        val reread = finished?.takeUnless { offline }
        mutable.value = if (reread != null) {
            Positions(namingOnlyWhatIsOff(reread.states), reading = true, inUseOrder = reread.offline)
        } else {
            val first = readers.associate { reader ->
                reader.app to when {
                    accounts[reader.family].isNullOrEmpty() -> PositionState.NotRead
                    offline -> failed(earlier[reader.app])
                    else -> PositionState.Loading
                }
            }
            Positions(first, offline)
        }
        if (offline) {
            finished = mutable.value
            return
        }
        val states = try {
            coroutineScope {
                readers.map { reader -> async { reader.app to stateOf(reader, accounts[reader.family].orEmpty(), earlier[reader.app]) } }.awaitAll()
            }.toMap()
        } catch (e: CancellationException) {
            if (call == latest) finished?.let { mutable.value = it }
            throw e
        }
        if (call == latest) {
            val done = Positions(states)
            finished = done
            mutable.value = done
        }
    }

    /** A row says that a network is off only while it is: one switched on since the earlier read is not named, and such a row reads as not read. */
    private fun namingOnlyWhatIsOff(states: Map<String, PositionState>): Map<String, PositionState> = states + readers
        .filter { states[it.app] is PositionState.NetworkOff }
        .associate { reader ->
            val off = reader.switchedOff()
            reader.app to if (off.isEmpty()) PositionState.NotRead else PositionState.NetworkOff(off)
        }

    private suspend fun stateOf(reader: PositionReader, accounts: List<PositionAccount>, before: PositionState?): PositionState {
        if (accounts.isEmpty()) return PositionState.NotRead
        val read = try {
            withTimeoutOrNull(READ_TIMEOUT_MS) { reader.read(accounts) } ?: PositionRead.Failed
        } catch (_: CancellationException) {
            // A timeout inside the reader is this app's failure. A cancelled board read goes on to be cancelled.
            currentCoroutineContext().ensureActive()
            PositionRead.Failed
        } catch (_: Exception) {
            PositionRead.Failed
        }
        return when (read) {
            is PositionRead.Read -> if (read.positions.isEmpty()) PositionState.None else PositionState.Has(read.positions, read.atMs)
            PositionRead.Failed -> failed(before)
            PositionRead.NotSupported -> PositionState.NotRead
            is PositionRead.NetworkOff -> PositionState.NetworkOff(read.networks)
        }
    }

    /** Earlier figures stay, marked. An earlier "nothing found" does not: a failed read never says that nothing is held. */
    private fun failed(before: PositionState?): PositionState = (before as? PositionState.Has)?.copy(readAgainFailed = true) ?: PositionState.Failed
}
