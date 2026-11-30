package app.airvault.chains.evm.signer

import app.lensly.core.wallet.toHex
import java.math.BigInteger
import org.web3j.utils.Numeric

/** The transactions the signing tests sign: the fixtures of [EvmSignedBytesFromRowTextTest], which the review tests share. */
internal object EvmTxFixtures {
    const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
    const val SPENDER = "0x1111111111111111111111111111111111111111"
    const val NFT = "0x2222222222222222222222222222222222222222"
    const val SENDER = "0x3333333333333333333333333333333333333333"
    val STORAGE_KEY: String = "0x" + "ab".repeat(32)
    val TEN_MILLI_ETHER: BigInteger = BigInteger.TEN.pow(16)
    val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
    val UNKNOWN_CALLDATA: ByteArray = Numeric.hexStringToByteArray("0xdeadbeef" + "01".repeat(32))

    /** Each fixture by the name [EvmSignedBytesFromRowTextTest] gives it. */
    fun all(): List<Pair<String, UnsignedTx>> = listOf(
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

    fun transaction(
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
}
