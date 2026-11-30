package app.airvault.chains.evm.signer

import java.math.BigInteger

/**
 * One value an EVM transaction signature commits to (FS-656-P2). [UnsignedTx.signedFields] lists every one of a transaction, each kind once, and
 * [EvmSigned] builds the transaction the signer hashes from that list alone. A fee the transaction type does not carry is null.
 */
sealed interface EvmTxField {
    data class Type(val type: TxType) : EvmTxField

    data class ChainId(val chainId: BigInteger) : EvmTxField

    data class Nonce(val nonce: BigInteger) : EvmTxField

    /** The EIP-55 address the transaction is sent to, or null for contract creation. */
    data class To(val to: String?) : EvmTxField

    /** The native value in wei. */
    data class Value(val wei: BigInteger) : EvmTxField

    /** The calldata as 0x-prefixed lowercase hex, "0x" when empty. */
    data class Data(val calldata: String) : EvmTxField

    data class GasLimit(val gasLimit: BigInteger) : EvmTxField

    /** The legacy or EIP-2930 gas price in wei, or null for EIP-1559. */
    data class GasPrice(val wei: BigInteger?) : EvmTxField

    /** The EIP-1559 priority fee per gas in wei, or null for the other types. */
    data class MaxPriorityFee(val wei: BigInteger?) : EvmTxField

    /** The EIP-1559 max fee per gas in wei, or null for the other types. */
    data class MaxFee(val wei: BigInteger?) : EvmTxField

    /** The access list of an EIP-2930 or EIP-1559 transaction, empty when there is none. */
    data class AccessList(val entries: List<AccessListEntry>) : EvmTxField
}

/** Every signed value of this transaction, each kind once. */
fun UnsignedTx.signedFields(): List<EvmTxField> = listOf(
    EvmTxField.Type(type),
    EvmTxField.ChainId(chainId),
    EvmTxField.Nonce(nonce),
    EvmTxField.To(to),
    EvmTxField.Value(value),
    EvmTxField.Data(data),
    EvmTxField.GasLimit(gasLimit),
    EvmTxField.GasPrice(gasPrice),
    EvmTxField.MaxPriorityFee(maxPriorityFeePerGas),
    EvmTxField.MaxFee(maxFeePerGas),
    EvmTxField.AccessList(accessList),
)

/**
 * The transaction a signature covers, built from [fields] and nothing else: a field of each kind must be given once. A field missing or repeated is
 * refused, so no value reaches the signed bytes unless it is one of [fields].
 */
class EvmSigned(fields: List<EvmTxField>) {
    /** The transaction that [fields] describe. Its payload is what the signer hashes. */
    val tx: UnsignedTx

    init {
        require(fields.size == FIELD_KINDS && fields.distinctBy { it::class }.size == FIELD_KINDS) { INCOMPLETE }
        tx = fields.fold(PLACEHOLDER) { built, field -> built.withField(field) }
    }
}

/** The number of kinds of [EvmTxField]: a transaction has each one once. */
private const val FIELD_KINDS = 11

private const val INCOMPLETE = "The signed fields of this transaction are incomplete."

/** Stands in for the transaction before its fields are set. Each property is set by its own field, so no placeholder value is signed. */
private val PLACEHOLDER = UnsignedTx(
    type = TxType.LEGACY_EIP155,
    chainId = BigInteger.ONE,
    nonce = BigInteger.ZERO,
    to = null,
    value = BigInteger.ZERO,
    data = "0x",
    gasLimit = BigInteger.ZERO,
    gasPrice = null,
    maxPriorityFeePerGas = null,
    maxFeePerGas = null,
)

/** This transaction with the value of [field] set. Each kind sets its own property, so the `when` covers every kind. */
private fun UnsignedTx.withField(field: EvmTxField): UnsignedTx = when (field) {
    is EvmTxField.Type -> copy(type = field.type)
    is EvmTxField.ChainId -> copy(chainId = field.chainId)
    is EvmTxField.Nonce -> copy(nonce = field.nonce)
    is EvmTxField.To -> copy(to = field.to)
    is EvmTxField.Value -> copy(value = field.wei)
    is EvmTxField.Data -> copy(data = field.calldata)
    is EvmTxField.GasLimit -> copy(gasLimit = field.gasLimit)
    is EvmTxField.GasPrice -> copy(gasPrice = field.wei)
    is EvmTxField.MaxPriorityFee -> copy(maxPriorityFeePerGas = field.wei)
    is EvmTxField.MaxFee -> copy(maxFeePerGas = field.wei)
    is EvmTxField.AccessList -> copy(accessList = field.entries)
}
