package app.airvault.core.signer

import app.airvault.core.islands.Islands
import app.airvault.core.model.Capability
import app.airvault.core.model.Curve
import app.airvault.core.model.KeyScope
import app.airvault.core.model.PathPart

/**
 * Whether some scope on [curve] covers [path] (spec 2.2). The decision is the island's, proved in islands/src/scope.rs. This
 * function encodes the scopes and the path for it, and decides nothing itself.
 */
fun List<KeyScope>.allows(curve: Curve, path: Path): Boolean {
    // The island reads a step as a BIP-32 index in bits 0 to 30. No decoder makes a negative index, and a path with one is refused.
    if (path.steps.any { it.index < 0 }) return false
    val steps = path.steps.map { it.index or hardenedBit(it.hardened) }.toIntArray()
    return Islands.keyScopeAllows(curve.islandCode(), steps, encodeScopes(this))
}

/**
 * The scopes in the flat form of islands/src/scope.rs: for each prefix, its curve, its number of levels and its levels. A prefix with
 * more levels than a key path has covers no path the island decides, so it is left out.
 */
private fun encodeScopes(scopes: List<KeyScope>): LongArray = buildList<Long> {
    for (scope in scopes) {
        for (prefix in scope.pathPrefixes) {
            if (prefix.parts.size > MAX_PATH_LEVELS) continue
            add(scope.curve.islandCode().toLong())
            add(prefix.parts.size.toLong())
            prefix.parts.forEach { add(encodeLevel(it)) }
        }
    }
}.toLongArray()

/** The depth limit of a key path (`MAX_PATH_STEPS` in KeyPath.kt). */
private const val MAX_PATH_LEVELS = 16

/** A level as the island reads it: a fixed index in BIP-32 form in bits 0 to 31, or a wildcard with bit 32 set and no index bits. */
private fun encodeLevel(part: PathPart): Long = when (part) {
    is PathPart.Fixed -> (part.index or hardenedBit(part.hardened)).toLong() and LOW_32_BITS
    is PathPart.Wildcard -> WILDCARD_FLAG or (hardenedBit(part.hardened).toLong() and LOW_32_BITS)
}

private const val LOW_32_BITS = 0xFFFF_FFFFL

private const val WILDCARD_FLAG = 1L shl 32

/** Bit 31 of a BIP-32 index, the hardened bit. */
private fun hardenedBit(hardened: Boolean): Int = if (hardened) Int.MIN_VALUE else 0

/** The code of a curve in the island's call. These codes are the only ones; a new curve needs a new code here. */
private fun Curve.islandCode(): Int = when (this) {
    Curve.SECP256K1 -> 0
    Curve.ED25519_SLIP10 -> 1
    Curve.ED25519_BIP32 -> 2
}

/**
 * The core's run-time check (spec 2.2 rule 6). Each call names a curve and a path. A request that no scope allows
 * throws [KeyScopeViolation] before [delegate] sees it. [withPrivateKey] also needs [Capability.RAW_PRIVATE_KEY] (spec 2.3).
 */
class ScopedKeyAccess(
    private val scopes: List<KeyScope>,
    private val delegate: KeyAccess,
    /** The capabilities the app's manifest declares. Without [Capability.RAW_PRIVATE_KEY], [withPrivateKey] is refused. */
    private val capabilities: Set<Capability> = emptySet(),
    /** Told of each refused call before it throws, so the caller can log it in the review record (spec 2.2 rule 6). */
    private val onViolation: (KeyScopeViolation) -> Unit = {},
) : KeyAccess {
    override fun publicKey(curve: Curve, path: Path): PublicKey {
        requireInScope(curve, path)
        return delegate.publicKey(curve, path)
    }

    override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature {
        requireInScope(Curve.SECP256K1, path)
        return delegate.signEcdsaSecp256k1(path, digest32)
    }

    override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray {
        requireInScope(Curve.SECP256K1, path)
        return delegate.signSchnorrBip340(path, digest32, tweak)
    }

    override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray {
        requireInScope(curve, path)
        return delegate.signEd25519(curve, path, message)
    }

    override fun <T> withPrivateKey(curve: Curve, path: Path, block: (ByteArray) -> T): T {
        if (Capability.RAW_PRIVATE_KEY !in capabilities) {
            refuse(KeyScopeViolation(curve, path, "The app did not declare the raw private key capability"))
        }
        requireInScope(curve, path)
        return delegate.withPrivateKey(curve, path, block)
    }

    private fun requireInScope(curve: Curve, path: Path) {
        if (!scopes.allows(curve, path)) refuse(KeyScopeViolation(curve, path))
    }

    /** Tells [onViolation] of a refused call, then throws it. */
    private fun refuse(violation: KeyScopeViolation): Nothing {
        onViolation(violation)
        throw violation
    }
}
