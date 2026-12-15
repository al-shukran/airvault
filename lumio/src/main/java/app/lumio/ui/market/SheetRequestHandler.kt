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
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext

/** [SiteSignFlow.drops] as it was when a page's message arrived, so that a drop after it ends the request of that message. */
internal class Arrival(val drops: Int) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Arrival>
}

/**
 * Puts a connect request on screen: [pending] is the request the Connect sheet shows, and the sheet answers it with [connect] or [decline]. A request
 * that is cancelled, as the app lock does, leaves the screen. A request about a network goes to [networks]. A signing request goes through [signing]
 * when [job] reads it; one that gets no job is unsupported and never reaches Lensly. One request is open at a time.
 */
class SheetRequestHandler(
    private val signing: SiteSignFlow = SiteSignFlow { false },
    private val job: suspend (SiteRequest) -> SiteSignJob? = { null },
) : SiteRequestHandler {
    var pending: SiteRequest.Connect? by mutableStateOf(null)
        private set

    private var answer: CompletableDeferred<SiteAnswer>? = null

    val networks = NetworkRequests()

    override suspend fun handle(request: SiteRequest): SiteAnswer {
        if (request is SiteRequest.Signing || request is SiteRequest.SolanaMessage) {
            val drops = currentCoroutineContext()[Arrival]?.drops ?: signing.drops
            val reading = job(request) ?: return SiteAnswer.Unsupported
            if (signing.drops != drops) return SiteAnswer.Rejected
            if (answer != null || networks.pending != null) throw PageProvider.alreadyOpen()
            return signing.handOff(reading)
        }
        if (request is SiteRequest.SwitchNetwork || request is SiteRequest.UnknownNetwork) {
            if (answer != null || signing.open != null) throw PageProvider.alreadyOpen()
            return networks.handle(request)
        }
        if (request !is SiteRequest.Connect) return SiteAnswer.Unsupported
        // One request at a time: a second one never takes the first one's place, and its page is told that one is open.
        if (answer != null || networks.pending != null || signing.open != null) throw PageProvider.alreadyOpen()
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

    fun connect(address: String) {
        answer?.complete(SiteAnswer.Connected(address))
    }

    fun decline() {
        answer?.complete(SiteAnswer.Rejected)
    }
}
