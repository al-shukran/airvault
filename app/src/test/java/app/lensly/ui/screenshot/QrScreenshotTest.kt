package app.lensly.ui.screenshot

import androidx.compose.ui.unit.DpSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.AddressIcon
import app.lensly.ui.qr.ScanFrame
import app.lensly.ui.qr.ScanPermissionPrompt
import app.lensly.ui.qr.ShowQrScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * QR group states. The live scanner needs the camera, so the scan frame gets a flat placeholder in its viewport. The
 * permission prompt and the status line are the real components.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QrScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun scanWaiting() = compose.snapshot("scan_waiting") {
        ScanFrame(
            title = "Sign Request",
            progress = null,
            statusText = "Scan the sign request from your online wallet.",
            onCancel = {},
            signing = true,
            viewport = { modifier -> CameraPlaceholder(modifier) },
        )
    }

    /** The scan frame at 200% text on a 360 dp phone, as the closing pass of #3520 checks it against the approved frame. */
    @Test
    fun scanWaitingLarge() = compose.snapshotFramed("scan_waiting_large", DpSize(360.dp, 800.dp), 2f, {}) {
        ScanFrame(
            title = "Sign Request",
            progress = null,
            statusText = "Scan the sign request from your online wallet.",
            onCancel = {},
            signing = true,
            viewport = { modifier -> CameraPlaceholder(modifier) },
        )
    }

    @Test
    fun scanProgress() = compose.snapshot("scan_progress") {
        ScanFrame(
            title = "Sign Request",
            progress = 0.4f,
            statusText = "Reading the request. Keep the code in view.",
            onCancel = {},
            signing = true,
            viewport = { modifier -> CameraPlaceholder(modifier) },
        )
    }

    @Test
    fun scanNotPartOfRequest() = compose.snapshot("scan_not_part_of_request") {
        ScanFrame(
            title = "Sign Request",
            progress = null,
            statusText = "That code is not part of this request.",
            onCancel = {},
            signing = true,
            viewport = { modifier -> CameraPlaceholder(modifier) },
        )
    }

    @Test
    fun scanPermissionNeeded() = compose.snapshot("scan_permission_needed") {
        ScanFrame(
            title = "Sign Request",
            progress = null,
            statusText = "Scan the sign request from your online wallet.",
            onCancel = {},
            signing = true,
            viewport = { modifier ->
                Box(modifier.background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                    ScanPermissionPrompt(refused = false, onAllow = {}, onOpenSettings = {})
                }
            },
        )
    }

    @Test
    fun scanPermissionRefused() = compose.snapshot("scan_permission_refused") {
        ScanFrame(
            title = "Sign Request",
            progress = null,
            statusText = "Scan the sign request from your online wallet.",
            onCancel = {},
            signing = true,
            viewport = { modifier ->
                Box(modifier.background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                    ScanPermissionPrompt(refused = true, onAllow = {}, onOpenSettings = {})
                }
            },
        )
    }

    @Test
    fun showAnimatedCodeLarge() = compose.snapshotFramed("show_qr_animated_large", DpSize(360.dp, 800.dp), 2f, {}) {
        ShowQrScreen(
            title = "Signature",
            subtitle = "Scan this with your online wallet",
            parts = sampleUrParts(12),
            onDone = {},
        )
    }

    @Test
    fun showSingleCode() = compose.snapshot("show_qr_single") {
        ShowQrScreen(
            title = "Pair Wallet",
            subtitle = "In Rabby: Add address → Hardware wallet → AirGap Vault → scan",
            parts = listOf(SAMPLE_UR),
            onDone = {},
            subtitleLeading = { AddressIcon(size = 16.dp) },
            onBack = {},
        )
    }

    /** SIGN-13 as the approved frame shows it: the signature of one code, with the sentence of the signature screen. */
    @Test
    fun showSignatureSingleCode() = compose.snapshot("show_qr_signature_single") {
        ShowQrScreen(
            title = "Signature",
            subtitle = "Scan this with your online wallet",
            parts = listOf(SAMPLE_UR),
            onDone = {},
        )
    }

    @Test
    fun showAnimatedCode() = compose.snapshot("show_qr_animated") {
        ShowQrScreen(
            title = "Signature",
            subtitle = "Scan this with your online wallet",
            parts = sampleUrParts(12),
            onDone = {},
        )
    }

    /** Stands in for the camera preview: flat black, as the approved frame draws the viewport, so the frame around it is what gets checked. */
    @Composable
    private fun CameraPlaceholder(modifier: Modifier) {
        Box(modifier = modifier.background(Color.Black))
    }
}
