package app.lensly.ui.navigation

import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DeviceSecurity
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfCalibration
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.PendingPhotoKey
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.camera.PhotoStore
import java.io.File
import java.security.KeyStoreException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The cover's gallery before and after the first setup. Both states draw the same password screen with the same nodes, and a password
 * typed before setup is refused: the field clears, the keyboard works again, and no photo or photo key is read, counted or erased. A photo
 * taken before setup opens with the password once the vault exists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class GalleryGateScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = ReadCountingKeys(MemoryKeystore())

    private val layout = lazy { VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos")) }

    /** Flips once the vault exists, so the gate is composed again for it. */
    private var afterSetup by mutableStateOf(false)

    private fun newVault(): Vault = Vault(layout.value, keys, FakeClock(), KDF)

    @Test
    fun theGalleryDrawsTheSameNodesWithAndWithoutAVault() {
        val vault = newVault()
        compose.setContent { key(afterSetup) { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) } }
        val withoutVault = visibleShape()

        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        compose.runOnIdle { afterSetup = true }
        compose.waitForIdle()

        assertEquals(withoutVault, visibleShape())
    }

    /** Native graphics, so the photo's tile decodes as on a device (here to nothing) instead of failing in Robolectric's stub decoder. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aDeviceThatCanNeverHoldAVaultOpensThePhotosWithoutAPassword() {
        val vault = vaultThatCanNeverBeCreated()

        compose.setContent { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) }

        compose.waitUntil(WAIT_MS) { photosShown() }
        assertEquals(0, compose.onAllNodesWithText("Application Password", ignoreCase = true).fetchSemanticsNodes().size)
    }

    /** A probe that stopped on a Keystore error says nothing about the device, which may hold a vault, so the gate stays (#3482). */
    @Test
    fun aKeystoreProbeThatFailedKeepsTheGate() {
        val vault = vaultThatCanNeverBeCreated()
        var probes = 0
        keys.probeResult = {
            probes++
            DeviceSecurity(strongBox = false, hardwareBacked = false, probeFailed = true)
        }
        assertFalse(vault.canNeverCreate(), "a failed probe proved that no vault can be created")

        compose.setContent { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) }

        compose.waitUntil(WAIT_MS) { probes >= 2 }
        assertFalse(runCatching { compose.waitUntil(DECIDE_MS) { photosShown() } }.isSuccess, "the photos opened without a password")
        compose.onNodeWithText("Application Password", ignoreCase = true).assertExists()
    }

    /** A password typed while the device is still being checked ends after the photos opened, and must not close them (#3483). */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aPasswordTypedWhileTheDeviceIsCheckedLeavesThePhotosOpen() {
        val vault = vaultThatCanNeverBeCreated()
        val answer = CountDownLatch(1)
        keys.probeResult = {
            answer.await(WAIT_MS, TimeUnit.MILLISECONDS)
            DeviceSecurity(strongBox = false, hardwareBacked = false)
        }

        compose.setContent { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) }
        compose.onNodeWithContentDescription("a").performClick()
        compose.onNodeWithContentDescription("Done").performClick()
        answer.countDown()
        compose.waitUntil(WAIT_MS) { photosShown() }
        // The refused try spends a wrong try's stretch time, so it ends well after the photos opened.
        Thread.sleep(3 * KdfCalibration.TARGET_MS)
        compose.waitForIdle()

        assertTrue(photosShown(), "the refused password closed the photos")
    }

    /** A Keystore error while the photos are read leaves them, and their key, on disk (#3484). */
    @Test
    fun aKeystoreErrorWhileThePhotosAreReadErasesNothing() {
        val vault = vaultThatCanNeverBeCreated()
        val photos = VaultLayout.of(RuntimeEnvironment.getApplication()).pendingKeyFile.parentFile!!
        val filesBefore = filesUnder(photos)
        keys.pendingKeyFailure = KeyStoreException("The Keystore is busy.")

        compose.setContent { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) }

        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText("No Photos or Videos Yet", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(filesBefore, filesUnder(photos), "a photo or its key was erased")
    }

    @Test
    fun aVaultThatExistsOpensTheGateEvenWhereItCannotBeCreated() {
        assertEquals(CreateResult.Created, runBlocking { newVault().create(APP.toCharArray()) })
        // The same vault, in a build that allows backup, so this device can no longer create one.
        val vault = Vault(layout.value, keys, FakeClock(), KDF, backupAllowed = true)
        assertFalse(vault.canCreate(), "the vault's build can create a vault")

        compose.setContent { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) }

        compose.onNodeWithText("Application Password", ignoreCase = true).assertExists()
        assertEquals(0, compose.onAllNodesWithContentDescription("Photo", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun aPasswordTypedBeforeSetupIsRefusedAndReadsNoPhoto() {
        savePhotoBeforeSetup()
        val filesBefore = filesUnder(tmp.root)
        val vault = newVault()
        keys.pendingKeyReads = 0
        compose.setContent { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) }

        compose.onNodeWithContentDescription("a").performClick()
        compose.onNodeWithContentDescription("1 characters entered").assertExists()
        compose.onNodeWithContentDescription("Done").performClick()
        compose.onNodeWithContentDescription("Password empty").assertExists()
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText("Unlocking", ignoreCase = true).fetchSemanticsNodes().isEmpty() }
        // The keyboard takes keys again once the refusal is over.
        compose.onNodeWithContentDescription("a").performClick()
        compose.onNodeWithContentDescription("1 characters entered").assertExists()

        compose.onNodeWithText("Application Password", ignoreCase = true).assertExists()
        assertEquals(0, compose.onAllNodesWithContentDescription("Photo", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, keys.pendingKeyReads, "the pending photo key was read before setup")
        assertEquals(filesBefore, filesUnder(tmp.root), "a file changed before setup")
    }

    @Test
    fun aPhotoTakenBeforeSetupOpensWithThePasswordAfterSetup() {
        savePhotoBeforeSetup()
        val vault = newVault()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })

        val gallery = assertNotNull(runBlocking { galleryStoreFor(vault, layout.value, APP.toCharArray()) })
        try {
            assertEquals(1, gallery.list().size)
        } finally {
            gallery.close()
        }
    }

    @Test
    fun aTryWithoutAVaultRunsTheStretchesOfAWrongTryAndSavesNothing() {
        val vault = newVault()
        val nfc = timedTry(vault, WRONG)
        val notNfc = timedTry(vault, NOT_NFC)
        assertEquals(emptyList(), tmp.root.walkTopDown().filter { it.isFile }.toList(), "a try without a vault saved a file")
        assertEquals(1, nfc.second, "one stretch for an NFC password")
        assertEquals(2, notNfc.second, "two stretches for a password not in NFC")
        assertTrue(nfc.first >= PASS_MS && notNfc.first >= 2 * PASS_MS, "the stretches run: nfc=$nfc notNfc=$notNfc")

        // With a vault, the vault's own stretch runs, and the gate adds none.
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        assertEquals(0, timedTry(vault, WRONG).second)
    }

    /** Input is ignored until the device's first no-vault calibration is finished and saved; the accepted first-open residual next to #3473. */
    @Test
    fun keysAreIgnoredUntilTheNoVaultCalibrationIsSaved() {
        val calibrating = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val vault = Vault(layout.value, keys, FakeClock(), null, argon2 = { _, _, _ ->
            if (first.compareAndSet(true, false)) {
                calibrating.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
            ByteArray(32)
        })

        compose.setContent { GalleryGate(gate = testVaultGate(vault), onBack = {}, onErased = {}) }
        assertTrue(calibrating.await(30, TimeUnit.SECONDS))
        compose.onNodeWithContentDescription("a").performClick()
        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("1 characters entered").assertDoesNotExist()
        compose.onNodeWithContentDescription("Done").assertExists()

        release.countDown()
        compose.waitUntil(WAIT_MS) { KdfCalibration.readRecord(layout.value.calibrationFile) != null }
        Thread.sleep(500)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("a").performClick()
        compose.onNodeWithContentDescription("1 characters entered").assertExists()
    }

    /** A gallery try with no vault runs the placeholder with the parameters a vault created afterwards stores, once per stretch. */
    @Test
    fun aTryWithoutAVaultStretchesWithTheParametersAVaultCreatedAfterwardsUses() {
        val calls = mutableListOf<KdfParams>()
        val vault = Vault(layout.value, keys, FakeClock(), KDF, argon2 = { _, _, params ->
            calls += params
            ByteArray(32)
        })

        assertEquals(null, runBlocking { galleryStoreFor(vault, layout.value, WRONG.toCharArray()) })
        assertEquals(listOf(KDF), calls, "the no-vault stretch runs one Argon2id derivation at the device's parameters")

        calls.clear()
        assertEquals(null, runBlocking { galleryStoreFor(vault, layout.value, NOT_NFC.toCharArray()) })
        assertEquals(listOf(KDF, KDF), calls, "a password not in NFC runs two stretches, as a wrong try does")

        calls.clear()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        // The vault stores the same parameters the no-vault stretches ran at.
        assertTrue(calls.isNotEmpty() && calls.all { it == KDF }, "create used the same parameters: $calls")
    }

    /** The time of a gallery try with [password], in ms, and the stretch passes the gate added. Each pass sleeps [PASS_MS]. */
    private fun timedTry(vault: Vault, password: String): Pair<Long, Int> {
        var passes = 0
        val started = System.nanoTime()
        val store = runBlocking {
            galleryStoreFor(vault, layout.value, password.toCharArray(), stretchPass = {
                passes++
                Thread.sleep(PASS_MS)
            })
        }
        assertEquals(null, store)
        return (System.nanoTime() - started) / 1_000_000L to passes
    }

    /**
     * A vault on the app's own folders, as the gallery reads them, with a photo taken before setup, on a device whose Keystore probe ran
     * and found no hardware backing.
     */
    private fun vaultThatCanNeverBeCreated(): Vault {
        val appLayout = VaultLayout.of(RuntimeEnvironment.getApplication())
        PendingPhotoKey.ensure(appLayout, keys)
        assertTrue(PhotoStore.forCover(appLayout, keys).savePhoto(PHOTO.copyOf(), nowMs = 1_000L))
        keys.probeResult = { DeviceSecurity(strongBox = false, hardwareBacked = false) }
        val vault = Vault(appLayout, keys, FakeClock(), KDF)
        assertTrue(vault.canNeverCreate(), "the test device can hold a vault")
        return vault
    }

    private fun photosShown(): Boolean = compose.onAllNodesWithContentDescription("Photo", substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Saves a photo as the cover's camera does before setup: the pending key pair is made, and the shot is sealed to its public half. */
    private fun savePhotoBeforeSetup() {
        PendingPhotoKey.ensure(layout.value, keys)
        assertTrue(PhotoStore.forCover(layout.value, keys).savePhoto(PHOTO.copyOf(), nowMs = 1_000L))
    }

    private fun filesUnder(root: File): Map<String, List<Byte>> =
        root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }

    /** The test's keystore, counting reads of the pending photo key. */
    private class ReadCountingKeys(private val inner: MemoryKeystore) : VaultKeys by inner {
        var pendingKeyReads = 0

        /** What the device reports about its Keystore. A test sets it to describe another device. */
        var probeResult: () -> DeviceSecurity = { inner.probe() }

        /** Thrown by the next read of the pending photo key, as a Keystore that fails once does. */
        var pendingKeyFailure: Exception? = null

        override fun pendingPhotoKey(): SecretKey? {
            pendingKeyReads++
            pendingKeyFailure?.let {
                pendingKeyFailure = null
                throw it
            }
            return inner.pendingPhotoKey()
        }

        override fun probe(): DeviceSecurity = probeResult()
    }

    /** The nodes on screen, with their bounds, and the text, description, tag, role and focus of each. Actions and painters are not compared. */
    private fun visibleShape(): List<String> = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().shape(0)

    private fun SemanticsNode.shape(depth: Int): List<String> {
        val props = config.filter { (key, _) -> key in SHOWN }.joinToString(" ") { (key, value) -> "${key.name}=$value" }
        return listOf("${"  ".repeat(depth)}bounds=$boundsInRoot $props") + children.flatMap { it.shape(depth + 1) }
    }

    private companion object {
        val SHOWN = setOf(
            SemanticsProperties.Text,
            SemanticsProperties.ContentDescription,
            SemanticsProperties.Role,
            SemanticsProperties.TestTag,
            SemanticsProperties.Focused,
        )
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
        val PHOTO = ByteArray(300) { (it * 7).toByte() }
        const val WAIT_MS = 30_000L

        /** How long a test waits for photos that must not open. */
        const val DECIDE_MS = 3_000L
        const val PASS_MS = 100L
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"

        /** Not in NFC (an e and a combining acute), so a try derives the typed text's key and its NFC form's. */
        const val NOT_NFC = "Zx8#Vb2!Nm5\$Qw7%Le\u0301"
    }
}
