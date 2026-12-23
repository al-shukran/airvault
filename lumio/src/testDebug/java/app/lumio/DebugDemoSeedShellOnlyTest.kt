package app.lumio

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.lumio.demo.DemoFixtures
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * The demo seed unlocks the demo vault with its fixed password, so only the shell may start it (#1822). The launcher, which any app can
 * start, ignores the seed's extras, and the entry that runs the seed is exported only behind a permission that the shell holds and no app does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class DebugDemoSeedShellOnlyTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** MainActivity hides other apps' overlays, which needs HIDE_OVERLAY_WINDOWS. A device grants it at install; Robolectric grants it here. */
    @Before
    fun grantHideOverlays() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @Test
    fun theLauncherIgnoresTheSeedExtras() {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra("debugDemoSeed", DemoFixtures.MNEMONIC)
            .putExtra("debugDemoData", true)
            .putExtra("debugScreen", "p1-00")
        Robolectric.buildActivity(MainActivity::class.java, intent).create()

        // The seed runs on another thread, so the launcher is given time to start it before its absence is believed.
        val seedStarted = waitUntil(SEED_WAIT_MS) { ShadowLog.getLogsForTag(SEED_TAG).isNotEmpty() }
        assertFalse(seedStarted, "the launcher started the demo seed, which unlocks the demo vault; logs=" + ShadowLog.getLogs().map { it.tag + ":" + it.msg })
    }

    @Test
    fun theDemoEntryIsStartableOnlyByTheShell() {
        val entry = context.packageManager.getActivityInfo(ComponentName(context, ENTRY), 0)
        assertTrue(entry.exported, "the entry must be exported, so that the shell can start it")
        assertEquals("android.permission.DUMP", entry.permission, "DUMP keeps other apps from starting the entry")
    }

    /** The shell's launch carries the ticket that it left with `run-as`. Its uid reads as -1 on a device, so the ticket is all there is (#4320). */
    @Test
    fun aLaunchWithTheShellsTicketStartsLumioOnce() {
        leaveTicket("ticket-1")

        assertEquals("app.lumio.DebugEntry", startedBy("ticket-1"), "the shell's launch did not start Lumio")
        assertNull(startedBy("ticket-1"), "a ticket worked twice")
    }

    @Test
    fun aLaunchWithoutTheShellsTicketIsRefused() {
        assertNull(startedBy("ticket-1"), "a ticket started Lumio when the shell had left none")
        leaveTicket("")
        assertNull(startedBy(""), "an empty ticket started Lumio")
        leaveTicket("ticket-1")
        assertNull(startedBy(null), "a launch with no ticket started Lumio")
        assertNull(startedBy("ticket-2"), "another ticket started Lumio")
        assertEquals("app.lumio.DebugEntry", startedBy("ticket-1"), "a refused launch spent the shell's ticket")
    }

    @Test
    fun aSeedLaunchNotFromTheShellIsRefusedBeforeItSeeds() {
        // This launch carries no ticket, which is what a launch by another app looks like to the entry.
        val intent = Intent(context, DebugDemoActivity::class.java).putExtra("debugDemoSeed", DemoFixtures.MNEMONIC)
        val entry = Robolectric.buildActivity(DebugDemoActivity::class.java, intent).create().get()

        val seedStarted = waitUntil(SEED_WAIT_MS) { ShadowLog.getLogsForTag(SEED_TAG).isNotEmpty() }
        assertFalse(seedStarted, "an app's launch of the entry reached the demo seed")
        assertTrue(entry.isFinishing, "the entry must finish without seeding when the shell did not start it")
    }

    /** Writes the ticket file as `echo` does from the shell, with a newline after the ticket. */
    private fun leaveTicket(ticket: String) = File(context.filesDir, "debug-shell-ticket").writeText("$ticket\n")

    /** The class that a launch of the entry with [ticket] starts, or null when the entry refuses the launch. */
    private fun startedBy(ticket: String?): String? {
        val intent = Intent(context, DebugDemoActivity::class.java).putExtra("debugShellTicket", ticket)
        val entry = Robolectric.buildActivity(DebugDemoActivity::class.java, intent).create().get()
        return shadowOf(entry).nextStartedActivity?.component?.className
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MS)
        return condition()
    }

    private companion object {
        /** The class of the debug entry that starts the seed from the shell. It does not exist until the fix adds it. */
        const val ENTRY = "app.lumio.DebugDemoActivity"

        /** The tag that [DebugDemoSeed] logs under, whenever a launch reaches it. */
        const val SEED_TAG = "DebugDemoSeed"
        const val SEED_WAIT_MS = 3_000L
        const val POLL_MS = 20L
    }
}
