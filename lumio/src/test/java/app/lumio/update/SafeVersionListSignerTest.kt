package app.lumio.update

import app.lensly.core.registry.update.TrustedKey
import app.lensly.tools.registrypack.SafeVersionList
import app.lumio.update.SafeVersionFixtures.file
import app.lumio.update.SafeVersionFixtures.payload
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.Test

/** The command that signs the list (`:tools:registry-pack`, `sign-list`) against Lumio's reader, with a key made for the test. */
class SafeVersionListSignerTest {
    private val seed = ByteArray(32) { (it + 51).toByte() }
    private val signer = TrustedKey(Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded)

    private fun signed(payload: ByteArray) = SafeVersionList.sign(payload, seed)

    /** A list of exactly [bytes] bytes, padded with the spaces that JSON allows. */
    private fun listOfSize(bytes: Int) = payload("2.1.0" to "high").let { it + " ".repeat(bytes - it.length) }

    /** The largest list: a file of the largest size less the magic, the length, the key ID and the signature. */
    private val largest = SafeVersionFile.MAX_BYTES - 4 - 4 - TrustedKey.ID_BYTES - 64

    @Test
    fun lumioReadsWhatTheCommandSigns() {
        mapOf(
            payload("2.1.0" to "high", "2.2.0" to "medium", sequence = 7) to SafeVersion(7, LenslyVersion(2, 1, 0)),
            payload("65535.0.0" to "critical") to SafeVersion(1, LenslyVersion(65535, 0, 0)),
            payload("2.1.0" to "low") to SafeVersion(1, null),
            payload() to SafeVersion(1, null),
            listOfSize(largest) to SafeVersion(1, LenslyVersion(2, 1, 0)),
        ).forEach { (list, read) -> assertEquals(read, SafeVersionFile.read(signed(list.encodeToByteArray()), listOf(signer)), list.trim()) }
    }

    @Test
    fun theCommandRefusesWhatLumioRefuses() {
        val good = payload("2.1.0" to "high")
        listOf(
            payload("2.1.0" to "high", formatVersion = 2),
            payload("2.1.0" to "high", sequence = 0),
            payload("2.1.0" to "severe"),
            payload("2.2" to "high"),
            payload("02.1.0" to "high"),
            payload("65536.0.0" to "high"),
            payload(firstVersionSent = "soon"),
            good.replace("\"sequence\":1,", ""),
            listOfSize(largest + 1),
            "not json",
        ).map { it.encodeToByteArray() }.plus(good.encodeToByteArray() + 0xFF.toByte()).forEach { list ->
            val name = list.decodeToString().trim()
            // Lumio's side: the same bytes, correctly signed, do not read.
            assertNull(SafeVersionFile.read(file(list), listOf(SafeVersionFixtures.key)), name)
            assertFails(name) { signed(list) }
        }
        assertNotNull(SafeVersionFile.read(file(good.encodeToByteArray()), listOf(SafeVersionFixtures.key)))
    }
}
