package app.lensly.ui.home

import app.lensly.core.btc.ScriptType
import org.junit.Test
import kotlin.test.assertEquals

class ScriptFilterLabelTest {
    @Test
    fun legacyIsNamedWithItsBip44Purpose() {
        assertEquals("Legacy BIP44", scriptFilterLabel(ScriptType.LEGACY))
    }

    @Test
    fun nestedSegWitIsNamedWithItsBip49Purpose() {
        assertEquals("Nested SegWit BIP49", scriptFilterLabel(ScriptType.NESTED_SEGWIT))
    }

    @Test
    fun nativeSegWitIsNamedWithItsBip84Purpose() {
        assertEquals("Native SegWit BIP84", scriptFilterLabel(ScriptType.NATIVE_SEGWIT))
    }

    @Test
    fun taprootIsNamedWithItsBip86Purpose() {
        assertEquals("Taproot BIP86", scriptFilterLabel(ScriptType.TAPROOT))
    }
}
