package app.lensly.core.solana

import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.core.model.FieldPath
import fr.acinq.bitcoin.Base58
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A test-only encoder for Solana messages. [encode] writes the wire format of a legacy or v0 message from its parts, with compact-u16
 * lengths. [rebuild] writes the bytes of a message from the values a review shows and excludes, using the data layout of each instruction
 * kind the decoder reads. Nothing here is production code: the decoder and the review never call it.
 */
internal object SolanaTestEncoder {
    /** A compiled instruction: the index of its program, the indices of its accounts, and its data. */
    class Compiled(val programIndex: Int, val accountIndices: List<Int>, val data: ByteArray)

    /** An address-table lookup: the table key, and the indexes it loads as writable accounts and as read-only accounts. */
    class Lookup(val tableKey: ByteArray, val writable: List<Int>, val readonly: List<Int>)

    private const val SYSTEM_PROGRAM = "11111111111111111111111111111111"
    private val NONCE_SIZE: ULong = 80UL
    private val KIND = FieldPath("solana.instructionKind")

    /** The wire bytes of a message: its version prefix, its header, its keys, its blockhash, its instructions and, for v0, its lookups. */
    fun encode(
        v0: Boolean,
        numRequiredSignatures: Int,
        numReadonlySigned: Int,
        numReadonlyUnsigned: Int,
        keys: List<ByteArray>,
        recentBlockhash: ByteArray,
        instructions: List<Compiled>,
        lookups: List<Lookup>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        if (v0) out.write(0x80)
        out.write(numRequiredSignatures)
        out.write(numReadonlySigned)
        out.write(numReadonlyUnsigned)
        compactU16(out, keys.size)
        keys.forEach { out.write(it) }
        out.write(recentBlockhash)
        compactU16(out, instructions.size)
        for (instruction in instructions) {
            out.write(instruction.programIndex)
            compactU16(out, instruction.accountIndices.size)
            instruction.accountIndices.forEach { out.write(it) }
            compactU16(out, instruction.data.size)
            out.write(instruction.data)
        }
        if (v0) {
            compactU16(out, lookups.size)
            for (lookup in lookups) {
                out.write(lookup.tableKey)
                compactU16(out, lookup.writable.size)
                lookup.writable.forEach { out.write(it) }
                compactU16(out, lookup.readonly.size)
                lookup.readonly.forEach { out.write(it) }
            }
        }
        return out.toByteArray()
    }

    /**
     * The bytes of a message, rebuilt from [message], its own values, and [instructions], one map of values per decoded instruction. A value
     * that the encoding needs and the maps lack fails here, with its path named.
     */
    @Suppress("UNCHECKED_CAST")
    fun rebuild(message: Map<FieldPath, Any>, instructions: List<Map<FieldPath, Any>>): ByteArray {
        val compiled = instructions.flatMap { values ->
            val programs = values.required("solana.programIndex") as List<Int>
            val indices = values.required("solana.accountIndices") as List<List<Int>>
            val data = if (values.containsKey(KIND)) dataOf(values) else listOf(hexBytes(values.required("solana.data") as String))
            programs.indices.map { Compiled(programs[it], indices[it], data[it]) }
        }
        val v0 = message.required("solana.version") as Boolean
        return encode(
            v0 = v0,
            numRequiredSignatures = message.required("solana.numRequiredSignatures") as Int,
            numReadonlySigned = message.required("solana.numReadonlySignedAccounts") as Int,
            numReadonlyUnsigned = message.required("solana.numReadonlyUnsignedAccounts") as Int,
            keys = message.required("solana.accountKeys") as List<ByteArray>,
            recentBlockhash = message.required("solana.recentBlockhash") as ByteArray,
            instructions = compiled,
            lookups = if (v0) message.required("solana.addressTableLookups") as List<Lookup> else emptyList(),
        )
    }

    /** The value a path holds, or a failure that names the path when the values lack it. */
    private fun Map<FieldPath, Any>.required(path: String): Any =
        checkNotNull(this[FieldPath(path)]) { "signed field $path is not among the reviewed fields" }

    /** The data of the compiled instructions one decoded instruction stands for: a nonce setup is two, and every other kind is one. */
    @Suppress("UNCHECKED_CAST")
    private fun dataOf(values: Map<FieldPath, Any>): List<ByteArray> {
        fun value(path: String): Any = values.required(path)
        fun optional(path: String): Any? = values[FieldPath(path)]
        fun lamports(): ULong = value("solana.lamports") as ULong
        return when (val kind = value("solana.instructionKind") as String) {
            "SystemTransfer" -> listOf(u32(2) + u64(lamports()))
            "SystemCreateAccount" -> listOf(u32(0) + u64(lamports()) + u64(value("solana.space") as ULong) + key(value("solana.owner")))
            "SystemAssign" -> listOf(u32(1) + key(value("solana.owner")))
            "AdvanceNonce" -> listOf(u32(4))
            "WithdrawNonce" -> listOf(u32(5) + u64(lamports()))
            "AuthorizeNonce" -> listOf(u32(7) + key(value("solana.newAuthority")))
            "CreateNonceAccount" -> {
                val seedText = optional("solana.seedText") as String?
                val create = if (seedText == null) {
                    u32(0) + u64(lamports()) + u64(NONCE_SIZE) + key(SYSTEM_PROGRAM)
                } else {
                    val seed = seedText.toByteArray(Charsets.UTF_8)
                    u32(3) + key(value("solana.seedBase")) + u64(seed.size.toULong()) + seed + u64(lamports()) + u64(NONCE_SIZE) +
                        key(SYSTEM_PROGRAM)
                }
                listOf(create, u32(6) + key(value("solana.authority")))
            }
            "SetHeapSize" -> listOf(u8(1) + u32(value("solana.heapSize") as UInt))
            "SetComputeUnitLimit" -> listOf(u8(2) + u32(value("solana.computeUnitLimit") as UInt))
            "SetComputeUnitPrice" -> listOf(u8(3) + u64(value("solana.computeUnitPrice") as ULong))
            "SetAccountDataLimit" -> listOf(u8(4) + u32(value("solana.accountDataLimit") as UInt))
            "TokenTransfer" -> listOf(u8(3) + u64(value("solana.amount") as ULong))
            "TokenTransferChecked" -> listOf(u8(12) + u64(value("solana.amount") as ULong) + u8(value("solana.decimals") as Int))
            "TokenApprove" -> listOf(checkedOr(4, 13, value("solana.amount") as ULong, optional("solana.decimals") as Int?))
            "TokenBurn" -> listOf(checkedOr(8, 15, value("solana.amount") as ULong, optional("solana.decimals") as Int?))
            "TokenSetAuthority" -> {
                val newAuthority = value("solana.newAuthority")
                val flagAndKey = if (newAuthority == "") u8(0) else u8(1) + key(newAuthority)
                listOf(u8(6) + u8(value("solana.authorityType") as Int) + flagAndKey)
            }
            "TokenCloseAccount" -> listOf(u8(9))
            "AssociatedTokenCreate" -> listOf(if (value("solana.idempotent") as Boolean) u8(1) else ByteArray(0))
            else -> error("no data layout for the kind $kind")
        }
    }

    /** A checked instruction carries its decimals after its amount; the plain form does not name a mint, so it has none. */
    private fun checkedOr(plain: Int, checked: Int, amount: ULong, decimals: Int?): ByteArray =
        if (decimals == null) u8(plain) + u64(amount) else u8(checked) + u64(amount) + u8(decimals)

    private fun u8(value: Int): ByteArray = byteArrayOf(value.toByte())

    private fun u32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun u32(value: UInt): ByteArray = u32(value.toInt())

    private fun u64(value: ULong): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value.toLong()).array()

    /** A 32-byte key, from an account, its base58 address, or its bytes. */
    private fun key(value: Any): ByteArray = when (value) {
        is SolanaMessageAccount.Static -> Base58.decode(value.address)
        is String -> Base58.decode(value)
        is ByteArray -> value
        else -> error("not a key: $value")
    }

    private fun hexBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /** A compact-u16 length: seven bits per byte, least significant first, with the top bit set on every byte but the last. */
    private fun compactU16(out: ByteArrayOutputStream, value: Int) {
        var rest = value
        while (rest >= 0x80) {
            out.write((rest and 0x7F) or 0x80)
            rest = rest ushr 7
        }
        out.write(rest)
    }
}
