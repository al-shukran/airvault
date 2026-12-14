package app.lumio.ui.market

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.lumio.market.BrowserVisit
import app.lumio.market.ListedOrigins
import app.lumio.market.MarketApps
import app.lumio.market.MarketChainFamily
import app.lumio.market.provider.SiteAccount

/** The discs of the two marks that vanish on the raised disc, in both themes. */
private val DISC_OF_MARK = mapOf("app.aave.com" to Color(0xFFFBF6EC), "app.hyperliquid.xyz" to Color(0xFF151317))

/**
 * The Connect sheet of [session]'s open request. The request is declined when the person opens a held link or the view shows another site than the
 * one that asked, and the sheet waits behind the Leave sheet while that one is open.
 */
@Composable
internal fun SiteConnectSheet(session: SiteSession, visit: BrowserVisit) {
    val host = session.requests.pending?.origin?.shown
    val accounts = host?.let { session.walletOf(ListedOrigins.familyOf(it)) }?.accounts.orEmpty()
    // The last request is kept, so the sheet keeps its words while it slides away.
    val last = remember { arrayOfNulls<Pair<String, List<SiteAccount>>>(1) }
    if (host != null && accounts.isNotEmpty()) last[0] = host to accounts
    LaunchedEffect(host, visit.host) {
        if (host != null && host != visit.host) session.requests.decline()
    }
    // Open leaves the site that asked, also while the next page is still loading or never loads.
    LaunchedEffect(visit.opened) {
        if (visit.opened > 0) session.requests.decline()
    }
    val (name, listedAccounts) = last[0] ?: ("" to emptyList())
    val listed = visit.isListed(name)
    val family = ListedOrigins.familyOf(name)
    ConnectSheet(
        visible = host == visit.host && accounts.isNotEmpty() && visit.leaving == null,
        host = name,
        network = family.siteNetwork,
        accounts = listedAccounts,
        listed = listed,
        onConnect = session.requests::connect,
        onDecline = session.requests::decline,
        mark = if (listed) markOf(name, family) else null,
    )
}

internal const val CONNECT_MARK_TAG = "connect-app-mark"

/** The logo of the app of [family] on [host], or null when the marketplace has none. */
internal fun markOf(host: String, family: MarketChainFamily = MarketChainFamily.ETHEREUM): (@Composable () -> Unit)? {
    val logo = MarketApps.ALL.firstOrNull { it.domain == host && it.chainFamily == family }?.logo ?: return null
    return {
        val disc = Modifier.fillMaxSize().background(DISC_OF_MARK[host] ?: Color.Transparent).testTag(CONNECT_MARK_TAG)
        Box(modifier = disc, contentAlignment = Alignment.Center) {
            Image(painter = painterResource(logo), contentDescription = null, modifier = Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)))
        }
    }
}
