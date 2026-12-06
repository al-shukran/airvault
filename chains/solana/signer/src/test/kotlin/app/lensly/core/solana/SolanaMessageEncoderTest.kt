package app.lensly.core.solana

import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.COMPACT_U16_MAX
import app.airvault.chains.solana.signer.MalformedSolanaMessageException
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.chains.solana.signer.parseSolanaMessage
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SolanaMessageEncoderTest {
    private val system = SolanaMessageAccount.Static("11111111111111111111111111111111")
    private val blockhash = ByteArray(32) { 3 }

    private fun legacy(
        keys: List<ByteArray>,
        header: SolanaMessage.Header = SolanaMessage.Header(numRequiredSignatures = 1, numReadonlySignedAccounts = 0, numReadonlyUnsignedAccounts = 0),
    ) = SolanaMessage(
        version = SolanaMessage.Version.LEGACY,
        header = header,
        accountKeys = keys,
        recentBlockhash = blockhash,
        instructions = emptyList(),
        addressTableLookups = emptyList(),
    )

    @Test
    fun theKeyCountIsCompactU16AtEachBoundary() {
        val prefixes = mapOf(
            0 to listOf(0x00),
            127 to listOf(0x7F),
            128 to listOf(0x80, 0x01),
            16383 to listOf(0xFF, 0x7F),
            16384 to listOf(0x80, 0x80, 0x01),
            65535 to listOf(0xFF, 0xFF, 0x03),
        )
        for ((count, prefix) in prefixes) {
            val bytes = SolanaMessageEncoder.encode(legacy(List(count) { ByteArray(32) }))
            // The header is three bytes, then the key count, the keys, the blockhash, and a zero instruction count.
            assertEquals(prefix, bytes.drop(3).take(prefix.size).map { it.toInt() and 0xFF }, "the key count of $count keys")
            assertEquals(3 + prefix.size + 32 * count + 32 + 1, bytes.size, "the length with $count keys")
        }
    }

    @Test
    fun aKeyCountTheReaderRefusesIsRefusedByTheEncoderToo() {
        // 65536 keys would frame as 0x80 0x80 0x04, which parseSolanaMessage refuses as above 65535: the encoder must not write it.
        assertFailsWith<IllegalArgumentException> { SolanaMessageEncoder.encode(legacy(List(COMPACT_U16_MAX + 1) { ByteArray(32) })) }
        // The reader refuses that same prefix, so the encoder refusing it is the one bound both sides share.
        assertFailsWith<MalformedSolanaMessageException> { parseSolanaMessage(byteArrayOf(1, 0, 0, 0x80.toByte(), 0x80.toByte(), 0x04)) }
    }

    @Test
    fun theHeaderIsWrittenSignaturesThenSignedReadonlyThenUnsignedReadonly() {
        val header = SolanaMessage.Header(numRequiredSignatures = 2, numReadonlySignedAccounts = 1, numReadonlyUnsignedAccounts = 3)
        assertContentEquals(byteArrayOf(2, 1, 3, 0) + blockhash + byteArrayOf(0), SolanaMessageEncoder.encode(legacy(emptyList(), header)))
    }

    @Test
    fun aV0MessageIsWrittenInItsWireOrderWithItsVersionAndLookups() {
        val message = SolanaMessage(
            version = SolanaMessage.Version.V0,
            header = SolanaMessage.Header(numRequiredSignatures = 1, numReadonlySignedAccounts = 0, numReadonlyUnsignedAccounts = 1),
            accountKeys = listOf(ByteArray(32) { 1 }, ByteArray(32) { 2 }),
            recentBlockhash = blockhash,
            instructions = listOf(
                SolanaMessage.CompiledInstruction(programIdIndex = 1, accountIndices = listOf(0), data = byteArrayOf(2, 0)),
            ),
            addressTableLookups = listOf(
                SolanaMessage.AddressTableLookup(tableKey = ByteArray(32) { 9 }, writableIndexes = listOf(5), readonlyIndexes = emptyList()),
            ),
        )
        val expected = byteArrayOf(0x80.toByte(), 1, 0, 1, 2) + ByteArray(32) { 1 } + ByteArray(32) { 2 } + blockhash +
            byteArrayOf(1, 1, 1, 0, 2, 2, 0, 1) + ByteArray(32) { 9 } + byteArrayOf(1, 5, 0)
        assertContentEquals(expected, SolanaMessageEncoder.encode(message))
    }

    @Test
    fun aTransferIsItsIndexAndItsLamports() {
        val transfer = SolanaInstruction.SystemTransfer(programId = system, from = system, to = system, lamports = 1uL)
        assertContentEquals(byteArrayOf(2, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0), SolanaMessageEncoder.data(transfer).single())
    }

    @Test
    fun aCheckedTransferCarriesItsAmountThenItsDecimals() {
        val checked = SolanaInstruction.TokenTransferChecked(
            programId = system,
            source = system,
            mint = system,
            destination = system,
            authority = system,
            amount = 1_500_000uL,
            decimals = 6,
        )
        assertContentEquals(byteArrayOf(12, 0x60, 0xE3.toByte(), 0x16, 0, 0, 0, 0, 0, 6), SolanaMessageEncoder.data(checked).single())
    }

    @Test
    fun aNonceSetupIsItsCreateThenItsAuthorize() {
        val setup = SolanaInstruction.CreateNonceAccount(
            programId = system,
            funder = system,
            account = system,
            lamports = 1_000uL,
            authority = system,
        )
        assertEquals(listOf(52, 36), SolanaMessageEncoder.data(setup).map { it.size })
    }

    @Test
    fun aSeededNonceSetupCreatesWithItsSeedAndThenAuthorizes() {
        val setup = SolanaInstruction.CreateNonceAccount(
            programId = system,
            funder = system,
            account = system,
            lamports = 1_000uL,
            authority = system,
            seed = SolanaInstruction.NonceSeed(base = system, text = "ab"),
        )
        assertEquals(listOf(94, 36), SolanaMessageEncoder.data(setup).map { it.size })
    }

    @Test
    fun aRemovedAuthorityCarriesAZeroFlagAndNoKey() {
        val removed = SolanaInstruction.TokenSetAuthority(
            programId = system,
            account = system,
            authorityType = 1,
            newAuthority = null,
            currentAuthority = system,
        )
        assertContentEquals(byteArrayOf(6, 1, 0), SolanaMessageEncoder.data(removed).single())
    }

    @Test
    fun aRawInstructionIsItsBytesAsTheyAre() {
        val raw = SolanaInstruction.Raw(
            programId = system,
            accountIndices = emptyList(),
            accounts = emptyList(),
            dataHex = "0a0bff",
            knownProgram = false,
        )
        assertContentEquals(byteArrayOf(0x0A, 0x0B, 0xFF.toByte()), SolanaMessageEncoder.data(raw).single())
    }
}
