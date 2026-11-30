package app.lensly.core.solana

import app.airvault.chains.solana.createWithSeed
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.chains.solana.signer.decodeInstructions
import app.airvault.chains.solana.signer.parseSolanaMessage
import app.airvault.core.model.FieldPath
import fr.acinq.bitcoin.Base58
import kotlin.test.assertEquals
import org.junit.Test

/**
 * A round trip for each of the eleven instruction kinds that no fixture covers. A test chooses the instruction's values, takes its data from
 * [SolanaMessageEncoder.data], frames it in a legacy message, encodes that, parses the bytes and decodes the instructions, and expects the
 * instruction back. It also checks the data against [SolanaTestEncoder.dataOf], which lays out the same bytes on its own. These are round
 * trips over the chosen values, not vectors from an outside source.
 */
class SolanaInstructionKindRoundTripTest {
    @Test
    fun systemCreateAccountRoundTrips() {
        val ix = SolanaInstruction.SystemCreateAccount(
            programId = acc(SYSTEM),
            funder = acc(FUNDER),
            account = acc(NEW),
            lamports = AMOUNT,
            space = SPACE,
            owner = TOKEN,
        )
        assertRoundTrip(
            ix,
            values("SystemCreateAccount", "solana.lamports" to AMOUNT, "solana.space" to SPACE, "solana.owner" to TOKEN),
            SYSTEM to listOf(FUNDER, NEW),
        )
    }

    @Test
    fun systemAssignRoundTrips() {
        val ix = SolanaInstruction.SystemAssign(programId = acc(SYSTEM), account = acc(NEW), owner = TOKEN)
        assertRoundTrip(ix, values("SystemAssign", "solana.owner" to TOKEN), SYSTEM to listOf(NEW))
    }

    @Test
    fun withdrawNonceRoundTrips() {
        val ix = SolanaInstruction.WithdrawNonce(
            programId = acc(SYSTEM),
            nonceAccount = acc(NONCE),
            to = acc(TO),
            authority = acc(AUTHORITY),
            lamports = AMOUNT,
        )
        assertRoundTrip(
            ix,
            values("WithdrawNonce", "solana.lamports" to AMOUNT),
            SYSTEM to listOf(NONCE, TO, RECENT_BLOCKHASHES, RENT, AUTHORITY),
        )
    }

    @Test
    fun authorizeNonceRoundTrips() {
        val ix = SolanaInstruction.AuthorizeNonce(
            programId = acc(SYSTEM),
            nonceAccount = acc(NONCE),
            currentAuthority = acc(AUTHORITY),
            newAuthority = acc(NEW_AUTHORITY),
        )
        assertRoundTrip(ix, values("AuthorizeNonce", "solana.newAuthority" to NEW_AUTHORITY), SYSTEM to listOf(NONCE, AUTHORITY))
    }

    @Test
    fun createNonceAccountRoundTrips() {
        // The plain setup first, then the seeded one, whose account is derived from the base and the seed.
        val plain = SolanaInstruction.CreateNonceAccount(
            programId = acc(SYSTEM),
            funder = acc(FUNDER),
            account = acc(NONCE),
            lamports = AMOUNT,
            authority = acc(AUTHORITY),
        )
        assertRoundTrip(
            plain,
            values("CreateNonceAccount", "solana.lamports" to AMOUNT, "solana.authority" to AUTHORITY),
            SYSTEM to listOf(FUNDER, NONCE),
            SYSTEM to listOf(NONCE, RECENT_BLOCKHASHES, RENT),
        )
        val seeded = SolanaInstruction.CreateNonceAccount(
            programId = acc(SYSTEM),
            funder = acc(FUNDER),
            account = acc(SEEDED_NONCE),
            lamports = AMOUNT,
            authority = acc(AUTHORITY),
            seed = SolanaInstruction.NonceSeed(base = acc(BASE), text = SEED_TEXT),
        )
        assertRoundTrip(
            seeded,
            values(
                "CreateNonceAccount",
                "solana.lamports" to AMOUNT,
                "solana.authority" to AUTHORITY,
                "solana.seedBase" to BASE,
                "solana.seedText" to SEED_TEXT,
            ),
            SYSTEM to listOf(FUNDER, SEEDED_NONCE, BASE),
            SYSTEM to listOf(SEEDED_NONCE, RECENT_BLOCKHASHES, RENT),
        )
    }

    @Test
    fun setHeapSizeRoundTrips() {
        val ix = SolanaInstruction.SetHeapSize(programId = acc(COMPUTE_BUDGET), bytes = HEAP_BYTES)
        assertRoundTrip(ix, values("SetHeapSize", "solana.heapSize" to HEAP_BYTES), COMPUTE_BUDGET to emptyList<String>())
    }

    @Test
    fun setAccountDataLimitRoundTrips() {
        val ix = SolanaInstruction.SetAccountDataLimit(programId = acc(COMPUTE_BUDGET), bytes = DATA_LIMIT_BYTES)
        assertRoundTrip(
            ix,
            values("SetAccountDataLimit", "solana.accountDataLimit" to DATA_LIMIT_BYTES),
            COMPUTE_BUDGET to emptyList<String>(),
        )
    }

    @Test
    fun tokenApproveRoundTrips() {
        val checked = SolanaInstruction.TokenApprove(
            programId = acc(TOKEN),
            source = acc(SOURCE),
            mint = acc(MINT),
            delegate = acc(DELEGATE),
            owner = acc(OWNER),
            amount = AMOUNT,
            decimals = DECIMALS,
        )
        assertRoundTrip(
            checked,
            values("TokenApprove", "solana.amount" to AMOUNT, "solana.decimals" to DECIMALS),
            TOKEN to listOf(SOURCE, MINT, DELEGATE, OWNER),
        )
        val plain = SolanaInstruction.TokenApprove(
            programId = acc(TOKEN),
            source = acc(SOURCE),
            mint = null,
            delegate = acc(DELEGATE),
            owner = acc(OWNER),
            amount = AMOUNT,
            decimals = null,
        )
        assertRoundTrip(plain, values("TokenApprove", "solana.amount" to AMOUNT), TOKEN to listOf(SOURCE, DELEGATE, OWNER))
    }

    @Test
    fun tokenBurnRoundTrips() {
        val checked = SolanaInstruction.TokenBurn(
            programId = acc(TOKEN),
            account = acc(ACCOUNT),
            mint = acc(MINT),
            authority = acc(OWNER),
            amount = AMOUNT,
            decimals = DECIMALS,
        )
        assertRoundTrip(
            checked,
            values("TokenBurn", "solana.amount" to AMOUNT, "solana.decimals" to DECIMALS),
            TOKEN to listOf(ACCOUNT, MINT, OWNER),
        )
        val plain = SolanaInstruction.TokenBurn(
            programId = acc(TOKEN),
            account = acc(ACCOUNT),
            mint = acc(MINT),
            authority = acc(OWNER),
            amount = AMOUNT,
            decimals = null,
        )
        assertRoundTrip(plain, values("TokenBurn", "solana.amount" to AMOUNT), TOKEN to listOf(ACCOUNT, MINT, OWNER))
    }

    @Test
    fun tokenSetAuthorityRoundTrips() {
        val handed = SolanaInstruction.TokenSetAuthority(
            programId = acc(TOKEN),
            account = acc(ACCOUNT),
            authorityType = AUTHORITY_TYPE,
            newAuthority = acc(NEW_AUTHORITY),
            currentAuthority = acc(OWNER),
        )
        assertRoundTrip(
            handed,
            values("TokenSetAuthority", "solana.authorityType" to AUTHORITY_TYPE, "solana.newAuthority" to NEW_AUTHORITY),
            TOKEN to listOf(ACCOUNT, OWNER),
        )
        // The test encoder names a removed authority with an empty address.
        val removed = handed.copy(newAuthority = null)
        assertRoundTrip(
            removed,
            values("TokenSetAuthority", "solana.authorityType" to AUTHORITY_TYPE, "solana.newAuthority" to ""),
            TOKEN to listOf(ACCOUNT, OWNER),
        )
    }

    @Test
    fun tokenCloseAccountRoundTrips() {
        val ix = SolanaInstruction.TokenCloseAccount(
            programId = acc(TOKEN),
            account = acc(ACCOUNT),
            destination = acc(DESTINATION),
            owner = acc(OWNER),
        )
        assertRoundTrip(ix, values("TokenCloseAccount"), TOKEN to listOf(ACCOUNT, DESTINATION, OWNER))
    }

    /**
     * Checks [ix] in two steps. Its data must match the test encoder's layout for [values], one entry per compiled instruction. Framed as
     * [steps] (each one a program and its accounts, by address), with that data, the message must decode back to [ix].
     */
    private fun assertRoundTrip(ix: SolanaInstruction, values: Map<FieldPath, Any>, vararg steps: Pair<String, List<String>>) {
        val kind = ix::class.simpleName
        val data = SolanaMessageEncoder.data(ix)
        assertEquals(
            SolanaTestEncoder.dataOf(values).map { it.toList() },
            data.map { it.toList() },
            "$kind: data differs from the test encoder",
        )
        assertEquals(steps.size, data.size, "$kind: compiled instruction count")
        assertEquals(listOf(ix), decodeFramed(steps.toList(), data), "$kind: round trip")
    }

    /** Frames the compiled instructions as a legacy message, encodes it, parses the bytes and decodes the instructions. */
    private fun decodeFramed(steps: List<Pair<String, List<String>>>, data: List<ByteArray>): List<SolanaInstruction> {
        // The fee payer is listed first; every other address appears once, in order of first use.
        val keys = (listOf(FEE_PAYER) + steps.flatMap { listOf(it.first) + it.second }).distinct()
        val message = SolanaMessage(
            version = SolanaMessage.Version.LEGACY,
            header = SolanaMessage.Header(numRequiredSignatures = 1, numReadonlySignedAccounts = 0, numReadonlyUnsignedAccounts = 0),
            accountKeys = keys.map { Base58.decode(it) },
            recentBlockhash = ByteArray(32) { 1 },
            instructions = steps.zip(data) { (program, accounts), bytes ->
                SolanaMessage.CompiledInstruction(keys.indexOf(program), accounts.map { keys.indexOf(it) }, bytes)
            },
            addressTableLookups = emptyList(),
        )
        return parseSolanaMessage(SolanaMessageEncoder.encode(message)).decodeInstructions()
    }

    private fun acc(address: String): SolanaMessageAccount = SolanaMessageAccount.Static(address)

    /** The values the test encoder reads: the kind's name under its path, then each value under its own. */
    private fun values(kind: String, vararg fields: Pair<String, Any>): Map<FieldPath, Any> =
        mapOf(FieldPath("solana.instructionKind") to kind) + fields.associate { FieldPath(it.first) to it.second }

    private companion object {
        const val SYSTEM = "11111111111111111111111111111111"
        const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"
        const val TOKEN = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        const val RECENT_BLOCKHASHES = "SysvarRecentB1ockHashes11111111111111111111"
        const val RENT = "SysvarRent111111111111111111111111111111111"

        // Amounts at or above 2^32, so that the byte order of every u64 field shows.
        const val AMOUNT = 1_234_567_890_123UL
        const val SPACE = 9_876_543_210_987UL
        const val HEAP_BYTES = 262_144u
        const val DATA_LIMIT_BYTES = 1_000_000u
        const val DECIMALS = 9
        const val AUTHORITY_TYPE = 2
        const val SEED_TEXT = "nonce-seed"

        val FEE_PAYER = key(10)
        val FUNDER = key(1)
        val NONCE = key(2)
        val NEW = key(3)
        val TO = key(4)
        val AUTHORITY = key(5)
        val NEW_AUTHORITY = key(6)
        val BASE = key(7)
        val SOURCE = key(8)
        val MINT = key(9)
        val DELEGATE = key(11)
        val OWNER = key(12)
        val ACCOUNT = key(13)
        val DESTINATION = key(14)

        /** The nonce account that a seeded setup creates: the base and the seed give its address. */
        val SEEDED_NONCE = Base58.encode(createWithSeed(Base58.decode(BASE), SEED_TEXT.toByteArray(), Base58.decode(SYSTEM)))

        /** A distinct 32-byte key for [n], as base58. */
        fun key(n: Int): String = Base58.encode(ByteArray(32) { (it * 7 + n).toByte() })
    }
}
