package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletApp
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.LocalLumenPalette

/** The caution line of an App whose record cannot be read, on its row of the wallet page (#3045). */
internal const val UNREADABLE_APP_ROW = "Could not be read"

/** The banner title of the page of an App whose record cannot be read. */
internal const val UNREADABLE_APP_TITLE = "This App Could Not Be Read"

/** The caution line of a wallet row on the Wallets list, one for each App of the wallet whose record cannot be read. */
internal fun unreadableAppLine(app: WalletApp): String = "${app.label} App could not be read"

/** The page side padding, the banner's corner radius, and the primary button's height and corner radius, as the approved frame draws them. */
private val PAGE_PADDING = 14.dp
private val BANNER_RADIUS = 16.dp
private val BUTTON_HEIGHT = 56.dp
private val BUTTON_RADIUS = 28.dp
private val TEXT_ACTION_HEIGHT = 48.dp

/**
 * A caution line: the warning triangle (14 dp, decorative, since the text says it), [gap], then [text] in the body face, both in the
 * warning colour. The text wraps.
 */
@Composable
internal fun UnreadableAppLine(text: String, gap: Dp, modifier: Modifier = Modifier) {
    val warning = LocalLumenPalette.current.warning
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = warning, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(gap))
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = warning)
    }
}

/**
 * The page of [app] of wallet [walletName] when its record cannot be read (#3045): a banner that says so and that the wallet's other Apps
 * are not affected, then what the owner can do. [onSetUpAgain] erases the record and makes the App again, as when it was first added.
 * [onDeleteWallet] opens Delete Wallet, which asks for the App Password first. [busy] keeps the button from starting a second run.
 */
@Composable
fun AppUnreadableScreen(
    app: WalletApp,
    walletName: String,
    onBack: () -> Unit,
    onSetUpAgain: () -> Unit,
    onDeleteWallet: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    val setUpAgain = "Set Up ${app.label} Again"
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        DetailTopBar(title = app.label, onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PAGE_PADDING),
        ) {
            Spacer(Modifier.height(16.dp))
            UnreadableBanner(
                lines = listOf(
                    "Lensly could not read what it stored for the ${app.label} App of $walletName, so it cannot show, change or sign with its accounts.",
                    "The wallet's other Apps are not affected.",
                ),
            )
            Spacer(Modifier.height(24.dp))
            Text(text = "What You Can Do", style = strongBody(), color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            Option(
                title = setUpAgain,
                text = "Lensly makes the ${app.label} App again from this wallet's secret, as when you first added it. " +
                    "${app.label} accounts you added later, and their names, labels and groups, are not brought back.",
            )
            Spacer(Modifier.height(16.dp))
            Option(
                title = "Delete Wallet",
                text = "Removes $walletName and all its Apps from this phone. Lensly asks for your App Password first.",
            )
            Spacer(Modifier.height(20.dp))
        }
        Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
            PrimaryButton(text = setUpAgain, enabled = !busy, onClick = onSetUpAgain)
            TextAction(text = "Delete Wallet", enabled = !busy, onClick = onDeleteWallet)
        }
    }
}

/** The body face in bold, the strong label of the Lensly type scale. */
@Composable
private fun strongBody() = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)

/** The warning banner: the triangle and the title, then [lines], on a 12% warning fill with a 50% warning edge. */
@Composable
private fun UnreadableBanner(lines: List<String>) {
    val warning = LocalLumenPalette.current.warning
    val shape = RoundedCornerShape(BANNER_RADIUS)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(warning.copy(alpha = 0.12f))
            .border(1.dp, warning.copy(alpha = 0.5f), shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = warning, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(text = UNREADABLE_APP_TITLE, style = strongBody(), color = MaterialTheme.colorScheme.onSurface)
        }
        lines.forEach { line ->
            Text(text = line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** One thing the owner can do: its [title], and under it what it does. */
@Composable
private fun Option(title: String, text: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = title, style = strongBody(), color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(2.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The page's one call to action: a capsule in the ink colour, its label in the page colour. */
@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    val shape = RoundedCornerShape(BUTTON_RADIUS)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = BUTTON_HEIGHT)
            .clip(shape)
            .background(MaterialTheme.colorScheme.onSurface, shape)
            .tapHaptic(haptics, enabled)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = strongBody(), color = MaterialTheme.colorScheme.background, textAlign = TextAlign.Center)
    }
}

/** The destructive text action under the button, in the negative colour, with a 48 dp target. */
@Composable
private fun TextAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TEXT_ACTION_HEIGHT)
            .tapHaptic(haptics, enabled)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = strongBody(), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
    }
}
