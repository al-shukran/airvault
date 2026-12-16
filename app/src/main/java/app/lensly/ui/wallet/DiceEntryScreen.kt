package app.lensly.ui.wallet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.app.HideDelay
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette
import java.security.SecureRandom
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** How many of the newest entries the strip shows. */
private const val RECENT_ENTRIES = 20

/** A die face button: at least 88 dp, and tall enough that a wrong face is hard to hit by mistake. */
private val DIE_BUTTON_HEIGHT = 112.dp

/** A coin side button: at least 120 dp. */
private val COIN_BUTTON_HEIGHT = 140.dp

/** The Undo control is deliberately smaller than the value buttons and sits apart from them. */
private val UNDO_HEIGHT = 48.dp

/** Size of the pips drawn on a die face. */
private val DIE_PIP_SIZE = 44.dp

/** Size of the coin drawn on a coin button. */
private val COIN_ICON_SIZE = 64.dp


/** Test tag of the Undo control. */
const val UNDO_TAG = "entry-undo"

/** Test tag of the recent-entries strip, whose text is the newest entries. */
const val RECENT_STRIP_TAG = "entry-recent"

/** Test tag of the value tile at [index] in the grid. The tile moves its face around, so the tag is the position. */
fun tileTag(index: Int): String = "entry-tile-$index"

/** Test tag of the last-entries row above the value buttons. */
const val LAST_ENTRIES_TAG = "entry-last"

/** How many of the newest entries the last-entries row shows. The newest always sits in the rightmost slot. */
private const val LAST_SLOTS = 5

/** Height of the last-entries row. */
private val LAST_ROW_HEIGHT = 72.dp

/** Size of a die face or coin in a last-entries slot. */
private val LAST_FACE_SIZE = 44.dp

/**
 * Dice or coin entry for the seed ceremony. The owner taps one face at a time. [entered] is the full
 * record so far, and [onSymbol] is called with one more face. Taps are never refused for reaching a
 * count; only [EntropyTargets.MAX_SYMBOLS] stops them. DONE enables at [minimumCount], and
 * [fullStrengthCount] is where the entry reaches its full 256 bits. Undo is off until the first face.
 * Every tap on a value tile records one entry, and every Undo tap removes one. Each of those taps then hides
 * the tiles and reorders them with [random], and they are shown again after a random delay from [hideDelay], by default
 * 100 ms to 1 s. While they
 * are hidden, the tiles, Undo and Done take no taps. [random] draws the shuffles and the delay, and [hideFor]
 * waits out the delay. Both are injected so tests can run without real time or real randomness.
 *
 * The page takes the Lensly Clear look (the 2026-12-11 onboarding design). The strip of the last faces, the value tiles and the bottom
 * buttons keep today's boxes and the 16 dp gutter of the entry pad, and only their colours change. The values above them sit on the 20 dp
 * page gutter.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiceEntryScreen(
    mode: EntropyMode,
    entered: String,
    minimumCount: Int,
    fullStrengthCount: Int,
    onSymbol: (Char) -> Unit,
    onBackspace: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    hideDelay: HideDelay = HideDelay.DEFAULT,
    random: SecureRandom = remember { SecureRandom() },
    hideFor: suspend (durationMs: Long) -> Unit = { delay(it) },
) = LenslyClearTheme {
    val tiles = remember(mode, random, hideDelay) { EntryTiles(mode, random, hideDelay) }
    val hidden = tiles.hidden
    LaunchedEffect(hidden) {
        if (hidden) {
            hideFor(tiles.hideDelayMs())
            tiles.reveal()
        }
    }
    val progress = entropyProgress(mode, entered.length, minimumCount, fullStrengthCount)
    val complete = entered.length >= minimumCount
    val atCap = entered.length >= EntropyTargets.MAX_SYMBOLS
    val unit = if (mode == EntropyMode.Dice) "rolls" else "flips"
    LenslyScreen(
        title = if (mode == EntropyMode.Dice) "Roll the Dice" else "Flip the Coins",
        modifier = modifier,
        scrollable = false,
        gutter = PAD_GUTTER,
        bottomAction = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LenslySpacing.sm),
            ) {
                UndoControl(
                    enabled = entered.isNotEmpty() && !hidden,
                    onClick = { if (tiles.hide()) onBackspace() },
                )
                PillButton(
                    text = "Done",
                    onClick = onDone,
                    accent = true,
                    enabled = complete && !hidden,
                    modifier = Modifier.weight(1f).heightIn(min = DONE_HEIGHT),
                )
            }
        },
    ) {
        Spacer(Modifier.height(LenslySpacing.xs))
        Column(modifier = Modifier.padding(horizontal = PAGE_INSET)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xl),
                verticalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
            ) {
                Stat(label = unit, value = "${entered.length}")
                Stat(label = "Bits of $FULL_STRENGTH_BITS", value = "${progress.bits.roundToInt()}")
            }
            Spacer(Modifier.height(LenslySpacing.md))
            FlowEyebrow("Recent")
            Spacer(Modifier.height(LenslySpacing.xs))
            if (entered.isEmpty()) {
                Text(
                    text = "Tap a face to start.",
                    style = MaterialTheme.typography.bodyMedium.fullLine(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Box(modifier = Modifier.fillMaxWidth().height(with(LocalDensity.current) { RECENT_STYLE.lineHeight.toDp() }), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = recentStrip(entered),
                        modifier = Modifier.fillMaxWidth().wrapContentHeight(align = Alignment.CenterVertically, unbounded = true).testTag(RECENT_STRIP_TAG),
                        style = RECENT_STYLE,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(LenslySpacing.md))
            ProgressTrack(fraction = progress.fraction)
            Spacer(Modifier.height(LenslySpacing.sm))
            EntryStatus(status = progress.status, minimumCount = minimumCount, unit = unit)
        }

        Spacer(Modifier.weight(1f))

        LastEntriesRow(mode = mode, entered = entered)
        Spacer(Modifier.height(LenslySpacing.sm))
        EntryPad(
            mode = mode,
            faces = tiles.faces,
            hidden = hidden,
            onTile = { index -> if (!atCap) tiles.tap(index)?.let(onSymbol) },
        )
        Spacer(Modifier.height(LenslySpacing.lg))
    }
}

/** The 16 dp gutter of the entry pad, which keeps today's boxes. */
private val PAD_GUTTER = 16.dp

/** How far the values above the pad sit in from the pad's gutter, to the 20 dp page gutter. */
private val PAGE_INSET = 4.dp

/** The bottom Done button keeps today's 56 dp. */
private val DONE_HEIGHT = 56.dp

/** The count of a header figure: the title role in the mono face, medium weight. */
private val STAT_STYLE = ClearAirType.titleXL.copy(fontFamily = ClearAirType.rowValue.fontFamily, fontWeight = FontWeight.Medium).fullLine()

/** The recent faces: the row value face at 16/20. */
private val RECENT_STYLE = ClearAirType.rowValue.copy(fontSize = 16.sp, lineHeight = 20.sp).fullLine()

/** One figure in the header: a muted label over a large number. */
@Composable
private fun Stat(label: String, value: String) {
    Column {
        FlowEyebrow(label)
        // The mono face is taller than its 30 sp line, so the value is centred in a box of that line and may overflow it by a few dp.
        Box(modifier = Modifier.height(with(LocalDensity.current) { STAT_STYLE.lineHeight.toDp() }), contentAlignment = Alignment.CenterStart) {
            Text(
                text = value,
                modifier = Modifier.wrapContentHeight(align = Alignment.CenterVertically, unbounded = true),
                style = STAT_STYLE,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

/** The entry status is a polite live region, so a screen reader hears what the entry needs next and when Done is enabled (#4118). */
private val LIVE_STATUS_MODIFIER = Modifier.semantics { liveRegion = LiveRegionMode.Polite }

/** What the entry needs next: how many more symbols reach DONE, or that it is full strength. */
@Composable
private fun EntryStatus(status: EntropyStatus, minimumCount: Int, unit: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
    ) {
        when (status) {
            EntropyStatus.BelowMinimum -> FlowEyebrow("At least $minimumCount $unit", modifier = LIVE_STATUS_MODIFIER)
            EntropyStatus.MinimumReached ->
                FlowEyebrow("Minimum reached · keep going for $FULL_STRENGTH_BITS bits", modifier = LIVE_STATUS_MODIFIER)
            EntropyStatus.FullStrength -> {
                FullStrengthChip()
                FlowEyebrow("You may continue or tap done", modifier = LIVE_STATUS_MODIFIER)
            }
        }
    }
}

/** The newest [RECENT_ENTRIES] entries, with a leading ellipsis when older entries are hidden. */
private fun recentStrip(entered: String): String {
    val tail = entered.takeLast(RECENT_ENTRIES)
    return if (entered.length > RECENT_ENTRIES) "…$tail" else tail
}

/** Outlined chip shown once the entry reaches full strength: a hairline capsule, 24 dp high, with the label role in ink. */
@Composable
private fun FullStrengthChip() {
    Box(
        modifier = Modifier
            .heightIn(min = 24.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(percent = 50))
            .padding(horizontal = LenslySpacing.sm, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Full $FULL_STRENGTH_BITS-bit",
            style = MaterialTheme.typography.labelMedium.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * The last [LAST_SLOTS] entries as faces, right-aligned so the newest is always in the rightmost slot, which has an
 * accent border. Empty slots are outlined placeholders. The row is spoken as the entries, oldest first.
 */
@Composable
private fun LastEntriesRow(mode: EntropyMode, entered: String) {
    val slots: List<Char?> = List(LAST_SLOTS) { index -> entered.getOrNull(entered.length - LAST_SLOTS + index) }
    val spoken = entered.takeLast(LAST_SLOTS).toList().joinToString(", ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(LAST_ROW_HEIGHT)
            .testTag(LAST_ENTRIES_TAG)
            .semantics {
                contentDescription = if (spoken.isEmpty()) "No entries yet" else "Last entries: $spoken"
            },
        horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
    ) {
        slots.forEachIndexed { index, symbol ->
            LastSlot(
                mode = mode,
                symbol = symbol,
                newest = index == LAST_SLOTS - 1 && symbol != null,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

/** One slot of the last-entries row: the face when filled, an outline when empty, accent when newest. */
@Composable
private fun LastSlot(mode: EntropyMode, symbol: Char?, newest: Boolean, modifier: Modifier) {
    val border = if (newest) {
        Modifier.border(2.dp, lenslyClearPalette().sparkText, MaterialTheme.shapes.medium)
    } else {
        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
    }
    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .background(
                if (symbol != null) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
                MaterialTheme.shapes.medium,
            )
            .then(border),
        contentAlignment = Alignment.Center,
    ) {
        when {
            symbol == null -> Unit
            mode == EntropyMode.Dice -> DieFace(face = symbol - '0', faceSize = LAST_FACE_SIZE)
            else -> CoinMark(side = symbol, markSize = LAST_FACE_SIZE)
        }
    }
}

/** The value tiles for [mode], showing [faces] in tile order. [onTile] is called with the index of a tapped tile. */
@Composable
private fun EntryPad(mode: EntropyMode, faces: List<Char>, hidden: Boolean, onTile: (Int) -> Unit) {
    when (mode) {
        EntropyMode.Dice -> DicePad(faces, hidden, onTile)
        EntropyMode.Coins -> CoinPad(faces, hidden, onTile)
    }
}

/** The six dice tiles in a 3 by 2 grid that fills the width, with a 12 dp gap. */
@Composable
private fun DicePad(faces: List<Char>, hidden: Boolean, onTile: (Int) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LenslySpacing.sm),
    ) {
        for (row in 0..1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LenslySpacing.sm),
            ) {
                for (index in row * 3 until row * 3 + 3) {
                    val face = faces[index] - '0'
                    EntryTile(
                        index = index,
                        hidden = hidden,
                        label = "Roll $face",
                        modifier = Modifier.weight(1f).height(DIE_BUTTON_HEIGHT),
                        onTile = onTile,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(LenslySpacing.xxs),
                        ) {
                            DieFace(face = face, faceSize = DIE_PIP_SIZE)
                            Text(
                                text = face.toString(),
                                style = MaterialTheme.typography.headlineLarge.copy(fontSize = 28.sp, lineHeight = 32.sp),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Heads and Tails side by side, with a 16 dp gap. Each is tall and wide, so either is easy to tap. */
@Composable
private fun CoinPad(faces: List<Char>, hidden: Boolean, onTile: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LenslySpacing.md),
    ) {
        for (index in faces.indices) {
            val side = faces[index]
            val label = if (side == 'H') "Heads" else "Tails"
            EntryTile(
                index = index,
                hidden = hidden,
                label = label,
                modifier = Modifier.weight(1f).height(COIN_BUTTON_HEIGHT),
                onTile = onTile,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LenslySpacing.xxs),
                ) {
                    CoinMark(side = side, markSize = COIN_ICON_SIZE)
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/**
 * One value tile at [index]. Its label follows the face it shows. While the tiles are [hidden] it is disabled, reads
 * "Shuffling", and shows no face, so a tap cannot land on a face the owner cannot see.
 */
@Composable
private fun EntryTile(
    index: Int,
    hidden: Boolean,
    label: String,
    modifier: Modifier,
    onTile: (Int) -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    EntryButton(
        tag = tileTag(index),
        description = if (hidden) "Shuffling" else label,
        enabled = !hidden,
        modifier = modifier,
        onClick = { onTile(index) },
    ) {
        if (hidden) {
            Text(
                text = "Shuffling…",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            content()
        }
    }
}

/** A coin drawn as a ring with its side letter inside. */
@Composable
private fun CoinMark(side: Char, markSize: Dp) {
    Box(
        modifier = Modifier
            .size(markSize)
            .border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = side.toString(),
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = (markSize.value * 0.42f).sp, lineHeight = (markSize.value * 0.5f).sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * A value button: a large surface tile that shrinks and dims while pressed and plays the key haptic on
 * every tap. [description] is what a screen reader says. When not [enabled] it takes no taps and plays no
 * haptic, and its content is the covered tile's word.
 */
@Composable
private fun EntryButton(
    tag: String,
    description: String,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberKeyHaptics()
    Box(
        modifier = modifier
            .testTag(tag)
            .pressFeedback(interaction, enabled = true)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)
            .tapHaptic(haptics, enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** Small outlined pill that removes the last entry. Kept apart from the value buttons, in the bottom bar. */
@Composable
private fun UndoControl(enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberKeyHaptics()
    Box(
        modifier = Modifier
            .testTag(UNDO_TAG)
            .height(UNDO_HEIGHT)
            .pressFeedback(interaction, enabled = true)
            .clip(LenslyPillShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, LenslyPillShape)
            .tapHaptic(haptics, enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = LenslySpacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Undo",
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Pip centres for each face, as fractions of the die's width and height. */
private const val PIP_NEAR = 0.3f
private const val PIP_MID = 0.5f
private const val PIP_FAR = 0.7f

private val DIE_PIPS: Map<Int, List<Offset>> = mapOf(
    1 to listOf(Offset(PIP_MID, PIP_MID)),
    2 to listOf(Offset(PIP_NEAR, PIP_NEAR), Offset(PIP_FAR, PIP_FAR)),
    3 to listOf(Offset(PIP_NEAR, PIP_NEAR), Offset(PIP_MID, PIP_MID), Offset(PIP_FAR, PIP_FAR)),
    4 to listOf(
        Offset(PIP_NEAR, PIP_NEAR), Offset(PIP_FAR, PIP_NEAR),
        Offset(PIP_NEAR, PIP_FAR), Offset(PIP_FAR, PIP_FAR),
    ),
    5 to listOf(
        Offset(PIP_NEAR, PIP_NEAR), Offset(PIP_FAR, PIP_NEAR), Offset(PIP_MID, PIP_MID),
        Offset(PIP_NEAR, PIP_FAR), Offset(PIP_FAR, PIP_FAR),
    ),
    6 to listOf(
        Offset(PIP_NEAR, PIP_NEAR), Offset(PIP_FAR, PIP_NEAR),
        Offset(PIP_NEAR, PIP_MID), Offset(PIP_FAR, PIP_MID),
        Offset(PIP_NEAR, PIP_FAR), Offset(PIP_FAR, PIP_FAR),
    ),
)

/** A die face drawn as a rounded square outline with its pips, in the light on-surface colour. */
@Composable
private fun DieFace(face: Int, faceSize: Dp, color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(Modifier.size(faceSize)) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.06f
        drawRoundRect(
            color = color,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(w - stroke, h - stroke),
            cornerRadius = CornerRadius(w * 0.18f),
            style = Stroke(width = stroke),
        )
        val pipRadius = w * 0.075f
        for (pip in DIE_PIPS.getValue(face)) {
            drawCircle(color = color, radius = pipRadius, center = Offset(pip.x * w, pip.y * h))
        }
    }
}
