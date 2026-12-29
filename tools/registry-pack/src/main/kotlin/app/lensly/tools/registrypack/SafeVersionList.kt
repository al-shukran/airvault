package app.lensly.tools.registrypack

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/**
 * Signs the list of Lensly's security fixes that Lumio fetches. The reader is `app.lumio.update.SafeVersionFile`, and the two must agree.
 *
 * File: `LSV1` | u32 big-endian payload length | 8-byte key ID | payload | 64-byte Ed25519 signature.
 * Payload: the JSON of the source file, byte for byte.
 * Signed message: `LENSLY-SAFE-VERSION-v1\n`, the key ID, then the payload bytes.
 */
object SafeVersionList {
    private const val FORMAT_VERSION = 1
    private const val MAX_BYTES = 16 * 1024
    private const val VERSION_PART_MAX = 0xFFFF
    private const val SIGNATURE_BYTES = 64

    private val MAGIC = "LSV1".toByteArray(StandardCharsets.US_ASCII)
    private val DOMAIN = "LENSLY-SAFE-VERSION-v1\n".toByteArray(StandardCharsets.US_ASCII)
    private val VERSION = Regex("(0|[1-9][0-9]{0,4})\\.(0|[1-9][0-9]{0,4})\\.(0|[1-9][0-9]{0,4})")

    /** The signed file of the list in [payload], or an exception when Lumio would refuse it. A field this tool does not know is refused too. */
    fun sign(payload: ByteArray, seed: ByteArray): ByteArray {
        val list = Json.decodeFromString<Payload>(payload.decodeToString(throwOnInvalidSequence = true))
        require(list.formatVersion == FORMAT_VERSION) { "formatVersion must be $FORMAT_VERSION" }
        require(list.sequence >= 1) { "sequence must be at least 1" }
        requireVersion("firstVersionSent", list.firstVersionSent)
        list.fixes.forEach { requireVersion("fixedIn", it.fixedIn) }
        val keyId = Pack.keyIdOf(Pack.publicKeyOf(seed))
        val size = MAGIC.size + Int.SIZE_BYTES + keyId.size + payload.size + SIGNATURE_BYTES
        require(size <= MAX_BYTES) { "the signed list is $size bytes; the limit is $MAX_BYTES" }
        val message = DOMAIN + keyId + payload
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(seed, 0))
        signer.update(message, 0, message.size)
        return ByteBuffer.allocate(size).put(MAGIC).putInt(payload.size).put(keyId).put(payload).put(signer.generateSignature()).array()
    }

    private fun requireVersion(field: String, text: String) {
        val parts = VERSION.matchEntire(text)?.groupValues?.drop(1)
        require(parts != null && parts.all { it.toInt() <= VERSION_PART_MAX }) {
            "$field must be three numbers from 0 to $VERSION_PART_MAX, such as 2.1.0: $text"
        }
    }

    @Serializable
    private class Payload(val formatVersion: Int, val sequence: Long, val firstVersionSent: String, val fixes: List<Fix>)

    @Serializable
    private class Fix(val fixedIn: String, val severity: Severity)

    @Serializable
    private enum class Severity {
        @SerialName("low") LOW,
        @SerialName("medium") MEDIUM,
        @SerialName("high") HIGH,
        @SerialName("critical") CRITICAL,
    }
}
