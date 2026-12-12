package app.lensly.core.solana

import app.airvault.chains.solana.createWithSeed
import app.airvault.chains.solana.signer.SolCluster
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.chains.solana.signer.SolanaDecoded
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestParser
import app.airvault.chains.solana.signer.SolanaSigner
import app.airvault.chains.solana.signer.SolanaSigned
import app.airvault.chains.solana.signer.SolanaSignedField
import app.airvault.chains.solana.signer.signedFields
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.Coverage
import app.airvault.core.model.FieldPath
import app.airvault.core.model.text
import app.airvault.core.model.unaccounted
import app.airvault.core.signer.ParseOutcome
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.Test

/**
 * Pins what the Solana review shows and covers today, before the review is rebuilt from the signed fields (#656, T8b-2a). Every case is
 * reviewed and written as text: its refusal, or its rows, facts, warnings and coverage. The coverage sets are sorted, because their order is
 * not part of the contract. The test fails when any of that text changes and names the first line that differs.
 *
 * To regenerate the snapshot after an intended change, run the test once. It writes the actual text to `build/solana-review-snapshot.txt`
 * (in the shared module directory) and fails. Review that file, copy it over `src/test/resources/vectors/solana/review-snapshot.txt`, and
 * run the test again.
 */
class SolanaReviewSnapshotTest {
    @Test
    fun everyCaseReviewsAsTheSnapshotSays() {
        val actual = cases().joinToString("") { (name, request) -> render(name, request) }
        val expected = SolanaReviewSnapshotTest::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().decodeToString() }
        if (expected == actual) return
        File("build/solana-review-snapshot.txt").apply {
            parentFile.mkdirs()
            writeText(actual)
        }
        assertNotNull(expected, "no snapshot: actual written to build/solana-review-snapshot.txt")
        fail(firstDifference(expected, actual))
    }

    /** The zero-instructions transaction stays reviewed as a transaction with no instructions: it signs its keys and its blockhash. */
    @Test
    fun aTransactionWithNoInstructionsIsReviewedAsSuch() {
        val request = cases().single { it.first == "zero-instructions" }.second
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))).review.toReview()
        assertEquals("Signs a transaction with 0 instructions.", review.summary.text())
        assertEquals("0", review.facts.single { it.label == "Instructions" }.value.text())
    }

    /** Each accepted transaction holds one field per signed value: its header, keys and blockhash, each decoded instruction and each lookup. */
    @Test
    fun signedFieldsHoldNoFactValue() {
        for ((name, request) in cases()) {
            if (request.signType != SolSignType.TRANSACTION) continue
            val outcome = SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))
            val review = (outcome as? SolanaRequestCheck.Result.Ok)?.review ?: continue
            val expected: Map<String, Int> = buildMap {
                for (kind in listOf("Version", "RequiredSignatures", "ReadonlySigned", "ReadonlyUnsigned", "AccountKeys", "RecentBlockhash")) {
                    put(kind, 1)
                }
                if (review.instructions.isNotEmpty()) put("Instruction", review.instructions.size)
                val lookups = review.message!!.addressTableLookups.size
                if (lookups > 0) put("Lookup", lookups)
            }
            assertEquals(expected, review.signedFields().groupingBy { it::class.simpleName!! }.eachCount(), name)
        }
    }

    /** A nonce setup is one decoded instruction that stands for two compiled instructions: one field, one row, and a count of two. */
    @Test
    fun aNonceSetupIsOneInstructionFieldOverTwoCompiledInstructions() {
        val request = cases().single { it.first == "create-nonce-plain" }.second
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))).review
        val field = review.signedFields().filterIsInstance<SolanaSignedField.Instruction>().single()
        assertEquals(2, field.programIndex.size)
        assertEquals(2, field.accountIndices.size)
        assertIs<SolanaInstruction.CreateNonceAccount>(field.decoded)
        val reviewed = review.toReview()
        assertEquals("2", reviewed.facts.single { it.label == "Instructions" }.value.text())
        assertEquals(1, reviewed.sections.single().rows.count { it.label == "Create a Nonce Account" })
    }

    /** A transaction with no instructions signs its keys and its blockhash: no instruction field, nothing unaccounted, the same bytes. */
    @Test
    fun aTransactionWithNoInstructionsIsReviewedAndSignsItsKeysAndBlockhash() {
        val request = cases().single { it.first == "zero-instructions" }.second
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))).review
        val reviewed = review.toReview()
        assertEquals("Signs a transaction with 0 instructions.", reviewed.summary.text())
        assertEquals("0", reviewed.facts.single { it.label == "Instructions" }.value.text())
        assertTrue(review.signedFields().none { it is SolanaSignedField.Instruction })
        assertTrue(reviewed.unaccounted().isEmpty(), reviewed.unaccounted().toString())
        assertContentEquals(request.signData, SolanaSigned(review.signedFields()).bytes)
    }

    /** The v0 transaction with one lookup table: its lookup is a signed field, and SolanaSigned rebuilds its exact bytes from the review. */
    @Test
    fun aV0LookupTransactionIsSignedAsItsReviewedFields() {
        val request = cases().single { it.first == "v0-lookup-raw" }.second
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))).review
        assertEquals(1, review.signedFields().filterIsInstance<SolanaSignedField.Lookup>().size)
        assertContentEquals(request.signData, SolanaSigned(review.signedFields()).bytes)
    }

    /** The Base Fee row shows the fee, so it is not the row of the header's required-signature count, which the review excludes (#2219). */
    @Test
    fun theBaseFeeRowIsNotTheRowOfTheSignatureCount() {
        val count = FieldPath("solana.numRequiredSignatures")
        var checkedCount = 0
        for ((name, request) in cases()) {
            if (request.signType != SolSignType.TRANSACTION) continue
            val outcome = SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))
            val review = (outcome as? SolanaRequestCheck.Result.Ok)?.review?.toReview() ?: continue
            val baseFee = review.facts.single { it.label == "Base Fee" }
            assertTrue(baseFee.field != count, "$name: the Base Fee row is the row of the signature count")
            assertTrue((review.facts + review.sections.flatMap { it.rows }).none { it.field == count }, "$name: a row shows the signature count")
            assertTrue(count in review.coverage.excluded, "$name: the signature count is not excluded")
            checkedCount++
        }
        assertTrue(checkedCount > 0, "no transaction case was reviewed")
    }

    /**
     * The Base Fee, Priority Fee and Max Fee rows show fees the review computes, so none of them is the row of a signed field (#2219). The
     * compute unit price is shown only by its Compute Price row: a review without that row leaves the price unaccounted.
     */
    @Test
    fun theFeeRowsAreNotTheRowsOfSignedFields() {
        val price = FieldPath("solana.computeUnitPrice")
        var priced = 0
        for ((name, request) in cases()) {
            if (request.signType != SolSignType.TRANSACTION) continue
            val outcome = SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))
            val review = (outcome as? SolanaRequestCheck.Result.Ok)?.review?.toReview() ?: continue
            for (label in listOf("Base Fee", "Priority Fee", "Max Fee")) {
                val row = review.facts.single { it.label == label }
                assertTrue(row.field !in review.coverage.decoded, "$name: the $label row is the row of the signed field ${row.field}")
            }
            if (price !in review.coverage.decoded) continue
            val withoutPriceRow = review.copy(sections = review.sections.map { s -> s.copy(rows = s.rows.filter { it.label != "Compute Price" }) })
            assertTrue(price in withoutPriceRow.unaccounted(), "$name: the compute unit price counts as shown without its Compute Price row")
            priced++
        }
        assertTrue(priced > 0, "no case sets a compute unit price")
    }

    /** Every case the check reviews decodes as Ok: the request-only rules that the signer's decode runs refuse none of them (#2250). */
    @Test
    fun decodeAcceptsEveryReviewedFixture() {
        val reviewed = cases().filter { (_, request) -> SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER))) is SolanaRequestCheck.Result.Ok }
        assertTrue(reviewed.size > 30, "reviewed cases: ${reviewed.size}")
        for ((name, request) in reviewed) {
            val parsed = assertIs<ParseOutcome.Parsed>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, cbor(request), ParserLimits()), name)
            assertIs<SolanaDecoded.Ok>(SolanaSigner().decode(parsed.request), name)
        }
    }

    /**
     * The sol-sign-request bytes of [request], with its keys in ascending order as every producer writes them. A case without a requestId gets
     * one, as every wallet sends one and the signer refuses a request without it.
     */
    private fun cbor(request: SolSignRequest): ByteArray {
        val components = request.derivationPath.flatMap { listOf(Cbor.Uint(it.index.toLong()), Cbor.Bool(it.hardened)) }
        val fields = buildList {
            add(Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(request.requestId ?: ByteArray(16) { 0x11 })))
            add(Cbor.Uint(2L) to Cbor.Bytes(request.signData))
            add(Cbor.Uint(3L) to Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components)))))
            request.address?.let { add(Cbor.Uint(4L) to Cbor.Bytes(it)) }
            request.origin?.let { add(Cbor.Uint(5L) to Cbor.Text(it)) }
            add(Cbor.Uint(6L) to Cbor.Uint(request.signType.wire.toLong()))
            request.cluster?.let { add(Cbor.Uint(7L) to Cbor.Text(it.wire)) }
        }
        return Cbor.encode(Cbor.Dict(fields))
    }

    /** The text of one case: its refusal, or its review with the coverage sets sorted. */
    private fun render(name: String, request: SolSignRequest): String =
        when (val outcome = SolanaRequestCheck.check(request, listOf(Base58.decode(SolanaVectors.PAYER)))) {
            is SolanaRequestCheck.Result.Refused -> "== $name\nrefused ${outcome.reason}\n"
            is SolanaRequestCheck.Result.Ok -> {
                val review = outcome.review.toReview()
                val decoded = review.coverage.decoded.map { it.value }.sorted().joinToString(",")
                val excluded = review.coverage.excluded.entries.sortedBy { it.key.value }.joinToString(" | ") { "${it.key.value}=${it.value}" }
                "== $name\n${review.copy(coverage = Coverage(emptySet(), emptyMap()))}\ndecoded $decoded\nexcluded $excluded\n"
            }
        }

    /**
     * Every case in the order the snapshot records them: 16 vectors, 4 built messages, 15 instruction kinds, the tag-0 form of an Associated
     * Token Account create and 1 off-chain message.
     */
    internal fun cases(): List<Pair<String, SolSignRequest>> = buildList {
        for (name in SolanaVectors.WELL_FORMED + NONCE_VECTORS) add(name to request(SolanaVectors[name]))

        add("zero-instructions" to request(transaction(LEGACY, SolanaMessage.Header(1, 0, 1), listOf(SolanaVectors.PAYER, SolanaVectors.RECIPIENT), emptyList())))
        val transfer = SolanaMessageEncoder.data(
            SolanaInstruction.SystemTransfer(acc(SolanaVectors.SYSTEM), acc(SolanaVectors.PAYER), acc(SolanaVectors.RECIPIENT), 1_000_000UL),
        ).single()
        add(
            "other-signer-origin" to request(
                transaction(
                    LEGACY,
                    SolanaMessage.Header(2, 0, 1),
                    listOf(SolanaVectors.PAYER, SolanaVectors.OWNER, SolanaVectors.RECIPIENT, SolanaVectors.SYSTEM),
                    listOf(SolanaMessage.CompiledInstruction(3, listOf(0, 2), transfer)),
                ),
                origin = "example.com",
                cluster = SolCluster.MAINNET_BETA,
            ),
        )
        add(
            "raw-no-accounts" to request(
                transaction(LEGACY, SolanaMessage.Header(1, 0, 1), listOf(SolanaVectors.PAYER, SolanaVectors.UNKNOWN), listOf(SolanaMessage.CompiledInstruction(1, emptyList(), byteArrayOf(9)))),
            ),
        )
        add(
            "v0-lookup-raw" to request(
                transaction(
                    V0,
                    SolanaMessage.Header(1, 0, 1),
                    listOf(SolanaVectors.PAYER, SolanaVectors.UNKNOWN),
                    listOf(SolanaMessage.CompiledInstruction(1, listOf(2), byteArrayOf(1, 2, 3))),
                    listOf(SolanaMessage.AddressTableLookup(Base58.decode(SolanaVectors.TABLE), listOf(5), listOf(7))),
                ),
            ),
        )

        add(
            kindCase(
                "system-create-account",
                SolanaInstruction.SystemCreateAccount(programId = acc(SYSTEM), funder = acc(FUNDER), account = acc(NEW), lamports = AMOUNT, space = SPACE, owner = TOKEN),
                SYSTEM to listOf(FUNDER, NEW),
            ),
        )
        add(kindCase("system-assign", SolanaInstruction.SystemAssign(programId = acc(SYSTEM), account = acc(NEW), owner = TOKEN), SYSTEM to listOf(NEW)))
        add(
            kindCase(
                "withdraw-nonce",
                SolanaInstruction.WithdrawNonce(programId = acc(SYSTEM), nonceAccount = acc(NONCE), to = acc(TO), authority = acc(AUTHORITY), lamports = AMOUNT),
                SYSTEM to listOf(NONCE, TO, RECENT_BLOCKHASHES, RENT, AUTHORITY),
            ),
        )
        add(
            kindCase(
                "authorize-nonce",
                SolanaInstruction.AuthorizeNonce(programId = acc(SYSTEM), nonceAccount = acc(NONCE), currentAuthority = acc(AUTHORITY), newAuthority = acc(NEW_AUTHORITY)),
                SYSTEM to listOf(NONCE, AUTHORITY),
            ),
        )
        add(
            kindCase(
                "create-nonce-plain",
                SolanaInstruction.CreateNonceAccount(programId = acc(SYSTEM), funder = acc(FUNDER), account = acc(NONCE), lamports = AMOUNT, authority = acc(AUTHORITY)),
                SYSTEM to listOf(FUNDER, NONCE),
                SYSTEM to listOf(NONCE, RECENT_BLOCKHASHES, RENT),
            ),
        )
        add(
            kindCase(
                "create-nonce-seeded",
                SolanaInstruction.CreateNonceAccount(
                    programId = acc(SYSTEM),
                    funder = acc(FUNDER),
                    account = acc(SEEDED_NONCE),
                    lamports = AMOUNT,
                    authority = acc(AUTHORITY),
                    seed = SolanaInstruction.NonceSeed(base = acc(BASE), text = SEED_TEXT),
                ),
                SYSTEM to listOf(FUNDER, SEEDED_NONCE, BASE),
                SYSTEM to listOf(SEEDED_NONCE, RECENT_BLOCKHASHES, RENT),
            ),
        )
        add(kindCase("set-heap-size", SolanaInstruction.SetHeapSize(programId = acc(COMPUTE_BUDGET), bytes = HEAP_BYTES), COMPUTE_BUDGET to emptyList()))
        add(
            kindCase(
                "set-account-data-limit",
                SolanaInstruction.SetAccountDataLimit(programId = acc(COMPUTE_BUDGET), bytes = DATA_LIMIT_BYTES),
                COMPUTE_BUDGET to emptyList(),
            ),
        )
        add(
            kindCase(
                "token-approve-checked",
                SolanaInstruction.TokenApprove(programId = acc(TOKEN), source = acc(SOURCE), mint = acc(MINT), delegate = acc(DELEGATE), owner = acc(OWNER), amount = AMOUNT, decimals = DECIMALS),
                TOKEN to listOf(SOURCE, MINT, DELEGATE, OWNER),
            ),
        )
        add(
            kindCase(
                "token-approve-plain",
                SolanaInstruction.TokenApprove(programId = acc(TOKEN), source = acc(SOURCE), mint = null, delegate = acc(DELEGATE), owner = acc(OWNER), amount = AMOUNT, decimals = null),
                TOKEN to listOf(SOURCE, DELEGATE, OWNER),
            ),
        )
        add(
            kindCase(
                "token-burn-checked",
                SolanaInstruction.TokenBurn(programId = acc(TOKEN), account = acc(ACCOUNT), mint = acc(MINT), authority = acc(OWNER), amount = AMOUNT, decimals = DECIMALS),
                TOKEN to listOf(ACCOUNT, MINT, OWNER),
            ),
        )
        add(
            kindCase(
                "token-burn-plain",
                SolanaInstruction.TokenBurn(programId = acc(TOKEN), account = acc(ACCOUNT), mint = acc(MINT), authority = acc(OWNER), amount = AMOUNT, decimals = null),
                TOKEN to listOf(ACCOUNT, MINT, OWNER),
            ),
        )
        add(
            kindCase(
                "token-set-authority-handed",
                SolanaInstruction.TokenSetAuthority(programId = acc(TOKEN), account = acc(ACCOUNT), authorityType = AUTHORITY_TYPE, newAuthority = acc(NEW_AUTHORITY), currentAuthority = acc(OWNER)),
                TOKEN to listOf(ACCOUNT, OWNER),
            ),
        )
        add(
            kindCase(
                "token-set-authority-removed",
                SolanaInstruction.TokenSetAuthority(programId = acc(TOKEN), account = acc(ACCOUNT), authorityType = AUTHORITY_TYPE, newAuthority = null, currentAuthority = acc(OWNER)),
                TOKEN to listOf(ACCOUNT, OWNER),
            ),
        )
        add(
            kindCase(
                "token-close-account",
                SolanaInstruction.TokenCloseAccount(programId = acc(TOKEN), account = acc(ACCOUNT), destination = acc(DESTINATION), owner = acc(OWNER)),
                TOKEN to listOf(ACCOUNT, DESTINATION, OWNER),
            ),
        )
        // An Associated Token Account create with the Create tag 0 as its data, written as bytes so the case does not rest on the encoder.
        add(
            "ata-create-form-0" to request(
                transaction(
                    LEGACY,
                    SolanaMessage.Header(1, 0, 4),
                    listOf(SolanaVectors.PAYER, ACCOUNT, OWNER, MINT, SYSTEM, TOKEN, SolanaVectors.ATA),
                    listOf(SolanaMessage.CompiledInstruction(6, listOf(0, 1, 2, 3, 4, 5), byteArrayOf(0))),
                ),
            ),
        )

        add(
            "offchain-message" to request(
                offchainEnvelope("Sign in to example".toByteArray(), signers = listOf(Base58.decode(SolanaVectors.PAYER), ByteArray(32) { 1 })),
                signType = SolSignType.MESSAGE,
                origin = "example.com",
                cluster = SolCluster.DEVNET,
            ),
        )
    }

    /** One instruction kind framed as a legacy transaction: [steps] are its compiled instructions, each a program and its accounts by address. */
    private fun kindCase(name: String, ix: SolanaInstruction, vararg steps: Pair<String, List<String>>): Pair<String, SolSignRequest> {
        val data = SolanaMessageEncoder.data(ix)
        require(data.size == steps.size) { "$name: compiled instruction count" }
        // The payer is listed first; every other address appears once, in order of first use.
        val keys = (listOf(SolanaVectors.PAYER) + steps.flatMap { listOf(it.first) + it.second }).distinct()
        val instructions = steps.toList().zip(data) { (program, accounts), bytes ->
            SolanaMessage.CompiledInstruction(keys.indexOf(program), accounts.map { keys.indexOf(it) }, bytes)
        }
        return name to request(transaction(LEGACY, SolanaMessage.Header(1, 0, 0), keys, instructions))
    }

    /** The encoded message with the given version, header, keys (base58), instructions and lookups; the blockhash is fixed. */
    private fun transaction(
        version: SolanaMessage.Version,
        header: SolanaMessage.Header,
        keys: List<String>,
        instructions: List<SolanaMessage.CompiledInstruction>,
        lookups: List<SolanaMessage.AddressTableLookup> = emptyList(),
    ): ByteArray = SolanaMessageEncoder.encode(
        SolanaMessage(
            version = version,
            header = header,
            accountKeys = keys.map { Base58.decode(it) },
            recentBlockhash = ByteArray(32) { 1 },
            instructions = instructions,
            addressTableLookups = lookups,
        ),
    )

    private fun request(
        signData: ByteArray,
        signType: SolSignType = SolSignType.TRANSACTION,
        origin: String? = null,
        cluster: SolCluster? = null,
    ) = SolSignRequest(
        requestId = null,
        signData = signData,
        derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
        sourceFingerprint = null,
        address = null,
        origin = origin,
        signType = signType,
        cluster = cluster,
    )

    private fun acc(address: String): SolanaMessageAccount = SolanaMessageAccount.Static(address)

    /**
     * The first line where [expected] and [actual] differ, with the text around the first differing character on each side, so the failure
     * shows what changed without printing the whole record.
     */
    private fun firstDifference(expected: String?, actual: String): String {
        val want = expected.orEmpty().lines()
        val got = actual.lines()
        val line = (0 until maxOf(want.size, got.size)).first { want.getOrNull(it) != got.getOrNull(it) }
        val snapshot = want.getOrNull(line).orEmpty()
        val current = got.getOrNull(line).orEmpty()
        val column = snapshot.zip(current).indexOfFirst { (a, b) -> a != b }.let { if (it < 0) minOf(snapshot.length, current.length) else it }
        fun around(text: String) = text.substring((column - CONTEXT).coerceAtLeast(0), (column + CONTEXT).coerceAtMost(text.length))
        return "snapshot differs at line ${line + 1}, column ${column + 1}\n  snapshot: ...${around(snapshot)}...\n  actual:   ...${around(current)}...\n" +
            "the actual text is in build/solana-review-snapshot.txt"
    }

    private companion object {
        const val RESOURCE = "/vectors/solana/review-snapshot.txt"

        /** Characters shown on each side of the first difference in a failure message. */
        const val CONTEXT = 80
        val LEGACY = SolanaMessage.Version.LEGACY
        val V0 = SolanaMessage.Version.V0

        /** The nonce vectors that parse as an AdvanceNonce transfer, in the order the snapshot records them. */
        val NONCE_VECTORS = listOf("spl-send-nonce-create-ata", "spl-send-nonce-existing-ata")

        // The instruction kinds' values, as the round-trip test chooses them. Amounts at or above 2^32 show the byte order of every u64.
        const val SYSTEM = "11111111111111111111111111111111"
        const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"
        const val TOKEN = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        const val RECENT_BLOCKHASHES = "SysvarRecentB1ockHashes11111111111111111111"
        const val RENT = "SysvarRent111111111111111111111111111111111"

        const val AMOUNT = 1_234_567_890_123UL
        const val SPACE = 9_876_543_210_987UL
        const val HEAP_BYTES = 262_144u
        const val DATA_LIMIT_BYTES = 1_000_000u
        const val DECIMALS = 9
        const val AUTHORITY_TYPE = 2
        const val SEED_TEXT = "nonce-seed"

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
