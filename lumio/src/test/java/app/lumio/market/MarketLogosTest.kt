package app.lumio.market

import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every bundled market logo draws more than one colour: a logo in a single colour shows as a blank square. */
class MarketLogosTest {
    @Test
    fun everyMarketLogoDrawsMoreThanOneColour() {
        val logos = File("src/main/res/drawable-nodpi").listFiles { f -> f.name.startsWith("market_") && f.name.endsWith(".png") }.orEmpty()
        assertTrue("no market logos found", logos.isNotEmpty())
        val blank = logos.filter { file ->
            val image = ImageIO.read(file)
            val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
            pixels.distinct().size <= 1
        }.map { it.name }.sorted()
        assertEquals("market logos drawn in one colour", emptyList<String>(), blank)
    }
}
