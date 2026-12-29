package app.lumio.update

import app.lensly.core.registry.update.KeyStatus
import app.lensly.core.registry.update.TrustedKey
import app.lensly.core.wallet.Ed25519Signer
import java.nio.ByteBuffer
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters

/** Signs safe-version files for the tests, with key pairs that exist only here. No build trusts them. */
internal object SafeVersionFixtures {
    private val privateKey = ByteArray(32) { (it + 1).toByte() }
    private val strangerKey = ByteArray(32) { (it + 101).toByte() }

    val key = trusted(privateKey)
    val revoked = trusted(privateKey, KeyStatus.REVOKED)
    val stranger = trusted(strangerKey)

    private fun trusted(private: ByteArray, status: KeyStatus = KeyStatus.ACTIVE) =
        TrustedKey(Ed25519PrivateKeyParameters(private, 0).generatePublicKey().encoded, status)

    fun payload(vararg fixes: Pair<String, String>, sequence: Long = 1, firstVersionSent: String = "2.1.0", formatVersion: Int = 1): String {
        val listed = fixes.joinToString(",") { (version, severity) -> """{"fixedIn":"$version","severity":"$severity"}""" }
        return """{"formatVersion":$formatVersion,"sequence":$sequence,"firstVersionSent":"$firstVersionSent","fixes":[$listed]}"""
    }

    /** The published file of [payload], signed over [domain]. */
    fun file(payload: String, domain: String = SafeVersionFile.DOMAIN): ByteArray = file(payload.encodeToByteArray(), domain)

    /** The same for a payload given as its bytes. */
    fun file(body: ByteArray, domain: String = SafeVersionFile.DOMAIN): ByteArray {
        val id = key.id.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val signature = Ed25519Signer.sign(privateKey, domain.encodeToByteArray() + id + body)
        return SafeVersionFile.MAGIC.encodeToByteArray() + ByteBuffer.allocate(4).putInt(body.size).array() + id + body + signature
    }
}
