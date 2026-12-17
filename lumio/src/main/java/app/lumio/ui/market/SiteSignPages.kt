package app.lumio.ui.market

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.market.BrowserVisit
import app.lumio.market.sign.LenslyRequest
import app.lumio.market.sign.SignPage
import app.lumio.market.sign.SiteSignFlow
import app.lumio.scan.rememberScanPump
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.CountsAsOpenSheet
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.SendHeading
import app.lumio.ui.send.SendPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.TransferMark
import kotlinx.coroutines.launch

/** The three steps of a site's request: the sheet, the signing on Lensly, which the code and the scan of the reply are both part of, and the result. */
private const val STEPS = 3
private const val SIGN_STEP = 1

internal const val SOLANA_TIME_LIMIT = "Solana: scan back within about a minute."

private const val CODE_REFUSED = "That code could not be used. Scan the signature again."

/**
 * The hand-off of a request of the site in [visit], over its page. A request is rejected when the person opens a held link or the view shows another
 * site than the one that asked, and when this leaves the screen, as the app lock makes it. The pages wait behind the Leave sheet while that is open.
 */
@Composable
internal fun SiteSignOverlay(flow: SiteSignFlow, visit: BrowserVisit, onLock: () -> Unit) {
    val host = flow.open?.job?.origin?.shown
    LaunchedEffect(host, visit.host) {
        if (host != null && host != visit.host) flow.drop()
    }
    LaunchedEffect(visit.opened) {
        if (visit.opened > 0) flow.drop()
    }
    DisposableEffect(flow) { onDispose { flow.drop() } }
    if (visit.leaving == null) SiteSignPages(flow, onLock)
}

/** The page [flow] is on: the request's sheet, the code for Lensly, the scan of the reply, or the page of a request that ran out of time. */
@Composable
internal fun SiteSignPages(flow: SiteSignFlow, onLock: () -> Unit) {
    flow.expiredFor?.let { host ->
        Cover { RequestExpiredPage(host, onDone = flow::closeExpired, onLock = onLock) }
        return
    }
    val open = flow.open ?: return
    when (flow.page) {
        SignPage.SHEET -> open.job.sheet?.invoke(flow::show, flow::cancel)
        SignPage.SHOW -> Cover {
            BackHandler(onBack = flow::back)
            SiteShowPage(
                parts = open.parts,
                expires = (open.job.request as? LenslyRequest.Solana)?.expiringBlockhash != null,
                onNext = flow::scan,
                onCancel = flow::cancel,
                onBack = flow::back,
                onLock = onLock,
            )
        }
        SignPage.SCAN -> Cover {
            BackHandler(onBack = flow::back)
            ReplyScan(flow, onLock)
        }
    }
}

/** A page of the hand-off or of a send covers the site's page, which stays alive under it to take the answer, and takes every touch. */
@Composable
internal fun Cover(content: @Composable () -> Unit) {
    // The browser hides its page from accessibility while the cover is up, as it does under a sheet (#4239).
    CountsAsOpenSheet()
    Surface(modifier = Modifier.fillMaxSize(), color = LocalClearAirPalette.current.background, content = content)
}

/** Show This to Lensly for a site's request. [expires] adds the time limit of a Solana transaction, which one from a durable nonce has none of. */
@Composable
internal fun SiteShowPage(parts: List<String>, expires: Boolean, onNext: () -> Unit, onCancel: () -> Unit, onBack: () -> Unit, onLock: () -> Unit) {
    SendShowPage(
        parts = parts,
        onNext = onNext,
        onCancel = onCancel,
        backLabel = "Back",
        offline = null,
        onBack = onBack,
        onLock = onLock,
        step = SIGN_STEP,
        steps = STEPS,
        leaveLabel = "Cancel Request",
        timeLimit = SOLANA_TIME_LIMIT.takeIf { expires },
        compact = compact(),
    )
}

/** Show and Scan are drawn smaller at a large font, so that the code and the words under the camera show without a scroll (#3889). */
@Composable
private fun compact(): Boolean = LocalDensity.current.fontScale >= STACK_FONT_SCALE

/** The scan of Lensly's reply to a site's request. */
@Composable
internal fun SiteScanPage(
    reading: ReplyReading?,
    notice: String?,
    onText: (String) -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onStartAgain: (() -> Unit)? = null,
) {
    SignatureScanScreen(
        reading = reading,
        notice = notice,
        onText = onText,
        onBack = onBack,
        onCancel = onBack,
        backLabel = "Back",
        onLock = onLock,
        body = "Lumio reads the reply on its own. There is nothing else to tap.",
        step = SIGN_STEP,
        steps = STEPS,
        leaveLabel = "Go Back",
        onStartAgain = onStartAgain,
        compact = compact(),
    )
}

/** Reads the frames of the reply and hands the whole code to [flow]. */
@Composable
private fun ReplyScan(flow: SiteSignFlow, onLock: () -> Unit) {
    val pump = rememberScanPump()
    val scope = rememberCoroutineScope()
    var scan by remember { mutableStateOf(SignatureScan()) }
    var reading by remember { mutableStateOf<ReplyReading?>(null) }
    var scanNotPart by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf(false) }

    fun scanAgain() {
        scan = SignatureScan()
        reading = null
        scanNotPart = false
    }

    SiteScanPage(
        reading = reading,
        notice = CODE_REFUSED.takeIf { refused } ?: flow.notice,
        onText = { text ->
            val owner = scan
            pump.submit(text, isCurrent = { scan === owner }, decode = { owner.onText(it) }) { result ->
                if (result != SignatureStep.Ignored) scanNotPart = result == SignatureStep.NotPart
                if (result != SignatureStep.Ignored) refused = result == SignatureStep.Refused
                when (result) {
                    is SignatureStep.Reading -> reading = ReplyReading(result.received, result.expected)
                    is SignatureStep.Complete -> scope.launch {
                        flow.reply(result.ur)
                        scanAgain()
                    }
                    SignatureStep.Refused -> scanAgain()
                    SignatureStep.NotPart, SignatureStep.Ignored -> Unit
                }
            }
        },
        onBack = flow::back,
        onLock = onLock,
        onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
    )
}

/** A Solana request whose reply came too late: the site got an error and no signature. */
@Composable
internal fun RequestExpiredPage(host: String, onDone: () -> Unit, onLock: () -> Unit) {
    val palette = LocalClearAirPalette.current
    BackHandler(onBack = onDone)
    SendPage(
        title = "",
        backLabel = "Close",
        offline = null,
        close = true,
        onBack = onDone,
        onLock = onLock,
        bottomAction = { ClearAirPrimaryButton(text = "Back to $host".breakableHost(), spoken = "Back to $host", onClick = onDone) },
    ) {
        TransferMark(arrived = false, glyph = ClearAirGlyph.CLOCK, size = 66.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs).align(Alignment.CenterHorizontally))
        SendHeading(text = "This Request Expired", top = 18.dp, bottom = 0.dp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Text(
            text = "Solana accepts a transaction for about a minute. Lensly's reply came back too late, so Lumio did not give $host the signature.",
            style = ClearAirType.body,
            color = palette.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )
        Text(
            text = "Start the swap again on $host. Keep Lensly unlocked and close by.",
            style = ClearAirType.body,
            color = palette.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
        )
    }
}
