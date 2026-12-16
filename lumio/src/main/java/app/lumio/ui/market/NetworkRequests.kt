package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteRequest
import kotlinx.coroutines.CompletableDeferred

/**
 * Puts a request about a site's network on screen: [pending] is a [SiteRequest.SwitchNetwork] or a [SiteRequest.UnknownNetwork], and its sheet
 * answers it with [switch] or [stay]. A request that is cancelled, as the app lock does, leaves the screen.
 */
class NetworkRequests {
    var pending: SiteRequest? by mutableStateOf(null)
        private set

    private var answer: CompletableDeferred<SiteAnswer>? = null

    suspend fun handle(request: SiteRequest): SiteAnswer {
        if (answer != null) throw PageProvider.alreadyOpen()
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

    fun switch() {
        if (pending is SiteRequest.SwitchNetwork) answer?.complete(SiteAnswer.Switched)
    }

    /** The answer of every other way out of the sheet. */
    fun stay() {
        answer?.complete(SiteAnswer.Rejected)
    }
}
