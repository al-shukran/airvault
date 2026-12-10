package app.lensly

import android.os.Bundle
import androidx.compose.runtime.Composable
import app.lensly.ui.CoverActivity
import app.lensly.ui.navigation.LenslyNavHost

/** Lensly's activity. The shared [CoverActivity] sets the window up. This supplies Lensly's navigation. */
class MainActivity : CoverActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Other apps' overlay windows are not drawn while Lensly's window shows, so no overlay covers a review or Hold to Sign, on
        // any route: a touch, TalkBack or switch access (#3089). Needs HIDE_OVERLAY_WINDOWS, a normal permission in the manifest.
        window.setHideOverlayWindows(true)
    }

    @Composable
    override fun CoverContent(debugHiddenRequest: Int) {
        LenslyNavHost(debugHiddenRequest = debugHiddenRequest)
    }
}
