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
import kotlinx.coroutines.CompletableDeferred

/**
 * Puts a connect request on screen: [pending] is the request the Connect sheet shows, and the sheet answers it with [connect] or [decline]. A request
 * that is cancelled, as the app lock does, leaves the screen. A request about a network goes to [networks]. A Solana transaction goes to [solana].
 * Another signing request goes through [signing] when [job] reads it; one that gets no job is unsupported and never reaches Lensly. One request is
 * open at a time.
 */
internal class SheetRequestHandler(
    private val signing: SiteSignFlow = SiteSignFlow { false },
    private val solana: SolanaSiteSigning? = null,
    private val job: (SiteRequest.Signing) -> SiteSignJob? = { null },
) : SiteRequestHandler {
    var pending: SiteRequest.Connect? by mutableStateOf(null)
        private set

    private var answer: CompletableDeferred<SiteAnswer>? = null

    val networks = NetworkRequests()

    override suspend fun handle(request: SiteRequest): SiteAnswer {
        if (request is SiteRequest.SignSolanaTransaction) {
            if (answer != null || networks.pending != null || signing.open != null) throw PageProvider.alreadyOpen()
            return solana?.handle(request) ?: SiteAnswer.Unsupported
        }
        // A Solana refusal and the page of a send are open requests too.
        if (solana?.busy == true) throw PageProvider.alreadyOpen()
        if (request is SiteRequest.Signing) {
            val reading = job(request) ?: return SiteAnswer.Unsupported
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
