package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.theme.LenslyClearTheme

/**
 * Height of the slot that reports a wrong word: one line of the note. It is kept even when there is no error, so the choices do not move.
 */
private val ERROR_HEIGHT = 43.dp

/**
 * Quiz that checks the owner wrote the words down. It asks for one word by position and offers four
 * shuffled choices. A wrong pick shows an error, and the caller restarts the quiz (see [MnemonicQuiz]).
 * It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun MnemonicConfirmScreen(
    state: ConfirmState,
    onPick: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    LenslyScreen(
        title = "Check Words",
        modifier = modifier,
        onBack = onBack,
    ) {
        Spacer(Modifier.height(8.dp))
        FlowEyebrow("Check ${state.step + 1} of ${state.total}")
        Spacer(Modifier.height(8.dp))
        FlowSteps(count = state.total, filled = state.step + 1, barHeight = 3.dp, gap = 8.dp)
        Spacer(Modifier.height(20.dp))
        FlowTitle("Word #${state.position}")
        Spacer(Modifier.height(8.dp))
        FlowSmall("Pick the word at this position.")
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = ERROR_HEIGHT),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (state.failed) {
                InlineBanner(message = "Wrong word. The quiz starts again.", tone = BannerTone.Error)
            }
        }
        Spacer(Modifier.height(24.dp))
        state.choices.forEach { choice ->
            PillButton(
                text = choice,
                onClick = { onPick(choice) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}
