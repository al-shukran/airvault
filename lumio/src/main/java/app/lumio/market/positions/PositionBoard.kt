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
}

/** The state of every app that has a reader. An app without one is [PositionState.NotRead]. */
data class Positions(val states: Map<String, PositionState> = emptyMap(), val offline: Boolean = false) {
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

    private val mutable = MutableStateFlow(Positions())
    val positions: StateFlow<Positions> = mutable.asStateFlow()

    private var readFor: Map<ChainFamily, List<PositionAccount>>? = null
    private var latest = 0

    /** Reads every app for [accounts]. Figures of other accounts are dropped first, and only the latest call publishes. */
    suspend fun read(accounts: Map<ChainFamily, List<PositionAccount>>, offline: Boolean = false) {
        val call = ++latest
        val earlier = if (accounts == readFor) mutable.value.states else emptyMap()
        readFor = accounts
        mutable.value = Positions(
            readers.associate { reader ->
                val before = earlier[reader.app]
                reader.app to when {
                    accounts[reader.family].isNullOrEmpty() -> PositionState.NotRead
                    offline -> failed(before)
                    before is PositionState.Has -> before
                    else -> PositionState.Loading
                }
            },
            offline,
        )
        if (offline) return
        val states = coroutineScope {
            readers.map { reader -> async { reader.app to stateOf(reader, accounts[reader.family].orEmpty(), earlier[reader.app]) } }.awaitAll()
        }
        if (call == latest) mutable.value = Positions(states.toMap())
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
        }
    }

    /** Earlier figures stay, marked. An earlier "nothing found" does not: a failed read never says that nothing is held. */
    private fun failed(before: PositionState?): PositionState = (before as? PositionState.Has)?.copy(readAgainFailed = true) ?: PositionState.Failed
}
