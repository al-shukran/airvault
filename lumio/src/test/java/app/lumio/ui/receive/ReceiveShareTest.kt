package app.lumio.ui.receive

import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import app.lensly.app.EntryGestureHolder
import app.lensly.app.EntryGestureStore
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioApp
import app.lumio.data.config.LockSettingsStore
import app.lumio.eraseAfterVaultErase
import app.lumio.lumioDatabaseFile
import app.lumio.read
import java.io.File
import java.io.FileNotFoundException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A receive share keeps its code in memory and in no file, and the URI that it grants streams the code as a PNG. Each share has a URI of its own, so
 * the URI granted to an app by an earlier share never names the code of a later address (#3679). The codes go when the vault that shared them locks,
 * and at every unlock and erase of Lumio.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiveShareTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication() as LumioApp
    private val clock = FakeClock()

    /** The vault whose sessions the app's gate holds. An erase of itself runs what the app runs. Lazy, because the rule makes the folder after this. */
    private val vault by lazy {
        Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1), onErased = {
            val gestures = EntryGestureHolder(EntryGestureStore.open(app))
            eraseAfterVaultErase(app.vaultGate, {}, lumioDatabaseFile(VaultLayout.of(app)), LockSettingsStore.open(app), gestures) {}
        })
    }

    @After
    fun lock() = app.vaultGate.lock()

    @Test
    fun aShareStreamsTheCodeAndLeavesItInNoFile() {
        openVault()
        val uri = share(FIRST)
        val png = pngAt(uri)

        assertEquals(FIRST, read(BitmapFactory.decodeByteArray(png, 0, png.size)))
        assertEquals("image/png", app.contentResolver.getType(uri))
        val holders = listOf(app.dataDir, app.cacheDir).flatMap { it.walkTopDown() }.filter { it.isFile && holds(it, png) }
        assertEquals(emptyList(), holders, "a file holds the shared code")
    }

    @Test
    fun aLaterShareLeavesTheEarlierUriOnItsOwnCode() {
        openVault()
        val first = share(FIRST)
        val second = share(SECOND)

        assertNotEquals(first, second)
        assertEquals(listOf(FIRST, SECOND), listOf(first, second).map { uri -> pngAt(uri).let { read(BitmapFactory.decodeByteArray(it, 0, it.size)) } })
    }

    @Test
    fun aSharedCodeIsReadOnlyAndAnyOtherUriOpensNothing() {
        openVault()
        val uri = share(FIRST)
        val other = uri.buildUpon().path("receive-qr.png").build()

        assertFailsWith<FileNotFoundException> { app.contentResolver.openOutputStream(uri) }
        assertFalse(opens(other))
        assertEquals(0, app.contentResolver.query(other, null, null, null, null)!!.use { it.count })
    }

    @Test
    fun theStartOfTheAppDeletesTheFolderThatReleasedVersionsWrote() {
        val folder = File(app.cacheDir, "receive").apply { mkdirs() }
        File(folder, "receive-qr-1.png").writeBytes(byteArrayOf(1, 2, 3))

        app.onCreate()

        assertFalse(folder.exists())
    }

    @Test
    fun aLockEndsEveryShare() {
        openVault()
        val uri = share(FIRST)

        app.vaultGate.lock()

        assertFalse(opens(uri), "the shared code outlived the lock")
        openVault()
        assertFalse(opens(uri), "the shared code came back with the next unlock")
    }

    @Test
    fun aCodeStillBeingDrawnWhenTheVaultLocksIsNotKept() {
        openVault()
        val atTheTap = ReceiveShares.ofOpenVault(app)!!

        app.vaultGate.lock()
        openVault()

        assertNull(holdReceiveCode(app, atTheTap, FIRST))
    }

    @Test
    fun anUnlockThatTheGateDoesNotKeepEndsTheSharesOfTheOpenVault() {
        openVault()
        val uri = share(FIRST)

        val unkept = unlock()
        runBlocking { app.purgeUnkept(unkept) }
        unkept.close()

        assertFalse(opens(uri))
    }

    @Test
    fun resetLumioEndsEveryShare() {
        openVault()
        val uri = share(FIRST)

        // The host has no Android Keystore, so the vault's own wipe can throw. The codes go all the same.
        runCatching { runBlocking { app.eraseLumio() } }

        assertFalse(opens(uri))
    }

    @Test
    fun aVaultThatErasesItselfEndsEveryShare() = runBlocking {
        openVault()
        assertEquals(FailureCapResult.Saved, vault.setFailureLimits(PASSWORD.toCharArray(), null, WIPE_AFTER))
        val uri = share(FIRST)

        val tries = List(WIPE_AFTER) {
            // Past the longest failure delay, so the delay does not refuse the try before it is counted.
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            vault.unlock(WRONG.toCharArray())
        }

        assertEquals(UnlockResult.Erased, tries.last())
        assertFalse(opens(uri))
    }

    /** Unlocks [vault], which is created at the first call, and keeps its session in the app's gate, as an unlock does. */
    private fun openVault() {
        if (!vault.exists()) assertEquals(CreateResult.Created, runBlocking { vault.create(PASSWORD.toCharArray()) })
        assertTrue(app.vaultGate.adopt(unlock(), app.vaultGate.unlockEpoch()))
    }

    private fun unlock(): VaultSession = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(PASSWORD.toCharArray()) }).session

    /** Shares the code of [address] from the open vault, as the Receive sheet does, and returns the URI that the receiving app gets. */
    private fun share(address: String): Uri {
        val uri = holdReceiveCode(app, ReceiveShares.ofOpenVault(app)!!, address)!!
        assertTrue(opens(uri), "the shared code opens before anything ends it")
        return uri
    }

    /** Whether an app that a share granted [uri] to can open it. */
    private fun opens(uri: Uri): Boolean = try {
        app.contentResolver.openInputStream(uri)!!.close()
        true
    } catch (_: FileNotFoundException) {
        false
    }

    /** The bytes that [uri] streams: as many as its SIZE says, because Robolectric's pipe is a file that can end before its writer has run. */
    private fun pngAt(uri: Uri): ByteArray {
        val size = app.contentResolver.query(uri, null, null, null, null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals(uri.lastPathSegment, it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
            it.getInt(it.getColumnIndexOrThrow(OpenableColumns.SIZE))
        }
        val png = ByteArray(size)
        val deadline = System.nanoTime() + READ_NANOS
        app.contentResolver.openInputStream(uri)!!.use { stream ->
            var at = 0
            while (at < size && System.nanoTime() < deadline) at += stream.read(png, at, size - at).coerceAtLeast(0)
            assertEquals(size, at, "the stream ended before the size it names")
        }
        return png
    }

    private fun holds(file: File, bytes: ByteArray): Boolean =
        file.readBytes().toString(Charsets.ISO_8859_1).contains(bytes.toString(Charsets.ISO_8859_1))

    private companion object {
        const val FIRST = "0x52908400098527886E0F7030069857D2E4169EE7"
        const val SECOND = "0xde709f2102306220921060314715629080e2fb77"
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5?Qw7%Ld4"
        const val WIPE_AFTER = 5
        const val READ_NANOS = 10_000_000_000L
    }
}
