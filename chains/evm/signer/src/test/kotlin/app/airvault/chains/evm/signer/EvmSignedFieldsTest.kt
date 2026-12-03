package app.airvault.chains.evm.signer

import app.airvault.core.signer.EcdsaSignature
import app.lensly.core.evm.TxSigner
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * FS-656-P2 for EVM transactions: the signature covers an [EvmSigned] built from the signed fields of the transaction and nothing else, and the
 * review shows that same transaction. Each fixture signs the bytes it signed before the fields existed. The golden signatures were captured from the
 * signer before that change, with [DIGEST_SIGNER], so each one pins the keccak256 of the payload and the v byte.
 */
class EvmSignedFieldsTest {
    @Test
    fun theFieldsBuildTheTransactionTheyCameFrom() {
        for ((name, tx) in EvmTxFixtures.all()) assertEquals(tx, EvmSigned(tx.signedFields()).tx, name)
    }

    @Test
    fun everyFixtureSignsTheBytesItSignedBeforeTheFieldsExisted() {
        for ((name, tx) in EvmTxFixtures.all()) {
            val signature = TxSigner.signatureOf(checkNotNull(tx.encode()), EvmSigned(tx.signedFields()), DIGEST_SIGNER)
            assertEquals(GOLDEN.getValue(name), signature.toHex(), name)
        }
    }

    @Test
    fun aPayloadOfAnotherTransactionIsRefused() {
        val signed = EvmSigned(EvmTxFixtures.transaction(to = EvmTxFixtures.SPENDER, value = BigInteger.ONE).signedFields())
        val other = checkNotNull(EvmTxFixtures.transaction(to = EvmTxFixtures.SPENDER).encode())
        assertFailsWith<IllegalArgumentException> { TxSigner.signatureOf(other, signed, DIGEST_SIGNER) }
    }

    @Test
    fun aFieldMissingOrGivenTwiceIsRefused() {
        val fields = EvmTxFixtures.transaction(to = EvmTxFixtures.SPENDER).signedFields()
        assertFailsWith<IllegalArgumentException> { EvmSigned(fields.drop(1)) }
        assertFailsWith<IllegalArgumentException> { EvmSigned(fields.dropLast(1) + fields.first()) }
    }

    private companion object {
        val DIGEST_SIGNER: (ByteArray) -> EcdsaSignature = { digest -> EcdsaSignature(digest, digest.reversedArray(), 1) }

        /** The signature of each fixture from the signer before [EvmSigned] existed. */
        val GOLDEN: Map<String, String> = mapOf(
            "a legacy native transfer" to "0b15b76c7f290f56aa9b6a48f9a0a81dab779642d5fe9f6f4abfe4141dced83a3ad8ce1d14e4bf4a6f9ffed5429677ab1da8a0f9486a9baa560f297f6cb7150b26",
            "an EIP-1559 native transfer" to "3acaab7d8c31cd7f3a99e29bc00ae2799b1d0cf2434768c8f835a12f1c58b20909b2581c2fa135f8c8684743f20c1d9b79e20ac09be2993a7fcd318c7dabca3a01",
            "an EIP-2930 transfer with an access list" to "fa5f43fd39552982d459a09fe7747831e2792e06e5276359a5019c131472a46666a47214139c01a5596327e5062e79e2317874e79fa059d482295539fd435ffa01",
            "an EIP-1559 transfer with an access list" to "dc053d6ea02495d2266650ef2fa6c396cb20b62284eb1232f2d071cf6e0e786868780e6ecf71d0f23212eb8422b620cb96c3a62fef506626d29524a06e3d05dc01",
            "an ERC-20 transfer" to "31863f0da562f0c79501b17e5a94c33b15bd9b8b912fc9765b4da78db36bb05656b06bb38da74d5b76c92f918b9bbd153bc3945a7eb10195c7f062a50d3f863126",
            "an unlimited approval" to "0a1b19f32a8b795b1741efdee10e2863711c81569086278a46da2411855e59aaaa595e851124da468a27869056811c7163280ee1deef41175b798b2af3191b0a26",
            "an ERC-20 transferFrom" to "926ce4b160c7e40812d8014e91642b01ddb4875c210d051815dcb209a24c813333814ca209b2dc1518050d215c87b4dd012b64914e01d81208e4c760b1e46c9226",
            "an increaseAllowance" to "9fe07f897a752fd20245a5b9eb0f407e36bf9ef58ae89bbff62e73e0297c041818047c29e0732ef6bf9be88af59ebf367e400febb9a54502d22f757a897fe09f26",
            "a decreaseAllowance" to "46cf0ef1a2713ccaea353393f75f6d7c52715b07d0e3ca5bfff0eb78771949606049197778ebf0ff5bcae3d0075b71527c6d5ff7933335eaca3c71a2f10ecf4626",
            "an operator grant on an NFT" to "de7c048219a3b66dbf3482ae111597e8aaa194db5f14bd66da7a7661325599272799553261767ada66bd145fdb94a1aae8971511ae8234bf6db6a31982047cde26",
            "an NFT transfer" to "958fbdd76bb2989001004b796adc7a9af1cbdb0692a0b49080dcb4d26ab1c6e5e5c6b16ad2b4dc8090b4a09206dbcbf19a7adc6a794b00019098b26bd7bd8f9526",
            "a call the review cannot read" to "3bc9c8dfec9344fb88e60ed82158a6cde4321676a69f98e90cd292e044f08b14148bf044e092d20ce9989fa6761632e4cda65821d80ee688fb4493ecdfc8c93b26",
        )
    }
}
