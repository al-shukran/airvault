package app.lumio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Lumio's debug extras are read only from a launch through the debug entry, an alias of MainActivity that only the shell (which holds DUMP)
 * and Lumio itself can start. A launch of the exported MainActivity, which any installed app can send, takes none of them (#3648).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class DebugEntryGateTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun main(): Intent = Intent(context, MainActivity::class.java)

    private fun entry(): Intent = Intent().setComponent(ComponentName(context, "app.lumio.DebugEntry"))

    @Test
    fun onlyALaunchThroughTheDebugEntryHandsTheScanAPairing() {
        assertNull(DebugPairFixture.partsFor(main().putExtra("debugPairFixture", "lensly")), "a launch any app can send named a pairing")
        assertNull(DebugPairFixture.partsFor(main().putExtra("debugPairParts", "ur:a ur:b")), "a launch any app can send handed frames to the scan")
        assertEquals(listOf("ur:a", "ur:b"), DebugPairFixture.partsFor(entry().putExtra("debugPairParts", "ur:a ur:b")))
    }

    /** Only the refusal is checked: a funded balance, once asked for, stays for the process, and other tests must keep the real send check. */
    @Test
    fun aLaunchOfMainActivityGetsNoFundedBalance() {
        DebugEvmFunds.offer(main().putExtra("debugEvmFunds", true))

        assertNull(DebugEvmFunds.balance(), "a launch any app can send funded the send check")
    }
}
