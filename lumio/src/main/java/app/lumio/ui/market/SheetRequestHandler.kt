package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteRequest
import app.lumio.market.provider.SiteRequestHandler
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SiteSignJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Puts a connect request on screen: [pending] is the request the Connect sheet shows, and the sheet answers it with [connect] or [decline]. A request
 * that is cancelled, as the app lock does, leaves the screen. A request about a network goes to [networks]. A Solana transaction goes to [solana].
 * Another signing request goes through [signing] when [job] reads it; one that gets no job is unsupported and never reaches Lensly. One request is
 * open at a time, also while one is read.
 */
internal class SheetRequestHandler(
    private val signing: SiteSignFlow = SiteSignFlow { false },
    private val solana: SolanaSiteSigning? = null,
    private val job: suspend (SiteRequest.Signing) -> SiteSignJob? = { null },
) : SiteRequestHandler {
    var pending: SiteRequest.Connect? by mutableStateOf(null)
        private set

    private var answer: CompletableDeferred<SiteAnswer>? = null

    /** The signing request that is being read, or null. */
    private var reading: Deferred<*>? = null

    /** How many times [drop] ran: a request that was read before a drop opens no sheet after it, also when its read had already ended. */
    private var drops = 0

    val networks = NetworkRequests()

    override suspend fun handle(request: SiteRequest): SiteAnswer {
        // A Solana refusal and the page of a send are open requests too.
        if (solana?.busy == true) throw PageProvider.alreadyOpen()
        if (request is SiteRequest.SignSolanaTransaction) {
            val solana = solana ?: return SiteAnswer.Unsupported
            requireNoneOpen()
            val read = readUnlessDropped { solana.read(request) } ?: return SiteAnswer.Rejected
            return solana.handOff(request, read.value)
        }
        if (request is SiteRequest.Signing) {
            requireNoneOpen()
            val read = readUnlessDropped { job(request) } ?: return SiteAnswer.Rejected
            return signing.handOff(read.value ?: return SiteAnswer.Unsupported)
        }
        if (request is SiteRequest.SwitchNetwork || request is SiteRequest.UnknownNetwork) {
            if (answer != null || signing.open != null || reading != null) throw PageProvider.alreadyOpen()
            return networks.handle(request)
        }
        if (request !is SiteRequest.Connect) return SiteAnswer.Unsupported
        // One request at a time: a second one never takes the first one's place, and its page is told that one is open.
        if (answer != null || networks.pending != null || signing.open != null || reading != null) throw PageProvider.alreadyOpen()
        val waiting = CompletableDeferred<SiteAnswer>()
        answer = waiting
        pending = request
        try {
            return waiting.await()
        } finally {
            answer = null
            pending = null
        }
    }

    private fun requireNoneOpen() {
        if (answer != null || networks.pending != null || signing.open != null || reading != null) throw PageProvider.alreadyOpen()
    }

    private class Read<T>(val value: T)

    /** What [read] gives, or null when the request was dropped while it was read or as its read ended. */
    private suspend fun <T> readUnlessDropped(read: suspend () -> T): Read<T>? {
        val dropsBefore = drops
        val value = try {
            // Undispatched: a read that does not wait opens its hand-off at once.
            coroutineScope { async(start = CoroutineStart.UNDISPATCHED) { read() }.also { reading = it }.await() }
        } catch (e: CancellationException) {
            // A request that is dropped while it is read was given nothing, so it reads as a rejected one.
            currentCoroutineContext().ensureActive()
            return null
        } finally {
            reading = null
        }
        return if (drops == dropsBefore) Read(value) else null
    }

    /** Drops the signing request that is being read, as another document in the view does. */
    fun drop() {
        drops++
        reading?.cancel()
    }

    fun connect(address: String) {
        answer?.complete(SiteAnswer.Connected(address))
    }

    fun decline() {
        answer?.complete(SiteAnswer.Rejected)
    }
}
