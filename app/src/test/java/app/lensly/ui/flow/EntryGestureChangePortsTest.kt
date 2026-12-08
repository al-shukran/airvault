package app.lensly.ui.flow

import android.content.Context
import app.lensly.app.AppSettings
import app.lensly.app.DecoyVault
import app.lensly.app.EntryGestureHolder
import app.lensly.app.EntryGestureStore
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.camera.EntryGesture
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The Hidden Entry Gesture is the real vault's setting, kept outside the vault. The real vault saves it. A decoy session
 * reports the same success and shows the chosen gesture as current, as the real vault does, but it writes nothing, so a coerced
 * change never reaches the real entry. The decoy's choice is kept in the decoy's own vault record.
 */
@RunWith(RobolectricTestRunner::class)
class EntryGestureChangePortsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val clock = FakeClock()
    private lateinit var store: EntryGestureStore
    private lateinit var gestures: EntryGestureHolder
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var ports: EntryGestureChangePorts

    @Before
    fun setUp() {
        val prefs = context.getSharedPreferences(EntryGestureStore.FILE, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        store = EntryGestureStore(prefs)
        gestures = EntryGestureHolder(store)

        vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KDF)
        gate = testVaultGate(vault)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            val real = open(APP)
            assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray(), DecoyVault::populate) { DecoyVault.fillRecords(it, AppSettings()) })
            real.close()
        }
        ports = EntryGestureChangePorts(gate, gestures)
    }

    @Test
    fun aRealSessionSavesTheGestureToTheStore() {
        gate.adopt(open(APP), gate.unlockEpoch())

        assertTrue(runBlocking { ports.save(EntryGesture.PINCH_TRIPLE_TAP) })

        assertEquals(EntryGesture.PINCH_TRIPLE_TAP, store.load())
        assertEquals(EntryGesture.PINCH_TRIPLE_TAP, gestures.current)
    }

    @Test
    fun aGestureChangedInADecoyIsTheOneTheCameraTakes() {
        gate.adopt(open(DURESS), gate.unlockEpoch())

        assertTrue(runBlocking { ports.save(EntryGesture.SWITCH_THEN_SHUTTER_HOLD) })

        // The camera reads the stored gesture while the vault is locked, so the decoy's change must reach it.
        assertEquals(EntryGesture.SWITCH_THEN_SHUTTER_HOLD, store.load())
        assertEquals(EntryGesture.SWITCH_THEN_SHUTTER_HOLD, EntryGestureHolder(store).current)
        assertEquals(EntryGesture.SWITCH_THEN_SHUTTER_HOLD, gestures.current)
    }

    @Test
    fun aDecoyChangeLeavesTheSameGestureAsARealVaultsChange() {
        gate.adopt(open(APP), gate.unlockEpoch())
        assertTrue(runBlocking { ports.save(EntryGesture.PINCH_TRIPLE_TAP) })
        val afterRealChange = store.load()
        store.reset()
        gestures = EntryGestureHolder(store)
        ports = EntryGestureChangePorts(gate, gestures)
        gate.lock()

        gate.adopt(open(DURESS), gate.unlockEpoch())
        assertTrue(runBlocking { ports.save(EntryGesture.PINCH_TRIPLE_TAP) })

        assertEquals(afterRealChange, store.load())
    }

    private fun open(password: String): VaultSession = runBlocking {
        (vault.unlock(password.toCharArray()) as UnlockResult.Unlocked).session
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
