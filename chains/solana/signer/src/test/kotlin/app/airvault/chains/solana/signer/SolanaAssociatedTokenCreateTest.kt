package app.airvault.chains.solana.signer

import app.airvault.core.model.text
import app.lensly.core.solana.SolanaMessageEncoder
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SolanaAssociatedTokenCreateTest {
    private val associatedTokenProgram = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    private val tokenProgram = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    private val token2022Program = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    private val systemProgram = ByteArray(32)
    private val payer = ByteArray(32) { 1 }

    /**
     * A message with one associated-token create whose data is [data]. Accounts 0 to 3 are payer, account, owner and mint; accounts 4 and 5
     * are [system] and [token].
     */
    private fun message(system: ByteArray, token: ByteArray, data: ByteArray = byteArrayOf()) = SolanaMessage(
        version = SolanaMessage.Version.LEGACY,
        header = SolanaMessage.Header(1, 0, 1),
        accountKeys = listOf(
            payer,
            ByteArray(32) { 2 },
            ByteArray(32) { 3 },
            ByteArray(32) { 4 },
            system,
            token,
            Base58.decode(associatedTokenProgram),
        ),
        recentBlockhash = ByteArray(32),
        instructions = listOf(SolanaMessage.CompiledInstruction(6, listOf(0, 1, 2, 3, 4, 5), data)),
        addressTableLookups = emptyList(),
    )

    private fun decode(system: ByteArray, token: ByteArray, data: ByteArray = byteArrayOf()): SolanaInstruction =
        message(system, token, data).decodeInstructions().single()

    /** The text of the Create Token Account row that the review of a create with [data] shows. */
    private fun createRowText(data: ByteArray): String {
        val request = SolSignRequest(
            requestId = null,
            signData = SolanaMessageEncoder.encode(message(systemProgram, Base58.decode(tokenProgram), data)),
            derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
            sourceFingerprint = null,
            address = null,
            origin = null,
            signType = SolSignType.TRANSACTION,
        )
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, listOf(payer))).review.toReview()
        return review.sections.flatMap { it.rows }.single { it.label == "Create Token Account" }.value.text()
    }

    @Test
    fun aCreateThatCallsTheSystemAndTokenProgramsIsDecoded() {
        assertIs<SolanaInstruction.AssociatedTokenCreate>(decode(systemProgram, Base58.decode(tokenProgram)))
    }

    @Test
    fun aCreateForToken2022IsDecoded() {
        assertIs<SolanaInstruction.AssociatedTokenCreate>(decode(systemProgram, Base58.decode(token2022Program)))
    }

    @Test
    fun aCreateWhoseSystemProgramIsNotTheSystemProgramIsNotDecoded() {
        // The program the create calls for the account is not the System Program, so the review shows it as an unknown program.
        assertIs<SolanaInstruction.Raw>(decode(ByteArray(32) { 9 }, Base58.decode(tokenProgram)))
    }

    @Test
    fun aCreateWhoseTokenProgramIsNotATokenProgramIsNotDecoded() {
        assertIs<SolanaInstruction.Raw>(decode(systemProgram, ByteArray(32) { 9 }))
    }

    /** The Create tag 0 is kept: the create is rebuilt with it, and its row text is its own (#2197). */
    @Test
    fun aCreateWithItsTypeByteIsDecodedAndRebuiltAsItWasSent() {
        val create = assertIs<SolanaInstruction.AssociatedTokenCreate>(decode(systemProgram, Base58.decode(tokenProgram), byteArrayOf(0)))
        assertEquals(CreateForm.CREATE, create.form)
        assertContentEquals(byteArrayOf(0), SolanaMessageEncoder.data(create).single())
        assertEquals("fails if it exists (form 0)", createRowText(byteArrayOf(0)))
    }

    @Test
    fun aCreateWithNoDataIsRebuiltWithNoData() {
        val create = assertIs<SolanaInstruction.AssociatedTokenCreate>(decode(systemProgram, Base58.decode(tokenProgram), byteArrayOf()))
        assertEquals(CreateForm.BARE, create.form)
        assertContentEquals(byteArrayOf(), SolanaMessageEncoder.data(create).single())
        assertEquals("fails if it exists", createRowText(byteArrayOf()))
    }

    @Test
    fun aCreateIdempotentIsRebuiltWithItsTag() {
        val create = assertIs<SolanaInstruction.AssociatedTokenCreate>(decode(systemProgram, Base58.decode(tokenProgram), byteArrayOf(1)))
        assertEquals(CreateForm.IDEMPOTENT, create.form)
        assertTrue(create.idempotent)
        assertContentEquals(byteArrayOf(1), SolanaMessageEncoder.data(create).single())
        assertEquals("only if missing", createRowText(byteArrayOf(1)))
    }

    /**
     * Every data of up to two bytes: only no data, [0] and [1] are decoded as a create, and each decoded create is rebuilt as it was sent,
     * so no two data forms read as one instruction.
     */
    @Test
    fun aCreateWithOtherDataIsNotDecoded() {
        val datas = listOf(byteArrayOf()) + (0..255).map { byteArrayOf(it.toByte()) } +
            (0 until 65536).map { byteArrayOf((it shr 8).toByte(), it.toByte()) }
        val decoded = datas.filter { data ->
            val ix = decode(systemProgram, Base58.decode(tokenProgram), data)
            if (ix is SolanaInstruction.AssociatedTokenCreate) {
                assertContentEquals(data, SolanaMessageEncoder.data(ix).single(), "data ${data.toList()} is rebuilt as other bytes")
                true
            } else {
                assertIs<SolanaInstruction.Raw>(ix)
                false
            }
        }
        assertEquals(listOf(listOf<Byte>(), listOf<Byte>(0), listOf<Byte>(1)), decoded.map { it.toList() })
    }
}
