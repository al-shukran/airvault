package app.lensly.ui.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withTimeoutOrNull
import app.airvault.core.model.AddressGroups
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalMonoFamily

/** The test tag of the address text, so a test can long-press it. */
internal const val ADDRESS_TEXT_TAG = "address-text"

/** The test tag of the Ethereum logo before the address, so a test can find it. */
internal const val ADDRESS_ICON_TAG = "address-icon"

/** What a long press and the copy button are called for assistive technology. */
internal const val COPY_ADDRESS_LABEL = "Copy Address"

/** The short confirmation after a copy. */
internal const val ADDRESS_COPIED = "Address copied"

/**
 * An address the owner can copy. [address] is the full address and it is what gets copied, so a copy is whole even when [shown] prints
 * the address shortened or grouped. The copy button and a long press on the text copy it to the clipboard, and a short toast confirms
 * it. [icon] puts the Ethereum logo before the address, which every EVM chain shares; it is off by default, so no other chain shows that
 * logo. [onClick], when set, runs on a tap of the text, for an address that sits in a row which is itself tapped. The clip is marked
 * sensitive and cleared after a minute, as every copy in Lensly is. [iconSize] draws the logo as a look asks. With [tightText] the text takes presses
 * only where it is drawn, so a press next to it reaches the row it is in. With [stacked] the address takes the whole width and the logo and the
 * copy button sit on a line under it, which is how the 2026-12-11 Lensly look lays an account's address out at large text; [leading], when set,
 * is drawn in place of the logo on that line.
 */
@Composable
fun AddressText(
    address: String,
    modifier: Modifier = Modifier,
    shown: String = groupAddress(address),
    style: TextStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalMonoFamily.current, fontSize = 13.5.sp, lineHeight = 20.sp),
    color: Color = MaterialTheme.colorScheme.onSurface,
    icon: Boolean = false,
    textAlign: TextAlign = TextAlign.Start,
    onClick: (() -> Unit)? = null,
    iconSize: Dp = 16.dp,
    stacked: Boolean = false,
    tightText: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val viewConfiguration = LocalViewConfiguration.current
    val textConfiguration = remember(viewConfiguration, tightText) {
        if (tightText) NoTouchSlop(viewConfiguration) else viewConfiguration
    }
    val copyOnLongPress: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        copyAddress(context, address)
    }
    val text: @Composable (Modifier) -> Unit = { textModifier ->
        CompositionLocalProvider(LocalViewConfiguration provides textConfiguration) {
            Text(
                text = shown,
                style = style,
                color = color,
                textAlign = textAlign,
                modifier = textModifier.testTag(ADDRESS_TEXT_TAG).then(
                    if (onClick != null) {
                        Modifier.combinedClickable(
                            role = Role.Button,
                            onClick = onClick,
                            onLongClickLabel = COPY_ADDRESS_LABEL,
                            onLongClick = copyOnLongPress,
                        )
                    } else {
                        // Without onClick the text has no click action and no Button role, so TalkBack does not offer a tap that does nothing
                        // and a tap reaches the row the text sits in. A long press still copies.
                        Modifier.longPressNoConsume(viewConfiguration, copyOnLongPress)
                            .semantics { onLongClick(label = COPY_ADDRESS_LABEL, action = { copyOnLongPress(); true }) }
                    },
                ),
            )
        }
    }
    val clear = LocalLenslyClearPalette.current != null
    val copy: @Composable () -> Unit = {
        IconButton(onClick = { copyAddress(context, address) }) {
            Icon(
                imageVector = if (clear) ClearAirGlyphs.Copy else LenslyIcons.Copy,
                contentDescription = COPY_ADDRESS_LABEL,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
    if (stacked) {
        Column(modifier = modifier) {
            text(Modifier.fillMaxWidth())
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) leading() else if (icon) AddressIcon(size = iconSize, modifier = Modifier.testTag(ADDRESS_ICON_TAG)) else Spacer(Modifier)
                copy()
            }
        }
    } else {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            if (icon) {
                AddressIcon(size = iconSize, modifier = Modifier.testTag(ADDRESS_ICON_TAG))
                Spacer(Modifier.width(LenslySpacing.xs))
            }
            text(Modifier.weight(1f))
            // Under LenslyClearTheme the copy button sits 8 dp from the address and draws the approved outline glyph.
            if (clear) Spacer(Modifier.width(8.dp))
            copy()
        }
    }
}

/**
 * A long press that runs [onLongPress] and takes no tap from the row the text sits in. It watches the pointer in the initial pass and
 * consumes nothing until the long press, so a press that is not held reaches the parent; a gesture detector would consume the press and the
 * row would never see it. After the long press it consumes the rest of the gesture, so the release does not also tap the row.
 */
private fun Modifier.longPressNoConsume(config: ViewConfiguration, onLongPress: () -> Unit): Modifier = pointerInput(config, onLongPress) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val releasedOrMoved = withTimeoutOrNull(config.longPressTimeoutMillis) {
            var held = true
            while (held) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                held = change != null && change.pressed && (change.position - down.position).getDistance() <= config.touchSlop
            }
            true
        }
        if (releasedOrMoved == null) {
            onLongPress()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/** A view configuration whose touch target is no wider than what is drawn, so a control keeps no invisible margin that takes a press from its neighbour. */
private class NoTouchSlop(private val base: ViewConfiguration) : ViewConfiguration by base {
    override val minimumTouchTargetSize: DpSize get() = DpSize.Zero
}

/**
 * [address] in groups of four characters separated by spaces. A `0x` prefix stays in front of the first group and is not counted in
 * the groups, so an EVM address reads `0x1a2B 3c4D …`. Only the display changes: the full address is kept, and text wraps only at the
 * spaces.
 */
fun groupAddress(address: String): String = AddressGroups.group(address)

/** Copies [address] through [copyToClipboard], then confirms with a short toast. */
internal fun copyAddress(context: Context, address: String) {
    copyToClipboard(context, "Address", address)
    Toast.makeText(context, ADDRESS_COPIED, Toast.LENGTH_SHORT).show()
}
