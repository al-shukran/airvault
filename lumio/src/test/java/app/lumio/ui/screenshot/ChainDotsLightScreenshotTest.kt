package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lumio.ui.home.ChainDots
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The chain dots row of [ChainDotsScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChainDotsLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun chainDotsLight() {
        val chains = chainDotsRow()
        compose.lumioSnapshot("chain_dots_light", frame = CHAIN_DOTS_FRAME) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ChainDots(chains) }
        }
    }
}
