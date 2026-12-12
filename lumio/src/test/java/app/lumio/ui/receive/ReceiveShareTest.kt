package app.lumio.ui.receive

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Each receive share writes its code to a file of its own, and the files of earlier shares go, so the URI granted to an app by an earlier share
 * never resolves to the code of a later address (#3679).
 */
@RunWith(RobolectricTestRunner::class)
class ReceiveShareTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun aLaterShareGetsItsOwnFileAndTheEarlierFileGoes() {
        val first = writeReceiveCode(context, "0x1111111111111111111111111111111111111111")
        val second = writeReceiveCode(context, "0x2222222222222222222222222222222222222222")

        assertNotEquals(first, second, "an earlier share's URI must not name the file of a later share")
        val files = receiveShareDir(context).listFiles().orEmpty().map { it.name }
        assertEquals(listOf(second.lastPathSegment), files, "only the code of the latest share stays in the cache")
    }
}
