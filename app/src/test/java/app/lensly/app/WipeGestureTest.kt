package app.lensly.app

import android.content.Context
import android.content.SharedPreferences
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.flow.PasswordAccepted
import app.lensly.ui.flow.ShredCheck
import app.lensly.ui.flow.ShredFlow
import app.lensly.ui.flow.ShredOutcome
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.flow.WipeVaultPorts
import app.lensly.ui.flow.passwordAcceptedForTest
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The Hidden Entry Gesture goes back to the default after a wipe and an erase the vault runs by itself. */
@RunWith(RobolectricTestRunner::class)
class WipeGestureTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var prefs: SharedPreferences
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private lateinit var gestures: EntryGestureHolder

    @Before
    fun setUp() {
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences(EntryGestureStore.FILE, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KDF)
        gate = testVaultGate(vault)
        gestures = EntryGestureHolder(EntryGestureStore(prefs))
    }

    @Test
    fun aRealWipeResetsTheEntryGestureToTheDefault() = runBlocking<Unit> {
        create()
        val real = unlocked(APP)
        assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() })
        assertTrue(gestures.save(EntryGesture.PINCH_TRIPLE_TAP))
        adopt(real)

        val ports = WipeVaultPorts(gate, gestures)
        assertEquals(ShredOutcome.ERASED, ports.erase(ports.accepted()))

        assertEquals(EntryGesture.DEFAULT, gestures.current)
        assertEquals(EntryGesture.DEFAULT, EntryGestureStore(prefs).load())
        assertFalse(vault.exists())
    }

    /** The Wipe screen's flow hands the wipe the token of its own check. */
    @Test
    fun theWipeFlowWipesOnTheConfirmation() = runBlocking<Unit> {
        create()
        adopt(unlocked(APP))
        val flow = ShredFlow(WipeVaultPorts(gate, gestures))

        flow.submitPassword(APP.toCharArray())
        assertEquals(ShredStep.Confirm(busy = false), flow.state.value)
        assertTrue(vault.exists())
        flow.confirm()

        assertEquals(ShredStep.Ended(ShredOutcome.ERASED), flow.state.value)
        assertFalse(vault.exists())
    }

    /** The wipe is the one call outside the vault that erases it (FS-655 property 3): it never runs without an accepted App Password. */
    @Test
    fun aWipeWithoutAnAcceptedAppPasswordErasesNothing() = runBlocking<Unit> {
        create()
        adopt(unlocked(APP))
        assertTrue(gestures.save(EntryGesture.PINCH_TRIPLE_TAP))
        val ports = WipeVaultPorts(gate, gestures)

        assertEquals(ShredOutcome.UNAVAILABLE, ports.erase(passwordAcceptedForTest()))
        assertTrue(vault.exists())
        // A check that did not accept ends what an earlier one allowed.
        val earlier = ports.accepted()
        assertEquals(ShredCheck.Rejected, ports.checkPassword(DURESS.toCharArray()))
        assertEquals(ShredOutcome.UNAVAILABLE, ports.erase(earlier))
        assertTrue(vault.exists())
        assertEquals(EntryGesture.PINCH_TRIPLE_TAP, gestures.current)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val accepted = ports.accepted()
        assertEquals(ShredOutcome.ERASED, ports.erase(accepted))
        // One accepted check allows one wipe.
        assertEquals(ShredOutcome.UNAVAILABLE, ports.erase(accepted))

        assertFalse(vault.exists())
        assertEquals(EntryGesture.DEFAULT, gestures.current)
    }

    /** A check that cannot run gives no token, so a wrong password wipes nothing then either (FS-655 property 3). */
    @Test
    fun aPasswordCheckThatCannotRunErasesNothing() = runBlocking<Unit> {
        val slotKey = FailingSlotKey(keys)
        vault = Vault(VaultLayout(File(tmp.root, "vault")), slotKey, clock, KDF)
        gate = testVaultGate(vault)
        create()
        adopt(unlocked(APP))
        val flow = ShredFlow(WipeVaultPorts(gate, gestures))

        slotKey.fails = true
        flow.submitPassword("Zx8#Vb2!Nm5\$Qw7%Ld4".toCharArray())
        flow.confirm()

        assertEquals(ShredStep.Ended(ShredOutcome.UNAVAILABLE), flow.state.value)
        assertTrue(vault.exists())
    }

    @Test
    fun aFailedGestureResetIsReportedAndTheOldGestureStays() = runBlocking<Unit> {
        create()
        val real = unlocked(APP)
        assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() })
        assertTrue(gestures.save(EntryGesture.PINCH_TRIPLE_TAP))
        adopt(real)
        val refusingGestures = EntryGestureHolder(EntryGestureStore(RemovalRefusingPrefs(prefs)))

        val ports = WipeVaultPorts(gate, refusingGestures)
        assertEquals(ShredOutcome.UNAVAILABLE, ports.erase(ports.accepted()))

        assertFalse(vault.exists())
        assertEquals(EntryGesture.PINCH_TRIPLE_TAP, refusingGestures.current)
        assertEquals(EntryGesture.PINCH_TRIPLE_TAP, EntryGestureStore(prefs).load())
    }

    @Test
    fun theVaultErasingItselfResetsTheEntryGestureToTheDefault() = runBlocking<Unit> {
        val selfErasing = Vault(VaultLayout(File(tmp.root, "self")), keys, clock, KDF, onErased = eraseGestureAfterVaultErase(gestures))
        assertEquals(CreateResult.Created, selfErasing.create(APP.toCharArray()))
        assertEquals(FailureCapResult.Saved, selfErasing.setFailureLimits(APP.toCharArray(), null, 3))
        assertTrue(gestures.save(EntryGesture.PINCH_TRIPLE_TAP))

        repeat(2) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertTrue(selfErasing.unlock("Zx8#Vb2!Nm5\$Qw7%Ld4".toCharArray()) is UnlockResult.Rejected)
        }
        assertEquals(EntryGesture.PINCH_TRIPLE_TAP, gestures.current)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertEquals(UnlockResult.Erased, selfErasing.unlock("Zx8#Vb2!Nm5\$Qw7%Ld4".toCharArray()))

        assertEquals(EntryGesture.DEFAULT, gestures.current)
        assertEquals(EntryGesture.DEFAULT, EntryGestureStore(prefs).load())
    }

    @Test
    fun theVaultErasingItselfStillResetsTheGestureWhenTheRemovalIsRefused() = runBlocking<Unit> {
        val refusing = EntryGestureHolder(EntryGestureStore(RemovalRefusingPrefs(prefs)))
        val selfErasing = Vault(VaultLayout(File(tmp.root, "self")), keys, clock, KDF, onErased = eraseGestureAfterVaultErase(refusing))
        assertEquals(CreateResult.Created, selfErasing.create(APP.toCharArray()))
        assertEquals(FailureCapResult.Saved, selfErasing.setFailureLimits(APP.toCharArray(), null, 3))
        assertTrue(refusing.save(EntryGesture.PINCH_TRIPLE_TAP))

        repeat(2) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertTrue(selfErasing.unlock("Zx8#Vb2!Nm5\$Qw7%Ld4".toCharArray()) is UnlockResult.Rejected)
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertEquals(UnlockResult.Erased, selfErasing.unlock("Zx8#Vb2!Nm5\$Qw7%Ld4".toCharArray()))

        assertEquals(EntryGesture.DEFAULT, refusing.current)
        assertEquals(EntryGesture.DEFAULT, EntryGestureStore(prefs).load())
    }

    /** What the check gives for the right App Password. */
    private suspend fun WipeVaultPorts.accepted(): PasswordAccepted {
        val check = checkPassword(APP.toCharArray())
        assertTrue(check is PasswordAccepted, "Expected PasswordAccepted but was $check")
        return check
    }

    private fun create() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    private fun unlocked(password: String): VaultSession {
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return result.session
    }

    private fun adopt(session: VaultSession) {
        assertTrue(gate.adopt(session, gate.unlockEpoch()))
    }

    /** Vault keys whose slot key stops answering once [fails] is set, so a password can no longer be checked. */
    private class FailingSlotKey(private val inner: VaultKeys) : VaultKeys by inner {
        var fails = false

        override fun slotMac(message: ByteArray): ByteArray =
            if (fails) throw VaultException("The slot key does not answer.") else inner.slotMac(message)
    }

    /** Preferences that refuse to commit a removal, as storage that cannot be written does. Reads and other writes pass. */
    private class RemovalRefusingPrefs(private val inner: SharedPreferences) : SharedPreferences by inner {
        override fun edit(): SharedPreferences.Editor = RemovalRefusingEditor(inner.edit())
    }

    private class RemovalRefusingEditor(private val inner: SharedPreferences.Editor) : SharedPreferences.Editor by inner {
        private var removes = false

        override fun remove(key: String): SharedPreferences.Editor {
            removes = true
            inner.remove(key)
            return this
        }

        override fun commit(): Boolean = !removes && inner.commit()
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
