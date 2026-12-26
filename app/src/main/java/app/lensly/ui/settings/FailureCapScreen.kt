package app.lensly.ui.settings

import androidx.compose.ui.platform.testTag
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.LocalLenslyClearPalette
import androidx.compose.material3.HorizontalDivider
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.SettingsIsland
import app.lensly.ui.components.SliderSetting
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.wallet.PasswordStep
import app.lensly.ui.wallet.StepHeader

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 3_600_000L

/**
 * The wrong password lockout caps the owner may choose, from 10 s to 1 h. Shorter caps are not offered, because they make guessing
 * faster. The default is [DEFAULT], 1 min: the cap a vault that has never saved one uses, which the slider captions as Default.
 * [capMs] is the longest wait after a wrong try.
 */
enum class FailureCapChoice(val label: String, val capMs: Long) {
    TEN_SECONDS("10 s", 10_000L),
    THIRTY_SECONDS("30 s", 30_000L),
    ONE_MINUTE("1 min", 60_000L),
    FIVE_MINUTES("5 min", 300_000L),
    FIFTEEN_MINUTES("15 min", 900_000L),
    ONE_HOUR("1 h", 3_600_000L);

    /** The settings row's value, such as "Up to 1 min". The default cap says so. */
    val summary: String
        get() = "Up to ${formatWait(capMs)}" + if (capMs == FailureLimits.DEFAULT_CAP_MS) " (default)" else ""

    companion object {
        /** The default cap, 1 min, which a vault that has never saved one uses. */
        val DEFAULT: FailureCapChoice = ONE_MINUTE

        /** The choice a saved cap stands for. A missing cap is the default. The app saves only these caps, so any other value reads as the default. */
        fun of(capMs: Long?): FailureCapChoice {
            val cap = capMs ?: FailureLimits.DEFAULT_CAP_MS
            return entries.firstOrNull { it.capMs == cap } ?: DEFAULT
        }
    }
}

/** Where the cap change is: the choice, then the App Password. */
sealed interface FailureCapStep {
    /** The owner picks a cap and continues. */
    data object Choose : FailureCapStep

    /**
     * The owner continued with [choice] and [eraseAfter]. The App Password is asked, and [busy] while it is checked. [cancelled] when the device
     * check of the last try was cancelled or failed. [delayed] when that try was made during a Failure Delay.
     */
    data class Password(
        val choice: FailureCapChoice,
        val eraseAfter: Int,
        val busy: Boolean,
        val refused: Boolean = false,
        val cancelled: Boolean = false,
        val delayed: Boolean = false,
    ) : FailureCapStep
}

/**
 * The wrong password lockout, in two steps. On the first, the owner picks the longest wait on a slider, and how many wrong tries in
 * a row erase the vault. The screen shows the waits that follow each wrong try under the pick. The second step asks for the App
 * Password, and the caller checks it before anything is saved, because the lockout is a security setting. [saved] and [savedErase]
 * are the cap and the erase count in force, null while they are read. [selected] and [selectedErase] are the owner's picks, or null
 * before one is made, and the saved values are shown until then. Continue is off until a pick differs from what is saved.
 */
@Composable
fun FailureCapScreen(
    step: FailureCapStep,
    saved: FailureCapChoice?,
    selected: FailureCapChoice?,
    savedErase: Int?,
    selectedErase: Int?,
    passwordLength: Int,
    onSelect: (FailureCapChoice) -> Unit,
    onSelectErase: (Int) -> Unit,
    onContinue: () -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    /** The line near the erase on the App Password step, such as "2 tries left before this vault is erased". */
    warning: String? = null,
    waitMs: Long? = null,
    modifier: Modifier = Modifier,
) {
    when (step) {
        FailureCapStep.Choose -> ChooseContent(
            saved = saved,
            shown = selected ?: saved,
            savedErase = savedErase,
            shownErase = selectedErase ?: savedErase,
            onSelect = onSelect,
            onSelectErase = onSelectErase,
            onContinue = onContinue,
            onBack = onBack,
            modifier = modifier,
        )
        is FailureCapStep.Password -> PasswordStep(
            busy = step.busy,
            refused = step.refused,
            cancelled = step.cancelled,
            waitMs = waitMs,
            length = passwordLength,
            onKey = onKey,
            onBackspace = onBackspace,
            onSubmit = onSubmit,
            onBack = onBack,
            modifier = modifier,
            title = TITLE,
            prompt = "Enter your Application Password to save this lockout.",
            stepCount = STEP_COUNT,
            step = 2,
            warning = warning,
        )
    }
}

@Composable
private fun ChooseContent(
    saved: FailureCapChoice?,
    shown: FailureCapChoice?,
    savedErase: Int?,
    shownErase: Int?,
    onSelect: (FailureCapChoice) -> Unit,
    onSelectErase: (Int) -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    val canContinue = (shown != null && saved != null && shown != saved) ||
        (shownErase != null && savedErase != null && shownErase != savedErase)
    LenslyScreen(
        title = TITLE,
        modifier = modifier,
        onBack = onBack,
        bottomAction = {
            PillButton(
                text = "Continue",
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth(),
                accent = true,
                enabled = canContinue,
            )
        },
    ) {
        val clear = LocalLenslyClearPalette.current != null
        StepHeader(step = 1, count = STEP_COUNT)
        Spacer(Modifier.height(if (clear) LenslySpacing.md else LenslySpacing.lg))
        Text(
            text = "When someone enters a wrong Application Password, Lensly makes them wait before the next try. Each wrong try " +
                "doubles the wait: 10 s, 20 s, 40 s… This setting sets the longest wait.",
            style = bodyText(clear),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(LenslySpacing.xs))
        Text(
            text = "During the first 7 days after setup, no wait is longer than 10 s.",
            style = bodyText(clear),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsIsland("Wait") {
            SliderSetting(
                title = "Longest Wait",
                options = FailureCapChoice.entries,
                selected = shown,
                label = { it.label },
                onSelect = onSelect,
                caption = { if (it.capMs == FailureLimits.DEFAULT_CAP_MS) "Default" else null },
            )
            if (shown != null) {
                Spacer(Modifier.height(LenslySpacing.md))
                WaitSteps(choice = shown)
            }
        }
        if (clear) {
            // The hairline that closes the wait block sits on the edge of the next section.
            Spacer(Modifier.height(CLEAR_RULE_GAP))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        SettingsIsland("Erase") {
            SliderSetting(
                title = "Erase After",
                options = ERASE_OPTIONS,
                selected = shownErase,
                label = { "$it tries" },
                onSelect = onSelectErase,
                caption = { if (it == FailureLimits.DEFAULT_WIPE_AFTER) "Default" else null },
            )
        }
        Spacer(Modifier.height(LenslySpacing.xs))
        Text(
            text = "After this many wrong tries in a row, Lensly erases this vault. It warns you " +
                "${FailureLimits.WARN_TRIES_LEFT} tries before that. This cannot be turned off.",
            style = bodyText(clear),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The erase counts the owner may choose: 3 to 20 wrong tries in a row. */
private val ERASE_OPTIONS: List<Int> = (FailureLimits.MIN_WIPE_AFTER..FailureLimits.MAX_WIPE_AFTER).toList()

/**
 * The waits after the first wrong tries under [choice], one bar to each. The bars grow toward the longest wait, and a bar at the
 * cap is drawn in the accent colour, the spark under LenslyClearTheme. A choice whose cap none of the waits shown reaches has no
 * accent bar. The bars move when the choice changes. The row reads as one line to a screen reader.
 */
@Composable
private fun WaitSteps(choice: FailureCapChoice) {
    val steps = waitSteps(choice)
    val cap = choice.capMs
    val clear = LocalLenslyClearPalette.current != null
    val tallest = steps.max()
    val description = "Waits after wrong tries: " + steps.joinToString(", ") { formatWait(it) }
    Column(modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description }) {
        Text(
            text = if (clear) "Wait after Each Wrong Try".uppercase() else "Wait after Each Wrong Try",
            style = if (clear) ClearAirType.eyebrow.fullLine() else MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(LenslySpacing.xs))
        Row(
            modifier = Modifier.fillMaxWidth().height(if (clear) CLEAR_STEPS_AREA else STEPS_AREA),
            horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
            verticalAlignment = Alignment.Bottom,
        ) {
            for (wait in steps) {
                WaitBar(wait = wait, tallest = tallest, atCap = wait == cap, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/** One step of [WaitSteps]: its wait above a bar whose height is the share of [tallest] that [wait] takes. */
@Composable
private fun WaitBar(wait: Long, tallest: Long, atCap: Boolean, modifier: Modifier) {
    val reduced = LocalReducedMotion.current
    val target = BAR_MIN + (BAR_MAX - BAR_MIN) * (wait.toFloat() / tallest)
    val animated by animateDpAsState(
        targetValue = target,
        label = "wait-bar",
    )
    // Under reduced motion the bar takes its height at once.
    val height = if (reduced) target else animated
    val clear = LocalLenslyClearPalette.current
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = formatWait(wait),
            style = if (clear != null) ClearAirType.small.fullLine() else MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(if (clear != null) 3.dp else LenslySpacing.xxs))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .testTag(WAIT_BAR_TAG)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(
                    when {
                        // The approved Lensly look draws the bars at the cap in the spark.
                        clear != null -> if (atCap) clear.spark else clear.raised
                        atCap -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
        )
    }
}

/** The test tag of each wait bar. */
internal const val WAIT_BAR_TAG = "wait-bar"

/** How many wrong tries the wait steps show. */
private const val STEP_TRIES = 5

/**
 * The wait after each of the first [STEP_TRIES] wrong tries under [choice], from the domain's own policy. The learning week is left
 * out, so each wait is the one the choice sets, not the 10 s cap of the first week.
 */
internal fun waitSteps(choice: FailureCapChoice): List<Long> {
    return (1..STEP_TRIES).map { FailureLimits.delayFor(it, choice.capMs) }
}

/** A wait as the choices name it: "10 s", "1 min", "80 s", "1 h". */
internal fun formatWait(ms: Long): String = when {
    ms < MINUTE_MS || (ms % MINUTE_MS != 0L && ms < HOUR_MS) -> "${ms / 1_000} s"
    ms < HOUR_MS -> "${ms / MINUTE_MS} min"
    else -> "${ms / HOUR_MS} h"
}

private const val TITLE = "Wrong Password Lockout"
private const val STEP_COUNT = 2
/** The height of the tallest bar, of the area that holds a step's label and bar, and of the shortest bar. */
private val BAR_MAX: Dp = 56.dp
private val STEPS_AREA: Dp = 80.dp
private val BAR_MIN: Dp = 6.dp

/** The area of the waits under LenslyClearTheme: a 18 dp label, 3 dp, and the tallest bar. */
private val CLEAR_STEPS_AREA: Dp = 77.dp

/** The space above the hairline that closes the wait block under LenslyClearTheme. */
private val CLEAR_RULE_GAP: Dp = 11.dp

/** The size of the page's own text: the body role under LenslyClearTheme, with the whole line of the frames. */
@Composable
private fun bodyText(clear: Boolean) = if (clear) MaterialTheme.typography.bodyMedium.fullLine() else MaterialTheme.typography.bodyMedium
