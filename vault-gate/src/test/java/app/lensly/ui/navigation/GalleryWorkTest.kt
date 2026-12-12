package app.lensly.ui.navigation

import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.lensly.ui.camera.PhotoStore
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * No photo key outlives the gallery that held it (#3608). [GalleryWork] is a view model of the gallery's back stack entry, and leaving the
 * gallery clears it: the photos on screen are closed then, and a check that ends after it closes what it opened. Each test clears the view
 * model's store as leaving the gallery does, and checks that the private key the photos held is zeroed.
 */
@RunWith(RobolectricTestRunner::class)
class GalleryWorkTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val models = ViewModelStore()
    private val work = ViewModelProvider(models, object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = GalleryWork() as T
    })[GalleryWork::class.java]

    @Test
    fun leavingTheGalleryZeroesTheKeyOfThePhotosOnScreen() {
        val key = ByteArray(KEY_BYTES) { 7 }
        val photos = store(key)
        work.open { photos }
        idle()
        assertSame(photos, work.store, "the photos the check opened are on screen")

        models.clear()

        assertTrue(key.all { it == 0.toByte() }, "leaving the gallery left the photo key in memory")
    }

    @Test
    fun aCheckThatEndsAfterTheGalleryWasLeftZeroesTheKeyItOpened() {
        val key = ByteArray(KEY_BYTES) { 7 }
        val answer = CompletableDeferred<PhotoStore?>()
        // NonCancellable, as galleryStoreFor is: the check runs to its end after the gallery was left.
        work.open { withContext(NonCancellable) { answer.await() } }
        idle()

        models.clear()
        answer.complete(store(key))
        idle()

        assertTrue(key.all { it == 0.toByte() }, "a check that ended after the gallery was left kept the photo key in memory")
        assertEquals(null, work.store)
    }

    @Test
    fun aSecondStoreWhilePhotosAreOnScreenIsZeroedAndThePhotosStay() {
        val shown = store(ByteArray(KEY_BYTES) { 7 })
        work.keep(shown)
        val key = ByteArray(KEY_BYTES) { 9 }

        work.open { store(key) }
        idle()

        assertSame(shown, work.store, "the photos on screen were replaced")
        assertTrue(key.all { it == 0.toByte() }, "the key of the photos not shown was left in memory")
    }

    private fun store(key: ByteArray) = PhotoStore(File(tmp.root, "photos"), File(tmp.root, "photos.key"), key)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private companion object {
        const val KEY_BYTES = 32
    }
}
