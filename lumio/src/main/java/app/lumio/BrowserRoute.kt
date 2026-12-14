package app.lumio

import android.view.View
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import app.lumio.market.BrowserVisit
import app.lumio.market.hostOf
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.back
import app.lumio.ui.market.browse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The in-app browser on [url]. [listed] says that its host is in Lumio's list. No other host counts as listed here. The web view is made only after
 * the website data of an earlier vault is gone, so while that is not certain the page stays empty.
 */
@Composable
internal fun BrowserRoute(
    url: String,
    listed: Boolean,
    solana: Boolean,
    onClose: () -> Unit,
    onLock: () -> Unit,
    ready: Boolean = websiteDataReady(),
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val start = hostOf(url)
    if (start == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val visit = remember(url) { BrowserVisit(url) { listed && it == start } }
    var web by remember { mutableStateOf<WebView?>(null) }
    // Back goes back in the site's history, then closes. The Leave sheet takes it first while it is open.
    BackHandler { if (web?.back(visit) != true) onClose() }
    BrowserScreen(
        visit = visit,
        network = if (solana) "Solana" else "Ethereum",
        networkIcon = if (solana) AssetIconSpec.Solana else AssetIconSpec.Chain(app.registry.network(1L)),
        onClose = onClose,
        onLock = onLock,
        onOpenLink = { web?.loadUrl(it) },
    ) { modifier ->
        if (ready) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        browse(visit, onGone = onClose)
                        web = this
                        loadUrl(visit.startUrl)
                    }
                },
                modifier = modifier,
                // The engine's own error page is neither shown nor read out under Lumio's.
                update = { it.visibility = if (visit.failed == null) View.VISIBLE else View.INVISIBLE },
                onRelease = {
                    web = null
                    it.destroy()
                },
            )
        } else {
            Box(modifier)
        }
    }
}

/** True once the website data of an earlier vault is gone, so a web view may open over what is left. */
@Composable
private fun websiteDataReady(): Boolean {
    val app = LocalContext.current.applicationContext as LumioApp
    val vault = app.lumioVault()
    val ready by produceState(initialValue = false, vault) {
        if (vault != null) value = withContext(Dispatchers.IO) { app.openWebsiteData(vault) }
    }
    return ready
}

/** Closes the browser onto the screen it was opened from, as that screen was left. A second tap while it leaves does not close that screen too. */
internal fun NavController.closeBrowser() {
    popBackStack(LumioRoute.BROWSER, inclusive = true)
}
