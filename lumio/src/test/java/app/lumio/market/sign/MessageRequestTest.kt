package app.lumio.market.sign

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmSignResponse
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignResponse
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.wallet.SolanaWallet
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.wallet.Ed25519Signer
import app.lumio.CborRobolectricRunner
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.message.EvmSignBytes
import app.lumio.market.sign.message.MessageSheet
import app.lumio.market.sign.message.SignReading
import app.lumio.market.sign.message.SignRefusal
import app.lumio.market.sign.message.readPersonalSign
import app.lumio.market.sign.message.readSolanaMessage
import app.lumio.market.sign.message.signerOf
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.ECDSASignature
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

/** What a site's message shows and what reaches Lensly: the bytes received, and only a reply by the connected account over them. */
@RunWith(CborRobolectricRunner::class)
class MessageRequestTest {

    private val key = ECKeyPair.create(BigInteger.valueOf(7_654_321L))
    private val otherKey = ECKeyPair.create(BigInteger.valueOf(1_234_567L))
    private val address = Keys.toChecksumAddress(Keys.getAddress(key))
    private val origin = SiteOrigin.of("https://app.uniswap.org")!!

    private val seed = ByteArray(64) { it.toByte() }
    private val solanaKeys = (0..1).map { index -> SolanaAccount.node(seed, index).use { it.privateKey() } }
    private val publicKeys = solanaKeys.map(Ed25519Signer::publicKeyOf)

    private val requestId = ByteArray(16) { 5 }

    private val readable = "A signature proves you hold this account, and a site can use it to act for you. Sign only a message from a site you trust."
    private val notText = "This message is not readable text, so Lumio cannot say what signing it allows."
    private val hash = "This message is 32 bytes long, so it may be a hash. A contract such as a Safe can accept its signature as approval of a " +
        "transaction Lumio cannot show."
    private val otherAccount = "This signature does not match the account. Scan the reply Lensly shows for this request."
    private val unreadable = SignRefusal(
        "Lumio could not read what app.uniswap.org asked you to sign, so it did not pass it to Lensly.",
        "Nothing was signed.",
    )
    private val plainMessage = SignRefusal(
        "jup.ag asked you to sign a plain message. Lensly reads Solana messages only in the off-chain message format, " +
            "so Lumio did not pass it to Lensly.",
        "A sign-in that needs this message cannot finish.",
    )

    private fun read(param: JsonElement?, mayAddSignatureKeys: Boolean = false): SignReading = readPersonalSign(
        SiteRequest.PersonalSign(origin, 1L, address, JsonArray(listOfNotNull(param, param?.let { JsonPrimitive(address) }))),
        accountIndex = 2,
        fingerprint = 0x01020304L,
        mayAddSignatureKeys = mayAddSignatureKeys,
    )

    private fun ready(param: String) = assertIs<SignReading.Ready>(read(JsonPrimitive(param)))

    private fun hex(bytes: ByteArray) = Numeric.toHexString(bytes)

    private fun sheetOf(reading: SignReading.Ready) = assertIs<MessageSheet>(reading.sheet)

    private fun scanned(parts: List<String>): UR {
        val scanner = UrScanner()
        parts.forEach { scanner.receive(it) }
        return assertNotNull(scanner.result())
    }

    private fun sent(reading: SignReading.Ready): EthSignRequest =
        assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(scanned(reading.request.parts(requestId)))).request

    @Test
    fun theRequestNamesTheSiteHostNotLumio() {
        assertEquals("app.uniswap.org", sent(ready(hex("gm".toByteArray()))).origin)
    }

    @Test
    fun anOffChainMessageRequestNamesTheSiteHostNotLumio() {
        val reading = assertIs<SignReading.Ready>(readSolana(offchain("Sign in to Jupiter\nNonce 7", publicKeys[1])))
        val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(scanned(reading.request.parts(requestId)))).request
        assertEquals("jup.ag", request.origin)
    }

    @Test
    fun printableTextIsShownAsSentAndTheSameBytesGoToLensly() {
        val text = "app.uniswap.org wants you to sign in:\n" + address + "\n\nNonce: 8Hc2kQ7pLm"
        val bytes = text.toByteArray()
        val reading = ready(hex(bytes))

        val sheet = sheetOf(reading)
        assertEquals("Sign a Message from app.uniswap.org?", sheet.title)
        assertEquals("Message", sheet.label)
        assertEquals(text, sheet.message)
        assertEquals(listOf(readable), sheet.warnings)
        assertEquals(
            listOf("Signing sends no transaction. A signed message is not tied to one network.", "Read the message on Lensly before you sign."),
            sheet.notes,
        )
        val request = sent(reading)
        assertContentEquals(bytes, request.signData)
        assertEquals(DataType.PERSONAL_MESSAGE, request.dataType)
        assertNull(request.chainId)
        assertEquals(EvmWallet.pathOf(2), request.derivationPath)
        assertEquals(0x01020304, request.sourceFingerprint)
        assertContentEquals(Numeric.hexStringToByteArray(address), request.address)
        assertContentEquals(requestId, request.requestId)
    }

    @Test
    fun aStringThatIsNotHexIsItsUtf8Bytes() {
        val reading = ready("Hello, Lensly")

        assertEquals("Hello, Lensly", sheetOf(reading).message)
        assertContentEquals("Hello, Lensly".toByteArray(), sent(reading).signData)
    }

    @Test
    fun bytesThatAreNotTextShowAsHexUnderTheirWarning() {
        // Control bytes, and a right-to-left override, which would draw the text in another order.
        for (bytes in listOf(byteArrayOf(0, 1, 2, -1), "a\u202Eb".toByteArray())) {
            val reading = ready(hex(bytes))

            val sheet = sheetOf(reading)
            assertEquals("Message · ${bytes.size} bytes", sheet.label)
            assertEquals(hex(bytes), sheet.message)
            assertEquals(listOf(notText), sheet.warnings)
            assertContentEquals(bytes, sent(reading).signData)
        }
    }

    @Test
    fun thirtyTwoBytesGetTheHashWarningReadableOrNot() {
        assertEquals(listOf(notText, hash), sheetOf(ready(hex(ByteArray(32) { -1 }))).warnings)
        assertEquals("Message · 32 bytes", sheetOf(ready(hex(ByteArray(32) { -1 }))).label)
        assertEquals(listOf(readable, hash), sheetOf(ready("a".repeat(32))).warnings)
        for (size in listOf(31, 33)) {
            assertEquals(listOf(readable), sheetOf(ready("a".repeat(size))).warnings)
        }
    }

    @Test
    fun whatCannotBeReadNeverReachesLensly() {
        val params = listOf(
            null,
            JsonNull,
            JsonPrimitive(5),
            JsonArray(emptyList()),
            JsonPrimitive("0x0"),
            JsonPrimitive("0xzz"),
            JsonPrimitive("0x"),
            JsonPrimitive(""),
            JsonPrimitive("half \uD800 pair"),
            JsonPrimitive("a".repeat(EthSignRequest.MAX_SIGN_DATA_BYTES + 1)),
        )
        for (param in params) {
            assertEquals(SignReading.Refused(unreadable), read(param), param.toString().take(40))
        }
    }

    private fun answer(data: ByteArray, signer: ECKeyPair = key, id: ByteArray = requestId, change: (ByteArray) -> ByteArray = { it }): UR {
        val signature = Sign.signPrefixedMessage(data, signer)
        return scanned(EthSignatureEncoder.encode(id, change(signature.r + signature.s + signature.v)).take(1).toList())
    }

    @Test
    fun onlyAReplyByTheAccountOverTheSameBytesIsTaken() {
        val data = "Sign in".toByteArray()
        val signing = assertIs<EvmSignBytes>(ready(hex(data)).request)

        val signature = signing.signature(requestId, answer(data))
        val expected = Sign.signPrefixedMessage(data, key)
        assertContentEquals(expected.r + expected.s + expected.v, signature)
        assertEquals(JsonPrimitive(hex(signature)), signing.result(signature))

        fun refusal(reply: UR) = assertFailsWith<IllegalArgumentException> { signing.signature(requestId, reply) }.message
        assertEquals(otherAccount, refusal(answer(data, signer = otherKey)))
        assertEquals(otherAccount, refusal(answer("Sign out".toByteArray())))
        assertEquals("This signature is for a different request.", refusal(answer(data, id = ByteArray(16) { 6 })))
        // A recovery byte of 0 or 1 is a transaction's, and a longer signature is none of a message.
        assertEquals(otherAccount, refusal(answer(data) { it.also { bytes -> bytes[64] = (bytes[64] - 27).toByte() } }))
        assertEquals(otherAccount, refusal(answer(data) { it + 0 }))
        val solanaReply = scanned(SolSignatureEncoder.encode(requestId, ByteArray(64)).take(1).toList())
        assertEquals("This code is not a signature from Lensly.", refusal(solanaReply))
    }

    /** A personal message's reply with an unknown map key is refused unless the wallet's Lensly announced pairing feature 2. */
    @Test
    fun anUnknownMapKeyRefusesAPersonalSignReplyUnlessTheWalletAnnouncedFeature2() {
        val data = "Sign in".toByteArray()
        val strict = assertIs<EvmSignBytes>(ready(hex(data)).request)
        val announced = assertIs<EvmSignBytes>(assertIs<SignReading.Ready>(read(JsonPrimitive(hex(data)), mayAddSignatureKeys = true)).request)
        val signature = Sign.signPrefixedMessage(data, key)
        val reply = withUnknownKey(UR(EvmSignResponse.UR_TYPE, EvmSignResponse.cbor(requestId, signature.r + signature.s + signature.v)))

        assertEquals(
            "This code is not a signature from Lensly.",
            assertFailsWith<IllegalArgumentException> { strict.signature(requestId, reply) }.message,
        )
        assertContentEquals(signature.r + signature.s + signature.v, announced.signature(requestId, reply))
    }

    @Test
    fun aRecoveryByteOf29Or30IsRefusedWhereWeb3jWouldRecoverAKey() {
        // web3j recovers a key for recovery ids 2 and 3 when r + n is a point on the curve, which a small r gives.
        // Only the guard in signerOf refuses these bytes, so the test asserts that recovery would succeed first.
        val digest = Hash.sha3("Sign in".toByteArray())
        val r = (1L..1000L).map { BigInteger.valueOf(it) }.first {
            runCatching { Sign.recoverFromSignature(2, ECDSASignature(it, BigInteger.ONE), digest) }.getOrNull() != null
        }
        for (v in listOf(29, 30)) {
            assertNotNull(Sign.recoverFromSignature(v - 27, ECDSASignature(r, BigInteger.ONE), digest))
            val signature = Numeric.toBytesPadded(r, 32) + Numeric.toBytesPadded(BigInteger.ONE, 32) + byteArrayOf(v.toByte())
            assertNull(signerOf(digest, signature), "v=$v")
        }
    }

    /** The bytes of an off-chain message, in the limited UTF-8 format. */
    private fun offchain(text: String, vararg signers: ByteArray): ByteArray {
        val body = text.toByteArray()
        return byteArrayOf(-1) + "solana offchain".toByteArray() + byteArrayOf(0) + ByteArray(32) + byteArrayOf(1, signers.size.toByte()) +
            signers.fold(ByteArray(0), ByteArray::plus) + byteArrayOf((body.size and 0xff).toByte(), (body.size shr 8).toByte()) + body
    }

    private fun readSolana(message: ByteArray, mayAddSignatureKeys: Boolean = false): SignReading =
        readSolanaMessage("jup.ag", message, publicKeys, 1, 0x01020304L, mayAddSignatureKeys)

    /** [ur] with an extra map key that no Lensly today writes. */
    private fun withUnknownKey(ur: UR, key: Long = 1000L): UR {
        val dict = assertIs<Cbor.Dict>(Cbor.decode(ur.cborBytes))
        return UR(ur.type, Cbor.encode(Cbor.Dict(dict.entries + (Cbor.Uint(key) to Cbor.Uint(0)))))
    }

    @Test
    fun anOffChainMessageForTheAccountUsesTheSignAMessageSheet() {
        val message = offchain("Sign in to Jupiter\nNonce 7", publicKeys[1])
        val reading = assertIs<SignReading.Ready>(readSolana(message))

        val sheet = sheetOf(reading)
        assertEquals("Sign a Message from jup.ag?", sheet.title)
        assertEquals("Message", sheet.label)
        assertEquals("Sign in to Jupiter\nNonce 7", sheet.message)
        assertEquals(listOf(readable), sheet.warnings)
        val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(scanned(reading.request.parts(requestId)))).request
        assertContentEquals(message, request.signData)
        assertEquals(SolSignType.MESSAGE, request.signType)
        assertNull(request.cluster)
        assertEquals(SolanaWallet.pathOf(1), request.derivationPath)
        assertContentEquals(publicKeys[1], request.address)
        assertEquals(0x01020304, request.sourceFingerprint)
    }

    @Test
    fun anOffChainMessageRefusedForItsSignersSaysSo() {
        val refusal = SignRefusal(
            "jup.ag asked you to sign a message that does not name this account first and only once in its list of signers. " +
                "Lumio passes Lensly only a message that does, so it did not pass this one.",
            "A sign-in that needs this message cannot finish.",
        )
        val refused = listOf(
            offchain("for another account", publicKeys[0]),
            offchain("second signer", publicKeys[0], publicKeys[1]),
            offchain("named twice", publicKeys[1], publicKeys[1]),
        )
        for (message in refused) {
            assertEquals(SignReading.Refused(refusal), readSolana(message))
        }
    }

    @Test
    fun anOffChainMessageThatCannotBeReadIsNotCalledPlain() {
        val unreadable = SignRefusal(
            "Lumio could not read what jup.ag asked you to sign, so it did not pass it to Lensly.",
            "Nothing was signed.",
        )
        for (message in listOf(offchain("x".repeat(1300), publicKeys[1]), offchain("hidden \u202E text", publicKeys[1]))) {
            assertEquals(SignReading.Refused(unreadable), readSolana(message))
        }
    }

    @Test
    fun aPlainSolanaMessageNeverReachesLensly() {
        // A transaction of one signer and no instruction: a site must not have it signed as a message.
        val transaction = byteArrayOf(1, 0, 0, 1) + publicKeys[1] + ByteArray(32) + byteArrayOf(0)
        val refused = listOf(
            "Sign in to Jupiter".toByteArray(),
            ByteArray(0),
            transaction,
        )
        for (message in refused) {
            assertEquals(SignReading.Refused(plainMessage), readSolana(message))
        }
    }

    @Test
    fun onlyASolanaReplyByTheAccountOverTheSameBytesIsTaken() {
        val message = offchain("Sign in", publicKeys[1])
        val signing = assertIs<SignReading.Ready>(readSolana(message)).request
        fun reply(signer: Int, data: ByteArray = message, id: ByteArray = requestId) =
            scanned(SolSignatureEncoder.encode(id, Ed25519Signer.sign(solanaKeys[signer], data)).take(1).toList())

        assertContentEquals(Ed25519Signer.sign(solanaKeys[1], message), signing.signature(requestId, reply(1)))

        fun refusal(ur: UR) = assertFailsWith<IllegalArgumentException> { signing.signature(requestId, ur) }.message
        assertEquals(otherAccount, refusal(reply(0)))
        assertEquals(otherAccount, refusal(reply(1, offchain("Sign out", publicKeys[1]))))
        assertEquals("This signature is for a different request.", refusal(reply(1, id = ByteArray(16) { 6 })))
        assertEquals("This code is not a signature from Lensly.", refusal(answer("Sign in".toByteArray())))
    }

    /** A Solana message's reply with an unknown map key is refused unless the wallet's Lensly announced pairing feature 2. */
    @Test
    fun anUnknownMapKeyRefusesASolanaMessageReplyUnlessTheWalletAnnouncedFeature2() {
        val message = offchain("Sign in", publicKeys[1])
        val strict = assertIs<SignReading.Ready>(readSolana(message)).request
        val announced = assertIs<SignReading.Ready>(readSolana(message, mayAddSignatureKeys = true)).request
        val signature = Ed25519Signer.sign(solanaKeys[1], message)
        val reply = withUnknownKey(UR(SolSignResponse.UR_TYPE, SolSignResponse.cbor(requestId, signature)))

        assertEquals(
            "This code is not a signature from Lensly.",
            assertFailsWith<IllegalArgumentException> { strict.signature(requestId, reply) }.message,
        )
        assertContentEquals(signature, announced.signature(requestId, reply))
    }
}
