package app.lumio.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.qr.AnimatedQr
import app.lumio.pair.PairAccountDiff
import app.lumio.ui.pair.PairChrome
import app.lumio.ui.pair.PairWithLensly
import app.lumio.ui.scan.CameraDeniedNote
import app.lumio.ui.scan.LumioScanFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the Pair with Lensly page in each of its two chromes, the first run's step 10 and the page pushed from Wallets, Settings or Re-Pair, with
 * the bar part way along, and in its Camera Denied state (K6). Both chromes render one composable, so a change to the page shows in all of them. No camera
 * feed renders off the device, so the camera shows its backdrop, as it does on a phone before the first picture. They use the same theme, size and
 * recording as [LumioScreenshotTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PairScreensScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val frame = DpSize(360.dp, 740.dp)

    /** The frames' 360 dp phone, at 130 % font. */
    private val SMALL = DpSize(360.dp, 800.dp)

    @Test
    fun pairOnboarding() = compose.lumioSnapshot("pair_onboarding", frame = frame) { Page(PairChrome.Onboarding, camera = { SampleCode(it) }) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pairOnboardingLight() = compose.lumioSnapshot("pair_onboarding_light", frame = frame) { Page(PairChrome.Onboarding, camera = { SampleCode(it) }) }

    @Test
    fun pairOnboardingCameraDenied() = compose.lumioSnapshot("pair_onboarding_camera_denied", frame = frame) { Page(PairChrome.Onboarding, denied = true) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pairOnboardingCameraDeniedLight() = compose.lumioSnapshot("pair_onboarding_camera_denied_light", frame = frame) { Page(PairChrome.Onboarding, denied = true) }

    @Test
    fun pairManual() = compose.lumioSnapshot("pair_manual") { Page(manual("Pair with Lensly")) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pairManualLight() = compose.lumioSnapshot("pair_manual_light", frame = frame) { Page(manual("Pair with Lensly")) }

    @Test
    fun pairManualCameraDenied() = compose.lumioSnapshot("pair_manual_camera_denied") { Page(manual("Pair with Lensly"), denied = true) }

    @Test
    fun rePair() = compose.lumioSnapshot("re_pair") { Page(manual("Re-Pair with Lensly")) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rePairLight() = compose.lumioSnapshot("re_pair_light", frame = frame) { Page(manual("Re-Pair with Lensly")) }

    /** A refused code (approved Option A, design/approved/pair-scan-refusal): the whole refusal in a card under the camera (issue #2985). */
    @Test
    fun pairManualRefused() = compose.lumioSnapshot("pair_manual_refused", frame = frame) { Page(manual("Pair with Lensly"), refusal = REFUSAL) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pairManualRefusedLight() = compose.lumioSnapshot("pair_manual_refused_light", frame = frame) { Page(manual("Pair with Lensly"), refusal = REFUSAL) }

    /** A code that is not part of the code being read (#3695): the caption keeps the count, and a card says so above Start Scan Again. */
    @Test
    fun pairOnboardingNotPart() = compose.lumioSnapshot("pair_onboarding_not_part", frame = frame) { Page(PairChrome.Onboarding, notPart = true, camera = { SampleCode(it) }) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pairOnboardingNotPartLight() = compose.lumioSnapshot("pair_onboarding_not_part_light", frame = frame) {
        Page(PairChrome.Onboarding, notPart = true, camera = { SampleCode(it) })
    }

    @Test
    fun pairOnboardingNotPartLargeFont() = compose.lumioSnapshot("pair_onboarding_not_part_font_1_3", frame = SMALL, fontScale = 1.3f) {
        Page(PairChrome.Onboarding, notPart = true, camera = { SampleCode(it) })
    }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pairOnboardingNotPartLargeFontLight() = compose.lumioSnapshot("pair_onboarding_not_part_font_1_3_light", frame = SMALL, fontScale = 1.3f) {
        Page(PairChrome.Onboarding, notPart = true, camera = { SampleCode(it) })
    }

    /** Camera Denied on a scan that reads any code, such as the address scan of Send. */
    @Test
    fun scanCameraDenied() = compose.lumioSnapshot("scan_camera_denied") {
        LumioScanFrame(
            title = "Scan Address",
            progress = null,
            statusText = "",
            complete = false,
            onCancel = {},
        ) { viewport ->
            CameraDeniedNote(onOpenSettings = {}, modifier = viewport)
        }
    }

    /**
     * The camera's picture in the frame: Lensly's code on a white card of 192 x 168 dp, turned three degrees and set 20.3 dp right of and 2.9 dp below
     * the camera's centre. Its code is 167 dp wide, so the dark modules sit where frame p1-22 draws them. Off the device the camera has no picture,
     * so the Onboarding goldens draw this sample in its place.
     */
    @Composable
    private fun SampleCode(modifier: Modifier) {
        Box(modifier = modifier) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(x = 20.3.dp, y = 2.9.dp)
                    .graphicsLayer { rotationZ = -3f }
                    .size(width = 192.dp, height = 168.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedQr(parts = listOf("LUMIO PAIR SAMPLE"), modifier = Modifier.width(167.dp))
            }
        }
    }

    private fun manual(title: String) = PairChrome.Page(title = title, onBack = {}, onLock = {})

    @Composable
    private fun Page(chrome: PairChrome, denied: Boolean = false, refusal: String? = null, notPart: Boolean = false, camera: @Composable (Modifier) -> Unit = {}) {
        // A refusal empties the bar, as the scan does when it refuses a code.
        PairWithLensly(
            chrome = chrome,
            progress = if (refusal == null) 0.6f else null,
            status = refusal ?: "12 of about 20 parts · hold steady",
            complete = false,
            denied = denied,
            onOpenSettings = {},
            alert = refusal != null,
            onStartAgain = if (notPart) ({}) else null,
            viewport = camera,
        )
    }

    private companion object {
        /** The refusal the approved frames show. */
        val REFUSAL = PairAccountDiff.refusal("Family Wallet")
    }
}
