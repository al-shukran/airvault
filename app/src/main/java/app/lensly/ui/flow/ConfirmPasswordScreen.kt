package app.lensly.ui.flow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.DotProgress
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.components.isShortWindow
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.gate.CheckNotices
import app.lensly.ui.gate.GateBody
import app.lensly.ui.gate.RefusalAnnouncement
import app.lensly.ui.gate.PasswordField
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.KeyTextStyles
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.lenslyClearPalette
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalMonoFamily
import app.lensly.ui.theme.LocalUppercaseLabels
import app.lensly.ui.theme.fullLine

private val STATUS_SLOT_HEIGHT = 18.dp

/**
 * The App Password check before a signature. It is the unlock screen with a CONFIRM title and a line that says why the
 * password is asked. Like the unlock screen, it never shows an error: a wrong password only clears the field. Near the
 * erase, [warning] says how many tries are left (see eraseWarning in the gate). [cancelled] shows the notice of a device check that was
 * cancelled or failed, above [warning]. [waitMs], the wait still to run after a try made during a Failure Delay, shows in the notice's place.
 * While [busy], the status row says the password is being checked, and the keyboard is off. The keyboard is up when the screen opens, and a tap outside the field or the
 * system Back hides it until a tap on the field brings it back.
 */
@Composable
fun ConfirmPasswordScreen(
    length: Int,
    busy: Boolean,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    warning: String? = null,
    refused: Boolean = false,
    cancelled: Boolean = false,
    waitMs: Long? = null,
) {
    // The page takes the Lensly look, but the keys keep the text styles of the theme the screen is shown in.
    val keyTypography = MaterialTheme.typography
    val keyMono = LocalMonoFamily.current
    val keyUppercase = LocalUppercaseLabels.current
    var focused by rememberSaveable { mutableStateOf(true) }
    val short = isShortWindow()
    LenslyClearTheme {
        KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                ConfirmTopBar()
                GateBody(
                    modifier = Modifier.weight(1f).padding(horizontal = LenslySpacing.md),
                    header = {
                        Spacer(Modifier.height(LenslySpacing.xxs))
                        Text(
                            text = "Enter your Application Password to sign.",
                            style = MaterialTheme.typography.bodyMedium.fullLine(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    field = {
                        // In a short window the block can be taller than the room above the keyboard, so it scrolls and the tries left can
                        // be read to the end. Not otherwise: a scrolling block would clip the status line that is offset below it.
                        Column(modifier = if (short) Modifier.verticalScroll(rememberScrollState()) else Modifier) {
                            PasswordField(length = length, onClick = { focused = true }, compact = short)
                            RefusalAnnouncement(refused, waitMs)
                            // The line keeps its height, so the keyboard does not move while the status comes and goes. It starts at the left
                            // edge, under the password dots. The approved frame centres the field with the line's 18 dp and draws the line 12 dp
                            // under the field, so the gap is an offset and not part of the centred block. In a short window the line starts 4 dp
                            // under the field and is part of the block, so none of it goes under the keyboard.
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (short) Modifier.padding(top = LenslySpacing.xxs) else Modifier.offset(y = LenslySpacing.sm))
                                    .heightIn(min = STATUS_SLOT_HEIGHT),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (busy) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        DotProgress(description = "Checking password", color = lenslyClearPalette().spark)
                                        Spacer(Modifier.width(LenslySpacing.sm))
                                        Text(
                                            text = "Checking",
                                            style = MaterialTheme.typography.labelMedium.fullLine(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                } else {
                                    CheckNotices(cancelled = cancelled, warning = warning, waitMs = waitMs)
                                }
                            }
                        }
                    },
                )

                Column(modifier = Modifier.fillMaxWidth().padding(start = LenslySpacing.md, end = LenslySpacing.md, bottom = LenslySpacing.md)) {
                    BottomSlot(visible = focused) {
                        KeyTextStyles(keyTypography, keyMono, keyUppercase) {
                            SecureKeyboard(
                                onKey = onKey,
                                onBackspace = onBackspace,
                                onDone = onSubmit,
                                enabled = !busy,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The top bar of the page: the title on the page gutter and, while the vault is unlocked (see [LocalVaultLock]), the lock action as an
 * outline icon. The page has no Back, as before.
 */
@Composable
private fun ConfirmTopBar() {
    val haptics = rememberKeyHaptics()
    val onLock = LocalVaultLock.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOP_BAR_HEIGHT)
            .padding(start = ClearAirSpacing.gutter, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Confirm",
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (onLock != null) {
            IconButton(onClick = onLock, modifier = Modifier.tapHaptic(haptics)) {
                Icon(
                    imageVector = LockOutline,
                    contentDescription = "Lock the vault",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** The outline lock of the Lensly look: a 24 dp view box, a 1.6 stroke and round caps. */
private val LockOutline: ImageVector by lazy {
    ImageVector.Builder(name = "LockOutline", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes("M7.6 10.5h8.8a2.6 2.6 0 0 1 2.6 2.6v4.8a2.6 2.6 0 0 1-2.6 2.6H7.6a2.6 2.6 0 0 1-2.6-2.6v-4.8a2.6 2.6 0 0 1 2.6-2.6zM8.2 10.5V8a3.8 3.8 0 0 1 7.6 0v2.5"),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()
}

private val TOP_BAR_HEIGHT = 52.dp
