package app.lensly

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private const val FIXTURE = "ur:crypto-psbt/fixture"

/**
 * The debug launch extras reach Lensly only through the debug entry, an alias of MainActivity that only the shell (which holds DUMP) and Lensly
 * itself can start. A launch of the exported MainActivity, which any installed app can send, takes none of them (#3648).
 */
@RunWith(RobolectricTestRunner::class)
class DebugEntryTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun grantOverlayHiding() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        DebugBtcFixture.take()
    }

    @After
    fun dropFixture() {
        DebugBtcFixture.take()
    }

    @Test
    fun aLaunchOfMainActivityTakesNoDebugExtra() {
        val launch = Intent(context, MainActivity::class.java).putExtra("debugPsbt", FIXTURE)
        Robolectric.buildActivity(MainActivity::class.java, launch).create()

        assertNull(DebugBtcFixture.take(), "a launch any app can send handed a fixture to the sign screen")
    }

    @Test
    fun aNewIntentToMainActivityTakesNoDebugExtra() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        controller.newIntent(Intent(context, MainActivity::class.java).putExtra("debugPsbt", FIXTURE))

        assertNull(DebugBtcFixture.take(), "an intent any app can send handed a fixture to the sign screen")
    }

    @Test
    fun aLaunchThroughTheDebugEntryTakesTheFixture() {
        val entry = Intent().setComponent(ComponentName(context, "app.lensly.DebugEntry")).putExtra("debugPsbt", FIXTURE)
        Robolectric.buildActivity(MainActivity::class.java, entry).create()

        assertEquals(FIXTURE, DebugBtcFixture.take())
    }

    @Test
    fun onlyALaunchThroughTheDebugEntryOpensTheHiddenArea() {
        val main = Intent(context, MainActivity::class.java).putExtra("debugHidden", true)
        val entry = Intent().setComponent(ComponentName(context, "app.lensly.DebugEntry")).putExtra("debugHidden", true)

        assertFalse(DebugLaunch.opensHidden(main), "a launch any app can send opened the hidden area")
        assertTrue(DebugLaunch.opensHidden(entry))
    }

    @Test
    fun theDebugEntryIsAnAliasOfMainActivityBehindDump() {
        val entry = context.packageManager.getActivityInfo(ComponentName(context, "app.lensly.DebugEntry"), 0)

        assertEquals(Manifest.permission.DUMP, entry.permission)
        assertEquals("app.lensly.MainActivity", entry.targetActivity)
    }
}
