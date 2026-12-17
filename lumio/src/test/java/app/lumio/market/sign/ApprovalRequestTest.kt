package app.lumio.market.sign

import app.airvault.chains.evm.signer.ContractCall
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.evm.signer.UnsignedTx
import app.lensly.core.registry.DenylistEntry
import app.lensly.core.registry.DenylistSeverity
import app.lensly.core.registry.Registry
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lumio.CborRobolectricRunner
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.RpcFailure
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.approval.ApprovalDraft
import app.lumio.market.sign.approval.ApprovalReader
import app.lumio.market.sign.approval.ApprovalSigner
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.market.sign.transaction.SiteTransactionResult
import app.lumio.market.sign.transaction.SiteTransactions
import app.lumio.market.sign.transaction.lenslyRegistry
import app.lumio.tokens.Erc20
import app.lumio.tokens.Reply
import app.lumio.tokens.ScriptedReads
import app.lumio.ui.market.SheetRequestHandler
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

/** A site's approval from its request to the bytes Lensly is shown and the answer the site gets, with an edited amount. */
@RunWith(CborRobolectricRunner::class)
class ApprovalRequestTest {
    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val key = ECKeyPair.create(BigInteger.valueOf(12345))
    private val from = Keys.toChecksumAddress(Keys.getAddress(key))
    private val usdc = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
    private val spender = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
    private val max = ContractCall.MAX_UINT256
    private val hundred = BigInteger.valueOf(100_000_000)
    private val origin = assertNotNull(SiteOrigin.of("https://app.aave.com"))
    private val registry by lazy { lenslyRegistry(RuntimeEnvironment.getApplication().assets) }

    private val reads = ScriptedReads { _, data ->
        when (data) {
            Erc20.DECIMALS -> "0x" + Reply.uint(6)
            else -> "0x" + Reply.text("USDC")
        }
    }

    private val reader by lazy { readerWith(registry) }

    private fun readerWith(
        registry: Registry,
        balance: BigInteger = BigInteger.TEN.pow(18),
        ownPendingWarning: (SiteTransaction) -> String? = { null },
    ) =
        ApprovalReader(
            reads = reads,
            registry = registry,
            prepare = { signer, account, host, call ->
                val gwei = BigInteger.TEN.pow(9)
                val tx = UnsignedTx(
                    TxType.EIP1559, BigInteger.valueOf(signer.chain.chainId), BigInteger.valueOf(7), call.to, call.value,
                    Numeric.toHexString(call.data), BigInteger.valueOf(70_000), null, gwei, gwei,
                )
                SiteTransactions.read(registry, signer.chain, account, host, 0, 1L, tx, 7L, balance)
            },
            ownPendingWarning = ownPendingWarning,
        )

    private val signer = ApprovalSigner(chain, "Demo 0", 0, 1L)

    private fun transaction(data: String, method: (JsonArray) -> SiteRequest.Signing = { SiteRequest.SignTransaction(origin, 1L, from, it) }) =
        method(Json.parseToJsonElement("""[{"from":"$from","to":"$usdc","data":"$data"}]""") as JsonArray)

    private fun read(request: SiteRequest.Signing): ApprovalDraft? = runBlocking { reader.read(request, signer) }

    private fun approve(amount: BigInteger) = assertNotNull(read(transaction(Erc20.approve(spender, amount))))

    private fun scanned(parts: List<String>): UR {
        val scanner = UrScanner()
        for (part in parts) if (scanner.result() == null) scanner.receive(part)
        return assertNotNull(scanner.result())
    }

    private fun sent(parts: List<String>): EthSignRequest = assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(scanned(parts))).request

    private fun reply(id: ByteArray, signature: ByteArray): UR = scanned(EthSignatureEncoder.encode(id, signature).take(1).toList())

    @Test
    fun theSheetsAmountIsWhatLenslyIsShownAndWhatTheSiteGetsSigned() = runBlocking {
        val draft = approve(max)
        assertEquals(max, draft.choice.amount)
        val flow = SiteSignFlow { false }
        val answer = async(start = CoroutineStart.UNDISPATCHED) {
            flow.handOff(SiteSignJob(origin, draft.request, draft::answer, sheet = { _, _ -> }))
        }
        val open = assertNotNull(flow.open)

        val asked = sent(open.parts).signData
        draft.choose(hundred)
        flow.show()

        val request = sent(open.parts)
        // Only the amount word differs: the nonce, the gas limit, the fees, the contract and the chain stay.
        fun word(amount: BigInteger) = Erc20.approve(spender, amount).takeLast(64)
        assertEquals(Numeric.toHexString(asked).replace(word(max), word(hundred)), Numeric.toHexString(request.signData))
        val call = assertIs<ContractCall.Approve>(EvmRequestParser.parsedOf(request).call)
        assertEquals(hundred, call.value)
        assertEquals(spender, call.spender)

        flow.scan()
        val signature = Sign.signMessage(request.signData, key)
        flow.reply(reply(open.requestId, signature.r + signature.s + byteArrayOf((signature.v[0] - 27).toByte())))
        val signed = assertIs<SiteAnswer.Signed>(answer.await())
        val raw = (signed.result as JsonPrimitive).content
        assertTrue(raw.startsWith("0x02"), raw)
        assertTrue(raw.contains(Erc20.approve(spender, hundred).removePrefix("0x")), raw)
    }

    @Test
    fun theApprovalRequestNamesTheSiteHostNotLumio() {
        assertEquals("app.aave.com", sent(approve(max).request.parts(ByteArray(16))).origin)
    }

    @Test
    fun anUnchangedAmountKeepsTheSitesBytes() {
        val draft = approve(max)
        val before = sent(draft.request.parts(ByteArray(16))).signData

        draft.choose(hundred)
        draft.choose(max)

        assertContentEquals(before, sent(draft.request.parts(ByteArray(16))).signData)
    }

    @Test
    fun lenslysReviewAddsNoWarningToAKnownTokensApprovalForTheAaveMarket() {
        val draft = approve(max)
        assertEquals(emptyList(), draft.choice.otherWarnings)
        draft.choose(hundred)
        assertEquals(emptyList(), draft.choice.otherWarnings)
    }

    @Test
    fun aDenylistedSpenderIsWarnedAbout() {
        val bad = DenylistEntry(party = spender, severity = DenylistSeverity.WARN, reason = "A known drainer.")
        val draft = assertNotNull(
            runBlocking { readerWith(registry.withDenylist(registry.denylistEntries() + bad)).read(transaction(Erc20.approve(spender, max)), signer) },
        )
        assertEquals(listOf("A known drainer."), draft.choice.otherWarnings)
    }

    @Test
    fun aFeeWarningOnARollupSaysThatTheTotalCanBeHigher() {
        val base = ApprovalSigner(EvmChain(8453L, "Base", "ETH", 18, testnet = false, explorerUrl = null), "Demo 0", 0, 1L)
        val request = SiteRequest.SignTransaction(
            origin, 8453L, from, Json.parseToJsonElement("""[{"from":"$from","to":"$usdc","data":"${Erc20.approve(spender, max)}"}]""") as JsonArray,
        )
        val draft = assertNotNull(runBlocking { readerWith(registry, balance = BigInteger.TEN.pow(14)).read(request, base) })
        val expected = listOf(
            "The fee can be up to 0.00007 ETH. That is 70% of your ETH balance.",
            "L1 data fee is not computable offline; total may be higher",
        )

        assertEquals(expected, draft.choice.otherWarnings.take(2))
        draft.choose(hundred)
        assertEquals(expected, draft.choice.otherWarnings.take(2))
    }

    @Test
    fun theVaultIsReadForThePendingWarningOnceAndNotWhenAnAmountIsChosen() {
        var reads = 0
        val reader = readerWith(registry, ownPendingWarning = { "Another send holds nonce 7.".also { reads++ } })
        val draft = assertNotNull(runBlocking { reader.read(transaction(Erc20.approve(spender, max)), signer) })

        draft.choose(hundred)

        assertEquals(1, reads)
        assertEquals(listOf("Another send holds nonce 7."), draft.choice.otherWarnings)
    }

    @Test
    fun aPermitKeepsTheWarningThatNamesItsSpenderAndARefusalAnswersWithItsReason() {
        fun readWith(severity: DenylistSeverity) = runBlocking {
            val bad = DenylistEntry(party = spender, severity = severity, reason = "A known drainer.")
            readerWith(registry.withDenylist(registry.denylistEntries() + bad)).read(permitRequest(max.toString()), signer)
        }

        // Lensly's warning about permits as a kind is left out, since the sheet states it.
        assertEquals(listOf("A known drainer."), assertNotNull(readWith(DenylistSeverity.WARN)).choice.otherWarnings)
        assertEquals("A known drainer.", assertFailsWith<ProviderFailure> { readWith(DenylistSeverity.BLOCK) }.message)
    }

    @Test
    fun onlyAnExactApproveToSignIsRead() {
        assertNull(read(transaction(Erc20.transfer(spender, BigInteger.TEN))), "a transfer")
        assertNull(read(transaction(Erc20.approve(spender, BigInteger.TEN) + "00")), "extra bytes")
    }

    /** #4083: an amount of 0 removes an approval, so the sheet that asks to let a contract spend is not used for it. */
    @Test
    fun anApprovalOrAPermitOfZeroIsNoApprovalSheet() {
        assertNull(read(transaction(Erc20.approve(spender, BigInteger.ZERO))), "approve(spender, 0)")
        assertNull(read(transaction(Erc20.approve(spender, BigInteger.ZERO)) { SiteRequest.SendTransaction(origin, 1L, from, it) }), "sent")
        assertNull(read(permitRequest("0")), "a permit of 0")
    }

    /** #4224: a permit of 0 is tested before its token is read, so a token read that fails never reaches the site. */
    @Test
    fun aPermitOfZeroMakesNoReadAndADaiPermitKeepsItsTokenRead() {
        var calls = 0
        val failing = object : ContractReads {
            override suspend fun call(chain: EvmChain, to: String, data: String): String {
                calls++
                throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "down")
            }
        }
        val failingReader = ApprovalReader(failing, registry, { _, _, _, _ -> error("no transaction") }, { null })
        fun readFailing(request: SiteRequest.Signing) = runBlocking { failingReader.read(request, signer) }
        assertNull(readFailing(permitRequest("0")), "an EIP-2612 permit of 0")
        assertNull(readFailing(permit2Request("0")), "a Permit2 PermitSingle of 0")
        assertEquals(0, calls, "reads made for a permit of 0")
        assertFailsWith<RpcFailure> { readFailing(daiPermitRequest()) }
        assertTrue(calls > 0, "the DAI-style permit reads its token")
    }

    private fun typedRequest(document: String) =
        SiteRequest.TypedData(origin, 1L, from, JsonArray(listOf(JsonPrimitive(from), JsonPrimitive(document))))

    private fun members(vararg pairs: String) =
        pairs.joinToString(",", "[", "]") { """{"name":"${it.substringBefore(':')}","type":"${it.substringAfter(':')}"}""" }

    private fun permit2Request(amount: String): SiteRequest.TypedData {
        val domainType = members("name:string", "chainId:uint256", "verifyingContract:address")
        return typedRequest(
            """{"types":{"EIP712Domain":$domainType,"PermitSingle":${members("details:PermitDetails", "spender:address", "sigDeadline:uint256")},""" +
                """"PermitDetails":${members("token:address", "amount:uint160", "expiration:uint48", "nonce:uint48")}},"primaryType":"PermitSingle",""" +
                """"domain":{"name":"Permit2","chainId":1,"verifyingContract":"0x000000000022D473030F116dDEE9F6B43aC78BA3"},""" +
                """"message":{"details":{"token":"$usdc","amount":"$amount","expiration":1797260520,"nonce":0},"spender":"$spender","sigDeadline":1797260520}}""",
        )
    }

    private fun daiPermitRequest(): SiteRequest.TypedData {
        val domainType = members("name:string", "version:string", "chainId:uint256", "verifyingContract:address")
        return typedRequest(
            """{"types":{"EIP712Domain":$domainType,"Permit":${members("holder:address", "spender:address", "nonce:uint256", "expiry:uint256", "allowed:bool")}},""" +
                """"primaryType":"Permit","domain":{"name":"Dai","version":"1","chainId":1,"verifyingContract":"$usdc"},""" +
                """"message":{"holder":"$from","spender":"$spender","nonce":0,"expiry":1797260520,"allowed":true}}""",
        )
    }

    @Test
    fun anApproveThatTheSiteAsksLumioToSendIsReadAsAnApproval() {
        val send = transaction(Erc20.approve(spender, max)) { SiteRequest.SendTransaction(origin, 1L, from, it) }
        val draft = assertNotNull(read(send), "an approve that the site asks Lumio to send")
        assertNotNull(draft.choice.transaction, "the transaction that the send signs")
    }

    @Test
    fun aPermitThatIsARecordedTradingKeyRequestIsLeftToTheTradingKeyRule() {
        // A domain named "dYdX Chain" makes the document a recorded request (#3876), whatever its type.
        assertNull(read(permitRequest(max.toString(), domainName = "dYdX Chain")))
    }

    private fun permitRequest(value: String, domainName: String = "USD Coin"): SiteRequest.TypedData {
        fun members(vararg pairs: String) =
            pairs.joinToString(",", "[", "]") { """{"name":"${it.substringBefore(':')}","type":"${it.substringAfter(':')}"}""" }
        val domainType = members("name:string", "version:string", "chainId:uint256", "verifyingContract:address")
        val permit = members("owner:address", "spender:address", "value:uint256", "nonce:uint256", "deadline:uint256")
        val document = """{"types":{"EIP712Domain":$domainType,"Permit":$permit},"primaryType":"Permit",""" +
            """"domain":{"name":"$domainName","version":"2","chainId":1,"verifyingContract":"$usdc"},""" +
            """"message":{"owner":"$from","spender":"$spender","value":"$value","nonce":0,"deadline":1797260520}}"""
        return SiteRequest.TypedData(origin, 1L, from, JsonArray(listOf(JsonPrimitive(from), JsonPrimitive(document))))
    }

    private fun digestOf(document: ByteArray) = assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(document)).data.digest()

    @Test
    fun aLoweredPermitIsSignedOverTheEditedDocumentOnly() = runBlocking {
        val request = permitRequest(max.toString())
        val draft = assertNotNull(read(request))
        assertEquals(emptyList(), draft.choice.otherWarnings)
        val original = sent(draft.request.parts(ByteArray(16))).signData

        draft.choose(hundred)

        val id = ByteArray(16) { 3 }
        val edited = sent(draft.request.parts(id)).signData
        assertTrue(edited.decodeToString().contains("\"value\":\"100000000\""), edited.decodeToString())
        fun signed(document: ByteArray) = Sign.signMessage(digestOf(document), key, false).let { it.r + it.s + it.v }
        val refused = runCatching { draft.request.signature(id, reply(id, signed(original))) }
        assertIs<IllegalArgumentException>(refused.exceptionOrNull())
        val signature = draft.request.signature(id, reply(id, signed(edited)))
        val result = assertIs<SiteAnswer.Signed>(draft.answer(signature)).result
        assertEquals(Numeric.toHexString(signature), (result as JsonPrimitive).content)
    }

    @Test
    fun aRequestDroppedWhileItIsReadIsNeverShown() = runBlocking {
        val flow = SiteSignFlow { false }
        val reading = CompletableDeferred<Unit>()
        val handler = SheetRequestHandler(flow) { request ->
            reading.await()
            reader.read(assertIs<SiteRequest.Signing>(request), signer)?.let { SiteSignJob(origin, it.request, it::answer, sheet = { _, _ -> }) }
        }
        val answer = async(start = CoroutineStart.UNDISPATCHED) { handler.handle(transaction(Erc20.approve(spender, max))) }

        // A new document, or the app lock, while the token and the fee are read.
        flow.drop()
        reading.complete(Unit)

        assertEquals(SiteAnswer.Rejected, answer.await())
        assertNull(flow.open)
    }
}
