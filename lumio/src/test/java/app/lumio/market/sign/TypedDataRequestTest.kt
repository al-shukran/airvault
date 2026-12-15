package app.lumio.market.sign

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.core.signer.ParseOutcome
import app.lensly.app.export.partsOf
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lumio.CborRobolectricRunner
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.message.SignField
import app.lumio.market.sign.message.SignReading
import app.lumio.market.sign.message.SignRefusal
import app.lumio.market.sign.message.TypedDataSheet
import app.lumio.market.sign.message.readTypedData
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.crypto.StructuredDataEncoder
import org.web3j.utils.Numeric

/** What a site's typed data shows and what reaches Lensly: every field of the bytes received, and only a reply over their digest. */
@RunWith(CborRobolectricRunner::class)
class TypedDataRequestTest {

    private val key = ECKeyPair.create(BigInteger.valueOf(7_654_321L))
    private val address = Keys.toChecksumAddress(Keys.getAddress(key))
    private val origin = SiteOrigin.of("https://swap.cow.fi")!!
    private val requestId = ByteArray(16) { 5 }

    private val unreadable = SignRefusal(
        "Lumio could not read what swap.cow.fi asked you to sign, so it did not pass it to Lensly.",
        "Nothing was signed.",
    )

    private val contract = "0x9008D19f58AAbD9eD0D60971565AA8510560ab41"
    private val usdc = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"

    private fun document(
        chain: String? = "1",
        domainExtra: String = "",
        domainTypes: String = "",
        value: String = "100000000",
    ): String {
        val chainType = if (chain == null) "" else """{"name":"chainId","type":"uint256"},"""
        val chainValue = if (chain == null) "" else """"chainId":$chain,"""
        return """
            {"types":{
              "EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},$chainType
                $domainTypes{"name":"verifyingContract","type":"address"}],
              "Order":[{"name":"sellToken","type":"address"},{"name":"sellAmount","type":"uint256"},{"name":"kind","type":"string"},
                {"name":"memo","type":"string"},{"name":"hidden","type":"string"},{"name":"partly","type":"bool"},
                {"name":"appData","type":"bytes32"},{"name":"fee","type":"Fee"},{"name":"hooks","type":"int8[]"},{"name":"none","type":"address[]"}],
              "Fee":[{"name":"amount","type":"uint256"}]},
            "primaryType":"Order",
            "domain":{"name":"Gnosis Protocol",$chainValue$domainExtra"version":"v2","verifyingContract":"$contract"},
            "message":{"sellToken":"${usdc.lowercase()}","sellAmount":"$value","kind":"sell","memo":"a\nfee: 0",
              "hidden":"a\u202Eb","partly":false,"appData":"0x${"ab".repeat(32)}","fee":{"amount":7},"hooks":[-1,2],"none":[],
              "comment":"not signed"}}
        """.trimIndent()
    }

    private fun read(param: JsonElement?, chainId: Long = 1L): SignReading = readTypedData(
        SiteRequest.TypedData(origin, chainId, address, JsonArray(listOfNotNull(JsonPrimitive(address), param))),
        networkName = "Ethereum",
        accountIndex = 2,
        fingerprint = 0x01020304L,
    )

    private fun ready(document: String) = assertIs<SignReading.Ready>(read(JsonPrimitive(document)))

    private fun sheetOf(reading: SignReading) = assertIs<TypedDataSheet>(assertIs<SignReading.Ready>(reading).sheet)

    private fun scanned(parts: List<String>): UR {
        val scanner = UrScanner()
        parts.forEach { scanner.receive(it) }
        return assertNotNull(scanner.result())
    }

    private fun sent(reading: SignReading.Ready): EthSignRequest =
        assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(scanned(reading.request.parts(requestId)))).request

    @Test
    fun theRequestNamesTheSiteHostNotLumio() {
        assertEquals("swap.cow.fi", sent(ready(document())).origin)
    }

    @Test
    fun typedDataThatLenslyReadsButCannotCarryIsRefused() {
        // A member type longer than a request body holds: the typed data parser reads it, and Lensly's request parser refuses the request.
        val document = document().replace("int8[]", "int8" + "[]".repeat(130)).replace("[-1,2]", "[]")
        val request = EthSignRequest(
            requestId, document.toByteArray(), DataType.TYPED_DATA, 1L, EvmWallet.pathOf(2), 0x01020304,
            Numeric.hexStringToByteArray(address), "Lumio",
        )
        val ur = scanned(partsOf(EthSignRequestEncoder.encode(request)))
        assertEquals(
            "This request is larger or more deeply nested than Lensly reads.",
            assertIs<ParseOutcome.Refused>(EvmRequestParser.parse(ur.type, ur.cborBytes, ParserLimits())).reason,
        )

        assertEquals(unreadable, assertIs<SignReading.Refused>(read(JsonPrimitive(document))).refusal)
    }

    @Test
    fun typedDataWhoseParsedBodyOutgrowsLenslysReplyIsRefused() {
        // Within the size of a request, yet the signed bytes and their parsed copy together pass the body Lensly's parser may hand back.
        val document = """{"types":{"Order":[{"name":"n","type":"uint8[]"},{"name":"t","type":"string"}]},"primaryType":"Order",""" +
            """"domain":{"name":"x"},"message":{"n":[${List(4000) { 0 }.joinToString(",")}],"t":"${"a".repeat(56_000)}"}}"""
        val request = EthSignRequest(
            requestId, document.toByteArray(), DataType.TYPED_DATA, 1L, EvmWallet.pathOf(2), 0x01020304,
            Numeric.hexStringToByteArray(address), "Lumio",
        )
        val ur = scanned(partsOf(EthSignRequestEncoder.encode(request)))
        val body = assertIs<ParseOutcome.Parsed>(EvmRequestParser.parse(ur.type, ur.cborBytes, ParserLimits())).request.body
        assertTrue(body.size > ParserLimits.MAX_APP_BODY_BYTES, "body of ${body.size} bytes")

        assertEquals(unreadable, assertIs<SignReading.Refused>(read(JsonPrimitive(document))).refusal)
    }

    @Test
    fun aSignedStructWithNoMembersStillHasItsField() {
        val document = """{"types":{"Order":[{"name":"nothing","type":"Empty"}],"Empty":[]},"primaryType":"Order",""" +
            """"domain":{"name":"x"},"message":{"nothing":{}}}"""

        assertEquals(listOf(SignField("nothing", "{}", SignField.Kind.EMPTY)), sheetOf(ready(document)).fields)
    }

    @Test
    fun theSheetShowsEveryFieldOfTheBytesThatGoToLensly() {
        val document = document()
        val reading = ready(document)

        val request = sent(reading)
        assertContentEquals(document.toByteArray(), request.signData)
        assertEquals(DataType.TYPED_DATA, request.dataType)
        assertEquals(1L, request.chainId)
        assertEquals(EvmWallet.pathOf(2), request.derivationPath)
        assertEquals(0x01020304, request.sourceFingerprint)
        assertContentEquals(Numeric.hexStringToByteArray(address), request.address)

        val sheet = sheetOf(reading)
        assertEquals("Sign a Request from swap.cow.fi?", sheet.title)
        assertEquals(listOf("Lumio cannot check what this signature allows. It can be used later, with no further request to you."), sheet.warnings)
        assertEquals("Ethereum", sheet.network)
        assertEquals(SignField("name", "Gnosis Protocol", SignField.Kind.TEXT), sheet.signingFor)
        assertEquals(contract, sheet.verifyingContract)
        assertEquals(listOf(SignField("version", "v2", SignField.Kind.TEXT)), sheet.domain)
        assertEquals("Order", sheet.primaryType)
        assertEquals(
            listOf(
                SignField("sellToken", usdc, SignField.Kind.ADDRESS),
                SignField("sellAmount", "100000000", SignField.Kind.NUMBER),
                SignField("kind", "sell", SignField.Kind.TEXT),
                SignField("memo", "a\\nfee: 0", SignField.Kind.TEXT),
                SignField("hidden", "0x61e280ae62", SignField.Kind.BYTES, "Not printable"),
                SignField("partly", "false", SignField.Kind.BOOL),
                SignField("appData", "0x" + "ab".repeat(32), SignField.Kind.BYTES),
                SignField("fee.amount", "7", SignField.Kind.NUMBER),
                SignField("hooks[0]", "-1", SignField.Kind.NUMBER),
                SignField("hooks[1]", "2", SignField.Kind.NUMBER),
                SignField("none", "[]", SignField.Kind.EMPTY),
            ),
            sheet.fields,
        )
        assertEquals(
            listOf(
                "Values are shown as they are signed. Token amounts are in the token's smallest unit.",
                "Check the fields on Lensly before you sign.",
            ),
            sheet.notes,
        )
    }

    @Test
    fun theDocumentMayComeAsAnObject() {
        val reading = assertIs<SignReading.Ready>(read(Json.parseToJsonElement(document())))

        assertEquals(sheetOf(ready(document())), sheetOf(reading))
    }

    @Test
    fun aDomainWithoutAChainIsNotSaidToBeOnOne() {
        assertEquals("Any Chain", sheetOf(ready(document(chain = null))).network)
    }

    @Test
    fun aDomainMemberTheStandardDoesNotNameIsShown() {
        val sheet = sheetOf(ready(document(domainTypes = """{"name":"owner","type":"address"},""", domainExtra = """"owner":"$usdc",""")))

        assertEquals(SignField("owner", usdc, SignField.Kind.ADDRESS), sheet.domain.last())
    }

    @Test
    fun dataForAnotherChainIsRefused() {
        assertEquals(
            SignReading.Refused(
                SignRefusal(
                    "swap.cow.fi asked you to sign data for a network with chain ID 10. This connection is on Ethereum, " +
                        "so Lumio did not pass it to Lensly.",
                    "Nothing was signed.",
                ),
            ),
            read(JsonPrimitive(document(chain = "10"))),
        )
        assertIs<SignReading.Ready>(read(JsonPrimitive(document(chain = "10")), chainId = 10L))
    }

    @Test
    fun whatDoesNotParseNeverReachesLensly() {
        val params = listOf(
            null,
            JsonNull,
            JsonPrimitive(5),
            JsonArray(emptyList()),
            JsonPrimitive("not JSON"),
            JsonPrimitive("{}"),
            JsonPrimitive(document(value = "-1")),
            JsonPrimitive(document() + "x"),
            JsonPrimitive(document(chain = "0")),
            JsonPrimitive(document() + " ".repeat(EthSignRequest.MAX_SIGN_DATA_BYTES)),
        )
        for (param in params) {
            assertEquals(SignReading.Refused(unreadable), read(param), param.toString().take(40))
        }
    }

    private fun answer(digest: ByteArray, signer: ECKeyPair = key): UR {
        val signature = Sign.signMessage(digest, signer, false)
        return scanned(EthSignatureEncoder.encode(requestId, signature.r + signature.s + signature.v).take(1).toList())
    }

    @Test
    fun onlyAReplyByTheAccountOverTheDigestOfTheSameBytesIsTaken() {
        val document = document()
        val signing = ready(document).request
        // web3j's own EIP-712 encoder, so the digest is not the one of the code under test.
        val digest = StructuredDataEncoder(document(value = "100000000")).hashStructuredData()

        val signature = signing.signature(requestId, answer(digest))
        assertEquals(65, signature.size)

        val otherAccount = "This signature does not match the account. Scan the reply Lensly shows for this request."
        fun refusal(reply: UR) = assertFailsWith<IllegalArgumentException> { signing.signature(requestId, reply) }.message
        assertEquals(otherAccount, refusal(answer(digest, ECKeyPair.create(BigInteger.valueOf(1_234_567L)))))
        assertEquals(otherAccount, refusal(answer(StructuredDataEncoder(document(value = "100000001")).hashStructuredData())))
        assertEquals(otherAccount, refusal(answer(Sign.getEthereumMessageHash(document.toByteArray()))))
    }
}
