package app.lumio

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The shell's launch of the demo seed's entry on a device, sent as scripts/emu-ready.sh sends it: the ticket through `run-as`, then `am start`.
 * The platform gives that launch no caller uid, so only a device shows that the entry takes it (#4320). No launch here asks for a seed.
 */
@RunWith(AndroidJUnit4::class)
class DebugDemoShellLaunchDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val lumio = instrumentation.addMonitor(MainActivity::class.java.name, null, false)

    @After
    fun closeLumio() {
        lumio.lastActivity?.finish()
        instrumentation.removeMonitor(lumio)
    }

    @Test
    fun theShellsLaunchWithItsTicketStartsLumio() {
        shell("run-as app.lumio mkdir -p files")
        shell("run-as app.lumio tee files/debug-shell-ticket", input = "device-test-ticket\n")
        shell("am start -n app.lumio/.DebugDemoActivity --es debugShellTicket device-test-ticket")

        assertNotNull("the shell's launch did not start Lumio", lumio.waitForActivityWithTimeout(START_MS))
    }

    /** Another app's launch carries no ticket. The shell's own launch without one is refused too, so the caller decides nothing. */
    @Test
    fun aLaunchWithoutATicketStartsNothing() {
        shell("am start -W -n app.lumio/.DebugDemoActivity --es debugShellTicket not-the-ticket")

        assertNull("a launch without the shell's ticket started Lumio", lumio.waitForActivityWithTimeout(REFUSED_MS))
    }

    /** Runs [command] as the shell, with [input] on its standard input, and returns when the command has ended. */
    private fun shell(command: String, input: String = "") {
        val (output, stdin) = instrumentation.uiAutomation.executeShellCommandRw(command)
        ParcelFileDescriptor.AutoCloseOutputStream(stdin).use { it.write(input.toByteArray()) }
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }

    private companion object {
        const val START_MS = 30_000L
        const val REFUSED_MS = 5_000L
    }
}
