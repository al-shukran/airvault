package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.Registry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.web3j.utils.Numeric

/**
 * FS-656 property 1 for EVM: the unsigned payload that gets signed is rebuilt from the fields the review accounts for (its rows and its
 * exclusions), and nothing else. The values come from the decoded transaction, the rebuild uses [UnsignedTx.encode], and a decoded call
 * is rebuilt by [ContractCall.encode] from its arguments. A call the review cannot read shows its calldata in full, so its bytes are covered
 * as they are shown.
 *
 * Covered here: native and typed transfers, the seven decoded calls and an unknown call under the Warn policy. Not covered yet: multicalls,
 * registry steps (whitelisted and protocol steps), personal messages and typed data, which need their own rebuilds.
 */
class EvmSignedBytesFromReviewTest {
    private val builder = EvmReviewBuilder(REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) }, ProxyPolicy.DEFAULT, UnknownCallPolicy.WARN)

    @Test
    fun everyCoveredTransactionIsRebuiltFromItsReviewedFields() {
        for ((name, tx) in fixtures()) {
            val parsed = parsedOf(tx)
            val review = assertIs<EvmReviewResult.Ok>(builder.review(parsed, SENDER), name).review
            val covered = review.coveredFields()
            val carried = carriedFields(tx, parsed.call)
            assertEquals(emptySet(), carried.keys - covered, "$name: signed fields that no row shows and no exclusion names")
            assertContentEquals(tx.encode(), rebuild(carried.filterKeys { it in covered }), "$name: rebuilt payload differs")
        }
    }

    /** The check has teeth: a signed field the review leaves out is named, and its payload cannot be rebuilt. */
    @Test
    fun aSignedFieldTheReviewLeavesOutIsNamedAndNotRebuilt() {
        val tx = fixtures().single { it.first == "an ERC-20 transfer" }.second
        val parsed = parsedOf(tx)
        val review = assertIs<EvmReviewResult.Ok>(builder.review(parsed, SENDER)).review
        val covered = review.coveredFields() - FieldPath("evm.data.value")
        val carried = carriedFields(tx, parsed.call)
        assertEquals(setOf(FieldPath("evm.data.value")), carried.keys - covered)
        val refused = assertFailsWith<IllegalStateException> { rebuild(carried.filterKeys { it in covered }) }
        assertTrue(refused.message.orEmpty().contains("evm.data.value"), refused.message)
    }

    /** Every path a row shows or an exclusion names. */
    private fun Review.coveredFields(): Set<FieldPath> =
        (facts + sections.flatMap { it.rows } + listOfNotNull(network.row)).mapNotNullTo(HashSet()) { it.field } + coverage.excluded.keys

    /**
     * The fields the signed payload carries, by path, with their values, read from the decoded transaction and its call. A zero or empty
     * field that the payload carries as an empty item (the data of a native transfer, an empty access list) is not carried: it holds no
     * value a row would have to show.
     */
    private fun carriedFields(tx: UnsignedTx, call: ContractCall?): Map<FieldPath, Any> = buildMap {
        put(FieldPath("evm.type"), tx.type)
        put(FieldPath("evm.chainId"), tx.chainId)
        put(FieldPath("evm.nonce"), tx.nonce)
        put(FieldPath("evm.to"), checkNotNull(tx.to) { "a contract creation is refused by the review" })
        put(FieldPath("evm.value"), tx.value)
        put(FieldPath("evm.gasLimit"), tx.gasLimit)
        when (tx.type) {
            TxType.LEGACY_EIP155, TxType.EIP2930 -> put(FieldPath("evm.gasPrice"), checkNotNull(tx.gasPrice))
            TxType.EIP1559 -> {
                put(FieldPath("evm.maxFeePerGas"), checkNotNull(tx.maxFeePerGas))
                put(FieldPath("evm.maxPriorityFeePerGas"), checkNotNull(tx.maxPriorityFeePerGas))
            }
        }
        if (tx.accessList.isNotEmpty()) put(FieldPath("evm.accessList"), tx.accessList)
        when (call) {
            null -> if (tx.data != "0x") put(FieldPath("evm.data.calldata"), Numeric.hexStringToByteArray(tx.data))
            is ContractCall.Transfer -> {
                put(FieldPath("evm.data.function"), call.signature)
                put(FieldPath("evm.data.to"), call.to)
                put(FieldPath("evm.data.value"), call.value)
            }
            is ContractCall.Approve -> {
                put(FieldPath("evm.data.function"), call.signature)
                put(FieldPath("evm.data.spender"), call.spender)
                put(FieldPath("evm.data.value"), call.value)
            }
            is ContractCall.TransferFrom -> {
                put(FieldPath("evm.data.function"), call.signature)
                put(FieldPath("evm.data.from"), call.from)
                put(FieldPath("evm.data.to"), call.to)
                put(FieldPath("evm.data.value"), call.value)
            }
            is ContractCall.IncreaseAllowance -> {
                put(FieldPath("evm.data.function"), call.signature)
                put(FieldPath("evm.data.spender"), call.spender)
                put(FieldPath("evm.data.addedValue"), call.addedValue)
            }
            is ContractCall.DecreaseAllowance -> {
                put(FieldPath("evm.data.function"), call.signature)
                put(FieldPath("evm.data.spender"), call.spender)
                put(FieldPath("evm.data.subtractedValue"), call.subtractedValue)
            }
            is ContractCall.SetApprovalForAll -> {
                put(FieldPath("evm.data.function"), call.signature)
                put(FieldPath("evm.data.operator"), call.operator)
                put(FieldPath("evm.data.approved"), call.approved)
            }
            is ContractCall.SafeTransferFrom -> {
                put(FieldPath("evm.data.function"), call.signature)
                put(FieldPath("evm.data.from"), call.from)
                put(FieldPath("evm.data.to"), call.to)
                put(FieldPath("evm.data.tokenId"), call.tokenId)
            }
        }
    }

    /**
     * The unsigned payload the values describe, encoded by [UnsignedTx.encode]. A field the payload needs and the values lack fails here,
     * with its path named.
     */
    private fun rebuild(values: Map<FieldPath, Any>): ByteArray {
        fun required(path: String): Any = checkNotNull(values[FieldPath(path)]) { "signed field $path is not among the reviewed fields" }
        val tx = UnsignedTx(
            type = required("evm.type") as TxType,
            chainId = required("evm.chainId") as BigInteger,
            nonce = required("evm.nonce") as BigInteger,
            to = required("evm.to") as String,
            value = required("evm.value") as BigInteger,
            data = dataOf(values),
            gasLimit = required("evm.gasLimit") as BigInteger,
            gasPrice = values[FieldPath("evm.gasPrice")] as BigInteger?,
            maxPriorityFeePerGas = values[FieldPath("evm.maxPriorityFeePerGas")] as BigInteger?,
            maxFeePerGas = values[FieldPath("evm.maxFeePerGas")] as BigInteger?,
            accessList = (values[FieldPath("evm.accessList")] as List<AccessListEntry>?).orEmpty(),
        )
        return checkNotNull(tx.encode()) { "the reviewed fields do not rebuild a payload" }
    }

    /** The calldata the values describe: a decoded call rebuilt from its arguments, or the calldata a call shows in full, or none. */
    private fun dataOf(values: Map<FieldPath, Any>): String {
        val signature = values[FieldPath("evm.data.function")] as String?
        if (signature != null) {
            fun address(name: String): String = checkNotNull(values[FieldPath("evm.data.$name")]) { "signed field evm.data.$name is not among the reviewed fields" } as String
            fun amount(name: String): BigInteger = checkNotNull(values[FieldPath("evm.data.$name")]) { "signed field evm.data.$name is not among the reviewed fields" } as BigInteger
            val call = when (signature) {
                "transfer(address,uint256)" -> ContractCall.Transfer(address("to"), amount("value"))
                "approve(address,uint256)" -> ContractCall.Approve(address("spender"), amount("value"))
                "transferFrom(address,address,uint256)" -> ContractCall.TransferFrom(address("from"), address("to"), amount("value"))
                "increaseAllowance(address,uint256)" -> ContractCall.IncreaseAllowance(address("spender"), amount("addedValue"))
                "decreaseAllowance(address,uint256)" -> ContractCall.DecreaseAllowance(address("spender"), amount("subtractedValue"))
                "setApprovalForAll(address,bool)" -> ContractCall.SetApprovalForAll(
                    address("operator"),
                    checkNotNull(values[FieldPath("evm.data.approved")]) as Boolean,
                )
                "safeTransferFrom(address,address,uint256)" -> ContractCall.SafeTransferFrom(address("from"), address("to"), amount("tokenId"))
                else -> error("no decoded call has the signature $signature")
            }
            return "0x" + checkNotNull(call.encode()).toHex()
        }
        val calldata = values[FieldPath("evm.data.calldata")] as ByteArray? ?: return "0x"
        return "0x" + calldata.toHex()
    }

    private fun parsedOf(tx: UnsignedTx): ParsedRequest {
        val legacy = tx.type == TxType.LEGACY_EIP155
        val request = EthSignRequest(
            requestId = null,
            signData = checkNotNull(tx.encode()),
            dataType = if (legacy) DataType.TRANSACTION else DataType.TYPED_TRANSACTION,
            chainId = tx.chainId.toLong(),
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = null,
        )
        return EvmRequestParser.parsedOf(request)
    }

    private fun fixtures(): List<Pair<String, UnsignedTx>> = listOf(
        "a legacy native transfer" to transaction(to = SPENDER, value = TEN_MILLI_ETHER),
        "an EIP-1559 native transfer" to transaction(type = TxType.EIP1559, to = SPENDER, value = TEN_MILLI_ETHER),
        "an EIP-2930 transfer with an access list" to transaction(
            type = TxType.EIP2930,
            to = SPENDER,
            accessList = listOf(AccessListEntry(SPENDER, listOf(STORAGE_KEY))),
        ),
        "an EIP-1559 transfer with an access list" to transaction(
            type = TxType.EIP1559,
            to = SPENDER,
            accessList = listOf(AccessListEntry(SPENDER, listOf(STORAGE_KEY))),
        ),
        "an ERC-20 transfer" to transaction(to = USDC, data = ContractCall.Transfer(SPENDER, BigInteger.valueOf(1_500_000)).encode()!!),
        "an unlimited approval" to transaction(to = USDC, data = ContractCall.Approve(SPENDER, MAX_UINT256).encode()!!),
        "an ERC-20 transferFrom" to transaction(to = USDC, data = ContractCall.TransferFrom(SENDER, SPENDER, BigInteger.valueOf(1_500_000)).encode()!!),
        "an increaseAllowance" to transaction(to = USDC, data = ContractCall.IncreaseAllowance(SPENDER, BigInteger.valueOf(5)).encode()!!),
        "a decreaseAllowance" to transaction(to = USDC, data = ContractCall.DecreaseAllowance(SPENDER, BigInteger.valueOf(5)).encode()!!),
        "an operator grant on an NFT" to transaction(to = NFT, data = ContractCall.SetApprovalForAll(SPENDER, true).encode()!!),
        "an NFT transfer" to transaction(to = NFT, data = ContractCall.SafeTransferFrom(SENDER, SPENDER, BigInteger.valueOf(42)).encode()!!),
        "a call the review cannot read" to transaction(to = NFT, data = UNKNOWN_CALLDATA),
    )

    private fun transaction(
        type: TxType = TxType.LEGACY_EIP155,
        to: String,
        value: BigInteger = BigInteger.ZERO,
        data: ByteArray = ByteArray(0),
        accessList: List<AccessListEntry> = emptyList(),
    ): UnsignedTx {
        val fee1559 = type == TxType.EIP1559
        return UnsignedTx(
            type = type,
            chainId = BigInteger.ONE,
            nonce = BigInteger.valueOf(7),
            to = to,
            value = value,
            data = "0x" + data.toHex(),
            gasLimit = BigInteger.valueOf(60_000),
            gasPrice = if (fee1559) null else BigInteger.valueOf(2_000_000_000),
            maxPriorityFeePerGas = if (fee1559) BigInteger.valueOf(1_000_000_000) else null,
            maxFeePerGas = if (fee1559) BigInteger.valueOf(3_000_000_000) else null,
            accessList = accessList,
        )
    }

    private companion object {
        const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
        const val SPENDER = "0x1111111111111111111111111111111111111111"
        const val NFT = "0x2222222222222222222222222222222222222222"
        const val SENDER = "0x3333333333333333333333333333333333333333"
        val STORAGE_KEY: String = "0x" + "ab".repeat(32)
        val TEN_MILLI_ETHER: BigInteger = BigInteger.TEN.pow(16)
        val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
        val UNKNOWN_CALLDATA: ByteArray = Numeric.hexStringToByteArray("0xdeadbeef" + "01".repeat(32))
        val PATH = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))

        val REGISTRY = Registry(
            networks = listOf(
                NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
            ),
            tokens = listOf(TokenEntry(1, USDC.lowercase(), "USDC", "USD Coin", 6)),
        )
    }
}
