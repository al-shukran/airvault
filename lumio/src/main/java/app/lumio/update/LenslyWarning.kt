package app.lumio.update

import app.lensly.app.export.PairingPayload
import app.lensly.core.registry.update.TrustedKey
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import app.lumio.pair.PairedWallet
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val SECOND_AFTER_MS = 3 * DAY_MS
private const val THIRD_AFTER_MS = 4 * DAY_MS

/** A paired wallet as the warning sees it: the version its pairing carried, or null when it carried none. */
internal data class LenslyPairing(val id: String, val name: String, val version: LenslyVersion?)

/** The wallet as the warning sees it. */
internal fun PairedWallet.lenslyPairing() = LenslyPairing(id, name, LenslyVersion.parse(lenslyVersion))

/** The version of the Lensly that wrote the pairing code, or null when the code carries none. */
internal fun PairingPayload.sentVersion(): LenslyVersion? = LenslyVersion.parse(lenslyVersion)

/** What the owner sees of the warning. */
internal enum class WarningStage { NONE, FIRST, SECOND, GATE, KEPT }

/**
 * The warning as the screens show it: its [stage], the [wallets] that are paired, the [affected] ones, and the [safe] version of the last verified file,
 * null when no file was verified or none of its fixes counts.
 */
internal data class WarningView(
    val stage: WarningStage = WarningStage.NONE,
    val wallets: List<LenslyPairing> = emptyList(),
    val affected: List<LenslyPairing> = emptyList(),
    val safe: LenslyVersion? = null,
)

/**
 * What is kept of the warning from one visit to the next. [level] is 0 while no warning runs. [sinceMs] is when level 1 began and [secondMs] when
 * level 2 first showed. [kept] is the safe version that the owner typed KEEP for: only a later one warns again.
 */
@Serializable
internal data class WarningState(
    val sequence: Long = 0,
    val safe: String? = null,
    val level: Int = 0,
    val sinceMs: Long = 0,
    val secondMs: Long = 0,
    val dismissed: Boolean = false,
    val kept: String? = null,
) {
    val safeVersion: LenslyVersion? get() = LenslyVersion.parse(safe)

    /** The wallets of [wallets] whose pairing carried a version below the safe one, or none. */
    fun affected(wallets: List<LenslyPairing>): List<LenslyPairing> {
        val safe = safeVersion ?: return emptyList()
        return wallets.filter { it.version == null || it.version < safe }
    }

    private val keptForSafe: Boolean get() = safeVersion.let { safe -> safe != null && LenslyVersion.parse(kept)?.let { it >= safe } == true }

    /**
     * The state at [nowMs] with [wallets] paired. The level rises by one at most, and only [atOpen], as a visit starts, so nothing changes under the
     * owner's hands. Level 2 is due 3 days after level 1 began, and level 3 is due 4 days after level 2 first showed. A clock that was turned back
     * starts the wait again rather than making it longer.
     */
    fun at(nowMs: Long, wallets: List<LenslyPairing>, atOpen: Boolean): WarningState {
        val since = minOf(sinceMs, nowMs)
        val second = minOf(secondMs, nowMs)
        return when {
            affected(wallets).isEmpty() || keptForSafe -> copy(level = 0, sinceMs = 0, secondMs = 0, dismissed = false)
            level == 0 -> copy(level = 1, sinceMs = nowMs)
            atOpen && level == 1 && nowMs - since >= SECOND_AFTER_MS -> copy(level = 2, sinceMs = since, secondMs = nowMs, dismissed = false)
            atOpen && level == 2 && nowMs - second >= THIRD_AFTER_MS -> copy(level = 3, sinceMs = since, secondMs = second, dismissed = false)
            else -> copy(sinceMs = since, secondMs = second)
        }
    }

    fun view(wallets: List<LenslyPairing>): WarningView {
        val affected = affected(wallets)
        val stage = when {
            affected.isEmpty() -> WarningStage.NONE
            keptForSafe -> WarningStage.KEPT
            level == 3 -> WarningStage.GATE
            dismissed -> WarningStage.NONE
            level == 1 -> WarningStage.FIRST
            level == 2 -> WarningStage.SECOND
            else -> WarningStage.NONE
        }
        return WarningView(stage, wallets, affected, safeVersion)
    }
}

/**
 * The out-of-date Lensly warning of one open vault. Its state is a last-known entry of the vault's sealed cache, as the connected sites are, so nothing of
 * it is outside the vault. With no trusted key in [keys] nothing is read or fetched, and nothing shows. [wallets] reads the paired wallets, and [fetch]
 * the bytes of the published file.
 */
internal class LenslyWarning(
    private val cache: Cache,
    private val keys: List<TrustedKey>,
    private val now: () -> Long,
    private val wallets: suspend () -> List<LenslyPairing>,
    private val fetch: suspend () -> ByteArray,
) {
    private val views = MutableStateFlow(if (keys.isEmpty()) WarningView() else null)

    /** What shows now, or null until [open] has read the state. */
    val view: StateFlow<WarningView?> = views.asStateFlow()

    private val changes = Mutex()
    private var state = WarningState()
    private val unannounced = AtomicBoolean(true)

    /** True for the first card of the visit only, which is the one that is read out and moves in. */
    fun announce(): Boolean = unannounced.getAndSet(false)

    /** Starts a visit: shows what is due, then asks for the published file once. A file that does not come or does not verify changes nothing. */
    suspend fun open() {
        if (keys.isEmpty()) return
        changes.withLock {
            state = attempt { cache.get(CachePolicy.LastKnown, KEY)?.value?.let { json.decodeFromString(WarningState.serializer(), it.decodeToString()) } } ?: WarningState()
            settle(state, atOpen = true)
        }
        val file = attempt { SafeVersionFile.read(fetch(), keys) } ?: return
        changes.withLock {
            // An older file that is served again must not take a fix back.
            if (file.sequence >= state.sequence) settle(state.copy(sequence = file.sequence, safe = file.safe?.toString()), atOpen = false)
        }
    }

    /** Reads the paired wallets again, after one was saved or deleted. */
    suspend fun refresh() = change { it }

    /** Puts the card away until the next warning is due. */
    suspend fun dismiss() = change { it.copy(dismissed = true) }

    /** The owner typed KEEP: this fix warns no more, and the banner stays. */
    suspend fun keep() = change { it.copy(kept = it.safe) }

    private suspend fun change(transform: (WarningState) -> WarningState) = changes.withLock {
        // Before the visit has started there is nothing to change, and the start reads the wallets itself.
        if (keys.isNotEmpty() && views.value != null) settle(transform(state), atOpen = false)
    }

    /** Shows what [from] comes to with the wallets of now, and keeps it. A failed read of the wallets leaves the count as it was. */
    private suspend fun settle(from: WarningState, atOpen: Boolean) {
        val paired = attempt { wallets() }
        val next = if (paired == null) from else from.at(now(), paired, atOpen)
        val changed = next != state
        state = next
        views.value = next.view(paired ?: views.value?.wallets.orEmpty())
        // The choice holds for this visit even when it cannot be kept.
        if (changed) attempt { cache.put(CachePolicy.LastKnown, KEY, json.encodeToString(WarningState.serializer(), next).encodeToByteArray()) }
    }

    /** The result of [block], or null when it fails: a warning never stops the wallet from opening. */
    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val KEY = "lensly-update"
        val json = Json { ignoreUnknownKeys = true }
    }
}
