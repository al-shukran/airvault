package app.lumio.market.sign

import app.airvault.chains.evm.signer.ContractCall
import app.airvault.chains.evm.signer.TypedDataParser
import app.lumio.market.sign.approval.ApprovalToken
import app.lumio.market.sign.approval.Permit
import app.lumio.tokens.Permit2
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class PermitEditTest {
    private val account = "0xcd2a3d9f938e13cd947ec05abc7fe734df8dd826"
    private val usdcContract = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
    private val spender = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
    private val other = "0x1111111111111111111111111111111111111111"
    private val max = ContractCall.MAX_UINT256
    private val max160 = BigInteger.ONE.shiftLeft(160) - BigInteger.ONE

    private val domain = """{"name":"USD \"Coin\"","version":"2","chainId":1,"verifyingContract":"$usdcContract"}"""
    private val permit2Domain = """{"name":"Permit2","chainId":1,"verifyingContract":"${Permit2.ADDRESS}"}"""

    private fun members(vararg pairs: String): String =
        pairs.joinToString(",", "[", "]") { """{"name":"${it.substringBefore(':')}","type":"${it.substringAfter(':')}"}""" }

    private fun document(primary: String, types: Map<String, String>, message: String, domain: String = this.domain): String {
        val typed = types.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
        return """{"types":$typed,"primaryType":"$primary","domain":$domain,"message":$message}"""
    }

    private val eip2612 = members("owner:address", "spender:address", "value:uint256", "nonce:uint256", "deadline:uint256")
    private val dai = members("holder:address", "spender:address", "nonce:uint256", "expiry:uint256", "allowed:bool")
    private val single = members("details:PermitDetails", "spender:address", "sigDeadline:uint256")
    private val details = members("token:address", "amount:uint160", "expiration:uint48", "nonce:uint48")

    // The deadline is a bare number too large for a double to hold.
    private fun permit(value: String = "\"$max\"", owner: String = account, domain: String = this.domain, types: String = eip2612) = document(
        "Permit", mapOf("Permit" to types),
        """{"owner":"$owner","spender":"$spender","value":$value,"nonce":0,"deadline":$max,"note":"unsigned"}""", domain,
    )

    private fun daiPermit(allowed: Boolean = true, holder: String = account, expiry: Long = 0, types: String = dai) = document(
        "Permit", mapOf("Permit" to types), """{"holder":"$holder","spender":"$spender","nonce":0,"expiry":$expiry,"allowed":$allowed}""",
    )

    private fun permit2(
        amount: String = "\"$max160\"",
        domain: String = permit2Domain,
        types: String = single,
        detailTypes: String = details,
    ) = document(
        "PermitSingle", mapOf("PermitSingle" to types, "PermitDetails" to detailTypes),
        """{"details":{"token":"$usdcContract","amount":$amount,"expiration":1800000000,"nonce":0},"spender":"$spender","sigDeadline":1797260520}""",
        domain,
    )

    private fun read(document: String, chainId: Long = 1L) = Permit.read(document.encodeToByteArray(), account, chainId)

    private fun known(document: String): Permit = assertIs<Permit.Read.Known>(read(document), document).permit

    private fun json(bytes: ByteArray): JsonObject = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    /** Every value of the document by its path, with its own text. */
    private fun leaves(node: JsonElement, path: String = ""): Map<String, String> = when (node) {
        is JsonObject -> node.entries.fold(emptyMap()) { all, (name, child) -> all + leaves(child, "$path.$name") }
        is kotlinx.serialization.json.JsonArray -> node.withIndex().fold(emptyMap()) { all, (i, child) -> all + leaves(child, "$path[$i]") }
        // toString keeps the quotes of a text, so a number written as text is another value.
        is JsonPrimitive -> mapOf(path to node.toString())
    }

    private fun assertOnlyAmountChanges(document: String, path: String, chosen: BigInteger) {
        val edited = known(document).documentFor(chosen)
        val before = leaves(json(document.encodeToByteArray()))
        val after = leaves(json(edited))
        val quote = if (before.getValue(path).startsWith("\"")) "\"" else ""
        assertEquals(before + (path to "$quote$chosen$quote"), after)
        assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(edited))
        assertEquals(chosen, known(edited.decodeToString()).amount)
    }

    @Test
    fun perLayoutOnlyTheAmountValueDiffers() {
        val hundred = BigInteger.valueOf(100_000_000)
        assertOnlyAmountChanges(permit(), ".message.value", hundred)
        assertOnlyAmountChanges(permit(value = "$max"), ".message.value", hundred)
        assertOnlyAmountChanges(permit(value = "5"), ".message.value", max)
        assertOnlyAmountChanges(permit2(), ".message.details.amount", hundred)
        assertTrue(known(permit()).documentFor(hundred).decodeToString().contains("\"deadline\":$max,"))
    }

    @Test
    fun theSitesOwnNumberLeavesItsOwnBytes() {
        for (document in listOf(permit(), permit2(), daiPermit())) {
            val permit = known(document)
            assertContentEquals(document.encodeToByteArray(), permit.documentFor(permit.amount ?: max))
        }
    }

    @Test
    fun thePermitNamesItsTokenSpenderAmountAndTime() {
        val eip = known(permit())
        assertEquals(usdcContract, eip.tokenContract)
        assertEquals(spender, eip.spender)
        assertEquals(max, eip.amount)
        assertEquals(max, eip.useBy)
        val two = known(permit2())
        assertEquals(usdcContract, two.tokenContract)
        assertEquals(spender, two.spender)
        assertEquals(max160, two.amount)
        assertEquals(BigInteger.valueOf(1797260520), two.useBy)
        assertEquals(usdcContract, known(daiPermit()).tokenContract)
        assertEquals(BigInteger.valueOf(5), known(daiPermit(expiry = 5)).useBy)
        assertNull(known(daiPermit()).useBy)
    }

    @Test
    fun theSheetOfAPermitSaysTheSiteCanRefuseALowerAmount() {
        val approval = known(permit()).approval(ApprovalToken.Named("USDC", 6))
        assertTrue(approval.permit)
        assertEquals(max, approval.useBy)
        assertEquals(
            "app.aave.com asked for Unlimited. With a lower amount, the site can refuse the signature, or the next step can fail.",
            approval.askedWarning("app.aave.com", BigInteger.valueOf(100_000_000)),
        )
        val number = known(permit(value = "5")).approval(ApprovalToken.BaseUnits)
        assertEquals("app.aave.com asked for 5 base units.", number.askedWarning("app.aave.com", BigInteger.valueOf(6)), "more than asked")
    }

    @Test
    fun aPermit2AmountIs160Bits() {
        val permit = known(permit2("\"7\""))
        val approval = permit.approval(ApprovalToken.BaseUnits)
        assertEquals(max160, approval.unlimitedAmount)
        // 10^13 tokens of 36 decimals is past 160 bits, though not past 256.
        val large = permit.approval(ApprovalToken.Named("BIG", 36))
        assertEquals(BigInteger.TEN.pow(36), large.amountOf("1"))
        assertNull(large.amountOf("1" + "0".repeat(13)))
        assertFailsWith<IllegalArgumentException> { permit.documentFor(max160 + BigInteger.ONE) }
        assertFailsWith<IllegalArgumentException> { permit.documentFor(BigInteger.ZERO) }
        assertOnlyAmountChanges(permit2("\"7\""), ".message.details.amount", max160)
    }

    @Test
    fun aDaiStylePermitIsUnlimitedWithNoAmountToChange() {
        val permit = known(daiPermit())
        val approval = permit.approval(ApprovalToken.Named("DAI", 18))
        assertNull(permit.amount)
        assertFalse(approval.editable)
        assertNull(approval.amountOf("1"))
        assertEquals("Unlimited", approval.amountText(approval.asked))
        assertEquals(approval.asked, approval.unlimitedAmount)
        assertFailsWith<IllegalArgumentException> { permit.documentFor(BigInteger.ONE) }
    }

    @Test
    fun anUnreadableDocumentIsRefusedWithLensliesWords() {
        for (bad in listOf("{", "[]", permit(value = "\"x\""), permit2(amount = "\"${BigInteger.ONE.shiftLeft(160)}\""))) {
            val refused = assertIs<Permit.Read.Refused>(read(bad), bad)
            assertEquals((TypedDataParser.parse(bad.encodeToByteArray()) as TypedDataParser.Result.Rejected).reason, refused.reason)
        }
    }

    private fun assertNotRecognised(document: String, why: String) = assertEquals(Permit.Read.NotRecognised, read(document), why)

    @Test
    fun aLayoutThatIsNotExactlyKnownIsNotEdited() {
        val extra = members("owner:address", "spender:address", "value:uint256", "nonce:uint256", "deadline:uint256", "note:string")
        assertNotRecognised(permit(types = extra), "an extra member")
        val reordered = members("spender:address", "owner:address", "value:uint256", "nonce:uint256", "deadline:uint256")
        assertNotRecognised(permit(types = reordered), "another order")
        val daiExtra = members("holder:address", "spender:address", "nonce:uint256", "expiry:uint256", "allowed:bool", "spender2:address")
        assertNotRecognised(
            daiPermit(types = daiExtra).replace("\"allowed\":true", "\"allowed\":true,\"spender2\":\"$other\""), "DAI with more",
        )
        assertNotRecognised(
            permit2(types = members("details:PermitDetails", "spender:address", "sigDeadline:uint256", "expiration:uint48"))
                .replace("\"sigDeadline\":1797260520", "\"sigDeadline\":1797260520,\"expiration\":1"),
            "Permit2 with more",
        )
        assertNotRecognised(
            permit2(detailTypes = members("token:address", "amount:uint256", "expiration:uint48", "nonce:uint48")), "another amount type",
        )
        assertNotRecognised(document("PermitTransferFrom", mapOf("PermitTransferFrom" to members("spender:address")), """{"spender":"$spender"}""", permit2Domain), "a transfer")
        assertNotRecognised(document("Mail", mapOf("Mail" to members("contents:string")), """{"contents":"hi"}"""), "no permit")
    }

    @Test
    fun aLayoutThatIsDeclaredButNotSignedIsNotEdited() {
        val mail = permit().replace("\"primaryType\":\"Permit\"", "\"primaryType\":\"Other\"")
            .replace("\"types\":{", "\"types\":{\"Other\":$eip2612,")
        assertNotRecognised(mail, "EIP-2612 declared")
        val daiMail = daiPermit().replace("\"primaryType\":\"Permit\"", "\"primaryType\":\"Other\"")
            .replace("\"types\":{", "\"types\":{\"Other\":$dai,")
        assertNotRecognised(daiMail, "DAI declared")
        val batch = permit2().replace("\"primaryType\":\"PermitSingle\"", "\"primaryType\":\"Other\"")
            .replace("\"types\":{", "\"types\":{\"Other\":$single,")
        assertNotRecognised(batch, "PermitSingle declared")
    }

    @Test
    fun aPermitForAnotherAccountChainOrContractIsNotEdited() {
        assertNotRecognised(permit(owner = other), "another owner")
        assertNotRecognised(daiPermit(holder = other), "another holder")
        assertNotRecognised(daiPermit(allowed = false), "a DAI permit that takes a permission away")
        assertEquals(Permit.Read.NotRecognised, read(permit(), chainId = 10L), "another chain")
        assertNotRecognised(permit(domain = """{"name":"USDC","verifyingContract":"$usdcContract"}"""), "no chain")
        assertNotRecognised(permit(domain = """{"name":"USDC","chainId":1}"""), "no contract")
        assertNotRecognised(permit2(domain = """{"name":"Permit2","chainId":1,"verifyingContract":"$other"}"""), "not Permit2")
        // Capitals in the account do not make it another account.
        assertIs<Permit.Read.Known>(Permit.read(permit().encodeToByteArray(), account.uppercase().replace("0X", "0x"), 1L))
    }
}
