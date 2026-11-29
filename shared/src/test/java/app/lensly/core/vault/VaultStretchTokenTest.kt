package app.lensly.core.vault

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The unlock stretch takes the token that the failure check makes, and the check counts the try first (FS-655). So each stretch sees the
 * count of its own try already saved: the wrong try's stretch sees one, and the right password's stretch sees the next count, which clears
 * only after the vault opens.
 */
class VaultStretchTokenTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private val countsSeenByStretches = CopyOnWriteArrayList<Int>()
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        val layout = VaultLayout(File(tmp.root, "vault"))
        vault = Vault(layout, keys, clock, KDF, argon2 = { password, salt, params ->
            countsSeenByStretches.add(vault.failureCountForTesting())
            Argon2Kdf.derive(password, salt, params)
        })
    }

    @Test
    fun eachStretchSeesItsOwnTryAlreadyCounted() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        countsSeenByStretches.clear()

        assertTrue(runBlocking { vault.unlock(WRONG.toCharArray()) } is UnlockResult.Rejected)
        clock.advance(MAX_WAIT)
        val unlocked = runBlocking { vault.unlock(APP.toCharArray()) } as UnlockResult.Unlocked
        unlocked.session.close()

        assertEquals(listOf(1, 2), countsSeenByStretches)
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val MAX_WAIT = FailureDelay.MAX_CAP_MS + 1
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
