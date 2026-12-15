package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteRequest
import app.lumio.market.provider.SiteRequestHandler
import app.lumio.market.sign.SiteSend
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SiteSignJob
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** [SiteSignFlow.drops] as it was when a page's message arrived, so that a drop after it ends the request of that message. */
internal class Arrival(val drops: Int) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Arrival>
}

/**
 * Puts a connect request on screen: [pending] is the request the Connect sheet shows, and the sheet answers it with [connect] or [decline]. A request
 * that is cancelled, as the app lock does, leaves the screen. A request about a network goes to [networks]. A signing request goes through [signing]
 * when [job] reads it; one that gets no job is unsupported and never reaches Lensly. One request is open at a time, also while [job] reads one.
 */
class SheetRequestHandler(
    private val signing: SiteSignFlow = SiteSignFlow { false },
    private val sends: SiteSend? = null,
    private val job: suspend (SiteRequest) -> SiteSignJob? = { null },
) : SiteRequestHandler {
    var pending: SiteRequest.Connect? by mutableStateOf(null)
        private set

    private var answer: CompletableDeferred<SiteAnswer>? = null

    /** The signing request that [job] is reading, or null. */
    private var reading: Deferred<SiteSignJob?>? = null

    val networks = NetworkRequests()

    override suspend fun handle(request: SiteRequest): SiteAnswer {
        if (request is SiteRequest.Signing || request is SiteRequest.SolanaMessage) {
            val dropsBefore = currentCoroutineContext()[Arrival]?.drops ?: signing.drops
            // A page dropped before the read gets none: a read can put a refusal on screen.
            if (signing.drops != dropsBefore) return SiteAnswer.Rejected
            if (answer != null || networks.pending != null || signing.open != null || reading != null || sends?.sending != null) {
                throw PageProvider.alreadyOpen()
            }
            val read = try {
                // Undispatched: a job that does not wait opens its hand-off at once.
                coroutineScope { async(start = CoroutineStart.UNDISPATCHED) { job(request) }.also { reading = it }.await() }
            } catch (e: CancellationException) {
                // A request that is dropped while it is read was given nothing, so it reads as a rejected one.
                currentCoroutineContext().ensureActive()
                return SiteAnswer.Rejected
            } finally {
                reading = null
            }
            // Also when the read had already ended as the drop ran.
            if (signing.drops != dropsBefore) return SiteAnswer.Rejected
            val signingJob = read ?: return SiteAnswer.Unsupported
            sends?.closeSent()
            val signed = signing.handOff(signingJob)
            val send = signingJob.send
            if (send == null || signed !is SiteAnswer.Signed) return signed
            // The site asked Lumio to send, so what became of the send is said, not that the site has a signature.
            signing.closeSigned()
            return checkNotNull(sends).send(signingJob.origin.shown, send)
        }
        if (request is SiteRequest.SwitchNetwork || request is SiteRequest.UnknownNetwork) {
            if (answer != null || signing.open != null || reading != null || sends?.sending != null) throw PageProvider.alreadyOpen()
            return networks.handle(request)
        }
        if (request !is SiteRequest.Connect) return SiteAnswer.Unsupported
        // One request at a time: a second one never takes the first one's place, and its page is told that one is open.
        if (answer != null || networks.pending != null || signing.open != null || reading != null || sends?.sending != null) {
            throw PageProvider.alreadyOpen()
        }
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

    /** Drops the signing request that is open or being read, as another document in the view does. */
    fun drop() {
        signing.drop()
        reading?.cancel()
    }

    fun connect(address: String) {
        answer?.complete(SiteAnswer.Connected(address))
    }

    fun decline() {
        answer?.complete(SiteAnswer.Rejected)
    }
}
