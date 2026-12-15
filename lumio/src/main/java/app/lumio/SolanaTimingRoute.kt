package app.lumio

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.sign.LARGEST_TRANSACTION_BYTES
import app.lumio.market.sign.LUMIO_ORIGIN
import app.lumio.market.sign.LenslyRequest
import app.lumio.market.sign.NORMAL_TRANSACTION_BYTES
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.timingMessage
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.ui.market.SiteSignPages
import app.lumio.ui.market.SolanaTimingScreen
import app.lensly.core.vault.VaultSessionClosed
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull

/** The origin of a timing request, which no page asked for. */
private val TIMING = checkNotNull(SiteOrigin.of("https://timing.invalid"))

/**
 * The debug-only timing of the two scans of a Solana request: a request for the first Solana account of the current wallet goes through the hand-off
 * of a site's request. Nothing is read from a network or sent, so there is no time limit to check.
 */
@Composable
internal fun SolanaTimingRoute(selection: NetworkSelection, backLabel: String, onBack: () -> Unit, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val vault = app.lumioVault()
    val wallet by produceState<PairedWallet?>(initialValue = null, vault) {
        if (vault == null) return@produceState
        try {
            value = withContext(Dispatchers.IO) { PairedWallets.list(vault.session).active(selection) { it.id } }
        } catch (e: VaultSessionClosed) {
            // The lock took the vault while the wallet was read: the screen is leaving.
        }
    }
    val flow = remember { SiteSignFlow { true } }
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    fun start(bytes: Int) {
        val held = wallet ?: return
        val key = held.solana.firstOrNull() ?: return
        val request = LenslyRequest.Solana(0, key, held.fingerprint, timingMessage(key, bytes), LUMIO_ORIGIN)
        result = null
        scope.launch {
            val started = SystemClock.elapsedRealtime()
            if (flow.handOff(SiteSignJob(TIMING, request, answer = { SiteAnswer.Signed(JsonNull) })) is SiteAnswer.Signed) {
                val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
                result = String.format(Locale.US, "Reply checked %.1f s after the code was shown.", seconds)
            }
        }
    }
    SolanaTimingScreen(
        ready = wallet?.solana?.isNotEmpty() == true,
        result = result,
        onNormal = { start(NORMAL_TRANSACTION_BYTES) },
        onLargest = { start(LARGEST_TRANSACTION_BYTES) },
        backLabel = backLabel,
        onBack = onBack,
        onLock = onLock,
    )
    SiteSignPages(flow, onLock)
}
