package app.lumio.ui.gate

import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import app.lensly.ui.gate.REFUSED_ANNOUNCEMENT
import app.lensly.ui.navigation.UnlockUi
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A screen reader hears that a try at Lumio's gate was refused. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class LumioUnlockAnnouncementTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aRefusedTryIsInTheAccessibilityTree() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            ClearAirTheme {
                LumioUnlockScreen(
                    UnlockUi(
                        length = 0, busy = false, refused = true, triesLeft = null, biometricOff = false, waitMs = null,
                        onClose = {}, onKey = {}, onBackspace = {}, onSubmit = {},
                    ),
                )
            }
        }
        val id = compose.onNodeWithContentDescription(REFUSED_ANNOUNCEMENT).fetchSemanticsNode().id

        val info = compose.runOnIdle { view.accessibilityNodeProvider.createAccessibilityNodeInfo(id) }

        assertEquals(REFUSED_ANNOUNCEMENT, info?.contentDescription?.toString())
    }
}
