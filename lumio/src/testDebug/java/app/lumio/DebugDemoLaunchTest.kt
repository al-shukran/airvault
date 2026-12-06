package app.lumio

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A seeded demo stays in its own launches: the shell's, which carry the token it minted, and no other app's (#1987). */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class DebugDemoLaunchTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun aLaunchWithOnlyTheDebugHiddenExtraEndsTheSeededDemo() {
        DebugDemoData.offer(Intent().putExtra("debugScreen", "p1-00"))
        assertTrue(DebugDemoData.active)

        val bare = Intent(context, MainActivity::class.java).putExtra("debugHidden", true)
        Robolectric.buildActivity(MainActivity::class.java, bare).create()

        assertFalse(DebugDemoData.active, "a launch with only debugHidden reused the seeded demo")
    }

    @Test
    fun aLaunchCarryingTheShellsTokenKeepsTheSeededDemo() {
        DebugDemoData.offer(Intent().putExtra("debugScreen", "p1-00"))

        val shell = DebugDemoData.tokenFor(Intent(context, MainActivity::class.java).putExtra("debugHidden", true))
        Robolectric.buildActivity(MainActivity::class.java, shell).create()

        assertTrue(DebugDemoData.active, "the shell's launch lost the seeded demo")
    }
}
