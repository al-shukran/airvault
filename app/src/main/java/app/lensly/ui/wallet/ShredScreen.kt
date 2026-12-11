package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.DestructiveButton
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslySpacing

/** The words of one destructive screen: its title, the App Password prompt, the warning, and the label of the action. */
data class ShredCopy(
    val title: String,
    val prompt: String,
    val warningTitle: String,
    val warning: String,
    val action: String,
)

/** Delete Wallet and Wipe have two steps: the App Password, then the warning with its confirmation. */
private const val SHRED_STEP_COUNT = 2

private const val BUSY_ALPHA = 0.4f

/**
 * A destructive action, one step at a time: the App Password, then the warning with CANCEL and the action. Nothing here
 * erases anything, since the route does that on confirm. [ShredStep.Ended] draws nothing, since the route leaves. The page takes the Lensly
 * Clear look (the 2026-12-11 settings design), and the action is the red button.
 */
@Composable
fun ShredScreen(
    step: ShredStep,
    copy: ShredCopy,
    passwordLength: Int,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    when (step) {
        is ShredStep.Password -> PasswordStep(
            busy = step.busy,
            length = passwordLength,
            onKey = onKey,
            onBackspace = onBackspace,
            onSubmit = onSubmit,
            onBack = onBack,
            modifier = modifier,
            title = copy.title,
            prompt = copy.prompt,
            stepCount = SHRED_STEP_COUNT,
        )
        is ShredStep.Confirm -> ConfirmStep(
            busy = step.busy,
            copy = copy,
            onConfirm = onConfirm,
            onBack = onBack,
            modifier = modifier,
        )
        is ShredStep.Ended -> Unit
    }
}

@Composable
private fun ConfirmStep(
    busy: Boolean,
    copy: ShredCopy,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    LenslyScreen(
        title = copy.title,
        onBack = onBack,
        modifier = modifier,
        bottomAction = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LenslySpacing.sm),
            ) {
                // While erasing both buttons are drawn at 40% and ignore taps, as the approved frame shows.
                val busyLook = Modifier.alpha(if (busy) BUSY_ALPHA else 1f).semantics(mergeDescendants = true) { if (busy) disabled() }
                PillButton(
                    text = "Cancel",
                    onClick = { if (!busy) onBack() },
                    modifier = Modifier.weight(1f).then(busyLook),
                )
                DestructiveButton(
                    text = copy.action,
                    onClick = { if (!busy) onConfirm() },
                    modifier = Modifier.weight(1f).then(busyLook),
                )
            }
        },
    ) {
        StepHeader(step = 2, count = SHRED_STEP_COUNT)
        Spacer(Modifier.height(LenslySpacing.lg))
        ScreenHeadline(text = "Warning")
        Spacer(Modifier.height(LenslySpacing.lg))
        InlineBanner(
            title = copy.warningTitle,
            message = copy.warning,
            tone = BannerTone.Error,
        )
    }
}
