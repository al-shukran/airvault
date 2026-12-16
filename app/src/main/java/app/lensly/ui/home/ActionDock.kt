package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.LenslyIcons
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.LenslySpacing

/** The test tag of the dock, so a test can measure where it sits. */
internal const val HOME_DOCK_TAG = "home-dock"

/** The test tags of the dock's four actions. */
internal const val HOME_DOCK_PAIR_TAG = "home-dock-pair"
internal const val HOME_DOCK_ACTIVITY_TAG = "home-dock-activity"
internal const val HOME_DOCK_WALLETS_TAG = "home-dock-wallets"
internal const val HOME_DOCK_SETTINGS_TAG = "home-dock-settings"

/** The height of the dock's bar, above the navigation bar. The content keeps clear of it, so the screen shares this constant. */
internal val DOCK_BAR_HEIGHT = 64.dp

/** From this font scale the dock has two rows of two actions, so no label is cut (#4119). */
private const val DOCK_TWO_ROW_SCALE = 1.5f

/** The dock's bar from [DOCK_TWO_ROW_SCALE] up: its hairline and two rows of 68 dp. */
private val DOCK_BAR_HEIGHT_TWO_ROWS = 137.dp

/** The height of a row of the two-row dock. */
private val DOCK_ROW_HEIGHT = 68.dp

/** The height of the dock's bar, its hairline included: [DOCK_BAR_HEIGHT], or [DOCK_BAR_HEIGHT_TWO_ROWS] from [DOCK_TWO_ROW_SCALE]. */
@Composable
internal fun dockBarHeight(): Dp = if (LocalDensity.current.fontScale >= DOCK_TWO_ROW_SCALE) DOCK_BAR_HEIGHT_TWO_ROWS else DOCK_BAR_HEIGHT

/** The label of a dock item: the caption face at 11 sp over a 13 sp line, in the medium weight. */
private val DOCK_LABEL = HomeType.caption.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)

/** The room above and below the dock's items: 8 dp over them and 6 dp under. */
private val DOCK_TOP_PADDING = 8.dp
private val DOCK_BOTTOM_PADDING = 6.dp

/** One action of the dock: its icon, its label, its test tag and what a tap does. */
private class DockAction(val icon: ImageVector, val label: String, val tag: String, val onClick: () -> Unit)

/**
 * The action dock at the foot of Home: a flat bar of four equal actions, each an outline icon over its label, in the secondary text colour. It sits
 * on the page colour under a hairline, edge to edge, and keeps clear of the navigation bar. From a font scale of 1.5 the four actions take two rows
 * of two, so no label is cut. [onPair] opens the pairing wizard, [onActivity] opens the Review Records of
 * every wallet, [onWallets] opens the list of every wallet, and [onSettings] opens Settings. Scanning is the large button in the content, so
 * the dock does not repeat it.
 */
@Composable
internal fun ActionDock(
    onPair: () -> Unit,
    onWallets: () -> Unit,
    onActivity: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val actions = listOf(
        DockAction(LenslyIcons.ClearPair, "Pair", HOME_DOCK_PAIR_TAG, onPair),
        DockAction(LenslyIcons.ClearActivity, "Activity", HOME_DOCK_ACTIVITY_TAG, onActivity),
        DockAction(LenslyIcons.ClearWallets, "Wallets", HOME_DOCK_WALLETS_TAG, onWallets),
        DockAction(LenslyIcons.ClearSettings, "Settings", HOME_DOCK_SETTINGS_TAG, onSettings),
    )
    val twoRows = LocalDensity.current.fontScale >= DOCK_TWO_ROW_SCALE
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(HOME_DOCK_TAG)
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (twoRows) {
            actions.chunked(2).forEach { DockRow(it, Modifier.height(DOCK_ROW_HEIGHT)) }
        } else {
            DockRow(actions, Modifier.height(DOCK_BAR_HEIGHT - 1.dp).padding(top = DOCK_TOP_PADDING, bottom = DOCK_BOTTOM_PADDING))
        }
    }
}

/** A row of dock actions that share its width equally. */
@Composable
private fun DockRow(actions: List<DockAction>, modifier: Modifier) {
    Row(modifier = Modifier.fillMaxWidth().then(modifier), verticalAlignment = Alignment.CenterVertically) {
        actions.forEach { DockItem(it, Modifier.weight(1f)) }
    }
}

/** One action of the dock: an icon over a small label. It dims while pressed and plays the key haptic. */
@Composable
private fun DockItem(action: DockAction, modifier: Modifier) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxHeight()
            .testTag(action.tag)
            .pressFeedback(interaction, enabled = true)
            .tapHaptic(haptics)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = action.onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(imageVector = action.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(23.dp))
        Spacer(Modifier.height(LenslySpacing.xxs))
        Text(
            text = action.label,
            style = DOCK_LABEL,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
