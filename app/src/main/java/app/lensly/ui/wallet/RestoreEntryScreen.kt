package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.components.pressOutset
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LocalMonoFamily
import app.lensly.ui.theme.lenslyClearPalette

/**
 * UI state for [RestoreEntryScreen]. [words] are the committed words, where index 0 is word #1.
 * [activeIndex] is the word being typed. It equals words.size for a new word, and points at an
 * existing chip while that word is being re-edited. [prefix] is what has been typed for it so far.
 * [suggestions] are at most four BIP39 words that start with the prefix, from [Bip39Autocomplete].
 * [invalidChecksum] comes from the caller's validation of the full 24 words.
 */
data class RestoreState(
    val words: List<String> = emptyList(),
    val activeIndex: Int = 0,
    val prefix: String = "",
    val suggestions: List<String> = emptyList(),
    val invalidChecksum: Boolean = false,
)

private const val TITLE = "Restore Wallet"
private const val SLOTS_PER_ROW = 2
private val SLOT_GAP = 8.dp
private val SLOT_HEIGHT = 40.dp
private val SLOT_PADDING = 12.dp
private val FIELD_HEIGHT = 52.dp
private val SUGGESTION_HEIGHT = 56.dp
private const val SUGGESTION_COLUMNS = 4
private val SUGGESTION_GAP = 8.dp
private val SUGGESTION_PADDING = 4.dp

/** From this font scale the suggestions take two columns, as the approved design asks. */
private const val TWO_SUGGESTION_COLUMNS_FROM_FONT_SCALE = 1.5f

/** The help line under the word field, with the 4 dp above it. Its slot keeps its height when empty, so the word list does not move. */
private val HELP_SLOT_HEIGHT = 22.dp

/**
 * Restore flow: the owner types word #1 to #24 through [SecureKeyboard], and the screen lists
 * suggestions above the keyboard. Keyboard contract for the caller: a letter appends to [RestoreState.prefix];
 * SPACE or a suggestion tap commits the typed word, and the caller may also commit it as soon as no other BIP39 word starts
 * with it; a tap on a filled chip calls [onEditWord] with its index; DONE calls [onSubmit], which the caller uses to validate
 * the full phrase. Once all 24 words are in, the keyboard goes down and a Check Words button calls [onSubmit]. The keyboard is
 * up when the screen opens. A tap outside the word field or the system Back hides it, and a tap on the field, or on a chip to
 * edit its word, brings it back. The word being typed is kept in view above the keyboard. Words show in lowercase.
 * It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun RestoreEntryScreen(
    state: RestoreState,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onPickSuggestion: (String) -> Unit,
    onEditWord: (Int) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    val count = Mnemonic.WORD_COUNT
    val complete = state.words.size >= count
    val current = minOf(state.activeIndex + 1, count)
    // A prefix that no BIP39 word starts with can never become a word, so the field says so at once.
    val noMatch = state.prefix.isNotEmpty() && state.suggestions.isEmpty()
    var focused by rememberSaveable { mutableStateOf(true) }
    val activeSlot = remember { BringIntoViewRequester() }
    // The word being typed is kept in the list above the keyboard, when it becomes active and when the keyboard comes up.
    LaunchedEffect(state.activeIndex, focused) {
        if (state.activeIndex < count) activeSlot.bringIntoView()
    }
    // The last word settles the phrase: the keyboard goes down and Check Words is next. Nothing is submitted.
    LaunchedEffect(complete) {
        if (complete) focused = false
    }
    KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
        LenslyScreen(
            title = TITLE,
            modifier = modifier,
            scrollable = false,
            keyboardFooter = true,
            bottomAction = {
                if (complete) {
                    PillButton(
                        text = "Check Words",
                        onClick = onSubmit,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
                        accent = true,
                    )
                } else {
                    SuggestionRow(suggestions = state.suggestions, onPick = onPickSuggestion)
                }
                BottomSlot(visible = focused) {
                    SecureKeyboard(
                        onKey = onKey,
                        onBackspace = onBackspace,
                        onDone = onSubmit,
                    )
                }
            },
        ) {
            Spacer(Modifier.height(4.dp))
            FlowEyebrow("Word $current of $count")
            Spacer(Modifier.height(8.dp))
            FlowSteps(count = count, filled = state.words.size, barHeight = 4.dp, gap = 3.dp)
            Spacer(Modifier.height(24.dp))
            PrefixField(
                prefix = state.prefix,
                placeholder = if (complete) "All $count words entered" else "Type word $current",
                invalid = noMatch,
                focused = focused,
                onFocus = { focused = true },
            )
            if (state.invalidChecksum) {
                Spacer(Modifier.height(12.dp))
                InlineBanner(
                    title = "Invalid Checksum",
                    message = "These 24 words do not form a valid phrase. Check each word, in order.",
                    tone = BannerTone.Error,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = HELP_SLOT_HEIGHT)
                        .padding(top = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    when {
                        noMatch -> FlowSmall(text = "No word starts with these letters", color = lenslyClearPalette().rose)
                        state.prefix.isNotEmpty() -> FlowSmall(text = "Tap a suggestion, or press space")
                    }
                }
            }
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Two tiles to a row, or one when the widest BIP39 word would not fit half the width at this text size (#3524).
                val perRow = slotsPerRow(maxWidth)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(SLOT_GAP),
                ) {
                    Spacer(Modifier.height(4.dp))
                    (0 until count).chunked(perRow).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(SLOT_GAP),
                        ) {
                            row.forEach { index ->
                                WordSlot(
                                    index = index,
                                    state = state,
                                    onEdit = { edited ->
                                        focused = true
                                        onEditWord(edited)
                                    },
                                    reveal = activeSlot,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

/**
 * The word being typed, in lowercase. It shows a caret after the letters while it has focus, a 2 dp ink edge while it has focus, and the refusal
 * colour for the text and the edge when no BIP39 word matches them. A tap calls [onFocus].
 */
@Composable
private fun PrefixField(prefix: String, placeholder: String, invalid: Boolean, focused: Boolean, onFocus: () -> Unit) {
    val palette = lenslyClearPalette()
    val shape = RoundedCornerShape(16.dp)
    val edge = when {
        invalid -> palette.rose
        focused -> palette.ink
        else -> palette.hairline
    }
    val shown = buildAnnotatedString {
        append(prefix.lowercase())
        if (prefix.isNotEmpty() && focused) withStyle(SpanStyle(color = palette.sparkText)) { append("_") }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = FIELD_HEIGHT)
            .clip(shape)
            .border(if (focused || invalid) 2.dp else 1.dp, edge, shape)
            .clickable(role = Role.Button, onClick = onFocus)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (prefix.isEmpty()) {
            Text(text = placeholder, style = ClearAirType.rowTitle, color = palette.ink2)
        } else {
            Text(text = shown, style = ClearAirType.rowTitle, color = if (invalid) palette.rose else palette.ink)
        }
    }
}

/**
 * Suggestion pills above the keyboard, in equal columns: four, two from [TWO_SUGGESTION_COLUMNS_FROM_FONT_SCALE], and fewer when the widest
 * BIP39 word would not fit a pill, so a row wraps instead of cutting a word. The row keeps its height when empty, so the keyboard does not move.
 */
@Composable
private fun SuggestionRow(
    suggestions: List<String>,
    onPick: (String) -> Unit,
) {
    val palette = lenslyClearPalette()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SUGGESTION_HEIGHT)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val columns = suggestionColumns(maxWidth)
        Column(verticalArrangement = Arrangement.spacedBy(SUGGESTION_GAP)) {
            suggestions.chunked(columns).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SUGGESTION_GAP)) {
                    repeat(columns) { column ->
                        val word = row.getOrNull(column)
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            if (word != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pressOutset(
                                            Modifier.clip(RoundedCornerShape(percent = 50)).clickable(role = Role.Button) { onPick(word) },
                                            vertical = 4.dp,
                                        )
                                        .heightIn(min = SLOT_HEIGHT)
                                        .clip(RoundedCornerShape(percent = 50))
                                        .background(palette.raised)
                                        .padding(horizontal = SUGGESTION_PADDING),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(text = word, style = ClearAirType.label, color = palette.ink, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** How many suggestion pills fit a row of [width]: [SUGGESTION_COLUMNS], two at large text, halved until the widest BIP39 word fits a pill. */
@Composable
private fun suggestionColumns(width: Dp): Int {
    val pill = widestTextWidth(Bip39Wordlist.words, ClearAirType.label) + SUGGESTION_PADDING * 2
    val most = if (LocalDensity.current.fontScale >= TWO_SUGGESTION_COLUMNS_FROM_FONT_SCALE) 2 else SUGGESTION_COLUMNS
    return generateSequence(most) { it / 2 }.takeWhile { it >= 1 }.firstOrNull { pill * it + SUGGESTION_GAP * (it - 1) <= width } ?: 1
}

/**
 * One of the 24 slots. A filled slot shows its number and word at its start, so the numbers line up in columns, and tapping it edits that
 * word. The active slot has a 2 dp ink edge. An empty slot shows only its number, in the middle. Every slot is the same width. The
 * hidden row of a filled slot fills the slot's content width whatever the word, so its accessibility bounds do not reveal the word's
 * letter count.
 */
@Composable
private fun WordSlot(
    index: Int,
    state: RestoreState,
    onEdit: (Int) -> Unit,
    reveal: BringIntoViewRequester,
    modifier: Modifier = Modifier,
) {
    val palette = lenslyClearPalette()
    val filled = index < state.words.size
    val active = index == state.activeIndex
    val shape = RoundedCornerShape(percent = 50)
    val edge = when {
        active -> palette.ink
        filled -> palette.raised
        else -> palette.hairline
    }
    Box(
        modifier = modifier
            .then(if (active) Modifier.bringIntoViewRequester(reveal) else Modifier)
            .then(
                if (filled) Modifier.pressOutset(Modifier.clip(shape).clickable(role = Role.Button) { onEdit(index) }, vertical = 4.dp)
                else Modifier,
            )
            .heightIn(min = SLOT_HEIGHT)
            .clip(shape)
            .background(if (filled) palette.raised else Color.Transparent, shape)
            .border(if (active) 2.dp else 1.dp, edge, shape)
            .padding(horizontal = SLOT_PADDING, vertical = 4.dp),
        contentAlignment = if (filled) Alignment.CenterStart else Alignment.Center,
    ) {
        val label = "Word ${index + 1} of ${Mnemonic.WORD_COUNT}"
        Row(
            modifier = if (filled) Modifier.fillMaxWidth().hiddenFromAccessibility(label) else Modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "%02d".format(index + 1),
                style = numberStyle(),
                color = if (active && !filled) palette.ink else palette.ink2,
            )
            if (filled) {
                Text(text = state.words[index], style = wordStyle(), color = palette.ink, maxLines = 1)
            }
        }
    }
}

/** The number of a word tile: the caption role in mono. */
@Composable
private fun numberStyle(): TextStyle = ClearAirType.caption.copy(fontFamily = LocalMonoFamily.current)

/** The word of a tile: the address face at 15 sp, in weight 500. */
@Composable
private fun wordStyle(): TextStyle = ClearAirType.address.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, letterSpacing = 0.sp)

/**
 * How many word tiles fit a row of [width]: [SLOTS_PER_ROW], or one when the widest word of the BIP39 list would not fit
 * a tile of that row. The widest word is measured once for each text size.
 */
@Composable
private fun slotsPerRow(width: Dp): Int {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = wordStyle()
    val numberStyle = numberStyle()
    val density = LocalDensity.current
    val tile = remember(measurer, style, numberStyle, density) {
        val word = Bip39Wordlist.words.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }
        val number = measurer.measure("24", numberStyle, maxLines = 1, softWrap = false).size.width
        with(density) { word.toDp() + number.toDp() } + SLOT_GAP + SLOT_PADDING * 2 + 4.dp
    }
    return if (tile * SLOTS_PER_ROW + SLOT_GAP * (SLOTS_PER_ROW - 1) <= width) SLOTS_PER_ROW else 1
}
