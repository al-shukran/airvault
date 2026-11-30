package app.lensly.core.solana

import app.airvault.chains.solana.signer.SYSTEM_PROGRAM
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import fr.acinq.bitcoin.Base58
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes the bytes of a Solana message. [encode] frames a legacy or v0 message from its parts, with compact-u16 lengths. [data] writes the
 * data of one decoded instruction, as the message's compiled instructions carry it. Nothing here reads, checks or signs: the decoder has done
 * that, and the signer signs what [encode] returns.
 */
object SolanaMessageEncoder {
    private val NONCE_ACCOUNT_BYTES: ULong = 80UL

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
     * [SolanaInstruction.Raw] is its bytes as they are.
     */
    fun data(ix: SolanaInstruction): List<ByteArray> = when (ix) {
        is SolanaInstruction.SystemTransfer -> listOf(u32(2) + u64(ix.lamports))
        is SolanaInstruction.SystemCreateAccount -> listOf(u32(0) + u64(ix.lamports) + u64(ix.space) + key(ix.owner))
        is SolanaInstruction.SystemAssign -> listOf(u32(1) + key(ix.owner))
        is SolanaInstruction.AdvanceNonce -> listOf(u32(4))
        is SolanaInstruction.WithdrawNonce -> listOf(u32(5) + u64(ix.lamports))
        is SolanaInstruction.AuthorizeNonce -> listOf(u32(7) + key(ix.newAuthority))
        is SolanaInstruction.CreateNonceAccount -> listOf(createNonce(ix), u32(6) + key(ix.authority))
        is SolanaInstruction.SetHeapSize -> listOf(u8(1) + u32(ix.bytes))
        is SolanaInstruction.SetComputeUnitLimit -> listOf(u8(2) + u32(ix.units))
        is SolanaInstruction.SetComputeUnitPrice -> listOf(u8(3) + u64(ix.microLamports))
        is SolanaInstruction.SetAccountDataLimit -> listOf(u8(4) + u32(ix.bytes))
        is SolanaInstruction.TokenTransfer -> listOf(u8(3) + u64(ix.amount))
        is SolanaInstruction.TokenTransferChecked -> listOf(u8(12) + u64(ix.amount) + u8(ix.decimals))
        is SolanaInstruction.TokenApprove -> listOf(checkedOr(4, 13, ix.amount, ix.decimals))
        is SolanaInstruction.TokenBurn -> listOf(checkedOr(8, 15, ix.amount, ix.decimals))
        is SolanaInstruction.TokenSetAuthority ->
            listOf(u8(6) + u8(ix.authorityType) + (ix.newAuthority?.let { u8(1) + key(it) } ?: u8(0)))
        is SolanaInstruction.TokenCloseAccount -> listOf(u8(9))
        is SolanaInstruction.AssociatedTokenCreate -> listOf(if (ix.idempotent) u8(1) else ByteArray(0))
        is SolanaInstruction.Raw -> listOf(hexBytes(ix.dataHex))
    }

    /** The create half of a nonce setup: CreateAccount, or CreateAccountWithSeed when the setup carries a seed. */
    private fun createNonce(ix: SolanaInstruction.CreateNonceAccount): ByteArray {
        val seed = ix.seed ?: return u32(0) + u64(ix.lamports) + u64(NONCE_ACCOUNT_BYTES) + key(SYSTEM_PROGRAM)
        val text = seed.text.toByteArray(Charsets.UTF_8)
        return u32(3) + key(seed.base) + u64(text.size.toULong()) + text + u64(ix.lamports) + u64(NONCE_ACCOUNT_BYTES) +
            key(SYSTEM_PROGRAM)
    }

    /** A checked form carries its decimals after its amount; the plain form names no mint, so it has none. */
    private fun checkedOr(plain: Int, checked: Int, amount: ULong, decimals: Int?): ByteArray =
        if (decimals == null) u8(plain) + u64(amount) else u8(checked) + u64(amount) + u8(decimals)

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
