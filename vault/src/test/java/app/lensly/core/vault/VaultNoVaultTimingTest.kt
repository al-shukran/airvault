package app.lensly.core.vault

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The no-vault stretch and vault creation use one saved device calibration, so the placeholder work does not change with the load at the
 * moment of a try and a partial vault state is warmed too (#3477, AV-CAND-6.9-1).
 */
class VaultNoVaultTimingTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var layout: VaultLayout

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
    }

    @Test
    fun aSavedCalibrationIsUsedByTheNoVaultStretchAndCreationWithoutCalibratingAgain() = runBlocking<Unit> {
        val saved = KdfParams(memoryKiB = 32 * 1024, iterations = 2)
        KdfCalibration.writeRecord(layout.calibrationFile, saved)
        val calls = mutableListOf<KdfParams>()
        val vault = Vault(layout, keys, clock, kdfOverride = null, argon2 = { _, _, params ->
            calls += params
            ByteArray(32)
        })

        vault.spendNoVaultStretch()
        assertEquals(listOf(saved), calls, "the no-vault stretch uses the saved calibration")

        calls.clear()
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        assertTrue(calls.isNotEmpty() && calls.all { it == saved }, "creation uses the saved calibration: $calls")
        val header = VaultHeader.decode(layout.header.readBytes().copyOf(VaultHeader.FIELDS_BYTES))
        assertEquals(saved, header.kdf, "the vault header stores the saved calibration")
    }

    @Test
    fun theFirstCalibrationIsSavedForTheNextProcessAndItsNoVaultStretchAndCreation() = runBlocking<Unit> {
        val firstCalls = mutableListOf<KdfParams>()
        val first = Vault(layout, keys, clock, kdfOverride = null, argon2 = { _, _, params ->
            firstCalls += params
            ByteArray(32)
        })
        first.spendNoVaultStretch()
        val saved = assertNotNull(KdfCalibration.readRecord(layout.calibrationFile), "the first calibration is saved")
        assertTrue(firstCalls.isNotEmpty() && firstCalls.last() == saved)

        // A new process reads the record rather than recalibrating, and its no-vault stretch and creation use the same parameters.
        val laterCalls = mutableListOf<KdfParams>()
        val later = Vault(layout, keys, clock, kdfOverride = null, argon2 = { _, _, params ->
            laterCalls += params
            ByteArray(32)
        })
        later.spendNoVaultStretch()
        assertEquals(saved, assertNotNull(KdfCalibration.readRecord(layout.calibrationFile)))
        assertTrue(laterCalls.isNotEmpty() && laterCalls.all { it == saved }, "no-vault stretch: $laterCalls")
        laterCalls.clear()
        assertEquals(CreateResult.Created, later.create(APP.toCharArray()))
        assertTrue(laterCalls.isNotEmpty() && laterCalls.all { it == saved }, "creation: $laterCalls")
        val header = VaultHeader.decode(layout.header.readBytes().copyOf(VaultHeader.FIELDS_BYTES))
        assertEquals(saved, header.kdf)
    }

    @Test
    fun warmupCalibratesAndSavesInAPartialVaultStateToo() = runBlocking<Unit> {
        layout.root.mkdirs()
        layout.header.writeBytes(byteArrayOf(1))
        assertTrue(layout.isPartial())
        assertFalse(layout.exists())
        val calls = mutableListOf<KdfParams>()
        val vault = Vault(layout, keys, clock, kdfOverride = null, argon2 = { _, _, params ->
            calls += params
            ByteArray(32)
        })

        vault.warmNoVaultStretchKdf()
        assertNotNull(KdfCalibration.readRecord(layout.calibrationFile), "the warm-up saved a calibration in a partial vault state")
        assertTrue(calls.isNotEmpty())
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
