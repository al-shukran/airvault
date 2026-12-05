package app.lumio.ui.transactions

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.qr.QrMatrix
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.home.LumioMark
import app.lumio.ui.kit.AddressCells
import app.lumio.ui.kit.ClearAirAddressGrid
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.inLineBox
import app.lumio.ui.shell.LumioPageScreen

/** The side of the code. It is drawn on white, so it reads the same in both themes. */
private val CODE_SIZE = 164.dp

/** The white border the code takes on each side, so the card is the code and this on each side. */
private val CODE_PAD = 16.dp

/** The corner of the white card. */
private val CODE_CORNER = 24.dp

/** The pixels the code is drawn from, before it is scaled to [CODE_SIZE] without smoothing. */
private const val CODE_PIXELS = 512

/** What a screen reader says for the code. */
internal const val CODE_DESCRIPTION = "QR code of this address"

/** The white disc at the code's centre, and the mark on it. */
private val MARK_DISC = 54.dp
private val MARK_SIZE = 36.dp

/** The frame's measures of the page: the title's top, the space above the steps and between them, above the code and above the address. */
private val TITLE_TOP = 6.dp
private val STEPS_TOP = 16.5.dp
private val STEP_GAP = 14.dp
private val CODE_TOP = 19.5.dp
private val ADDRESS_TOP = 10.5.dp

/** The address under the code: JetBrains Mono at 14/21, its groups 9 dp apart and its lines 23 dp apart, centred. */
private val ADDRESS_STYLE = ClearAirType.address.copy(fontSize = 14.sp, lineHeight = 21.sp, letterSpacing = 0.sp).inLineBox()
private val ADDRESS_CELLS = AddressCells(gap = 9.dp, pitch = 23.dp, centred = true)

/** The hint over Done, at 12.5 on 21, the space between them, and the space under Done. */
private val HINT_STYLE = ClearAirType.caption.copy(lineHeight = 21.sp).inLineBox()
private val HINT_GAP = 10.5.dp
private val FOOTER_BOTTOM = 30.dp

/** The step text: 14 on 20, as the frame sets it. */
private val STEP_STYLE = ClearAirType.body.copy(fontSize = 14.sp, lineHeight = 20.sp).inLineBox()

/** The side of a step's number disc. */
private val STEP_DISC = 24.dp

/**
 * The handoff page: a code that holds the public address, and three steps for Lensly to read it. It is a full page pushed from an address sheet, so
 * there is never a second sheet over the first. [edit] changes the first step to updating an existing entry, and [onDone] returns to the transaction.
 */
@Composable
fun AddOnLenslyScreen(
    address: String,
    edit: Boolean,
    backLabel: String,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onDone: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    LumioPageScreen(
        title = if (edit) "Edit on Lensly" else "Add on Lensly",
        backLabel = backLabel,
        offline = null,
        onBack = onBack,
        onLock = onLock,
    ) {
        // The steps, the code and the address scroll; the hint and Done stay at the bottom, as the frame sets them.
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter).padding(top = TITLE_TOP),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Show This Address to Lensly",
                style = ClearAirType.titleXL.inLineBox(),
                color = palette.ink,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(STEPS_TOP))
            Column(verticalArrangement = Arrangement.spacedBy(STEP_GAP)) {
                Step(number = 1, text = if (edit) "On Lensly, open the entry and choose Update by Scanning." else "On Lensly, open Address Book and choose Add by Scanning.")
                Step(number = 2, text = "Hold Lensly over this code, then name the entry there.")
                Step(number = 3, text = "Re-pair Lumio to see the new name here.")
            }
            Spacer(Modifier.height(CODE_TOP))
            HandoffCode(address = address)
            Spacer(Modifier.height(ADDRESS_TOP))
            ClearAirAddressGrid(address = address, modifier = Modifier.fillMaxWidth(), style = ADDRESS_STYLE, cells = ADDRESS_CELLS)
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, bottom = FOOTER_BOTTOM),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "This code holds only the public address.",
                style = HINT_STYLE,
                color = palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(HINT_GAP))
            ClearAirPrimaryButton(text = "Done", onClick = onDone)
        }
    }
}

/**
 * The code of [address] on a white card with a hairline edge, and the AirVault mark on a white disc at its centre. The code is black on white, as
 * scanners expect, and carries error correction H, so the mark hides a share of its modules and the code still reads.
 */
@Composable
private fun HandoffCode(address: String) {
    val palette = LocalClearAirPalette.current
    val code = remember(address) {
        val pixels = QrMatrix.pixelsForCentredLogo(address, margin = 0, targetPx = CODE_PIXELS)
        Bitmap.createBitmap(pixels.argb, pixels.size, pixels.size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Box(
        modifier = Modifier
            .size(CODE_SIZE + CODE_PAD * 2)
            .clip(RoundedCornerShape(CODE_CORNER))
            .background(Color.White)
            .border(1.dp, palette.hairline, RoundedCornerShape(CODE_CORNER))
            .padding(CODE_PAD),
        contentAlignment = Alignment.Center,
    ) {
        Image(bitmap = code, contentDescription = CODE_DESCRIPTION, filterQuality = FilterQuality.None, modifier = Modifier.fillMaxSize())
        Box(modifier = Modifier.size(MARK_DISC).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            LumioMark(size = MARK_SIZE)
        }
    }
}

/** One numbered step of the handoff: its number, and what to do in Lensly. */
@Composable
private fun Step(number: Int, text: String) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
    ) {
        Box(
            modifier = Modifier.size(STEP_DISC).border(1.dp, palette.ink2, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "$number", style = ClearAirType.caption, color = palette.ink)
        }
        Text(text = text, style = STEP_STYLE, color = palette.ink, modifier = Modifier.weight(1f))
    }
}
