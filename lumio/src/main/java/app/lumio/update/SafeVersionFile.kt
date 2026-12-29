package app.lumio.update

import app.lensly.core.registry.update.KeyStatus
import app.lensly.core.registry.update.TrustedKey
import app.lensly.core.wallet.Ed25519Signer
import java.nio.ByteBuffer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A version of Lensly: three numbers, compared in order. */
internal data class LenslyVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<LenslyVersion> {
    override fun compareTo(other: LenslyVersion): Int = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private const val PART_MAX = 0xFFFF
        private val TEXT = Regex("(0|[1-9][0-9]{0,4})\\.(0|[1-9][0-9]{0,4})\\.(0|[1-9][0-9]{0,4})")

        /** The version that [text] writes, such as "2.1.0", or null when it writes none. */
        fun parse(text: String?): LenslyVersion? {
            val parts = text?.let(TEXT::matchEntire)?.groupValues?.drop(1)?.map(String::toInt) ?: return null
            return if (parts.all { it <= PART_MAX }) LenslyVersion(parts[0], parts[1], parts[2]) else null
        }
    }
}

/**
 * What a verified safe-version file says: its [sequence], which only grows from one file to the next, and [safe], the lowest version of Lensly that
 * has every counted fix, or null when no fix counts.
 */
internal data class SafeVersion(val sequence: Long, val safe: LenslyVersion?)

/**
 * The signed list of Lensly's security fixes. The file is, in order: the magic "LSV1", the payload's length (4 bytes, big-endian), the ID of the signing
 * key ([TrustedKey.id], 8 bytes), the payload (JSON), and an Ed25519 signature (64 bytes) over [DOMAIN], the key ID and the payload. The payload is
 *
 *     {"formatVersion":1,"sequence":1,"firstVersionSent":"2.1.0","fixes":[{"fixedIn":"2.1.0","severity":"high"}]}
 *
 * A fix counts when its severity is high or critical and it came in firstVersionSent, the first Lensly that sends its version in the pairing code, or in
 * a later one. Nothing of the payload is read before the signature is checked.
 */
internal object SafeVersionFile {
    /** Where the file is published, and the largest answer read. */
    const val URL = "https://raw.githubusercontent.com/al-shukran/airvault/master/security/lensly-safe-version.lsv"
    const val MAX_BYTES = 16 * 1024

    /**
     * The keys that may sign the file. With none, nothing is fetched and no warning shows. The key is used for this file only.
     */
    val TRUSTED_KEYS: List<TrustedKey> = listOf(
        // ID 199e59153a51c1b3.
        TrustedKey("9770df9b0ee534939084d0fe25e79618cd01cbdd5ff3ec345225716459107001".chunked(2).map { it.toInt(16).toByte() }.toByteArray()),
    )

    /** Separates this signature from every other one, so no other signed message of a key reads as this file. */
    const val DOMAIN = "LENSLY-SAFE-VERSION-v1\n"
    const val MAGIC = "LSV1"
    private const val HEADER_BYTES = 4 + 4 + TrustedKey.ID_BYTES
    private const val FORMAT_VERSION = 1

    private val json = Json { ignoreUnknownKeys = true }

    /** What [bytes] say, or null unless they are a whole file that one of [keys] signed and that this build can read. */
    fun read(bytes: ByteArray, keys: List<TrustedKey>): SafeVersion? {
        if (bytes.size !in HEADER_BYTES + Ed25519Signer.SIGNATURE_BYTES..MAX_BYTES) return null
        val buffer = ByteBuffer.wrap(bytes)
        val magic = ByteArray(4).also(buffer::get)
        val length = buffer.int
        val keyId = ByteArray(TrustedKey.ID_BYTES).also(buffer::get)
        if (!magic.contentEquals(MAGIC.encodeToByteArray()) || length != bytes.size - HEADER_BYTES - Ed25519Signer.SIGNATURE_BYTES) return null
        val payload = ByteArray(length).also(buffer::get)
        val signature = ByteArray(Ed25519Signer.SIGNATURE_BYTES).also(buffer::get)
        val id = keyId.joinToString("") { "%02x".format(it) }
        val key = keys.firstOrNull { it.id == id && it.status == KeyStatus.ACTIVE } ?: return null
        // A key that is not a point of the curve makes the check throw.
        val signed = runCatching { Ed25519Signer.verify(key.publicKey, DOMAIN.encodeToByteArray() + keyId + payload, signature) }.getOrDefault(false)
        return if (signed) runCatching { parse(payload) }.getOrNull() else null
    }

    private fun parse(payload: ByteArray): SafeVersion? {
        val stated = json.decodeFromString(Payload.serializer(), payload.decodeToString(throwOnInvalidSequence = true))
        if (stated.formatVersion != FORMAT_VERSION || stated.sequence < 1) return null
        val first = LenslyVersion.parse(stated.firstVersionSent) ?: return null
        // A fix that does not read refuses the file, so it is never left out in silence.
        val fixes = stated.fixes.map { (LenslyVersion.parse(it.fixedIn) ?: return null) to it.severity }
        return SafeVersion(stated.sequence, fixes.filter { (version, severity) -> severity >= Severity.HIGH && version >= first }.maxOfOrNull { it.first })
    }

    @Serializable
    private class Payload(val formatVersion: Int, val sequence: Long, val firstVersionSent: String, val fixes: List<Fix>)

    @Serializable
    private class Fix(val fixedIn: String, val severity: Severity)

    /** In rising order. */
    @Serializable
    private enum class Severity {
        @SerialName("low") LOW,
        @SerialName("medium") MEDIUM,
        @SerialName("high") HIGH,
        @SerialName("critical") CRITICAL,
    }
}
