package app.airvault.core.signer

import app.airvault.core.model.Curve
import app.lensly.core.ur.PathStep

/**
 * A concrete derivation path with every level fixed, such as m/44'/283'/0'/0/0 (spec 3.2). Wildcards exist only in the
 * manifest's path prefixes.
 */
data class Path(val steps: List<PathStep>) {
    override fun toString(): String = steps.joinToString(separator = "/", prefix = "m/") {
        if (it.hardened) "${it.index}'" else "${it.index}"
    }
}

/** A public key on [curve], in the curve's own encoding. */
class PublicKey(val curve: Curve, val bytes: ByteArray)

/** An ECDSA signature over secp256k1, low-S, with its recovery id (spec 3.2). */
class EcdsaSignature(val r: ByteArray, val s: ByteArray, val recoveryId: Int)

/**
 * Key access that reads public keys only. It has no signing member, so code that holds only this type cannot make a signature: the
 * Bitcoin review holds its keys as this type (FS-656 P3.5, #2658).
 */
interface PublicKeyAccess {
    fun publicKey(curve: Curve, path: Path): PublicKey
}

/**
 * The key access a chain app gets (spec 3.2). Key material exists only inside these calls and is zeroed after. No method returns
 * a private key, the seed or the mnemonic, so a chain module, which compiles against this interface only, cannot name one (FS-657).
 */
interface KeyAccess : PublicKeyAccess {
    fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature

    fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray

    fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray
}

/**
 * A key request the core refused (spec 2.2 rule 6), with the reason in its message. By default the reason is that no key scope of
 * the curve covers the path. The core logs it in the review record.
 */
class KeyScopeViolation(
    val curve: Curve,
    val path: Path,
    message: String = "$path is outside every key scope of $curve",
) : RuntimeException(message)
