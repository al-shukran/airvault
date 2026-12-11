package app.lensly.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.lenslyClearPalette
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
 * Under LenslyClearTheme it is the top bar of the 2026-12-11 Lensly look: at least 52 dp high, the wordmark in the top bar type, the notice as a
 * bordered tag in the warning text colour, which wraps under the wordmark when it does not fit, and the lock as an outline icon in a 48 dp button.
 */
@Composable
fun HomeTopBar(wordmark: String, onLock: () -> Unit, debugNotice: String? = null, mark: (@Composable () -> Unit)? = null) {
    val haptics = rememberKeyHaptics()
    val clear = LocalLenslyClearPalette.current
    if (clear != null) {
        ClearHomeTopBar(wordmark, onLock, debugNotice, mark, haptics)
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(HEADER_HEIGHT)
            .padding(horizontal = WALLET_GUTTER),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mark != null) {
            mark()
            Spacer(Modifier.width(LenslySpacing.sm))
        }
        Text(
            text = wordmark,
            style = MaterialTheme.typography.headlineSmall,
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
            Icon(imageVector = Icons.Filled.Lock, contentDescription = "Lock the vault", tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClearHomeTopBar(wordmark: String, onLock: () -> Unit, debugNotice: String?, mark: (@Composable () -> Unit)?, haptics: KeyHaptics) {
    val palette = lenslyClearPalette()
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 20.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            mark?.invoke()
            Text(text = wordmark, style = ClearAirType.topBar, color = palette.ink)
            if (debugNotice != null) {
                Text(
                    text = debugNotice,
                    style = ClearAirType.caption.copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)),
                    color = palette.sparkText,
                    modifier = Modifier
                        .border(1.dp, palette.sparkText, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp),
                )
            }
        }
        IconButton(onClick = onLock, modifier = Modifier.size(48.dp).testTag(HOME_LOCK_TAG).tapHaptic(haptics)) {
            Icon(imageVector = LenslyIcons.ClearLock, contentDescription = "Lock the vault", tint = palette.ink, modifier = Modifier.size(22.dp))
        }
    }
}
