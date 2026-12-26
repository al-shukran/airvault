package app.lumio

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The Android 12+ cold-start splash reads windowSplashScreenAnimatedIcon from the starting activity's theme. Lumio's own theme
 * points it at the neutral camera glyph, so the splash does not show the AirVault mark, while the launcher icon stays the
 * deliberate brand choice (PR #641).
 */
@RunWith(RobolectricTestRunner::class)
class LumioSplashThemeTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val packageManager = context.packageManager

    @Test
    fun `main activity theme shows the neutral camera glyph on the splash`() {
        val activity = packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertEquals(R.style.Theme_Lumio, activity.theme)
        val theme = context.resources.newTheme().apply { applyStyle(activity.theme, true) }

        val icon = TypedValue()
        assertTrue("Theme.Lumio sets windowSplashScreenAnimatedIcon", theme.resolveAttribute(android.R.attr.windowSplashScreenAnimatedIcon, icon, true))
        assertEquals(R.drawable.ic_camera_splash, icon.resourceId)
        assertNotEquals(R.mipmap.ic_launcher, icon.resourceId)
        assertNotEquals(R.drawable.ic_launcher_monochrome, icon.resourceId)

        val background = TypedValue()
        assertTrue(theme.resolveAttribute(android.R.attr.windowSplashScreenBackground, background, true))
        assertEquals(Color.BLACK, background.data)
    }

    @Test
    fun `application theme shows the neutral camera glyph on the splash`() {
        val application = packageManager.getApplicationInfo(context.packageName, 0)
        assertEquals(R.style.Theme_Lumio, application.theme)
        val theme = context.resources.newTheme().apply { applyStyle(application.theme, true) }
        val icon = TypedValue()
        assertTrue(theme.resolveAttribute(android.R.attr.windowSplashScreenAnimatedIcon, icon, true))
        assertEquals(R.drawable.ic_camera_splash, icon.resourceId)
    }

    @Test
    fun `launcher icon stays the AirVault mark`() {
        val application = packageManager.getApplicationInfo(context.packageName, 0)
        assertEquals(R.mipmap.ic_launcher, application.icon)
        assertNotNull(context.getDrawable(R.mipmap.ic_launcher))
        assertNotNull(context.getDrawable(R.mipmap.ic_launcher_round))
        assertNotNull(context.getDrawable(R.drawable.ic_launcher_foreground))
        assertNotNull(context.getDrawable(R.drawable.ic_launcher_monochrome))
    }

    @Test
    fun `neutral camera drawables are valid`() {
        val notification = requireNotNull(context.getDrawable(R.drawable.ic_camera))
        val splash = requireNotNull(context.getDrawable(R.drawable.ic_camera_splash))
        val density = context.resources.displayMetrics.density
        assertEquals(24f * density, notification.intrinsicWidth.toFloat(), 0.01f)
        assertEquals(24f * density, notification.intrinsicHeight.toFloat(), 0.01f)
        assertEquals(108f * density, splash.intrinsicWidth.toFloat(), 0.01f)
        assertEquals(108f * density, splash.intrinsicHeight.toFloat(), 0.01f)
    }
}
