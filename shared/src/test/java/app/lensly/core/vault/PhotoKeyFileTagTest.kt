package app.lensly.core.vault

import app.lensly.ui.camera.PhotoStore
import app.lensly.ui.camera.holds
import java.io.File
import kotlin.random.Random
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * #3729: the cover has no session and seals every shot to the key files of both sides, so it must seal only to a key file the app wrote.
 * Someone with file access once (a rooted device) who puts an X25519 public key of their own in a key file must get no copy sealed to
 * it, and the next unlock must not keep that file.
 */
class PhotoKeyFileTagTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private val attackerKey = MediaEnvelope.newPrivateKey()
    private val attackerPublic = MediaEnvelope.publicKeyOf(attackerKey)
    private val photo = Random(29).nextBytes(1_234)
    private lateinit var layout: VaultLayout

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        // A shot before setup makes both key files, as the camera does before each save.
        PendingPhotoKey.ensure(layout, keys)
    }

    @Test
    fun aDecoyKeyFileSwappedForAnOutsideKeyGetsNoCopyAndTheSaveFails() {
        layout.photoKeyFile(1).writeBytes(attackerPublic)

        assertSaveFailsAndNothingOpensForTheAttacker()
    }

    @Test
    fun anOutsideKeyWithATagOfTheRightSizeIsNotSealedToEither() {
        layout.photoKeyFile(1).writeBytes(attackerPublic + Random(3).nextBytes(32))

        assertSaveFailsAndNothingOpensForTheAttacker()
    }

    @Test
    fun aVaultKeyFileSwappedForAnOutsideKeyGetsNoCopyAndTheSaveFails() {
        layout.photoKeyFile(0).writeBytes(attackerPublic)

        assertSaveFailsAndNothingOpensForTheAttacker()
    }

    @Test
    fun aKeyFileCopiedFromTheOtherSideDoesNotVerify() {
        layout.photoKeyFile(0).writeBytes(layout.photoKeyFile(1).readBytes())

        assertFalse(PhotoStore.forCover(layout, keys).savePhoto(photo.copyOf(), nowMs = 1_000L))
        assertNoMediaSaved()
    }

    @Test
    fun aKeyFileWhoseTagKeyIsGoneIsNotSealedTo() {
        keys.deleteAllButPendingPhotoKey()

        assertFalse(PhotoStore.forCover(layout, keys).savePhoto(photo.copyOf(), nowMs = 1_000L))
        assertNoMediaSaved()
    }

    @Test
    fun theNextShotReplacesASwappedDecoyKeyFileWithAPlaceholder() {
        layout.photoKeyFile(1).writeBytes(attackerPublic)

        PendingPhotoKey.ensure(layout, keys)

        assertFalse(layout.photoKeyFile(1).readBytes().holds(attackerPublic), "the swapped key file was kept")
        assertTrue(PhotoStore.forCover(layout, keys).savePhoto(photo.copyOf(), nowMs = 1_000L))
        assertAttackerOpensNothing()
    }

    @Test
    fun anUnlockOfTheVaultReplacesASwappedKeyFileOfTheOtherSide() {
        val vault = Vault(layout, keys, clock, KDF)
        assertTrue(runBlocking { vault.create(APP.toCharArray()) } == CreateResult.Created)
        layout.photoKeyFile(1).writeBytes(attackerPublic)

        val session = (runBlocking { vault.unlock(APP.toCharArray()) } as UnlockResult.Unlocked).session
        session.close()

        assertFalse(layout.photoKeyFile(1).readBytes().holds(attackerPublic), "the unlock kept the swapped key file")
        assertTrue(PhotoStore.forCover(layout, keys).savePhoto(photo.copyOf(), nowMs = 1_000L))
        assertAttackerOpensNothing()
    }

    @Test
    fun bothKeyFilesHaveTheSameSizeWithOrWithoutADecoy() {
        assertTrue(layout.photoKeyFile(0).length() == layout.photoKeyFile(1).length())
        assertNotEquals(MediaEnvelope.KEY_BYTES.toLong(), layout.photoKeyFile(1).length(), "the key file carries no tag")
    }

    private fun assertSaveFailsAndNothingOpensForTheAttacker() {
        assertFalse(PhotoStore.forCover(layout, keys).savePhoto(photo.copyOf(), nowMs = 1_000L), "the cover saved to an outside key")
        assertNoMediaSaved()
        assertAttackerOpensNothing()
    }

    private fun assertNoMediaSaved() {
        listOf(0, 1).forEach { side -> assertTrue(layout.photoDir(side).listFiles().orEmpty().isEmpty(), "side $side kept a copy") }
    }

    private fun assertAttackerOpensNothing() {
        listOf(0, 1).forEach { side ->
            assertTrue(PhotoStore.of(layout, side, privateKey = attackerKey.copyOf()).list().isEmpty(), "the outside key opens side $side")
        }
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
