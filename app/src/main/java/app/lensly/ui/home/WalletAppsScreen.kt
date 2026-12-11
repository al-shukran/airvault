package app.lensly.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletApp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.DialogConfirm
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyDialog
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.lenslyClearPalette

/**
 * The Apps of one wallet. Each App is a row with its account count and one text action: Install for an App the wallet does not have, which
 * adds its account at once, and Uninstall for an installed one, which asks first. [accounts] holds the number of accounts of every App, and an
 * App with none is not installed. The page is drawn in [LenslyClearTheme], the 2026-12-11 look, whatever theme surrounds it. At large text the
 * action moves under the state.
 */
@Composable
fun WalletAppsScreen(
    accounts: Map<WalletApp, Int>,
    onBack: () -> Unit,
    onInstall: (WalletApp) -> Unit,
    onUninstall: (WalletApp) -> Unit,
    modifier: Modifier = Modifier,
    refusal: String? = null,
) = LenslyClearTheme {
    var uninstalling by remember { mutableStateOf<WalletApp?>(null) }
    ClearScreen(modifier = modifier, topBar = { DetailTopBar(title = "Apps", onBack = onBack) }) {
        Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (refusal != null) {
                InlineBanner(
                    message = refusal,
                    tone = BannerTone.Error,
                    modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, bottom = ClearAirSpacing.xs),
                )
            }
            WalletApp.entries.forEachIndexed { index, app ->
                val count = accounts[app] ?: 0
                AppStateRow(
                    app = app,
                    state = if (count > 0) "Installed · ${accountCountLabel(count)}" else "Not installed",
                    action = if (count > 0) "Uninstall" else "Install",
                    first = index == 0 && refusal == null,
                    onAction = { if (count > 0) uninstalling = app else onInstall(app) },
                )
            }
        }
    }
    uninstalling?.let { app ->
        UninstallDialog(
            app = app,
            count = accounts[app] ?: 0,
            onConfirm = {
                uninstalling = null
                onUninstall(app)
            },
            onDismiss = { uninstalling = null },
        )
    }
}

/** One App: its logo, its name and its state, and its action at the end, or under the state at large text. */
@Composable
private fun AppStateRow(app: WalletApp, state: String, action: String, first: Boolean, onAction: () -> Unit) {
    val palette = lenslyClearPalette()
    ClearRow(first = first, hairlineInset = LEAD_HAIRLINE_INSET) {
        Box(modifier = Modifier.width(36.dp), contentAlignment = Alignment.Center) { AppIcon(app = app, size = 28.dp) }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = app.label, style = ClearText.rowTitle, color = palette.ink)
            Text(text = state, style = ClearText.caption, color = palette.ink2)
            if (isLargeText()) ClearTextAction(text = action, onClick = onAction)
        }
        if (!isLargeText()) ClearTextAction(text = action, onClick = onAction)
    }
}

/** The title of the dialog that asks before an App is uninstalled. */
internal fun uninstallTitle(app: WalletApp): String = "Uninstall ${app.label}?"

/** What the dialog says: what happens to the names and what Lumio keeps. */
internal fun uninstallBody(count: Int): String =
    "This removes ${accountCountLabel(count)} from this wallet. Their names, labels and groups are kept. " +
        "Installing the app again creates the same addresses, and your recovery phrase is not touched. " +
        "Lumio keeps its copy of these accounts until you pair again."

/** Asks before an App is uninstalled, and says what happens to the names and what Lumio keeps. */
@Composable
private fun UninstallDialog(app: WalletApp, count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    LenslyDialog(
        title = uninstallTitle(app),
        body = uninstallBody(count),
        dismissLabel = "Cancel",
        confirmLabel = "Uninstall",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        confirm = DialogConfirm.RoseText,
    )
}
