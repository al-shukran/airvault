package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.airvault.core.model.FieldPath
import app.lensly.core.registry.Registry
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import org.web3j.utils.Numeric
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * FS-656 property 1 for EVM: the paths the review's decoded set is computed from, written out here by hand for each way to read calldata, each
 * transaction type and a typed message. A reading of other bytes than the signed ones is refused.
 */
class EvmDecodedPathsTest {
    private val transfer = checkNotNull(ContractCall.Transfer(SPENDER, BigInteger.TEN).encode())
    private val unread = byteArrayOf(1, 2, 3, 4, 5)
    private val approved = byteArrayOf(9, 9, 9, 9) + ByteArray(32)

    @Test
    fun eachDecodedCallNamesItsFunctionAndItsArguments() {
        val expected = mapOf(
            ContractCall.Transfer(SPENDER, BigInteger.ONE) to "function,to,value",
            ContractCall.Approve(SPENDER, BigInteger.ONE) to "function,spender,value",
            ContractCall.TransferFrom(SPENDER, TARGET, BigInteger.ONE) to "function,from,to,value",
            ContractCall.IncreaseAllowance(SPENDER, BigInteger.ONE) to "function,spender,addedValue",
            ContractCall.DecreaseAllowance(SPENDER, BigInteger.ONE) to "function,spender,subtractedValue",
            ContractCall.SetApprovalForAll(SPENDER, true) to "function,operator,approved",
            ContractCall.SafeTransferFrom(SPENDER, TARGET, BigInteger.ONE) to "function,from,to,tokenId",
        )
        for ((call, names) in expected) {
            assertEquals(names.split(',').map { "p.$it" }, callRead(call).paths("p").map { it.value }, call.signature)
        }
    }

    /** #3407: Permit2's revoke names its function and its four arguments, and its calldata is the bytes it was read from. */
    @Test
    fun permit2sRevokeNamesItsFunctionAndItsFourArguments() {
        val calldata = Numeric.hexStringToByteArray("0x87517c45" + "00".repeat(12) + "aa".repeat(20) + "00".repeat(12) + "bb".repeat(20) + "00".repeat(64))
        val read = CalldataRead.Permit2(assertNotNull(Permit2Revoke.of(PERMIT2, BigInteger.ZERO, calldata)))

        assertEquals(listOf("p.function", "p.token", "p.spender", "p.amount", "p.expiration"), read.paths("p").map { it.value })
        assertContentEquals(calldata, read.calldata)
    }

    @Test
    fun aNestedBatchNamesEveryValueOfEveryCall() {
        val inner = batch(MulticallShape.DEADLINE_BYTES_ARRAY, BigInteger.ONE, listOf(InnerCall(null, null, null, approved, null, null)))
        val calls = listOf(
            InnerCall(TARGET, true, BigInteger.ZERO, transfer, null, null),
            InnerCall(TARGET, false, BigInteger.ONE, unread, null, null),
            InnerCall(TARGET, false, BigInteger.ZERO, inner.calldata, null, null),
        )
        val outer = batch(MulticallShape.AGGREGATE3_VALUE, null, calls)
        val read = CalldataRead.Batch(
            outer,
            listOf(
                callRead(ContractCall.Transfer(SPENDER, BigInteger.TEN)),
                CalldataRead.Unread(unread),
                CalldataRead.Batch(inner, listOf(approvedRead())),
            ),
        )
        val expected = listOf("d.function") +
            (0..2).flatMap { call -> listOf("function", "target", "allowFailure", "callValue").map { "d.call[$call].$it" } } +
            listOf("d.call[0].to", "d.call[0].value", "d.call[1].selector", "d.call[1].calldata", "d.call[2].deadline") +
            listOf("function", "selector", "calldata", "arg[0]").map { "d.call[2].call[0].$it" }
        assertEquals(expected.toSet(), read.paths("d").map { it.value }.toSet())
    }

    @Test
    fun aReadingOfOtherBytesIsRefused() {
        val batch = batch(MulticallShape.BYTES_ARRAY, null, listOf(InnerCall(null, null, null, transfer, null, null)))
        assertFailsWith<IllegalArgumentException> { CalldataRead.Batch(batch, emptyList()) }
        assertFailsWith<IllegalArgumentException> { CalldataRead.Batch(batch, listOf(CalldataRead.Unread(unread))) }
        assertFailsWith<IllegalArgumentException> { EvmTxField.Data("0x" + transfer.toHex()).paths(CalldataRead.Unread(unread)) }
        assertFailsWith<IllegalArgumentException> { EvmTxField.Data("0x" + transfer.toHex()).paths(CalldataRead.Empty) }
    }

    @Test
    fun aTransactionNamesItsFieldsAndTheFeesItsTypeCarries() {
        val shared = setOf("type", "chainId", "nonce", "to", "value", "data.calldata", "gasLimit", "accessList")
        val dynamic = setOf("maxPriorityFeePerGas", "maxFeePerGas")
        for (type in TxType.entries) {
            val fees = if (type == TxType.EIP1559) dynamic else setOf("gasPrice")
            val paths = transaction(type).signedFields().flatMap { it.paths(CalldataRead.Empty) }
            assertEquals((shared + fees).map { FieldPath("evm.$it") }.toSet(), paths.toSet(), type.name)
        }
    }

    @Test
    fun aTypedMessageNamesEachValueAndEachEmptyArray() {
        val json = """{"types":{"Orders":[{"name":"items","type":"Item[]"},{"name":"none","type":"uint256[]"}],""" +
            """"Item":[{"name":"receiver","type":"address"},{"name":"tags","type":"string[]"}]},"primaryType":"Orders",""" +
            """"domain":{"name":"Shop","chainId":1},"message":{"items":[{"receiver":"$SPENDER","tags":["a","b"]},""" +
            """{"receiver":"$SPENDER","tags":[]}],"none":[]}}"""
        val typed = assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(json.toByteArray(StandardCharsets.UTF_8))).data
        val expected = listOf(
            "domain.name", "domain.chainId", "items[0].receiver", "items[0].tags[0]", "items[0].tags[1]", "items[1].receiver", "items[1].tags", "none",
        )
        assertEquals(expected.map { FieldPath("eip712.$it") }, typedPaths(typed))
    }

    /** The review's decoded set is the paths of the signed values and the chain ID, so a path the builder leaves out fails here. */
    @Test
    fun theReviewDecodesThePathOfEverySignedValue() {
        val tx = transaction(TxType.EIP1559).copy(value = BigInteger.ZERO, data = "0x" + transfer.toHex())
        val json = """{"types":{"Mail":[{"name":"text","type":"string"}]},"primaryType":"Mail","domain":{"name":"Shop"},"message":{"text":"hi"}}"""
        val signed = "type,chainId,nonce,to,value,data.function,data.to,data.value,gasLimit,maxPriorityFeePerGas,maxFeePerGas,accessList"
        assertEquals(signed.split(',').map { FieldPath("evm.$it") }.toSet(), decodedOf(DataType.TYPED_TRANSACTION, checkNotNull(tx.encode())))
        assertEquals(setOf(FieldPath("evm.message"), FieldPath("evm.chainId")), decodedOf(DataType.PERSONAL_MESSAGE, "hi".toByteArray()))
        val typed = setOf("eip712.domain.name", "eip712.text", "evm.chainId")
        assertEquals(typed.map(::FieldPath).toSet(), decodedOf(DataType.TYPED_DATA, json.toByteArray()))
    }

    private fun decodedOf(type: DataType, signData: ByteArray): Set<FieldPath> {
        val path = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
        val request = EthSignRequest(null, signData, type, 1, path, null, null, null)
        val builder = EvmReviewBuilder(Registry(networks = emptyList(), tokens = emptyList()), { calldata, params -> AbiDecoder.decode(calldata, params) })
        return assertIs<EvmReviewResult.Ok>(builder.review(EvmRequestParser.parsedOf(request), SPENDER)).review.coverage.decoded
    }

    private fun callRead(call: ContractCall) = CalldataRead.Call(assertNotNull(CheckedCall.of(call, checkNotNull(call.encode()))))

    private fun approvedRead(): CalldataRead {
        val argument = DecodedParam(WhitelistParam("amount", "uint256"), AbiValue.Word("00".repeat(32)))
        return CalldataRead.Approved(assertNotNull(CheckedArguments.of(listOf(argument), approved)))
    }

    private fun batch(shape: MulticallShape, deadline: BigInteger?, calls: List<InnerCall>): CheckedBatch =
        assertNotNull(CheckedBatch.of(Multicall(deadline, calls), checkNotNull(encodeMulticall(shape, deadline, calls))))

    private fun transaction(type: TxType): UnsignedTx {
        val dynamic = type == TxType.EIP1559
        return UnsignedTx(
            type = type,
            chainId = BigInteger.ONE,
            nonce = BigInteger.ONE,
            to = SPENDER,
            value = BigInteger.ONE,
            data = "0x",
            gasLimit = BigInteger.ONE,
            gasPrice = if (dynamic) null else BigInteger.ONE,
            maxPriorityFeePerGas = if (dynamic) BigInteger.ONE else null,
            maxFeePerGas = if (dynamic) BigInteger.ONE else null,
        )
    }

    private companion object {
        const val SPENDER = "0x1111111111111111111111111111111111111111"
        const val TARGET = "0x2222222222222222222222222222222222222222"
        const val PERMIT2 = "0x000000000022D473030F116dDEE9F6B43aC78BA3"
    }
}
