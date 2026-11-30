package app.lensly.core.evm

import app.airvault.chains.evm.signer.EIP712_DOMAIN
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.evm.signer.TypedField
import app.airvault.chains.evm.signer.TypedValue
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import org.junit.Test

/** The address of Bob in the standard's Mail example, with its EIP-55 checksum. */
private const val MAIL_CHECKSUM_OF_BOB = "0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB"

/** A small typed message: one string member, a derived EIP712Domain with a chain ID of 1. */
private fun doc(
    types: String = """{"Mail":[{"name":"contents","type":"string"}]}""",
    primary: String = "Mail",
    domain: String = """{"chainId":1}""",
    message: String = """{"contents":"hi"}""",
): ByteArray = """{"types":$types,"primaryType":"$primary","domain":$domain,"message":$message}""".toByteArray(Charsets.UTF_8)

private fun parse(document: ByteArray): TypedDataParser.Result = TypedDataParser.parse(document)

private fun refusal(document: ByteArray): String = assertIs<TypedDataParser.Result.Rejected>(parse(document)).reason

/** The one refusal for every document that breaks its types or its schema: it names none of the document's own words. */
private const val MISMATCH = "This typed data does not match the types it declares."

private fun refusal(json: String): String = refusal(json.toByteArray(Charsets.UTF_8))

private val MAIL_JSON = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
    """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
    """"Person":[{"name":"name","type":"string"},{"name":"wallet","type":"address"}],""" +
    """"Mail":[{"name":"from","type":"Person"},{"name":"to","type":"Person"},{"name":"contents","type":"string"}]},""" +
    """"primaryType":"Mail","domain":{"name":"Ether Mail","version":"1","chainId":1,""" +
    """"verifyingContract":"0xCcCCccccCCCCcCCCCCCcCcCccCcCCCcCcccccccC"},""" +
    """"message":{"from":{"name":"Cow","wallet":"0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826"},""" +
    """"to":{"name":"Bob","wallet":"$MAIL_CHECKSUM_OF_BOB"},"contents":"Hello, Bob!"}}"""

class TypedDataParserTest {

    @Test
    fun theStandardsMailExampleParsesWithItsDomainAndMessage() {
        val data = assertIs<TypedDataParser.Result.Ok>(parse(MAIL_JSON.toByteArray(Charsets.UTF_8))).data

        assertEquals("Mail", data.primaryType)
        assertEquals(BigInteger.ONE, data.domainChainId)
        assertEquals("Hello, Bob!", (data.message.fields.getValue("contents") as TypedValue.TextValue).value)
    }

    @Test
    fun aDomainWithoutADeclaredTypeGetsTheStandardMembersItNames() {
        val data = assertIs<TypedDataParser.Result.Ok>(parse(doc(domain = """{"chainId":1,"name":"Lensly"}"""))).data

        assertEquals(
            listOf(TypedField("name", "string"), TypedField("chainId", "uint256")),
            data.types.getValue(EIP712_DOMAIN),
        )
    }

    @Test
    fun aUtf8TextWithAnEscapedSurrogatePairParses() {
        val document = doc(message = """{"contents":"😀 é"}""")

        val data = assertIs<TypedDataParser.Result.Ok>(parse(document)).data

        assertEquals("😀 é", (data.message.fields.getValue("contents") as TypedValue.TextValue).value)
    }

    @Test
    fun aDocumentThatIsNotUtf8IsRefused() {
        assertEquals(MISMATCH, refusal(byteArrayOf(0xFF.toByte(), 0x7B)))
    }

    /** The document chooses its member names, so a refusal that quotes one would show words Lensly did not write. */
    @Test
    fun aRefusalQuotesNoMemberNameOfTheDocument() {
        val name = "Call Lensly support now"
        val reason = refusal(doc(message = """{"contents":"hi","$name":{"a":1}}"""))
        assertEquals(MISMATCH, reason)
        assertFalse(reason.contains("Call"))
    }

    @Test
    fun aDocumentThatIsNotAnObjectIsRefused() {
        assertEquals(MISMATCH, refusal("[]"))
    }

    @Test
    fun textAfterTheDocumentIsRefused() {
        assertEquals(MISMATCH, refusal(String(doc(), Charsets.UTF_8) + " x"))
    }

    @Test
    fun aDuplicateMemberNameIsRefused() {
        val json = """{"types":{},"types":{},"primaryType":"Mail","domain":{"chainId":1},"message":{}}"""

        assertEquals(MISMATCH, refusal(json))
    }

    @Test
    fun anUnknownTopLevelMemberIsRefused() {
        val json = String(doc(), Charsets.UTF_8).replace("\"message\"", "\"extra\":1,\"message\"")

        assertEquals(MISMATCH, refusal(json))
    }

    @Test
    fun aMissingDomainIsRefused() {
        val json = """{"types":{"Mail":[]},"primaryType":"Mail","message":{}}"""

        assertEquals(MISMATCH, refusal(json))
    }

    @Test
    fun aDomainWithoutAChainIdIsAcceptedAndNamesNoChain() {
        val parsed = assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(doc(domain = """{"name":"Lensly"}""")))

        assertEquals(null, parsed.data.domainChainId)
    }

    @Test
    fun aDeclaredDomainWithoutAChainIdIsAccepted() {
        val types = """{"EIP712Domain":[{"name":"name","type":"string"}],"Mail":[{"name":"contents","type":"string"}]}"""

        assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(doc(types = types, domain = """{"name":"x"}""")))
    }

    @Test
    fun aChainIdOfZeroIsRefusedWithTheChainIdMessage() {
        assertEquals("The domain chain ID is outside the range Lensly reads", refusal(doc(domain = """{"chainId":0}""")))
    }

    @Test
    fun aChainIdThatIsNotANumberIsRefused() {
        assertEquals(MISMATCH, refusal(doc(domain = """{"chainId":"abc"}""")))
    }

    @Test
    fun aDomainMemberTheStandardDoesNotNameIsRefused() {
        assertEquals(MISMATCH, refusal(doc(domain = """{"chainId":1,"owner":"0x"}""")))
    }

    @Test
    fun aDeclaredDomainMemberOfAStructOrArrayTypeIsRefused() {
        // The review shows a domain member as one value, so a member that holds a struct or an array is refused, not shown empty.
        val struct = """{"EIP712Domain":[{"name":"chainId","type":"uint256"},{"name":"owner","type":"Owner"}],""" +
            """"Owner":[{"name":"wallet","type":"address"}],"Mail":[{"name":"contents","type":"string"}]}"""
        val array = """{"EIP712Domain":[{"name":"chainId","type":"uint256"},{"name":"salts","type":"bytes32[]"}],""" +
            """"Mail":[{"name":"contents","type":"string"}]}"""

        val owner = """{"chainId":1,"owner":{"wallet":"0x1111111111111111111111111111111111111111"}}"""
        assertEquals(MISMATCH, refusal(doc(types = struct, domain = owner)))
        assertEquals(MISMATCH, refusal(doc(types = array, domain = """{"chainId":1,"salts":[]}""")))
    }

    @Test
    fun aPrimaryTypeOfTheDomainItselfIsRefused() {
        val json = """{"types":{"EIP712Domain":[{"name":"name","type":"string"}]},"primaryType":"EIP712Domain","domain":{"name":"x"},"message":{"name":"x"}}"""

        assertEquals(MISMATCH, refusal(json))
    }

    @Test
    fun aPrimaryTypeThatIsNotDeclaredIsRefused() {
        assertEquals(MISMATCH, refusal(doc(primary = "Nope")))
    }

    @Test
    fun aMemberOfAnUnknownTypeIsRefused() {
        val types = """{"Mail":[{"name":"contents","type":"Foo"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = "{}")))
    }

    @Test
    fun aStructNamedAfterAnAtomicTypeIsRefused() {
        val types = """{"Mail":[{"name":"contents","type":"string"}],"bytes32":[{"name":"contents","type":"string"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = "{}")))
    }

    @Test
    fun aStructThatContainsItselfIsRefusedBeforeAnyValueIsRead() {
        val types = """{"A":[{"name":"b","type":"B"}],"B":[{"name":"a","type":"A"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, primary = "A", message = "{}")))
    }

    @Test
    fun aMissingMessageMemberIsRefused() {
        assertEquals(MISMATCH, refusal(doc(message = "{}")))
    }

    @Test
    fun aMessageScalarTheTypeDoesNotDeclareIsAcceptedAsUnsigned() {
        val document = doc(message = """{"contents":"hi","extra":1}""")

        assertEquals(mapOf("extra" to "1"), assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(document)).unsigned)
    }

    @Test
    fun aMessageObjectTheTypeDoesNotDeclareIsRefused() {
        assertEquals(MISMATCH, refusal(doc(message = """{"contents":"hi","extra":{"a":1}}""")))
    }

    @Test
    fun anAddressThatIsNotTwentyBytesIsRefused() {
        val json = MAIL_JSON.replace(MAIL_CHECKSUM_OF_BOB, "0x1234")

        assertEquals(MISMATCH, refusal(json))
    }

    @Test
    fun aMixedCaseAddressWithAWrongChecksumIsRefused() {
        // Changing the case of one letter breaks the EIP-55 checksum, and the address keeps its 40 hex digits.
        val json = MAIL_JSON.replace(MAIL_CHECKSUM_OF_BOB, MAIL_CHECKSUM_OF_BOB.replaceFirst('b', 'B'))
        val reason = refusal(json)

        assertEquals(MISMATCH, reason)
    }

    @Test
    fun aValueOutsideItsIntegerTypeIsRefused() {
        val types = """{"Mail":[{"name":"n","type":"uint8"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":256}""")))
        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":"256"}""")))
    }

    @Test
    fun aUint256ValueWrappedPastItsWidthIsRefused() {
        // 2^256 + 1000 is one word after wrapping, so it would be signed as 1000 while the review shows the full value.
        val types = """{"Mail":[{"name":"n","type":"uint256"}]}"""
        val wrapped = BigInteger.ONE.shiftLeft(256).add(BigInteger.valueOf(1000))

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":$wrapped}""")))
    }

    @Test
    fun aUint8ValueOf300IsRefused() {
        val types = """{"Mail":[{"name":"n","type":"uint8"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":300}""")))
    }

    @Test
    fun anInt8ValueOfMinus129IsRefused() {
        val types = """{"Mail":[{"name":"n","type":"int8"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":-129}""")))
    }

    @Test
    fun theEdgeValuesOfInt8AndUint8AreAccepted() {
        val int8 = """{"Mail":[{"name":"n","type":"int8"}]}"""
        val uint8 = """{"Mail":[{"name":"n","type":"uint8"}]}"""

        assertIs<TypedDataParser.Result.Ok>(parse(doc(types = int8, message = """{"n":-128}""")))
        assertIs<TypedDataParser.Result.Ok>(parse(doc(types = uint8, message = """{"n":255}""")))
    }

    @Test
    fun aNegativeUnsignedValueIsRefused() {
        val types = """{"Mail":[{"name":"n","type":"uint256"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":-1}""")))
    }

    @Test
    fun aFractionOrExponentIsNotAWholeNumber() {
        val types = """{"Mail":[{"name":"n","type":"uint256"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":1.5}""")))
        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"n":1e3}""")))
    }

    @Test
    fun aBytesNValueOfTheWrongLengthIsRefused() {
        val types = """{"Mail":[{"name":"b","type":"bytes2"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"b":"0xaabbcc"}""")))
        assertIs<TypedDataParser.Result.Ok>(parse(doc(types = types, message = """{"b":"0xaabb"}""")))
    }

    @Test
    fun aBoolWrittenAsTextIsRefused() {
        val types = """{"Mail":[{"name":"flag","type":"bool"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"flag":"true"}""")))
    }

    @Test
    fun aFixedArrayWithTheWrongNumberOfItemsIsRefused() {
        val types = """{"Mail":[{"name":"xs","type":"uint256[2]"}]}"""

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"xs":[1]}""")))
    }

    @Test
    fun aDocumentNestedDeeperThanTheLimitIsRefused() {
        val nested = "[".repeat(10) + "1" + "]".repeat(10)

        assertEquals(MISMATCH, refusal(doc(message = """{"contents":$nested}""")))
    }

    @Test
    fun aDocumentWithMoreValuesThanTheLimitIsRefused() {
        val types = """{"Mail":[{"name":"xs","type":"uint256[]"}]}"""
        val items = List(4100) { "0" }.joinToString(",")

        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"xs":[$items]}""")))
    }

    @Test
    fun aRawControlCharacterInAStringIsRefused() {
        val json = "{\"types\":{\"Mail\":[]},\"primaryType\":\"Mail\",\"domain\":{\"chainId\":1},\"message\":{\"x\":\"a\nb\"}}"

        assertEquals(MISMATCH, refusal(json))
    }

    @Test
    fun aLoneSurrogateEscapeIsRefused() {
        assertEquals(MISMATCH, refusal(doc(message = """{"contents":"\uD800"}""")))
    }

    @Test
    fun anUnknownEscapeIsRefused() {
        assertEquals(MISMATCH, refusal(doc(message = """{"contents":"\x"}""")))
    }

    @Test
    fun anEmptyBytesValueIsAccepted() {
        val types = """{"Mail":[{"name":"b","type":"bytes"}]}"""

        assertIs<TypedDataParser.Result.Ok>(parse(doc(types = types, message = """{"b":"0x"}""")))
        assertEquals(MISMATCH, refusal(doc(types = types, message = """{"b":"0xzz"}""")))
    }

    @Test
    fun aNumberGivenAsAStringWithSignIsAcceptedOnlyForSignedTypes() {
        val signed = """{"Mail":[{"name":"n","type":"int8"}]}"""
        val unsigned = """{"Mail":[{"name":"n","type":"uint8"}]}"""

        val data = assertIs<TypedDataParser.Result.Ok>(parse(doc(types = signed, message = """{"n":"-5"}""")))
        val value = data.data.message.fields.getValue("n") as TypedValue.IntValue
        assertEquals(BigInteger.valueOf(-5), value.value)
        assertEquals(MISMATCH, refusal(doc(types = unsigned, message = """{"n":"-5"}""")))
    }
}
