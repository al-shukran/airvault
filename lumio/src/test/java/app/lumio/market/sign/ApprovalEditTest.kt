package app.lumio.market.sign

import app.airvault.chains.evm.signer.ContractCall
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.wallet.EvmWallet
import app.lensly.app.export.partsOf
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.ur.UrScanner
import app.lumio.data.provider.ProviderError
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSend
import app.lumio.evm.RpcFailure
import app.lumio.market.sign.approval.Approval
import app.lumio.market.sign.approval.ApprovalToken
import app.lumio.market.sign.approval.ApproveCall
import app.lumio.tokens.Erc20
import app.lumio.tokens.ScriptedReads
import app.lumio.tokens.Token
import java.math.BigInteger
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric

class ApprovalEditTest {
    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val usdcContract = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
    private val spender = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
    private val max = ContractCall.MAX_UINT256
    private val usdc = ApprovalToken.Named("USDC", 6)

    private fun data(amount: BigInteger, to: String = spender): ByteArray = Numeric.hexStringToByteArray(Erc20.approve(to, amount))

    private fun call(amount: BigInteger): ApproveCall = assertNotNull(ApproveCall.of(usdcContract, BigInteger.ZERO, data(amount)))

    private fun approval(asked: BigInteger, read: ApprovalToken = usdc): Approval = call(asked).approval(1L, read)

    private fun units(text: String): BigInteger = BigInteger(text)

    @Test
    fun onlyTheAmountWordChangesForGeneratedCallsAndAmounts() {
        val random = Random(3873)
        repeat(200) {
            val to = "0x" + random.nextBytes(20).joinToString("") { b -> "%02x".format(b.toInt() and 0xff) }
            val asked = BigInteger(1, random.nextBytes(1 + random.nextInt(32)))
            val chosen = BigInteger(1, random.nextBytes(1 + random.nextInt(32))).max(BigInteger.ONE)
            val original = data(asked, to)

            val edited = assertNotNull(ApproveCall.of(usdcContract, BigInteger.ZERO, original)).dataFor(chosen)

            assertEquals(68, edited.size)
            assertContentEquals(original.copyOfRange(0, 36), edited.copyOfRange(0, 36))
            assertEquals(chosen, BigInteger(1, edited.copyOfRange(36, 68)))
        }
    }

    @Test
    fun theRequestEncodedForLenslyHoldsTheChosenAmount() {
        val edited = call(max).dataFor(units("100000000"))
        val tx = UnsignedTx(
            TxType.EIP1559, BigInteger.ONE, BigInteger.ZERO, Keys.toChecksumAddress(usdcContract), BigInteger.ZERO, Numeric.toHexString(edited), BigInteger.valueOf(60_000),
            gasPrice = null, maxPriorityFeePerGas = BigInteger.ONE, maxFeePerGas = BigInteger.TEN,
        )
        val request = EthSignRequest(
            requestId = ByteArray(16), signData = assertNotNull(tx.encode()), dataType = DataType.TYPED_TRANSACTION, chainId = 1L,
            derivationPath = EvmWallet.pathOf(0), sourceFingerprint = 1, address = ByteArray(20), origin = EvmSend.ORIGIN,
        )
        val scanner = UrScanner()
        partsOf(EthSignRequestEncoder.encode(request)).forEach { scanner.receive(it) }
        val read = assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(assertNotNull(scanner.result()))).request

        val seen = assertIs<ContractCall.Approve>(EvmRequestParser.parsedOf(read).call)

        assertEquals(units("100000000"), seen.value)
        assertEquals(spender, seen.spender)
    }

    @Test
    fun onlyAnExactApproveWithNoCoinIsAnApproval() {
        val exact = data(BigInteger.TEN)
        assertNotNull(ApproveCall.of(usdcContract, BigInteger.ZERO, exact))
        assertNull(ApproveCall.of(null, BigInteger.ZERO, exact), "no target")
        assertNull(ApproveCall.of("0x12", BigInteger.ZERO, exact), "no address")
        assertNull(ApproveCall.of(usdcContract, BigInteger.ONE, exact), "a coin too")
        assertNull(ApproveCall.of(usdcContract, BigInteger.ZERO, exact + 0), "extra bytes")
        assertNull(ApproveCall.of(usdcContract, BigInteger.ZERO, exact.copyOf(67)), "a byte short")
        assertNull(ApproveCall.of(usdcContract, BigInteger.ZERO, exact.copyOf().also { it[4] = 1 }), "a dirty address word")
        assertNull(ApproveCall.of(usdcContract, BigInteger.ZERO, Numeric.hexStringToByteArray(Erc20.transfer(spender, BigInteger.TEN))), "a transfer")
    }

    @Test
    fun anAmountTheWordDoesNotHoldOrThatIsNotAboveZeroIsNotWritten() {
        val call = call(BigInteger.TEN)
        assertFailsWith<IllegalArgumentException> { call.dataFor(BigInteger.ZERO) }
        assertFailsWith<IllegalArgumentException> { call.dataFor(max + BigInteger.ONE) }
        assertContentEquals(data(max), call.dataFor(max))
        // The site's own number is kept as it is, zero included.
        assertContentEquals(data(BigInteger.ZERO), call(BigInteger.ZERO).dataFor(BigInteger.ZERO))
    }

    @Test
    fun doneIsOffForEmptyZeroTooManyDecimalsAndAnAmountThatDoesNotFit() {
        val approval = approval(max)
        for (bad in listOf("", "0", "0.000000", "-1", "1e3", "abc", "1.0000001")) assertNull(approval.amountOf(bad), bad)
        assertEquals(units("100000000"), approval.amountOf("100"))
        assertEquals(units("100500000"), approval.amountOf(" 100.5 "))
        assertNull(approval(max, ApprovalToken.BaseUnits).amountOf("1.5"))
        assertEquals(BigInteger.valueOf(15), approval(max, ApprovalToken.BaseUnits).amountOf("15"))
    }

    @Test
    fun unlimitedKeepsTheSitesOwnNumberWhenItAskedForUnlimited() {
        val most160 = BigInteger.ONE.shiftLeft(160) - BigInteger.ONE
        assertEquals(most160, approval(most160).unlimitedAmount)
        assertEquals(max, approval(BigInteger.TEN).unlimitedAmount)
        assertTrue(approval(max).editable)
    }

    @Test
    fun theWarningFollowsTheAmount() {
        val asked = approval(max)
        val hundred = units("100000000")
        assertEquals("Let a Contract Spend Your USDC?", asked.title)
        assertEquals("Unlimited. This spender can move all your USDC, now and later.", asked.warning(asked.asked))
        assertNull(asked.askedWarning("app.aave.com", asked.asked))
        assertEquals("100 USDC", asked.amountText(hundred))
        assertEquals("This spender can move up to 100 USDC, now and later.", asked.warning(hundred))
        assertEquals(
            "app.aave.com asked for Unlimited. With a lower amount, the next step on the site can fail.",
            asked.askedWarning("app.aave.com", hundred),
        )
        val number = approval(units("2000000000"))
        assertEquals(
            "app.aave.com asked for 2,000 USDC. With a lower amount, the next step on the site can fail.",
            number.askedWarning("app.aave.com", hundred),
        )
        assertNull(number.askedWarning("app.aave.com", units("2000000000")))
        assertEquals("app.aave.com asked for 2,000 USDC.", number.askedWarning("app.aave.com", units("3000000000")), "more than asked")
        assertEquals("app.aave.com asked for 2,000 USDC.", number.askedWarning("app.aave.com", max), "unlimited")
        assertNull(asked.askedWarning("app.aave.com", BigInteger.ONE.shiftLeft(160)), "still unlimited")
        val most160 = BigInteger.ONE.shiftLeft(160) - BigInteger.ONE
        assertNull(approval(most160).askedWarning("app.aave.com", max), "both unlimited")
    }

    @Test
    fun aTokenLumioCannotReadIsShownInBaseUnitsAndSaysSo() {
        val approval = approval(max, ApprovalToken.BaseUnits)
        assertEquals("Lumio could not read this token, so amounts are in base units.", approval.note)
        assertNull(approval(max).note)
        assertEquals("Let a Contract Spend Your Token?", approval.title)
        assertEquals("1,000 base units", approval.amountText(BigInteger.valueOf(1000)))
        assertEquals("This spender can move up to 1,000 base units of this token, now and later.", approval.warning(BigInteger.valueOf(1000)))
        assertEquals("Unlimited. This spender can move all your balance of this token, now and later.", approval.warning(max))
        assertEquals("0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48", approval.tokenValue(emptyList()))
    }

    @Test
    fun aTokenTheBundledListDoesNotHoldIsMarked() {
        val bundled = listOf(Token(1L, usdcContract, "USDC", "USD Coin", 6))
        assertEquals("USDC", approval(max).tokenValue(bundled))
        assertTrue(approval(max).tokenValue(emptyList()).endsWith("custom token, not verified"))
        assertTrue(approval(max).tokenValue(bundled.map { it.copy(chainId = 10L) }).endsWith("custom token, not verified"))
        assertEquals("0x87870Bca3F3fD6335C3F4ce8392D69350B4fA4E2", approval(max).spender)
    }

    @Test
    fun aPermitsUseByIsShownOrSaidToBeWithoutLimit() {
        fun useBy(second: BigInteger?) = Approval(1L, usdc, usdcContract, spender, max, max, permit = true, useBy = second).useByText(ZoneOffset.UTC)
        assertEquals("14 Dec 2026, 15:02", useBy(BigInteger.valueOf(1_797_260_520)))
        assertEquals("No time limit", useBy(null))
        assertEquals("No time limit", useBy(max))
    }

    // The token's own answers.

    private val word = { n: Long -> "0x" + "%064x".format(n) }
    private val symbolReply = "0x" + "%064x".format(32) + "%064x".format(4) + "55534443".padEnd(64, '0')

    private fun revert(): Nothing =
        throw RpcFailure(RpcFailure.Reason.ERROR, "execution reverted", ProviderError.JsonRpcError("execution reverted", 3))

    private fun contract(erc721: (() -> String)? = null, owner: (() -> String)? = null, decimals: (() -> String)? = null) = ScriptedReads { _, data ->
        when {
            data == Erc20.DECIMALS -> decimals?.invoke() ?: revert()
            data == Erc20.SYMBOL -> symbolReply
            data == Erc20.NAME -> symbolReply
            data.startsWith("0x01ffc9a7") -> erc721?.invoke() ?: revert()
            data.startsWith("0x6352211e") -> owner?.invoke() ?: revert()
            else -> revert()
        }
    }

    private fun read(reads: ScriptedReads, number: Long = 7) = runBlocking { ApprovalToken.ofApprove(reads, chain, usdcContract, BigInteger.valueOf(number)) }

    @Test
    fun theTokensDecimalsAndSymbolAreReadFromItsContract() {
        val reads = contract(decimals = { word(6) })
        assertEquals(usdc, read(reads))
        assertFalse(reads.calls.any { it.second.startsWith("0x01ffc9a7") || it.second.startsWith("0x6352211e") })
    }

    @Test
    fun aContractThatGivesNoDecimalsIsNoShownTokenAndIsNotEdited() {
        assertNull(read(contract()), "ownerOf reverts, no decimals, no ERC-165")
        assertNull(read(contract(erc721 = { word(0) }, owner = { "0x" })))
        assertNull(read(contract(erc721 = { "0x" })))
    }

    @Test
    fun aContractWithZeroDecimalsIsAskedWhetherItIsAnNft() {
        val zero = { word(0) }
        assertNull(read(contract(erc721 = { word(1) }, decimals = zero)), "ERC-721 by ERC-165")
        assertNull(read(contract(owner = { word(0xabc) }, decimals = zero)), "ownerOf answers")
        // A 0-decimal ERC-20 keeps its approval sheet.
        assertEquals(ApprovalToken.Named("USDC", 0), read(contract(decimals = zero)))
        assertEquals(ApprovalToken.Named("USDC", 0), read(contract(erc721 = { word(0) }, owner = { "0x" }, decimals = zero)))
        assertFailsWith<RpcFailure> { read(contract(erc721 = { throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "down") }, decimals = zero)) }
    }

    @Test
    fun anNftApprovalIsNoSpendingApproval() {
        assertNull(read(contract(erc721 = { word(1) })), "ERC-721 by ERC-165")
        val old = contract(owner = { word(0xabc) })
        assertNull(read(old, number = 7), "ownerOf answers")
        assertEquals("0x6352211e" + "%064x".format(7), old.calls.last().second)
        // A permit's layout names an amount, so its token is not asked.
        assertEquals(ApprovalToken.BaseUnits, runBlocking { ApprovalToken.ofPermit(contract(erc721 = { word(1) }), chain, usdcContract) })
    }

    @Test
    fun anHttpOrUnreadableAnswerIsNoRevert() {
        fun rejected(): Nothing = throw RpcFailure(RpcFailure.Reason.ERROR, "rejected", ProviderError.Fatal("The provider rejected the request."))
        fun unreadable(): Nothing = throw RpcFailure(RpcFailure.Reason.ERROR, "unreadable", ProviderError.Unreadable("The endpoint sent no result."))
        fun noBlock(): Nothing = throw RpcFailure(RpcFailure.Reason.ERROR, "no block", ProviderError.JsonRpcError("missing trie node", -32000))
        for (failed in listOf(::rejected, ::unreadable, ::noBlock)) {
            assertFailsWith<RpcFailure> { read(contract(decimals = failed)) }
            assertFailsWith<RpcFailure> { read(contract(erc721 = failed)) }
            assertFailsWith<RpcFailure> { read(contract(owner = failed)) }
            assertFailsWith<RpcFailure> { runBlocking { ApprovalToken.ofPermit(contract(decimals = failed), chain, usdcContract) } }
        }
    }

    @Test
    fun aFailedEndpointIsNeverTakenForAFactAboutTheContract() {
        fun unreachable(): Nothing = throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.")
        assertFailsWith<RpcFailure> { read(contract(decimals = ::unreachable)) }
        assertFailsWith<RpcFailure> { read(contract(erc721 = ::unreachable)) }
        assertFailsWith<RpcFailure> { read(contract(owner = ::unreachable)) }
        assertFailsWith<RpcFailure> { runBlocking { ApprovalToken.ofPermit(contract(decimals = ::unreachable), chain, usdcContract) } }
    }
}
