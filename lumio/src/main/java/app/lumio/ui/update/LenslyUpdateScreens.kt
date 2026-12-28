package app.lumio.ui.update

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lensly.ui.theme.fullLine
import app.lumio.ui.firstrun.NumberedStep
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirPageTopBar
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.NoteCard

private val BODY = ClearAirType.body.fullLine()
private val GATE_TITLE = ClearAirType.titleXL.copy(lineBreak = LineBreak.Heading).fullLine()
private const val GUIDE_TITLE = "How to Update Safely"

/**
 * The third warning, in place of the wallet: the way to update, the way to pair again, and the word that goes on without the fix. [onKeep] runs only once
 * the field holds [KEEP_WORD], in any case. The screen has no back control: the system back is the caller's.
 */
@Composable
internal fun LenslyUpdateGate(
    body: String,
    paired: List<Pair<String, String?>>,
    safe: String,
    onHowTo: () -> Unit,
    onPairAgain: () -> Unit,
    onKeep: () -> Unit,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    var typed by rememberSaveable { mutableStateOf("") }
    var refused by rememberSaveable { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val matches = typed.trim().equals(KEEP_WORD, ignoreCase = true)
    val confirm = { if (matches) onKeep() else refused = true }
    val button = remember { BringIntoViewRequester() }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    ResizeForKeyboard()
    LaunchedEffect(focused, keyboard, refused) { if (focused) button.bringIntoView() }
    Column(modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = ClearAirSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            ClearAirIconButton(glyph = ClearAirGlyph.LOCK, label = "Lock", onClick = onLock)
        }
        UpdatePage {
            Spacer(Modifier.height(ClearAirSpacing.xs))
            Column(modifier = Modifier.fillMaxWidth().clip(UPDATE_CORNER).background(palette.rose).padding(ClearAirSpacing.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ClearAirIcon(glyph = ClearAirGlyph.ALERT, color = palette.background, size = 32.dp)
                    Spacer(Modifier.width(ClearAirSpacing.xs))
                    ClearAirEyebrow(text = "Final Warning", top = 0.dp, bottom = 0.dp, color = palette.background)
                }
                Spacer(Modifier.height(ClearAirSpacing.xs))
                Text(text = "Your Funds Could Be at Risk", modifier = Modifier.semantics { heading() }, style = GATE_TITLE, color = palette.background)
            }
            Spacer(Modifier.height(ClearAirSpacing.sm))
            Text(text = body, style = BODY, color = palette.ink)
            Spacer(Modifier.height(ClearAirSpacing.sm))
            LenslyVersionPanel(paired = paired, safe = safe, fill = palette.raised)
            Spacer(Modifier.height(ClearAirSpacing.gutter))
            Column(modifier = Modifier.fillMaxWidth().clip(UPDATE_CORNER).background(palette.raised)) {
                ClearAirRow(title = GUIDE_TITLE, compact = true, onClick = onHowTo)
                ClearAirRow(title = PAIR_AGAIN, compact = true, divider = true, onClick = onPairAgain)
            }
            Spacer(Modifier.height(ClearAirSpacing.lg))
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
            Spacer(Modifier.height(ClearAirSpacing.md))
            Text(text = "Type $KEEP_WORD to go on without this fix.", style = BODY, color = palette.ink)
            Spacer(Modifier.height(ClearAirSpacing.sm))
            ClearAirField(
                label = "Type $KEEP_WORD",
                value = typed,
                onValueChange = {
                    typed = it
                    refused = false
                },
                modifier = Modifier.onFocusChanged { focused = it.hasFocus },
                error = if (refused) "Type the word $KEEP_WORD to go on" else null,
                keyboard = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.Characters,
                done = confirm,
            )
            Spacer(Modifier.height(ClearAirSpacing.md))
            ClearAirPrimaryButton(
                text = "Go On without the Fix",
                onClick = confirm,
                modifier = Modifier.bringIntoViewRequester(button),
                enabled = matches,
                labelStyle = ClearAirType.button,
            )
        }
    }
}

/** How to update Lensly without losing the wallet, and the way to pair again after it. */
@Composable
internal fun LenslyUpdateGuide(paired: List<Pair<String, String?>>, safe: String, onPairAgain: () -> Unit, onBack: () -> Unit, onLock: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        ClearAirPageTopBar(title = GUIDE_TITLE, backLabel = null, onBack = onBack, onLock = onLock)
        UpdatePage {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Updating means uninstalling Lensly and restoring it from your recovery words. Nothing stored on it carries over.",
                style = BODY,
                color = palette.ink2,
            )
            Spacer(Modifier.height(ClearAirSpacing.sm))
            LenslyVersionPanel(paired = paired, safe = safe, fill = palette.raised)
            Spacer(Modifier.height(ClearAirSpacing.xs))
            NumberedStep(number = 1, text = "On the Lensly phone, open Settings and find Version. If it shows $safe or newer, skip to step 6.")
            NumberedStep(number = 2, text = "Check your written recovery words against Lensly, and find your passphrase if you set one.")
            NumberedStep(number = 3, text = "Note your names, labels, added accounts and address book. Pairing again replaces Lumio's copy.")
            NumberedStep(
                number = 4,
                text = "Get Lensly from the official release page, and verify it before you install.",
                below = "github.com/al-shukran/airvault/releases",
            )
            NumberedStep(number = 5, text = "Uninstall Lensly, install the new version, then restore your wallet.")
            NumberedStep(number = 6, text = "Pair again. Only then does Lumio learn the new version.")
            Spacer(Modifier.height(ClearAirSpacing.sm))
            NoteCard(glyph = ClearAirGlyph.INFO, text = "Lumio never asks for your recovery words. Type them only on Lensly.", modifier = Modifier)
            Spacer(Modifier.height(ClearAirSpacing.md))
            ClearAirPrimaryButton(text = PAIR_AGAIN, onClick = onPairAgain, labelStyle = ClearAirType.button)
        }
    }
}

/** The scrolling column of the gate and the guide, under their top bar. */
@Composable
private fun ColumnScope.UpdatePage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, bottom = ClearAirSpacing.lg),
        content = content,
    )
}

/** Has the window report the keyboard's height while the gate shows, so its padding makes the room. Unset, Android may slide the page up instead. */
@Composable
private fun ResizeForKeyboard() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val before = window.attributes.softInputMode
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { window.setSoftInputMode(before) }
    }
}
