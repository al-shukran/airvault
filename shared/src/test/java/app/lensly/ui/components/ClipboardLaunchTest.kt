package app.lensly.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The first focus check of a launch: an address clip a killed process left on the clipboard is cleared. */
@RunWith(RobolectricTestRunner::class)
class ClipboardLaunchTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val clipboard: ClipboardManager = context.getSystemService(ClipboardManager::class.java)

    @Before
    fun aFreshProcessStartsWithNoCopy() {
        resetCopyStateForTest()
    }

    @Test
    fun theFirstCheckClearsAnAddressClipLeftByAKilledProcess() {
        clipboard.setPrimaryClip(ClipData.newPlainText("Address", ADDRESS))

        clearStaleCopy(context)

        assertFalse(clipboard.hasPrimaryClip())
    }

    @Test
    fun theFirstCheckLeavesAClipWithAnotherLabelAlone() {
        clipboard.setPrimaryClip(ClipData.newPlainText("other", "copied in another app"))

        clearStaleCopy(context)

        assertEquals("copied in another app", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun aLaterCheckInTheSameProcessLeavesAnAddressClipAlone() {
        clearStaleCopy(context)
        clipboard.setPrimaryClip(ClipData.newPlainText("Address", ADDRESS))

        clearStaleCopy(context)

        assertEquals(ADDRESS, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    private companion object {
        const val ADDRESS = "0x52908400098527886E0F7030069857D2E4169EE7"
    }
}
