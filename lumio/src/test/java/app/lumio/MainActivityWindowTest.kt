package app.lumio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Lumio's window hides other apps' overlay windows, so no overlay covers the sign-request QR, a review or a password prompt on any route (#3653),
 * as Lensly's window does. Robolectric cannot draw a second window, so the test reads the window flag the platform acts on, and the manifest entry
 * it needs.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityWindowTest {

    @Test
    fun lumiosWindowHidesOtherAppsOverlays() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val window = Robolectric.buildActivity(MainActivity::class.java).create().get().window

        // The hidden flag that Window.setHideOverlayWindows sets and the window manager reads.
        val params = WindowManager.LayoutParams::class.java
        val hideOverlays = params.getField("SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS").getInt(null)
        val privateFlags = params.getField("privateFlags").getInt(window.attributes)
        assertTrue(privateFlags and hideOverlays != 0, "Lumio's window must hide other apps' overlay windows")
    }

    @Test
    fun theManifestRequestsHideOverlayWindows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requested = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()
        assertTrue(Manifest.permission.HIDE_OVERLAY_WINDOWS in requested, "without the permission, setHideOverlayWindows throws")
    }
}
