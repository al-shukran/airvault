package app.lensly.ui.home

import androidx.compose.foundation.background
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletApp
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.KitIcons
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.theme.fullLine

/** The caution line of an App whose record cannot be read, on its row of the wallet page (#3045). */
internal const val UNREADABLE_APP_ROW = "Could not be read"

/** The banner title of the page of an App whose record cannot be read. */
internal const val UNREADABLE_APP_TITLE = "This App Could Not Be Read"

/** The caution line of a wallet row on the Wallets list, one for each App of the wallet whose record cannot be read. */
internal fun unreadableAppLine(app: WalletApp): String = "${app.label} App could not be read"

/** The note's corner radius and the destructive text action's height, as the approved frame draws them. */
private val NOTE_RADIUS = 16.dp
private val TEXT_ACTION_HEIGHT = 48.dp

/** The share of the warning colour in the note's fill, over the page colour. */
private const val NOTE_WASH = 0.16f

/** The caution colour: the spark as text. Under LenslyClearTheme the warning colour of the Lumen roles is that colour. */
@Composable
private fun cautionColour() = LocalLumenPalette.current.warning

/**
 * A caution line: the outline warning triangle (14 dp, decorative, since the text says it), [gap], then [text] in the caption role, both in the
 * caution colour. The text wraps.
 */
@Composable
internal fun UnreadableAppLine(text: String, gap: Dp, modifier: Modifier = Modifier) {
    val caution = cautionColour()
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(KitIcons.Warning, contentDescription = null, tint = caution, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(gap))
        Text(text = text, style = ClearAirType.caption.fullLine(), color = caution)
    }
}

/**
 * The page of [app] of wallet [walletName] when its record cannot be read (#3045): a note that says so and that the wallet's other Apps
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
                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs),
        ) {
            UnreadableNote(
                lines = listOf(
                    "Lensly could not read what it stored for the ${app.label} App of $walletName, so it cannot show, change or sign with its accounts.",
                    "The wallet's other Apps are not affected.",
                ),
            )
            Spacer(Modifier.height(ClearAirSpacing.lg))
            Text(text = "What You Can Do", style = ClearAirType.rowTitle.fullLine(), color = MaterialTheme.colorScheme.onSurface)
            Option(
                title = setUpAgain,
                text = "Lensly makes the ${app.label} App again from this wallet's secret, as when you first added it. " +
                    "${app.label} accounts you added later, and their names, labels and groups, are not brought back.",
            )
            Option(
                title = "Delete Wallet",
                text = "Removes $walletName and all its Apps from this phone. Lensly asks for your App Password first.",
            )
            Spacer(Modifier.height(ClearAirSpacing.md))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, bottom = ClearAirSpacing.md),
        ) {
            PillButton(text = setUpAgain, onClick = onSetUpAgain, modifier = Modifier.fillMaxWidth(), accent = true, enabled = !busy)
            TextAction(text = "Delete Wallet", enabled = !busy, onClick = onDeleteWallet)
        }
    }
}

/** The warning note: the outline triangle, the title and then [lines], on the spark at 16% over the page, with no edge. */
@Composable
private fun UnreadableNote(lines: List<String>) {
    val caution = cautionColour()
    val spark = LocalLenslyClearPalette.current?.spark ?: caution
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(NOTE_RADIUS))
            .background(spark.copy(alpha = NOTE_WASH).compositeOver(colors.background))
            .padding(horizontal = 14.dp, vertical = ClearAirSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(KitIcons.Warning, contentDescription = null, tint = caution, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs)) {
            Text(text = UNREADABLE_APP_TITLE, style = ClearAirType.rowTitle.fullLine(), color = colors.onSurface)
            lines.forEach { line -> Text(text = line, style = ClearAirType.small.fullLine(), color = colors.onSurface) }
        }
    }
}

/** One thing the owner can do: its [title], and under it what it does, in a row with a hairline under it. */
@Composable
private fun Option(title: String, text: String) {
    val colors = MaterialTheme.colorScheme
    val hairline = LocalLenslyClearPalette.current?.hairline ?: colors.outlineVariant
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = ClearAirSpacing.sm)) {
            Text(text = title, style = ClearAirType.rowTitle.fullLine(), color = colors.onSurface)
            Text(text = text, style = ClearAirType.small.fullLine(), color = colors.onSurfaceVariant, modifier = Modifier.padding(top = ClearAirSpacing.xxs))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(hairline))
    }
}

/** The destructive text action under the button, in the refusal colour, with a 48 dp target. */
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
        Text(text = text, style = ClearAirType.rowTitle.fullLine(), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
    }
}
