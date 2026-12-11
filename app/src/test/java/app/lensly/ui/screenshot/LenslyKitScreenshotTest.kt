package app.lensly.ui.screenshot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.ProfileColour
import app.lensly.app.ProfileIcon
import app.lensly.app.VisualIdentity
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.DestructiveButton
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.DialogConfirm
import app.lensly.ui.components.FilterChips
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyCheckbox
import app.lensly.ui.components.LenslyDialogPanel
import app.lensly.ui.components.LenslyScrim
import app.lensly.ui.components.LenslySheetPanel
import app.lensly.ui.components.LenslyTextField
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.QrCard
import app.lensly.ui.components.ScanFrame
import app.lensly.ui.gate.PasswordField
import app.lensly.ui.profile.ProfileAvatar
import app.lensly.ui.sign.HOLD_TO_SIGN_MILLIS
import app.lensly.ui.sign.HOLD_TO_SIGN_TAG
import app.lensly.ui.sign.HoldToSignButton
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.lenslyClearPalette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The shared kit of the Lensly look approved on 2026-12-11, under LenslyClearTheme: the five kit pages of
 * design/approved/2026-12-11-lensly/foundation/tools/kit.py (controls, camera, sheet, dialog, red dialog), by day and by night, at 411 dp and
 * font scale 1, and at 360 dp and font scale 2. The approved pictures draw a 40 dp status bar above the page; the goldens carry none.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LenslyKitScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(qualifiers = TALL_DAY)
    fun controlsDayNormal() = compose.kit("lensly_kit_controls_day_normal", KitPage.Controls, stress = false)

    @Test
    @Config(qualifiers = TALL_DAY)
    fun controlsDayStress() = compose.kit("lensly_kit_controls_day_stress", KitPage.Controls, stress = true)

    @Test
    @Config(qualifiers = TALL_NIGHT)
    fun controlsNightNormal() = compose.kit("lensly_kit_controls_night_normal", KitPage.Controls, stress = false)

    @Test
    @Config(qualifiers = TALL_NIGHT)
    fun controlsNightStress() = compose.kit("lensly_kit_controls_night_stress", KitPage.Controls, stress = true)

    @Test
    @Config(qualifiers = DAY)
    fun cameraDayNormal() = compose.kit("lensly_kit_camera_day_normal", KitPage.Camera, stress = false)

    @Test
    @Config(qualifiers = DAY)
    fun cameraDayStress() = compose.kit("lensly_kit_camera_day_stress", KitPage.Camera, stress = true)

    @Test
    @Config(qualifiers = NIGHT)
    fun cameraNightNormal() = compose.kit("lensly_kit_camera_night_normal", KitPage.Camera, stress = false)

    @Test
    @Config(qualifiers = NIGHT)
    fun cameraNightStress() = compose.kit("lensly_kit_camera_night_stress", KitPage.Camera, stress = true)

    @Test
    @Config(qualifiers = DAY)
    fun sheetDayNormal() = compose.kit("lensly_kit_sheet_day_normal", KitPage.Sheet, stress = false)

    @Test
    @Config(qualifiers = DAY)
    fun sheetDayStress() = compose.kit("lensly_kit_sheet_day_stress", KitPage.Sheet, stress = true)

    @Test
    @Config(qualifiers = NIGHT)
    fun sheetNightNormal() = compose.kit("lensly_kit_sheet_night_normal", KitPage.Sheet, stress = false)

    @Test
    @Config(qualifiers = NIGHT)
    fun sheetNightStress() = compose.kit("lensly_kit_sheet_night_stress", KitPage.Sheet, stress = true)

    @Test
    @Config(qualifiers = DAY)
    fun dialogDayNormal() = compose.kit("lensly_kit_dialog_day_normal", KitPage.Dialog, stress = false)

    @Test
    @Config(qualifiers = DAY)
    fun dialogDayStress() = compose.kit("lensly_kit_dialog_day_stress", KitPage.Dialog, stress = true)

    @Test
    @Config(qualifiers = NIGHT)
    fun dialogNightNormal() = compose.kit("lensly_kit_dialog_night_normal", KitPage.Dialog, stress = false)

    @Test
    @Config(qualifiers = NIGHT)
    fun dialogNightStress() = compose.kit("lensly_kit_dialog_night_stress", KitPage.Dialog, stress = true)

    @Test
    @Config(qualifiers = DAY)
    fun dialogRedDayNormal() = compose.kit("lensly_kit_dialogred_day_normal", KitPage.DialogRed, stress = false)

    @Test
    @Config(qualifiers = DAY)
    fun dialogRedDayStress() = compose.kit("lensly_kit_dialogred_day_stress", KitPage.DialogRed, stress = true)

    @Test
    @Config(qualifiers = NIGHT)
    fun dialogRedNightNormal() = compose.kit("lensly_kit_dialogred_night_normal", KitPage.DialogRed, stress = false)

    @Test
    @Config(qualifiers = NIGHT)
    fun dialogRedNightStress() = compose.kit("lensly_kit_dialogred_night_stress", KitPage.DialogRed, stress = true)
}

private const val DAY = SCREENSHOT_QUALIFIERS
private const val NIGHT = SCREENSHOT_NIGHT_QUALIFIERS

// The controls page is taller than a phone screen, as its approved picture is, so it renders in a taller window.
private const val TALL_DAY = "w720dp-h3000dp-port-mdpi"
private const val TALL_NIGHT = "w720dp-h3000dp-port-night-mdpi"

private enum class KitPage { Controls, Camera, Sheet, Dialog, DialogRed }

/** The share of the hold the third Hold to Sign shows, as the approved picture does: 60%. */
private const val HOLDING_SHARE = 0.6

private fun ComposeContentTestRule.kit(name: String, page: KitPage, stress: Boolean) {
    val tall = page == KitPage.Controls
    val frame = if (stress) DpSize(360.dp, if (tall) 1466.dp else 800.dp) else DpSize(411.43.dp, if (tall) 1148.dp else 914.29.dp)
    val hold: ComposeContentTestRule.() -> Unit = {
        if (tall) {
            onAllNodesWithTag(HOLD_TO_SIGN_TAG)[2].performTouchInput { down(center) }
            mainClock.advanceTimeBy((HOLD_TO_SIGN_MILLIS * HOLDING_SHARE).toLong())
        }
    }
    val content: @Composable () -> Unit = {
        when (page) {
            KitPage.Controls -> ControlsPage()
            KitPage.Camera -> CameraPage()
            KitPage.Sheet -> SheetPage()
            KitPage.Dialog -> DialogPage(red = false)
            KitPage.DialogRed -> DialogPage(red = true)
        }
    }
    val theme: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }
    if (stress) {
        snapshot(name, beforeCapture = hold, theme = theme, frame = frame, fontScale = 2f, density = 2f, content = content)
    } else {
        snapshot(name, beforeCapture = hold, theme = theme, frame = frame, content = content)
    }
}

@Composable
private fun Head(text: String) {
    Text(
        text = text.uppercase(),
        style = ClearAirType.eyebrow,
        color = lenslyClearPalette().ink2,
        modifier = Modifier.padding(top = 20.dp, bottom = 6.dp),
    )
}

@Composable
private fun ControlsPage() {
    val gutter = Modifier.padding(horizontal = 20.dp)
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = gutter) {
            Head("Wallet avatar")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProfileAvatar(VisualIdentity(ProfileColour.ORANGE, ProfileIcon.HOME), 36.dp)
                ProfileAvatar(VisualIdentity(ProfileColour.ORANGE, ProfileIcon.STAR), 36.dp)
                ProfileAvatar(VisualIdentity(ProfileColour.TEAL, ProfileIcon.STAR), 36.dp)
            }
            Head("Chips")
        }
        FilterChips(items = listOf("All", "Native Segwit", "Taproot"), selected = 0, onSelect = {})
        Column(modifier = gutter) {
            Head("Text field")
            LenslyTextField(value = "Exchange deposit", label = "Address Name", focused = true, modifier = Modifier.padding(top = 12.dp))
            LenslyTextField(value = "", label = "Address Label", placeholder = "Coinbase", modifier = Modifier.padding(top = 12.dp))
            Head("Password variant")
            PasswordField(length = 14, modifier = Modifier.padding(top = 12.dp))
            Head("Checkbox")
            LenslyCheckbox(label = "Delete Address", checked = false, onCheckedChange = {})
            LenslyCheckbox(label = "Delete Address", checked = true, onCheckedChange = {})
            Head("Information note")
            InlineBanner(message = "It is removed from the Address Book on this device. Review Records are not changed.", tone = BannerTone.Info)
            Head("Hold to sign: off, ready, holding")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HoldToSignButton(enabled = false, onSign = {}, modifier = Modifier.fillMaxWidth())
                HoldToSignButton(enabled = true, onSign = {}, modifier = Modifier.fillMaxWidth())
                HoldToSignButton(enabled = true, onSign = {}, modifier = Modifier.fillMaxWidth())
            }
            Head("Destructive button")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DestructiveButton(text = "Delete Wallet", onClick = {}, modifier = Modifier.fillMaxWidth())
                DestructiveButton(text = "Remove Duress Password", onClick = {}, modifier = Modifier.fillMaxWidth())
                DestructiveButton(text = "Delete Wallet", onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun CameraPage() {
    Column(modifier = Modifier.fillMaxSize()) {
        DetailTopBar(title = "Scan", onBack = {})
        ScanFrame(
            failure = "Couldn't read that code",
            modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp),
        )
        Spacer(Modifier.height(20.dp))
        QrCard(modifier = Modifier.align(Alignment.CenterHorizontally)) { QrPattern() }
        Box(modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp)) {
            PillButton(text = "Cancel", onClick = {}, accent = true, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** The plain test pattern of the approved picture: 29 by 29 modules, drawn 220 dp square. */
@Composable
private fun QrPattern() {
    Canvas(modifier = Modifier.size(220.dp)) {
        val module = size.width / QR_MODULES
        for (x in 0 until QR_MODULES) {
            for (y in 0 until QR_MODULES) {
                if ((x * 7 + y * 11 + x * y) % 5 < 2) drawRect(Color.Black, Offset(x * module, y * module), Size(module, module))
            }
        }
    }
}

private const val QR_MODULES = 29

/** The screen the sheet and the dialogs open over: a wallet's top bar on an empty page. */
@Composable
private fun UnderPage() {
    Column(modifier = Modifier.fillMaxSize()) { DetailTopBar(title = "Wallet", onBack = {}) }
}

@Composable
private fun SheetPage() {
    val palette = lenslyClearPalette()
    Box(modifier = Modifier.fillMaxSize()) {
        UnderPage()
        Box(
            modifier = Modifier.fillMaxSize().background(LenslyScrim).padding(top = 56.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            LenslySheetPanel {
                listOf("Rename" to palette.ink, "Delete Wallet" to palette.rose).forEach { (label, colour) ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
                    Box(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 55.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(text = label, style = ClearAirType.rowTitle, color = colour)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun DialogPage(red: Boolean) {
    Box(modifier = Modifier.fillMaxSize()) {
        UnderPage()
        Box(
            modifier = Modifier.fillMaxSize().background(LenslyScrim).padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (red) {
                LenslyDialogPanel(
                    title = "Delete Wallet",
                    body = "This wallet and its accounts are erased from this device. It cannot be recovered without its backup: the recovery " +
                        "phrase and passphrase, or the single key. Check that the backup is safe before you delete.",
                    dismissLabel = "Cancel",
                    confirmLabel = "Delete Wallet",
                    onDismiss = {},
                    onConfirm = {},
                    confirm = DialogConfirm.RedButton,
                )
            } else {
                LenslyDialogPanel(
                    title = "Delete This Address?",
                    body = "It is removed from the Address Book on this device. Review Records are not changed.",
                    dismissLabel = "Cancel",
                    confirmLabel = "Delete",
                    onDismiss = {},
                    onConfirm = {},
                    confirm = DialogConfirm.RoseText,
                )
            }
        }
    }
}
