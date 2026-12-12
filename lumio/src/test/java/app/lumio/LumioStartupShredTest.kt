package app.lumio

import app.lensly.core.vault.VaultLayout
import java.io.File
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A plain video that an interrupted recording left in the cache must not outlive the next start of Lumio, as in Lensly. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class LumioStartupShredTest {

    @Test
    fun startingLumioShredsALeftoverPlainVideo() {
        val app = RuntimeEnvironment.getApplication() as LumioApp
        val leftover = VaultLayout.of(app).recording!!
        leftover.parentFile!!.mkdirs()
        leftover.writeBytes(ByteArray(4096) { 7 })
        assertTrue(leftover.exists())

        app.onCreate()

        assertTrue(waitUntilGone(leftover), "the leftover recording is still in the cache after the start of Lumio")
    }

    /** The shred runs in the background, so the file is checked for up to 5 s. */
    private fun waitUntilGone(file: File): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (file.exists() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        return !file.exists()
    }
}
