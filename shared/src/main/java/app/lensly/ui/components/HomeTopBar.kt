package app.lensly.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.wallet.WALLET_GUTTER
import app.lensly.ui.wallet.WalletWarningChip

/** The height of the Home top bar. */
private val HEADER_HEIGHT = 56.dp

/** The test tag of the Home top bar's lock button. */
const val HOME_LOCK_TAG = "home-lock"

/**
 * The top bar of an app's Home: the [wordmark] in the headline face on the left, and the lock as an icon button on the right.
 * It has no back button, since Home is the top of the app. A debug build that runs on a software keystore shows its warning as a chip
 * beside the wordmark, so the content keeps its place. A [mark], when the app has one, sits before the wordmark.
 *
 * Under LenslyClearTheme the bar is at least 52 dp high, the wordmark is the topBar role on the 20 dp gutter, and the lock is the outline icon
 * in a 48 dp touch target 6 dp from the edge.
 */
@Composable
fun HomeTopBar(wordmark: String, onLock: () -> Unit, debugNotice: String? = null, mark: (@Composable () -> Unit)? = null) {
    val haptics = rememberKeyHaptics()
    val clear = LocalLenslyClearPalette.current != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (clear) Modifier.heightIn(min = 52.dp) else Modifier.height(HEADER_HEIGHT))
            .then(
                if (clear) Modifier.padding(start = ClearAirSpacing.gutter, end = 6.dp)
                else Modifier.padding(horizontal = WALLET_GUTTER),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mark != null) {
            mark()
            Spacer(Modifier.width(LenslySpacing.sm))
        }
        Text(
            text = wordmark,
            style = if (clear) ClearAirType.topBar else MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (debugNotice != null) {
            Spacer(Modifier.width(LenslySpacing.sm))
            WalletWarningChip(text = debugNotice)
        }
        Spacer(Modifier.weight(1f))
        IconButton(
            onClick = onLock,
            modifier = Modifier.testTag(HOME_LOCK_TAG).tapHaptic(haptics),
        ) {
            Icon(
                imageVector = if (clear) KitIcons.Lock else Icons.Filled.Lock,
                contentDescription = "Lock the vault",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
