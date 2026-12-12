package app.lumio.data

import app.lensly.core.vault.VaultSessionClosed
import app.lumio.data.cache.CacheKeys
import app.lumio.data.tx.TxKeys
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import org.junit.Test

/** #3660: the keys that Lumio derives from the open session are overwritten with zeros when the vault locks, and cannot be used after. */
class SessionKeyTest {

    private fun key(seed: Int) = ByteArray(32) { (it * 7 + seed).toByte() }

    private val zeros = ByteArray(32)

    @Test
    fun wipeZeroesTheTransactionKeys() {
        val mac = key(1)
        val enc = key(2)
        val export = key(3)
        TxKeys(mac, enc, export).wipe()
        assertContentEquals(zeros, mac)
        assertContentEquals(zeros, enc)
        assertContentEquals(zeros, export)
    }

    @Test
    fun wipeZeroesTheCacheKeys() {
        val mac = key(4)
        val enc = key(5)
        CacheKeys(mac, enc).wipe()
        assertContentEquals(zeros, mac)
        assertContentEquals(zeros, enc)
    }

    @Test
    fun aUseAfterTheWipeFailsAsAClosedSession() {
        val bytes = key(6)
        val sessionKey = SessionKey(bytes)
        assertContentEquals(key(6), sessionKey.use { it.copyOf() }, "before the wipe the key is the derived one")
        sessionKey.wipe()
        assertContentEquals(zeros, bytes)
        assertFailsWith<VaultSessionClosed> { sessionKey.use { it.copyOf() } }
    }

    @Test
    fun aNameAfterTheWipeFailsRatherThanUseAZeroKey() {
        val keys = TxKeys(key(7), key(8), key(9))
        keys.wipe()
        assertFailsWith<VaultSessionClosed> { keys.name("tx", "0xabc") }
    }
}
