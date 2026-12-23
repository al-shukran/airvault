package app.lumio.ui.receive

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.qr.QrMatrix
import app.lensly.ui.qr.QrPixels
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.receive.ReceiveCapsule
import app.lumio.receive.ReceiveStep
import app.lumio.receive.accountTitleOf
import app.lumio.receive.receiveCapsuleOf
import app.lumio.receive.receiveNote
import app.lumio.receive.receiveShareText
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ClearAirAddressGrid
import app.lumio.ui.kit.ClearAirAlertNote
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.rememberCopyAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The side of the code on the sheet, the proposal's 220 dp, with its card's corner and padding. */
private val QR_SIZE = 220.dp
private val QR_CORNER = 24.dp
private val QR_PADDING = 16.dp

/** The Copy Address capsule sits 1 dp higher than the footer's line puts it, as the frame sets it. */
private val COPY_LIFT = (-1).dp

/** The logo at the code's centre, and the white disc behind it that keeps the modules around it clear. */
private val LOGO_SIZE = 33.dp
private val LOGO_DISC = 54.dp

/** The code's pixels on the sheet, and its white quiet zone in modules: the card's padding gives the rest of it. */
private const val SCREEN_PIXELS = 384
private const val SCREEN_MARGIN = 1

/**
 * The last step of a Receive (H3): the network, the coin and the account, the code of the address with the coin's logo at its centre, the address in
 * groups of four, the warning for the network, and Copy and Share. Copy is the primary action, since people copy far more often than they share. Share
 * sends the code as an image with the sentence of [receiveShareText]. [onBack] goes one step back, and it is null when no step came before. The capsule is
 * Opt In First when [optedIn] says the account has not opted in to the coin's Algorand asset, and a tap on it calls [onOptIn] with that asset.
 */
@Composable
internal fun ReceiveSheetStep(step: ReceiveStep.Receive, optedIn: Boolean?, onOptIn: (ULong) -> Unit, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalClearAirPalette.current
    val address = step.account.address
    val symbol = step.coin.symbol
    val network = step.network.label
    val copy = rememberCopyAction(value = address, label = "Address")
    ReceiveSheetFrame(
        height = RECEIVE_CODE_SHEET_HEIGHT,
        bottom = {
            when (val capsule = receiveCapsuleOf(step.coin, optedIn)) {
                is ReceiveCapsule.OptInFirst -> ClearAirPrimaryButton(text = "Opt In First", onClick = { onOptIn(capsule.assetId) })
                ReceiveCapsule.CopyAddress -> ClearAirPrimaryButton(
                    text = if (copy.copied) "Copied ✓" else "Copy Address",
                    onClick = copy.copy,
                    icon = ClearAirGlyph.COPY,
                    labelStyle = ClearAirType.button,
                    modifier = Modifier.offset(y = COPY_LIFT),
                )
            }
            Box(modifier = Modifier.fillMaxWidth().offset(y = (-5).dp), contentAlignment = Alignment.Center) {
                ClearAirTextAction(
                    text = "Share",
                    icon = ClearAirGlyph.SHARE,
                    onClick = {
                        val sentence = receiveShareText(symbol, address, network)
                        // The vault open at the tap. One that locks before its code is drawn keeps no code, and nothing is shared.
                        val shares = ReceiveShares.ofOpenVault(context)
                        if (shares != null) {
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) { holdReceiveCode(context, shares, address) }
                                if (uri != null) shareReceive(context, uri, sentence)
                            }
                        }
                    },
                )
            }
        },
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
            if (onBack != null) {
                ClearAirIconButton(
                    glyph = ClearAirGlyph.BACK,
                    label = "Back",
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter).offset(y = (-7).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ClearAirEyebrow(text = network)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Receive $symbol",
                    style = ClearAirType.titleL,
                    color = palette.ink,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Into ${accountTitleOf(step.account)} · only you see this name",
                    style = ClearAirType.label.copy(fontWeight = FontWeight.Normal),
                    color = palette.ink2,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(11.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ReceiveCodeCard(address = address, icon = step.coin.icon, description = "QR code of your $symbol address")
        }
        ClearAirEyebrow(text = "Your $symbol Address", top = 17.dp, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        ClearAirAddressGrid(address = address, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter), groupsPerLine = 5, lastGroupInk = true)
        Spacer(Modifier.height(14.dp))
        ClearAirAlertNote(text = receiveNote(network), modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter).heightIn(min = 60.dp))
    }
}

/** The code of [address] on a white card, with the logo of [icon] at its centre. The code is black on white, as scanners expect. */
@Composable
private fun ReceiveCodeCard(address: String, icon: AssetIconSpec, description: String) {
    val palette = LocalClearAirPalette.current
    val code: ImageBitmap = remember(address) {
        QrMatrix.pixelsForCentredLogo(address, margin = SCREEN_MARGIN, targetPx = SCREEN_PIXELS).toImageBitmap()
    }
    Box(
        modifier = Modifier
            .size(QR_SIZE)
            .clip(RoundedCornerShape(QR_CORNER))
            .background(Color.White)
            .border(1.dp, palette.hairline, RoundedCornerShape(QR_CORNER))
            .padding(QR_PADDING),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = code,
            contentDescription = description,
            filterQuality = FilterQuality.None,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier.size(LOGO_DISC).clip(CircleShape).background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            AssetIcon(spec = icon, size = LOGO_SIZE)
        }
    }
}

private fun QrPixels.toImageBitmap(): ImageBitmap =
    Bitmap.createBitmap(argb, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
