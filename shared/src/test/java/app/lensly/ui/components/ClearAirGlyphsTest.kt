package app.lensly.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test

/** The Clear look's directional glyphs mirror in right-to-left layouts, as the Icons.AutoMirrored arrows do. */
class ClearAirGlyphsTest {

    @Test
    fun directionalClearGlyphsAutoMirror() {
        assertTrue("ClearAirGlyphs.Back", ClearAirGlyphs.Back.autoMirror)
        assertTrue("ClearAirGlyphs.Arrow", ClearAirGlyphs.Arrow.autoMirror)
        assertTrue("LenslyIcons.ClearArrow", LenslyIcons.ClearArrow.autoMirror)
    }
}
