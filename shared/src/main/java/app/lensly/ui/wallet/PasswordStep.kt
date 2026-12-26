package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.DotProgress
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PinnedFieldLayout
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.components.isShortWindow
import app.lensly.ui.gate.CheckNotices
import app.lensly.ui.gate.RefusalAnnouncement
import app.lensly.ui.gate.PasswordField
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette

/**
 * The App Password step, shared by every flow that asks for the App Password again: Show Secret, Delete Wallet, Wipe, the Hidden Entry
 * Gesture, the settings changes and the return from a file picker. [title], [prompt] and [stepCount] say which action it belongs to, and a
 * [stepCount] of 1 shows no step line. [warning] is the line shown near
 * the erase (see eraseWarning in the gate), and it is hidden while a check runs. [cancelled] says that the device check of the last try was
 * cancelled or failed, and shows the notice for it above [warning]. [waitMs] is the wait still to run after a try made during a Failure Delay, and
 * shows in the notice's place.
 *
 * Under LenslyClearTheme the step line sits above its bars, "Password" is the question of the screen in the title role (the smaller title
 * from 150% text), and the prompt is the small secondary text, as the approved 2026-12-11 frames draw them.
 *
 * In a short window (see isShortWindow) the field block closes up, so the notice and the warning still show whole at the largest text: the field
 * is 48 dp, its status line sits 4 dp under it and takes no room while empty, and the keyboard starts right under the content.
 */
@Composable
fun PasswordStep(
    busy: Boolean,
    length: Int,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
    title: String,
    prompt: String,
    stepCount: Int,
    step: Int = 1,
    warning: String? = null,
    refused: Boolean = false,
    cancelled: Boolean = false,
    waitMs: Long? = null,
) {
    // The keyboard is up when the step opens. A tap outside the field or the system Back hides it, and a tap on the field brings it back.
    var focused by rememberSaveable { mutableStateOf(true) }
    val short = isShortWindow()
    KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
        LenslyScreen(
            title = title,
            onBack = onBack,
            modifier = modifier,
            scrollable = false,
            flushFooter = short,
            bottomAction = {
                BottomSlot(visible = focused) {
                    SecureKeyboard(
                        onKey = onKey,
                        onBackspace = onBackspace,
                        onDone = onSubmit,
                        enabled = !busy,
                    )
                }
            },
        ) {
            val clear = LocalLenslyClearPalette.current
            // At large text the approved frames pin the field block above the keyboard.
            val large = clear != null && LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
            // The field block keeps its height, so the notice and the tries left show whole (#4324): the words above it scroll, and give up all
            // their room if need be.
            PinnedFieldLayout(
                modifier = Modifier.weight(1f),
                pinned = large,
                minTopHeight = 0.dp,
                top = {
                    // A step that stands alone has no progress to show.
                    if (stepCount > 1) {
                        StepHeader(step = step, count = stepCount)
                        Spacer(Modifier.height(if (clear != null) ClearAirSpacing.gutter else LenslySpacing.lg))
                    }
                    if (clear != null) {
                        Text(
                            text = "Password",
                            style = if (LocalDensity.current.fontScale >= LARGE_TEXT_SCALE) ClearAirType.titleL else ClearAirType.titleXL,
                            color = clear.ink,
                            modifier = Modifier.semantics { heading() },
                        )
                        Spacer(Modifier.height(ClearAirSpacing.xs))
                    } else {
                        ScreenHeadline(text = "Password")
                        Spacer(Modifier.height(LenslySpacing.sm))
                    }
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                field = {
                    PasswordField(length = length, onClick = { focused = true }, compact = short)
                    RefusalAnnouncement(refused, waitMs)
                    Spacer(Modifier.height(if (short) LenslySpacing.xxs else LenslySpacing.sm))
                    // Reserved height, so the field does not move while the progress row comes and goes, except at large text and in a
                    // short window, where the words above need the room. A wrong password shows nothing, as at the gate, except the
                    // warning near the erase.
                    Box(
                        modifier = Modifier.fillMaxWidth().heightIn(min = if (large || short) 0.dp else PROGRESS_SLOT_HEIGHT),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (busy) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                DotProgress(description = "Checking password")
                                Spacer(Modifier.width(LenslySpacing.xs))
                                Text(
                                    text = "Checking",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            CheckNotices(cancelled = cancelled, warning = warning, waitMs = waitMs)
                        }
                    }
                },
            )
        }
    }
}

/** The step line at the top of a step: "Step N of [count]" and the progress bar underneath. */
@Composable
fun StepHeader(step: Int, count: Int) {
    if (LocalLenslyClearPalette.current != null) {
        // The 2026-12-11 frames draw the step line first, 8 dp above the bars, which are 4 dp apart.
        WalletEyebrow("Step $step of $count")
        Spacer(Modifier.height(ClearAirSpacing.xs))
        StepSegments(count = count, filled = step, gap = CLEAR_SEGMENT_GAP)
        return
    }
    WalletEyebrow("Step $step of $count")
    Spacer(Modifier.height(LenslySpacing.xs))
    StepSegments(count = count, filled = step)
}

/**
 * Progress through a flow with a known number of steps or pages: [count] short bars, the first [filled] of them lit.
 * TalkBack reads it as "[filled] of [count]". Under LenslyClearTheme the bars are 3 dp high and 4 dp apart, in ink and the hairline colour.
 * [gap] replaces the space between bars (Show Secret's 24 word marks are 2 dp apart).
 */
@Composable
fun StepSegments(count: Int, filled: Int, modifier: Modifier = Modifier, gap: Dp? = null) {
    val clear = LocalLenslyClearPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$filled of $count" },
        horizontalArrangement = Arrangement.spacedBy(gap ?: if (clear != null) CLEAR_SEGMENT_GAP else SEGMENT_GAP),
    ) {
        repeat(count) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(SEGMENT_HEIGHT)
                    .clip(if (clear != null) RoundedCornerShape(2.dp) else LenslyPillShape)
                    .background(
                        when {
                            clear != null -> if (index < filled) clear.ink else clear.hairline
                            index < filled -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    ),
            )
        }
    }
}

private val PROGRESS_SLOT_HEIGHT = 24.dp
private val SEGMENT_HEIGHT = 3.dp
private val SEGMENT_GAP = 4.dp
private val CLEAR_SEGMENT_GAP = 4.dp

/** The font scale from which the question of a screen takes the smaller title, as the approved large-text frames do. */
private const val LARGE_TEXT_SCALE = 1.5f
