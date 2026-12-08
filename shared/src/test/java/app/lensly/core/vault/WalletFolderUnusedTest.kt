package app.lensly.core.vault

import java.io.File
import java.io.IOException
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A wallet slot made unused holds only the files of the layout. */
class WalletFolderUnusedTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()

    @Test
    fun makeUnusedRemovesAStrayWhoseOverwriteFails() {
        // #2925: the overwrite of a stray file threw before its delete, so the stray stayed and the slot could never become unused.
        val dir = File(tmp.root, "slot").apply { mkdirs() }
        val stray = File(dir, "stray").apply { writeBytes(ByteArray(16) { 7 }) }
        assertTrue(stray.setWritable(false))

        // The overwrite failure still reaches the caller, as before, but the stray is gone.
        assertFailsWith<IOException> { WalletFolder.makeUnused(dir, keys) }
        assertFalse(stray.exists(), "the stray survived an overwrite that failed")

        WalletFolder.makeUnused(dir, keys)
        assertTrue(WalletFolder.isUnused(dir))
    }
}
