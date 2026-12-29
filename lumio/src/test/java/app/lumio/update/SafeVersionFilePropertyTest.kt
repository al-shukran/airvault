package app.lumio.update

import app.lensly.core.wallet.Ed25519Signer
import app.lumio.update.SafeVersionFixtures.file
import app.lumio.update.SafeVersionFixtures.key
import app.lumio.update.SafeVersionFixtures.payload
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail
import org.junit.Test

/**
 * [SafeVersionFile] on seeded random files. A list of drawn fixes, signed, reads back with its sequence and lowest safe version. A file with a
 * changed, cut or added byte, another or a revoked key, another signing domain or more than the size limit reads as null, and no bytes make the
 * reader throw. A failure names its seed.
 */
class SafeVersionFilePropertyTest {
    @Test(timeout = TIMEOUT_MS)
    fun aSignedListReadsBackWithItsSequenceAndLowestSafeVersion() {
        var named = 0
        repeat(FILES) { seed ->
            val drawn = draw(Random(seed))

            val read = assertNotNull(SafeVersionFile.read(file(drawn.payload), listOf(key)), "seed $seed: ${drawn.payload}")

            assertEquals(drawn.sequence, read.sequence, "seed $seed: ${drawn.payload}")
            assertEquals(drawn.safe, read.safe?.toString(), "seed $seed: ${drawn.payload}")
            if (read.safe != null) named++
        }
        check(named in FILES / 4 until FILES) { "$named of $FILES lists name a safe version" }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aChangedCutOrAddedByteIsRefused() {
        repeat(FILES) { seed ->
            val random = Random(seed)
            val good = file(draw(random).payload)
            val at = random.nextInt(good.size)
            val changed = good.copyOf().also { it[at] = (it[at].toInt() xor random.nextInt(1, 256)).toByte() }
            val cut = good.copyOfRange(0, at) + good.copyOfRange(at + 1, good.size)
            val added = good.copyOfRange(0, at) + random.nextBytes(1) + good.copyOfRange(at, good.size)

            // The stated length is also set to fit the new size, so the length is not the only thing that refuses a cut or an added byte.
            val cases = listOf(
                "changed" to changed,
                "cut" to cut,
                "cut, length restated" to restated(cut),
                "added" to added,
                "added, length restated" to restated(added),
                "cut off" to good.copyOf(at),
            )
            for ((what, bytes) in cases) assertNull(SafeVersionFile.read(bytes, listOf(key)), "seed $seed: $what at $at")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun anotherOrARevokedKeyOrAnotherDomainIsRefused() {
        repeat(FILES) { seed ->
            val random = Random(seed)
            val body = draw(random).payload
            val good = file(body)
            val other = listOf("", "AIRVAULT-REGISTRY-v1\n", SafeVersionFile.DOMAIN.dropLast(1), SafeVersionFile.DOMAIN + random.nextInt())

            assertNull(SafeVersionFile.read(good, listOf(SafeVersionFixtures.stranger)), "seed $seed: another key")
            assertNull(SafeVersionFile.read(good, listOf(SafeVersionFixtures.revoked)), "seed $seed: revoked key")
            val domain = other.random(random)
            assertNull(SafeVersionFile.read(file(body, domain), listOf(key)), "seed $seed: domain $domain")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aFileOverTheSizeLimitIsRefused() {
        repeat(SIZES) { seed ->
            val random = Random(seed)
            val body = draw(random).payload
            // Spaces after the JSON change nothing that the file says, so only its size can refuse it.
            val room = SafeVersionFile.MAX_BYTES - file(body).size

            assertNotNull(SafeVersionFile.read(file(body + " ".repeat(room)), listOf(key)), "seed $seed: at the limit")
            val over = 1 + random.nextInt(if (random.nextBoolean()) 2 else SafeVersionFile.MAX_BYTES)
            assertNull(SafeVersionFile.read(file(body + " ".repeat(room + over)), listOf(key)), "seed $seed: $over over the limit")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun noInputMakesTheReaderThrow() {
        repeat(INPUTS) { seed ->
            val bytes = anything(Random(seed))
            try {
                SafeVersionFile.read(bytes, listOf(key))
            } catch (e: Throwable) {
                fail("seed $seed: ${bytes.size} bytes: $e")
            }
        }
    }

    /** Random bytes, a header that fits random bytes, a signed payload of random bytes, or a signed list with characters put in or taken out. */
    private fun anything(random: Random): ByteArray = when (random.nextInt(4)) {
        0 -> random.nextBytes(random.nextInt(if (random.nextInt(20) == 0) 2 * SafeVersionFile.MAX_BYTES else 200))
        1 -> restated(SafeVersionFile.MAGIC.encodeToByteArray() + ByteArray(4) + keyId() + random.nextBytes(Ed25519Signer.SIGNATURE_BYTES + random.nextInt(300)))
        2 -> file(random.nextBytes(random.nextInt(200)))
        else -> {
            var text = draw(random).payload
            repeat(1 + random.nextInt(4)) {
                val at = random.nextInt(text.length)
                text = if (random.nextBoolean()) text.removeRange(at, at + 1) else text.substring(0, at) + PIECES.random(random) + text.substring(at)
            }
            file(text)
        }
    }

    private fun keyId(): ByteArray = key.id.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** A copy of [bytes] that states the payload length its size calls for, when it is long enough to hold a header and a signature. */
    private fun restated(bytes: ByteArray): ByteArray {
        val length = bytes.size - file("").size
        return bytes.copyOf().also { if (length >= 0) ByteBuffer.wrap(it).putInt(4, length) }
    }

    /** A list as it is published: its text, and what it says as this test works it out. */
    private class Drawn(val payload: String, val sequence: Long, val safe: String?)

    private fun draw(random: Random): Drawn {
        val sequence = if (random.nextBoolean()) random.nextLong(1, 100) else random.nextLong(1, Long.MAX_VALUE)
        val first = version(random)
        val fixes = List(random.nextInt(12)) { version(random) to SEVERITIES.random(random) }
        val counted = fixes.filter { (version, severity) -> severity in COUNTED && rank(version) >= rank(first) }
        val listed = fixes.map { (version, severity) -> spelled(version) to severity }.toTypedArray()
        val text = payload(*listed, sequence = sequence, firstVersionSent = spelled(first))
        return Drawn(text, sequence, counted.map { it.first }.maxByOrNull(::rank)?.let(::spelled))
    }

    /** Small numbers, so versions often meet, or now and then any of the whole range. */
    private fun version(random: Random): List<Int> = List(3) { if (random.nextInt(8) == 0) random.nextInt(0x10000) else random.nextInt(4) }

    private fun spelled(version: List<Int>): String = version.joinToString(".")

    private fun rank(version: List<Int>): Long = version.fold(0L) { rank, part -> rank * 0x10000 + part }

    private companion object {
        const val FILES = 500
        const val SIZES = 50
        const val INPUTS = 5_000
        const val TIMEOUT_MS = 120_000L
        val SEVERITIES = listOf("low", "medium", "high", "critical")
        val COUNTED = listOf("high", "critical")
        val PIECES = listOf("{", "}", "[", "]", ",", ":", "\"", "0", "9", "-", ".", "e", "null", "true", "high", "99999999999999999999", "é", "\\")
    }
}
