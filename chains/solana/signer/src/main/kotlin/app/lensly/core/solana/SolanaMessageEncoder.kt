package app.lensly.core.solana

import app.airvault.chains.solana.signer.COMPACT_U16_MAX
import app.airvault.chains.solana.signer.CreateForm
import app.airvault.chains.solana.signer.Fields
import app.airvault.chains.solana.signer.SYSTEM_PROGRAM
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.core.model.FieldPath
import fr.acinq.bitcoin.Base58
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes the bytes of a Solana message. [encode] frames a legacy or v0 message from its parts, with compact-u16 lengths. [data] writes the
 * data of one decoded instruction, as the message's compiled instructions carry it, from its path-tagged [segments]. Nothing here reads,
 * checks or signs: the decoder has done that, and the signer signs what [encode] returns.
 */
object SolanaMessageEncoder {
    private val NONCE_ACCOUNT_BYTES: ULong = 80UL

    /** The path of an instruction's kind tag and of the fixed bytes of its layout. */
    private val KIND = Fields.instructionKind

    /** The wire bytes of [message]: its version prefix (v0 only), its header, its keys, its blockhash, its instructions and, for v0, its lookups. */
    fun encode(message: SolanaMessage): ByteArray {
        val out = ByteArrayOutputStream()
        if (message.version == SolanaMessage.Version.V0) out.write(0x80)
        out.write(message.header.numRequiredSignatures)
        out.write(message.header.numReadonlySignedAccounts)
        out.write(message.header.numReadonlyUnsignedAccounts)
        compactU16(out, message.accountKeys.size)
        message.accountKeys.forEach { out.write(it) }
        out.write(message.recentBlockhash)
        compactU16(out, message.instructions.size)
        for (instruction in message.instructions) {
            out.write(instruction.programIdIndex)
            compactU16(out, instruction.accountIndices.size)
            instruction.accountIndices.forEach { out.write(it) }
            compactU16(out, instruction.data.size)
            out.write(instruction.data)
        }
        if (message.version == SolanaMessage.Version.V0) {
            compactU16(out, message.addressTableLookups.size)
            for (lookup in message.addressTableLookups) {
                out.write(lookup.tableKey)
                compactU16(out, lookup.writableIndexes.size)
                lookup.writableIndexes.forEach { out.write(it) }
                compactU16(out, lookup.readonlyIndexes.size)
                lookup.readonlyIndexes.forEach { out.write(it) }
            }
        }
        return out.toByteArray()
    }

    /**
     * The data of the compiled instructions [ix] stands for, in order, one entry each: a nonce setup is its create and its authorize, and
     * [SolanaInstruction.Raw] is its bytes as they are. Each entry is the bytes of its [segments], in order.
     */
    fun data(ix: SolanaInstruction): List<ByteArray> =
        segments(ix).map { parts -> parts.fold(ByteArray(0)) { bytes, (_, segment) -> bytes + segment } }

    /**
     * The data of [ix] as [data] writes it, cut into segments, each with the review field that shows the value it writes: one list per
     * compiled instruction. The `when` has no `else`, and each branch names the path of every segment it writes, so no byte of instruction
     * data is written without its path (FS-656-P1). The kind tag and the fixed bytes of the kind's exact layout are the instruction's kind.
     * The review decodes every path named here (`SolanaSignedField.Instruction`).
     */
    fun segments(ix: SolanaInstruction): List<List<Pair<FieldPath, ByteArray>>> = when (ix) {
        is SolanaInstruction.SystemTransfer -> one(KIND to u32(2), Fields.lamports to u64(ix.lamports))
        is SolanaInstruction.SystemCreateAccount ->
            one(KIND to u32(0), Fields.lamports to u64(ix.lamports), Fields.space to u64(ix.space), Fields.owner to key(ix.owner))
        is SolanaInstruction.SystemAssign -> one(KIND to u32(1), Fields.owner to key(ix.owner))
        is SolanaInstruction.AdvanceNonce -> one(KIND to u32(4))
        is SolanaInstruction.WithdrawNonce -> one(KIND to u32(5), Fields.lamports to u64(ix.lamports))
        is SolanaInstruction.AuthorizeNonce -> one(KIND to u32(7), Fields.newAuthority to key(ix.newAuthority))
        is SolanaInstruction.CreateNonceAccount -> listOf(createNonce(ix), listOf(KIND to u32(6), Fields.authority to key(ix.authority)))
        is SolanaInstruction.SetHeapSize -> one(KIND to u8(1), Fields.heapBytes to u32(ix.bytes))
        is SolanaInstruction.SetComputeUnitLimit -> one(KIND to u8(2), Fields.units to u32(ix.units))
        is SolanaInstruction.SetComputeUnitPrice -> one(KIND to u8(3), Fields.microLamports to u64(ix.microLamports))
        is SolanaInstruction.SetAccountDataLimit -> one(KIND to u8(4), Fields.dataLimitBytes to u32(ix.bytes))
        is SolanaInstruction.TokenTransfer -> one(KIND to u8(3), Fields.amount to u64(ix.amount))
        is SolanaInstruction.TokenTransferChecked ->
            one(KIND to u8(12), Fields.amount to u64(ix.amount), Fields.decimals to u8(ix.decimals))
        is SolanaInstruction.TokenApprove -> listOf(checkedOr(4, 13, ix.amount, ix.decimals))
        is SolanaInstruction.TokenBurn -> listOf(checkedOr(8, 15, ix.amount, ix.decimals))
        is SolanaInstruction.TokenSetAuthority -> one(
            KIND to u8(6),
            Fields.authorityType to u8(ix.authorityType),
            Fields.newAuthority to (ix.newAuthority?.let { u8(1) + key(it) } ?: u8(0)),
        )
        is SolanaInstruction.TokenCloseAccount -> one(KIND to u8(9))
        // The create is written in the form it was read in: no data, tag 0 or tag 1. The Create Token Account row shows which.
        is SolanaInstruction.AssociatedTokenCreate -> one(
            Fields.idempotent to when (ix.form) {
                CreateForm.BARE -> ByteArray(0)
                CreateForm.CREATE -> u8(0)
                CreateForm.IDEMPOTENT -> u8(1)
            },
        )
        is SolanaInstruction.Raw -> one(Fields.data to hexBytes(ix.dataHex))
    }

    /**
     * The create half of a nonce setup: CreateAccount, or CreateAccountWithSeed when the setup carries a seed. The space and the owner are
     * always the nonce size and the System Program, the only layout the decoder reads as a nonce setup.
     */
    private fun createNonce(ix: SolanaInstruction.CreateNonceAccount): List<Pair<FieldPath, ByteArray>> {
        val layout = KIND to u64(NONCE_ACCOUNT_BYTES) + key(SYSTEM_PROGRAM)
        val seed = ix.seed ?: return listOf(KIND to u32(0), Fields.lamports to u64(ix.lamports), layout)
        val text = seed.text.toByteArray(Charsets.UTF_8)
        return listOf(
            KIND to u32(3),
            Fields.seedBase to key(seed.base),
            Fields.seedText to u64(text.size.toULong()) + text,
            Fields.lamports to u64(ix.lamports),
            layout,
        )
    }

    /** A checked form carries its decimals after its amount; the plain form names no mint, so it has none. */
    private fun checkedOr(plain: Int, checked: Int, amount: ULong, decimals: Int?): List<Pair<FieldPath, ByteArray>> =
        if (decimals == null) {
            listOf(KIND to u8(plain), Fields.amount to u64(amount))
        } else {
            listOf(KIND to u8(checked), Fields.amount to u64(amount), Fields.decimals to u8(decimals))
        }

    /** The data of one compiled instruction, as its segments. */
    private fun one(vararg segments: Pair<FieldPath, ByteArray>): List<List<Pair<FieldPath, ByteArray>>> = listOf(segments.toList())

    /** A 32-byte key from its base58 address. */
    private fun key(address: String): ByteArray = Base58.decode(address)

    /** A 32-byte key from a static account. A lookup account's address is not in the message, so it has no key here. */
    private fun key(account: SolanaMessageAccount): ByteArray {
        require(account is SolanaMessageAccount.Static) { "a lookup account has no key in the message" }
        return Base58.decode(account.address)
    }

    private fun u8(value: Int): ByteArray = byteArrayOf(value.toByte())

    private fun u32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun u32(value: UInt): ByteArray = u32(value.toInt())

    private fun u64(value: ULong): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value.toLong()).array()

    private fun hexBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /**
     * A compact-u16 length: seven bits per byte, least significant first, with the top bit set on every byte but the last. Refuses
     * what the reader refuses, a value above [COMPACT_U16_MAX], so the encoder never writes bytes it cannot parse back.
     */
    private fun compactU16(out: ByteArrayOutputStream, value: Int) {
        require(value in 0..COMPACT_U16_MAX) { "a length of $value does not fit a compact-u16" }
        var rest = value
        while (rest >= 0x80) {
            out.write((rest and 0x7F) or 0x80)
            rest = rest ushr 7
        }
        out.write(rest)
    }
}
