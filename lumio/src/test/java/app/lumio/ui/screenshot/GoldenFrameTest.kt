package app.lumio.ui.screenshot

import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

/** The light known-address golden is drawn at the same frame as the dark one, so both measure against the same approved 360 x 740 dp sheet. */
class GoldenFrameTest {
    /** The width and height of a PNG golden, read from its IHDR chunk. */
    private fun pixelSize(name: String): Pair<Int, Int> {
        val header = ByteBuffer.wrap(File("src/test/screenshots/$name.png").readBytes())
        return header.getInt(16) to header.getInt(20)
    }

    @Test
    fun theLightKnownAddressSheetHasTheSameFrameAsTheDarkOne() {
        assertEquals(pixelSize("address_known"), pixelSize("address_known_light"))
    }
}
