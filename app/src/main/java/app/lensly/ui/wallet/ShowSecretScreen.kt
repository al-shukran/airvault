package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.segmentTrack
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.flow.RevealPart
import app.lensly.ui.flow.RevealStep
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.theme.LocalMonoFamily
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette

private const val TITLE = "Show Secret"
private const val SHOW_PROMPT = "Enter your Application Password to show the secret."

/** The three steps: App Password, warning, and the secret. */
private const val STEP_COUNT = 3

/** At or below this many seconds the countdown turns amber, so the owner notices it is about to hide. */
private const val LOW_TIME_SECONDS = 10

/**
 * Show Secret, one step at a time: the App Password, then the warning with SHOW, then the secret one page at a time.
 * Nothing here holds the secret. [step] carries it, and [RevealStep.Cleared] draws nothing, since the route leaves.
 *
 * The password keypad is the in-app one, as on every entry screen. The secret is plain text on screen, and it cannot be
 * selected, copied or autofilled. Accessibility services never read it: each secret node speaks a position label. The page takes the
 * Lensly Clear look (the 2026-12-11 settings design).
 */
@Composable
fun ShowSecretScreen(
    step: RevealStep,
    passwordLength: Int,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onShow: () -> Unit,
    onMove: (Int) -> Unit,
    onSelect: (RevealPart) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /** The Done of the last page of the words. It runs in place of [onDone] there, so a caller can record the backup first. */
    onFinish: () -> Unit = onDone,
    /** The line near the erase on the password step, such as "2 tries left before this vault is erased". */
    warning: String? = null,
    waitMs: Long? = null,
) = LenslyClearTheme {
    when (step) {
        is RevealStep.Password -> PasswordStep(
            busy = step.busy,
            refused = step.refused,
            cancelled = step.cancelled,
            waitMs = waitMs,
            length = passwordLength,
            onKey = onKey,
            onBackspace = onBackspace,
            onSubmit = onSubmit,
            onBack = onDone,
            modifier = modifier,
            title = TITLE,
            prompt = SHOW_PROMPT,
            stepCount = STEP_COUNT,
            warning = warning,
        )
        RevealStep.Warning -> WarningStep(onShow = onShow, onBack = onDone, modifier = modifier)
        is RevealStep.Revealed -> RevealedStep(
            step = step,
            onMove = onMove,
            onSelect = onSelect,
            onDone = onDone,
            onFinish = onFinish,
            modifier = modifier,
        )
        is RevealStep.Cleared -> Unit
    }
}

@Composable
private fun WarningStep(
    onShow: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    LenslyScreen(
        title = TITLE,
        onBack = onBack,
        modifier = modifier,
        bottomAction = {
            PillButton(text = "Show", onClick = onShow, accent = true, modifier = Modifier.fillMaxWidth())
        },
    ) {
        StepHeader(step = 2, count = STEP_COUNT)
        Spacer(Modifier.height(ClearAirSpacing.gutter))
        ScreenHeadline(text = "Warning")
        Spacer(Modifier.height(ClearAirSpacing.md))
        InlineBanner(
            title = "Keep It Private",
            message = "Anyone who sees these can take your funds. Make sure no one is watching. " +
                "Never photograph or share them.",
            tone = BannerTone.Warning,
            large = true,
        )
    }
}

@Composable
private fun RevealedStep(
    step: RevealStep.Revealed,
    onMove: (Int) -> Unit,
    onSelect: (RevealPart) -> Unit,
    onDone: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier,
) {
    val secret = step.secret
    val last = !secret.isKey && step.index == secret.pageCount(step.part) - 1
    LenslyScreen(
        title = TITLE,
        modifier = modifier,
        scrollable = false,
        bottomAction = {
            if (secret.isKey) {
                PillButton(text = "Done", onClick = onDone, accent = true, modifier = Modifier.fillMaxWidth())
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LenslySpacing.sm),
                ) {
                    PillButton(
                        text = "Previous",
                        onClick = { onMove(-1) },
                        modifier = Modifier.weight(1f),
                        enabled = step.index > 0,
                    )
                    PillButton(
                        text = if (last) "Done" else "Next",
                        onClick = { if (last) onFinish() else onMove(1) },
                        accent = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = ClearAirSpacing.touchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Hides in ${step.secondsLeft} s",
                modifier = if (step.secondsLeft <= LOW_TIME_SECONDS) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                style = MaterialTheme.typography.labelMedium.fullLine(),
                color = if (step.secondsLeft <= LOW_TIME_SECONDS) LocalLumenPalette.current.warning
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            HideButton(onClick = onDone)
        }
        if (secret.hasPassphrase) {
            Spacer(Modifier.height(ClearAirSpacing.sm))
            PartSelector(part = step.part, onSelect = onSelect)
        }
        Spacer(Modifier.height(ClearAirSpacing.gutter))
        if (secret.isKey) {
            WalletEyebrow("Single Key, Check It against Your Backup")
            Spacer(Modifier.height(LenslySpacing.xs))
            WalletWarningChip(text = "Never Photograph")
            Spacer(Modifier.height(ClearAirSpacing.gutter))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(LenslySpacing.md)
                    .hiddenFromAccessibility("Single Key Hidden"),
            ) {
                HashLines(hex = secret.page(RevealPart.KEY, 0))
            }
        } else {
            val isPassphrase = step.part == RevealPart.PASSPHRASE
            val count = secret.pageCount(step.part)
            val title = if (isPassphrase) "Passphrase" else "Recovery Phrase"
            WalletEyebrow("$title. Word ${step.index + 1} of $count")
            Spacer(Modifier.height(LenslySpacing.xs))
            StepSegments(count = count, filled = step.index + 1, gap = if (count > 3) 2.dp else 4.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .heightIn(min = WORD_MIN_HEIGHT)
                    .hiddenFromAccessibility("Word ${step.index + 1} of $count"),
                contentAlignment = Alignment.Center,
            ) {
                WordPage(text = secret.page(step.part, step.index), passphrase = isPassphrase)
            }
            WalletWarningChip(text = "Never Photograph", modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(ClearAirSpacing.xs))
        }
    }
}

/**
 * Keeps a secret's text out of what accessibility services read: the node speaks [label] instead. The text stays on screen.
 * Shared by every screen that draws a recovery word, passphrase or key.
 */
internal fun Modifier.hiddenFromAccessibility(label: String): Modifier =
    clearAndSetSemantics { contentDescription = label }

/** The least room the word gets between the progress marks and the chip. */
private val WORD_MIN_HEIGHT = 89.dp

/** The mono face is 0.6 em wide, which sizes a word to the width of the page. */
private const val MONO_ADVANCE = 0.6f

/** The size of a word in sp at font scale 1.0, and of a passphrase. */
private const val WORD_SIZE_SP = 64f
private const val PASSPHRASE_SIZE_SP = 40f

/**
 * One word, large, in the mono face at weight 500, as it is: a BIP39 word is lowercase by definition. Its size is the smaller of 64 times the
 * font scale and the size at which its letters fill the width of the page less its two gutters, so the longest word stays on one line. A
 * passphrase word is shown exactly as typed, since its letter case is part of it, and it wraps when it is long.
 */
@Composable
private fun WordPage(text: String, passphrase: Boolean) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val size = if (passphrase) PASSPHRASE_SIZE_SP else minOf(WORD_SIZE_SP, maxWidth.value / (text.length.coerceAtLeast(1) * MONO_ADVANCE) / fontScale)
        Text(
            text = text,
            style = TextStyle(
                fontFamily = LocalMonoFamily.current,
                fontWeight = FontWeight.Medium,
                fontSize = size.sp,
                lineHeight = (size * WORD_LINE_HEIGHT).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
    }
}

private const val WORD_LINE_HEIGHT = 1.25f

/** Hide: an outlined capsule 40 dp high, in a 48 dp touch target. */
@Composable
private fun HideButton(onClick: () -> Unit) {
    val palette = lenslyClearPalette()
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .sizeIn(minWidth = ClearAirSpacing.touchTarget, minHeight = ClearAirSpacing.touchTarget)
            .tapHaptic(haptics, true)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .pressFeedback(interaction, enabled = true)
                .border(1.dp, palette.ink3, RoundedCornerShape(percent = 50))
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "Hide", style = MaterialTheme.typography.labelMedium.fullLine(), color = palette.ink)
        }
    }
}

/** Words or Passphrase: a segmented control on the raised track, the chosen part on the sheet fill. */
@Composable
private fun PartSelector(part: RevealPart, onSelect: (RevealPart) -> Unit) {
    val palette = lenslyClearPalette()
    val parts = listOf("Words" to RevealPart.WORDS, "Passphrase" to RevealPart.PASSPHRASE)
    Row(
        modifier = Modifier
            .segmentTrack(fill = palette.raised, outset = 4.dp)
            .padding(horizontal = 2.dp)
            .selectableGroup(),
    ) {
        for ((label, value) in parts) {
            val chosen = part == value
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(value) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .padding(vertical = 6.dp)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(if (chosen) palette.sheet else palette.raised)
                        .border(1.dp, if (chosen) palette.ink3 else palette.raised, RoundedCornerShape(percent = 50))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.fullLine(),
                        color = if (chosen) palette.ink else palette.ink2,
                    )
                }
            }
        }
    }
}
