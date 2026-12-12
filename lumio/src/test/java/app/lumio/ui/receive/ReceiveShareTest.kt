package app.lumio.ui.receive

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Each receive share writes its code to a file of its own, so the URI granted to an app by an earlier share never resolves to the code of a later
 * address (#3679). A later share leaves a file younger than a day alone, so an app that reads its share late still finds it, and removes older files.
 * One test only: FileProvider keeps its paths in a static cache, so a second test in this class would see the first test's cache folder.
 */
@RunWith(RobolectricTestRunner::class)
class ReceiveShareTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun fileOf(uri: Uri) = File(receiveShareDir(context), uri.lastPathSegment!!)

    @Test
    fun aLaterShareGetsItsOwnFileKeepsYoungerSharesAndRemovesSharesOlderThanADay() {
        val first = writeReceiveCode(context, "0x1111111111111111111111111111111111111111")
        val second = writeReceiveCode(context, "0x2222222222222222222222222222222222222222")

        assertNotEquals(first, second, "an earlier share's URI must not name the file of a later share")
        assertTrue(fileOf(first).exists(), "an app given the earlier share may read it after the later share, so its file stays")

        val legacy = File(receiveShareDir(context), "receive-qr.png").apply { writeBytes(byteArrayOf(1)) }
        val dayAndASecondAgo = System.currentTimeMillis() - 24L * 60 * 60 * 1000 - 1_000
        listOf(legacy, fileOf(first), fileOf(second)).forEach { it.setLastModified(dayAndASecondAgo) }
        val latest = writeReceiveCode(context, "0x3333333333333333333333333333333333333333")

        assertEquals(
            listOf(latest.lastPathSegment),
            receiveShareDir(context).listFiles().orEmpty().map { it.name },
            "files older than a day go on the next share, the released name included",
        )
    }
}
