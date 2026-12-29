package app.lumio.update

import app.lensly.core.registry.update.KeyStatus
import app.lumio.update.SafeVersionFixtures.file
import app.lumio.update.SafeVersionFixtures.key
import app.lumio.update.SafeVersionFixtures.payload
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Test

/** What the signed list of Lensly's security fixes says, and what makes Lumio refuse it. */
class SafeVersionFileTest {
    private fun safeOf(payload: String): String? = assertNotNull(SafeVersionFile.read(file(payload), listOf(key)), payload).safe?.toString()

    @Test
    fun theOwnersKeyIsTheOneThatShips() {
        val shipped = SafeVersionFile.TRUSTED_KEYS.single()
        assertEquals("199e59153a51c1b3", shipped.id)
        assertEquals("9770df9b0ee534939084d0fe25e79618cd01cbdd5ff3ec345225716459107001", shipped.publicKey.joinToString("") { "%02x".format(it) })
        assertEquals(KeyStatus.ACTIVE, shipped.status)
    }

    /** The list that master publishes at [SafeVersionFile.URL]. lumio/build.gradle.kts makes it an input of the test tasks. */
    @Test
    fun theShippedKeysReadTheCommittedList() {
        val committed = File("../security/lensly-safe-version.lsv").readBytes()
        assertNotNull(SafeVersionFile.read(committed, SafeVersionFile.TRUSTED_KEYS), "Lumio would refuse security/lensly-safe-version.lsv")
    }

    @Test
    fun onlyHighAndCriticalFixesCount() {
        assertEquals("2.1.0", safeOf(payload("2.1.0" to "high")))
        assertEquals("2.1.0", safeOf(payload("2.1.0" to "critical")))
        assertNull(safeOf(payload("2.1.0" to "low", "2.2.0" to "medium")))
        assertEquals("2.1.0", safeOf(payload("2.1.0" to "high", "2.2.0" to "medium")))
        assertNull(safeOf(payload()))
    }

    @Test
    fun onlyFixesFromTheFirstLenslyThatSendsItsVersionCount() {
        assertNull(safeOf(payload("2.0.9" to "critical")))
        assertEquals("2.1.0", safeOf(payload("2.0.9" to "critical", "2.1.0" to "high")))
    }

    @Test
    fun theSafeVersionIsTheHighestCountedFixByNumber() {
        assertEquals("2.10.0", safeOf(payload("2.10.0" to "high", "2.9.9" to "critical")))
    }

    @Test
    fun aFileThatTheKeyDidNotSignAsItIsIsRefused() {
        val good = file(payload("2.1.0" to "high"))
        assertNotNull(SafeVersionFile.read(good, listOf(key)))
        // Every byte is covered: the magic, the length, the key ID, the payload and the signature.
        good.indices.forEach { at ->
            val changed = good.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            assertNull(SafeVersionFile.read(changed, listOf(key)), "byte $at")
        }
        assertNull(SafeVersionFile.read(good + 0, listOf(key)))
        assertNull(SafeVersionFile.read(good.copyOf(good.size - 1), listOf(key)))
        assertNull(SafeVersionFile.read(ByteArray(0), listOf(key)))
    }

    @Test
    fun aKeyThatIsUnknownOrRevokedIsRefused() {
        val good = file(payload("2.1.0" to "high"))
        assertNull(SafeVersionFile.read(good, emptyList()))
        assertNull(SafeVersionFile.read(good, listOf(SafeVersionFixtures.stranger)))
        assertNull(SafeVersionFile.read(good, listOf(SafeVersionFixtures.revoked)))
    }

    @Test
    fun aSignatureMadeForAnotherPurposeIsRefused() =
        assertNull(SafeVersionFile.read(file(payload("2.1.0" to "high"), domain = "AIRVAULT-REGISTRY-v1\n"), listOf(key)))

    @Test
    fun aSignedFileThatThisBuildCannotReadIsRefusedWhole() {
        listOf(
            payload("2.1.0" to "high", formatVersion = 2),
            payload("2.1.0" to "high", sequence = 0),
            payload("2.1.0" to "high", "2.2.0" to "severe"),
            payload("2.1.0" to "high", "2.2" to "high"),
            payload("2.1.0" to "high", firstVersionSent = "soon"),
            "not json",
        ).forEach { assertNull(SafeVersionFile.read(file(it), listOf(key)), it) }
        assertNull(SafeVersionFile.read(file(payload("2.1.0" to "high") + " ".repeat(SafeVersionFile.MAX_BYTES)), listOf(key)))
    }

    @Test
    fun aVersionIsThreePlainNumbers() {
        assertEquals(LenslyVersion(2, 1, 0), LenslyVersion.parse("2.1.0"))
        assertEquals("65535.0.1", LenslyVersion.parse("65535.0.1").toString())
        listOf(null, "", "2.1", "2.1.0.1", "02.1.0", "2.1.0-debug", "v2.1.0", "65536.0.0", " 2.1.0").forEach { assertNull(LenslyVersion.parse(it), "$it") }
    }
}
