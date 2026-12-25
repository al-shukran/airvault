package app.lensly.ui.navigation

import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.TimedHardwareKeys
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.camera.PhotoStore
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The device check of the gallery's gate. With a device authentication that is no longer fresh, a try asks for one in the same way before
 * setup, with a vault, during a Failure Delay and after an erase, for every password. A declined prompt opens nothing and changes
 * nothing. [MemoryKeystore] stands in for the Keystore, whose device check key needs an authentication when the hardware key does.
 */
class GalleryGateDeviceCheckTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private val timedKeys = TimedHardwareKeys(keys)
    private var asked = 0
    private var answer = false
    private var promptFails = false
    private var stretchPasses = 0

    private val layout by lazy { VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos")) }
    private val vault by lazy {
        Vault(layout, timedKeys, clock, KDF, authorize = {
            asked++
            check(!promptFails) { "the prompt could not be shown" }
            if (answer) {
                keys.hardwareAuthRequired = false
                keys.deviceCheckAuthRequired = false
            }
            answer
        })
    }

    @Test
    fun aStaleAuthenticationAsksAlikeBeforeSetupWithAVaultAndAfterAnErase() {
        assertDeclinedTriesAskOnce("before setup")

        createVaultWithDuress()
        assertDeclinedTriesAskOnce("with a vault")
        assertEquals(0, vault.failureCountForTesting())

        runBlocking { vault.wipe() }
        assertDeclinedTriesAskOnce("after an erase")
    }

    @Test
    fun aStaleAuthenticationAsksAlikeDuringAFailureDelay() {
        createVaultWithDuress()
        assertNull(gallery(WRONG))
        // A delay runs now: it refuses the App Password.
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(APP.toCharArray()) })
        assertEquals(1, vault.failureCountForTesting())

        assertDeclinedTriesAskOnce("during a delay")

        // An authentication that is given is asked for once too, and the delay still refuses the try.
        for (password in PASSWORDS) {
            keys.hardwareAuthRequired = true
            answer = true
            asked = 0
            assertNull(gallery(password), password)
            assertEquals(1, asked, password)
        }
        assertEquals(1, vault.failureCountForTesting())
    }

    @Test
    fun anAuthenticationThatIsGivenIsAskedForOnceWithAVaultAndWithNone() {
        for (state in listOf("before setup", "with a vault")) {
            if (state == "with a vault") createVaultWithDuress()
            keys.hardwareAuthRequired = true
            answer = true
            asked = 0

            assertNull(gallery(WRONG), state)
            assertEquals(1, asked, state)
        }
        assertEquals(1, vault.failureCountForTesting())
    }

    @Test
    fun aCheckKeyWhoseWindowHasPassedAsksOnceWithAVaultAndWithNone() {
        for (state in listOf("before setup", "with a vault")) {
            if (state == "with a vault") createVaultWithDuress()
            // The hardware key's longer window has not passed, so an unlock by itself would not ask.
            keys.deviceCheckAuthRequired = true
            answer = true
            asked = 0

            assertNull(gallery(WRONG), state)
            assertEquals(1, asked, state)
        }
    }

    @Test
    fun aRefusedTryRunsAsManyHardwareKeyOperationsWithAVaultAsWithNone() {
        val beforeSetup = hardwareKeyOperationsOf { assertNull(gallery(WRONG)) }

        createVaultWithDuress()
        val withAVault = hardwareKeyOperationsOf { assertNull(gallery(WRONG)) }

        // The wrong try started a delay, which refuses the next try without checking its password.
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(APP.toCharArray()) })
        val duringADelay = hardwareKeyOperationsOf { assertNull(gallery(WRONG)) }
        assertEquals(1, vault.failureCountForTesting())

        // The device check and three more: the hardware step of a wrong try on a vault, or more uses of the device check key with none or
        // during a delay.
        assertEquals(4, withAVault)
        assertEquals(withAVault, beforeSetup)
        assertEquals(withAVault, duringADelay)
    }

    /** The uses of the two keys that need a device authentication, the device check key and the hardware key, during [block]. */
    private fun hardwareKeyOperationsOf(block: () -> Unit): Int {
        val before = keys.deviceCheckKeyUses + timedKeys.operations
        block()
        return keys.deviceCheckKeyUses + timedKeys.operations - before
    }

    @Test
    fun aDeclinedPromptGivesNoPhotosAndCountsNothing() {
        createVaultWithDuress()
        assertTrue(PhotoStore.forCover(layout, keys).savePhoto(PHOTO.copyOf(), nowMs = 1_000L))
        keys.hardwareAuthRequired = true
        answer = false
        val typed = APP.toCharArray()

        assertNull(runBlocking { galleryStoreFor(vault, layout, typed, stretchPass = { stretchPasses++ }) })

        assertEquals(1, asked)
        assertTrue(typed.all { it == 0.toChar() }, "the password is zeroed")
        assertEquals(0, stretchPasses)
        assertEquals(0, vault.failureCountForTesting())
        // Nothing was counted, so no delay runs: the same password opens the photos at once, after the one authentication.
        answer = true
        asked = 0
        assertEquals(1, assertNotNull(gallery(APP)).list().size)
        assertEquals(1, asked)
    }

    @Test
    fun aPromptThatFailsEndsTheTryAsADeclinedOne() {
        for (state in listOf("before setup", "with a vault")) {
            if (state == "with a vault") createVaultWithDuress()
            keys.hardwareAuthRequired = true
            promptFails = true
            asked = 0
            val typed = APP.toCharArray()

            assertNull(runBlocking { galleryStoreFor(vault, layout, typed, stretchPass = { stretchPasses++ }) }, state)

            assertEquals(1, asked, state)
            assertTrue(typed.all { it == 0.toChar() }, "$state: the password is zeroed")
            assertEquals(0, stretchPasses, state)
            keys.hardwareAuthRequired = false
            promptFails = false
        }
        assertEquals(0, vault.failureCountForTesting())
        assertTrue(vault.exists())
    }

    @Test
    fun aCheckKeyThatExpiresDuringTheStretchOfATryWithNoVaultDoesNotAskAgain() {
        keys.hardwareAuthRequired = true
        answer = true
        val before = keys.deviceCheckKeyUses

        assertNull(runBlocking { galleryStoreFor(vault, layout, WRONG.toCharArray(), stretchPass = { keys.deviceCheckAuthRequired = true }) })

        assertTrue(keys.deviceCheckAuthRequired, "the calls after the stretch were refused")
        assertEquals(4, keys.deviceCheckKeyUses - before)
        assertEquals(1, asked)
    }

    @Test
    fun aDeclinedPromptOnTheLastAllowedTryErasesNothing() {
        createVaultWithDuress()
        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER) })
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertNull(gallery(WRONG))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        var erased = false
        keys.hardwareAuthRequired = true
        answer = false

        assertNull(runBlocking { galleryStoreFor(vault, layout, WRONG.toCharArray(), onErased = { erased = true }) })

        assertEquals(1, asked)
        assertTrue(vault.exists())
        assertTrue(!erased)
        assertEquals(FailureDelay.MIN_WIPE_AFTER - 1, vault.failureCountForTesting())
    }

    @Test
    fun aDeviceWhereTheCheckCannotRunGoesOnToTheUnlock() {
        keys.deviceCheckKeyRefused = true

        assertNull(gallery(APP))
        assertTrue(stretchPasses > 0, "with no vault the try still spends the stretch")

        createVaultWithDuress()
        assertNotNull(gallery(APP))
        assertEquals(0, asked)
    }

    /** Each password, tried with a stale authentication that is declined: asked once, nothing opened, nothing stretched. */
    private fun assertDeclinedTriesAskOnce(state: String) {
        for (password in PASSWORDS) {
            keys.hardwareAuthRequired = true
            answer = false
            asked = 0
            stretchPasses = 0
            assertNull(gallery(password), "$state: $password")
            assertEquals(1, asked, "$state: $password")
            assertEquals(0, stretchPasses, "$state: $password")
        }
        keys.hardwareAuthRequired = false
    }

    private fun gallery(password: String): PhotoStore? =
        runBlocking { galleryStoreFor(vault, layout, password.toCharArray(), stretchPass = { stretchPasses++ }) }

    private fun createVaultWithDuress() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val session = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(session, DURESS.toCharArray()) { it.createWallet() } })
        runBlocking { vault.awaitPhotoCopies() }
        session.close()
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val PASSWORDS = listOf(WRONG, APP, DURESS)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
        val PHOTO = ByteArray(300) { (it * 7).toByte() }
    }
}
