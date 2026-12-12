package app.lumio

import app.lensly.core.vault.VaultLayout
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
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
        // Robolectric already started the app, so its startup shred must be over before the leftover is written.
        runBlocking { app.startupShred!!.join() }
        val leftover = VaultLayout.of(app).recording!!
        leftover.parentFile!!.mkdirs()
        leftover.writeBytes(ByteArray(4096) { 7 })
        assertTrue(leftover.exists())

        app.onCreate()
        runBlocking { app.startupShred!!.join() }

        assertFalse(leftover.exists(), "the leftover recording is still in the cache after the start of Lumio")
    }
}
