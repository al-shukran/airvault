package app.lensly.core.wallet

import java.math.BigInteger
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.math.ec.ECPoint
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys

/**
 * Ethereum addresses from public data.
 *
 * Account N has one address, m/44'/60'/N'/0/0. [addressAt] derives it from the account key m/44'/60'/N' with BIP32 public derivation, so an
 * address can be shown without the seed. [addressOfKey] gives the address that an address key controls, with no derivation, and
 * [addressOfPublicKey] the address that a compressed public key controls. [addressOfPrivateKey] gives the address that a private key controls. The sign flow uses it to check that the key it loaded belongs to the account on the review.
 */
object AccountAddresses {
    private val curve = SECNamedCurves.getByName("secp256k1")
    private val curveOrder: BigInteger = curve.n

    /**
     * EIP-55 address of m/44'/60'/N'/0/[index] for the account key of account N that [xpub] describes. The account's own address is index 0.
     * [index] must not be hardened.
     */
    fun addressAt(xpub: AccountXpub, index: Int): String {
        require(index >= 0) { "index must be a non-hardened child number (0 until 2^31)" }
        return addressOf(publicChild(externalChain(xpub), index).point)
    }

    /**
     * The public address key of m/44'/60'/N'/0/[index] for the account key that [xpub] describes, from public data alone. Its parent
     * fingerprint is the fingerprint of m/44'/60'/N'/0, and its address is [addressAt] for the same index.
     */
    fun addressXpub(xpub: AccountXpub, index: Int): AccountXpub {
        require(index >= 0) { "index must be a non-hardened child number (0 until 2^31)" }
        val external = externalChain(xpub)
        val node = publicChild(external, index)
        return AccountXpub(
            publicKey = node.point.getEncoded(true),
            chainCode = node.chainCode,
            parentFingerprint = ByteBuffer.wrap(Hash.sha256hash160(external.point.getEncoded(true))).int,
        )
    }

    /** EIP-55 address that the public key of [xpub] controls. [xpub] is an address key, such as the one [addressXpub] gives. */
    fun addressOfKey(xpub: AccountXpub): String = addressOfPublicKey(xpub.publicKey)

    /**
     * EIP-55 address that [publicKey] controls. [publicKey] is a compressed secp256k1 public key: 33 bytes, 02 or 03 and then an x on the curve.
     *
     * @throws IllegalArgumentException for anything else.
     */
    fun addressOfPublicKey(publicKey: ByteArray): String {
        require(publicKey.size == COMPRESSED_KEY_BYTES && (publicKey[0] == EVEN_Y || publicKey[0] == ODD_Y)) {
            "compressed public key must be 33 bytes and start with 02 or 03"
        }
        // decodePoint refuses an x past the field size and an x with no point on the curve with IllegalArgumentException.
        return addressOf(curve.curve.decodePoint(publicKey))
    }

    /** The compressed public key (33 bytes) of [privateKey], a 32-byte secp256k1 key. The caller still owns [privateKey]. */
    fun publicKeyOfPrivateKey(privateKey: ByteArray): ByteArray = pointOf(privateKey).getEncoded(true)

    /** The external chain m/44'/60'/N'/0 of the account, checked before it is derived. */
    private fun externalChain(xpub: AccountXpub): Node {
        require(xpub.publicKey.size == COMPRESSED_KEY_BYTES) { "compressed public key must be 33 bytes" }
        require(xpub.chainCode.size == CHAIN_CODE_BYTES) { "chain code must be 32 bytes" }
        return publicChild(Node(curve.curve.decodePoint(xpub.publicKey), xpub.chainCode), 0)
    }

    /** EIP-55 address that controls [privateKey], a 32-byte secp256k1 key. The caller still owns the array. */
    fun addressOfPrivateKey(privateKey: ByteArray): String = addressOf(pointOf(privateKey))

    private fun pointOf(privateKey: ByteArray): ECPoint {
        require(privateKey.size == PRIVATE_KEY_BYTES) { "private key must be 32 bytes" }
        val key = BigInteger(1, privateKey)
        require(key.signum() > 0 && key < curveOrder) { "private key is out of range" }
        return curve.g.multiply(key).normalize()
    }

    private class Node(val point: ECPoint, val chainCode: ByteArray)

    /** BIP32 CKDpub for a non-hardened child: the child point is IL*G + parent, and its chain code is IR. */
    private fun publicChild(parent: Node, index: Int): Node {
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(parent.chainCode, "HmacSHA512"))
        val i = mac.doFinal(parent.point.getEncoded(true) + ByteBuffer.allocate(4).putInt(index).array())
        val il = BigInteger(1, i.copyOfRange(0, 32))
        check(il < curveOrder) { "child $index is invalid; the next index is used instead" }
        val child = curve.g.multiply(il).add(parent.point).normalize()
        check(!child.isInfinity) { "child $index is invalid; the next index is used instead" }
        return Node(child, i.copyOfRange(32, 64))
    }

    private fun addressOf(point: ECPoint): String {
        val uncompressed = point.getEncoded(false)
        val hash = Hash.sha3(uncompressed.copyOfRange(1, uncompressed.size))
        return Keys.toChecksumAddress(hash.copyOfRange(12, 32).toHex())
    }

    private const val COMPRESSED_KEY_BYTES = 33
    private const val CHAIN_CODE_BYTES = 32
    private const val PRIVATE_KEY_BYTES = 32
    private const val EVEN_Y: Byte = 2
    private const val ODD_Y: Byte = 3
}
