package app.lumio.market.sign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import com.sparrowwallet.hummingbird.UR
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * One request of a site, ready to be signed. The reader of its sheet builds it from the bytes received, never from page text. A request Lumio does
 * not support or cannot read gets no job, so it never reaches Lensly.
 */
class SiteSignJob(
    val origin: SiteOrigin,
    /** What Lensly is asked to sign, or null for a request that is refused: its sheet says why, and nothing of it reaches Lensly. */
    val request: LenslyRequest?,
    /** What the site gets for the verified signature. */
    val answer: (signature: ByteArray) -> SiteAnswer,
    /** The send of the signed transaction, when the site asked Lumio to send it: its result answers the site instead of [answer]'s. */
    val send: SiteBroadcast? = null,
    /** The sheet that shows the request, with its two answers. Null for a request that has none, such as the timing request. */
    val sheet: (@Composable (show: () -> Unit, refuse: () -> Unit) -> Unit)? = null,
)

/** The page of an open request. */
enum class SignPage { SHEET, SHOW, SCAN }

/**
 * The hand-off of one request to Lensly and back: its sheet, the code Lensly scans, the scan of the reply and its checks. [sign] suspends until the
 * request ends. Call everything on one thread.
 *
 * A reply reaches the site only when it answers this request, verifies for the account over the request's bytes and, for a Solana transaction that
 * names a blockhash, is still in time by [blockhashValid].
 */
class SiteSignFlow(private val blockhashValid: suspend (ByteArray) -> Boolean) {
    class Open(val job: SiteSignJob, val requestId: ByteArray, parts: List<String>) {
        var parts: List<String> = parts
            internal set
        internal val signature = CompletableDeferred<ByteArray?>()
    }

    /** The open request, or null. */
    var open: Open? by mutableStateOf(null)
        private set

    var page: SignPage by mutableStateOf(SignPage.SHEET)
        private set

    /** Why the last reply was not taken, for the scan page. */
    var notice: String? by mutableStateOf(null)
        private set

    /** The host that was last given a signature, until the person closes that line. */
    var signedFor: String? by mutableStateOf(null)
        private set

    /** The host whose request ran out of time, until the person closes that page. */
    var expiredFor: String? by mutableStateOf(null)
        private set

    /** How often [drop] was called, so a request whose page is dropped before it is read does not open. */
    var drops = 0
        private set

    private var checking = false

    /**
     * Asks for the signature of [job] and returns the site's answer: rejected when the person refuses or cancels, and when the request is dropped, as
     * the app lock does. @throws ProviderFailure when a request is already open or the time limit ran out.
     */
    suspend fun handOff(job: SiteSignJob): SiteAnswer {
        if (open != null) throw ProviderFailure(PageProvider.PENDING, "A request is already open.")
        val requestId = ByteArray(REQUEST_ID_BYTES).also(SecureRandom()::nextBytes)
        val request = Open(job, requestId, job.request?.parts(requestId).orEmpty())
        notice = null
        signedFor = null
        expiredFor = null
        page = if (job.sheet != null) SignPage.SHEET else SignPage.SHOW
        open = request
        try {
            val signature = request.signature.await() ?: return SiteAnswer.Rejected
            val answer = job.answer(signature)
            signedFor = job.origin.shown
            return answer
        } catch (e: CancellationException) {
            // The site was given nothing, so a dropped request reads as a rejected one.
            return SiteAnswer.Rejected
        } finally {
            if (open === request) open = null
        }
    }

    /** "Show to Lensly" on the sheet. */
    fun show() {
        val request = open?.takeIf { page == SignPage.SHEET } ?: return
        val lensly = request.job.request ?: return
        // The sheet can change what is signed, as an edited amount does.
        request.parts = lensly.parts(request.requestId)
        page = SignPage.SHOW
    }

    /** "Next: Scan Lensly's Reply". */
    fun scan() {
        if (page != SignPage.SHOW) return
        notice = null
        page = SignPage.SCAN
    }

    /** One step back: from the scan to the code, from the code to the sheet, and from the sheet out of the request. */
    fun back() {
        when (page) {
            SignPage.SCAN -> page = SignPage.SHOW
            SignPage.SHOW -> if (open?.job?.sheet != null) page = SignPage.SHEET else cancel()
            SignPage.SHEET -> cancel()
        }
    }

    /** The page that asked is gone: the open request ends, and one that arrived before this and is still being read does not open. */
    fun drop() {
        drops++
        cancel()
    }

    /** Refuse and Cancel Request, on the open request only. */
    fun cancel() {
        val request = open ?: return
        open = null
        request.signature.complete(null)
    }

    /** Checks Lensly's reply. A reply that is not taken leaves the scan page with [notice]. */
    suspend fun reply(ur: UR) {
        val request = open?.takeIf { page == SignPage.SCAN && !checking } ?: return
        val lensly = request.job.request ?: return
        val signature = try {
            lensly.signature(request.requestId, ur)
        } catch (e: IllegalArgumentException) {
            notice = e.message
            return
        }
        val blockhash = (lensly as? LenslyRequest.Solana)?.expiringBlockhash
        if (blockhash != null) {
            val valid = inTime(blockhash)
            // Back or Cancel Request while the time limit was checked drop this reply.
            if (open !== request || page != SignPage.SCAN) return
            if (valid == null) {
                notice = TIME_NOT_CHECKED
                return
            }
            if (!valid) {
                open = null
                expiredFor = request.job.origin.shown
                request.signature.completeExceptionally(ProviderFailure(PageProvider.INTERNAL, "The transaction expired before it was signed."))
                return
            }
        }
        open = null
        request.signature.complete(signature)
    }

    /** Whether [blockhash] is still accepted, or null when that could not be read. */
    private suspend fun inTime(blockhash: ByteArray): Boolean? {
        checking = true
        return try {
            blockhashValid(blockhash)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            checking = false
        }
    }

    fun closeSigned() {
        signedFor = null
    }

    fun closeExpired() {
        expiredFor = null
    }

    private companion object {
        const val REQUEST_ID_BYTES = 16
        const val TIME_NOT_CHECKED = "Lumio could not check the time limit. Scan the reply again."
    }
}
