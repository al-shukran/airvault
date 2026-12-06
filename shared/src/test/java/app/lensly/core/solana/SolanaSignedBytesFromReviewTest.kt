package app.lensly.core.solana

import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestReview
import app.airvault.chains.solana.signer.SolanaSignedField
import app.airvault.chains.solana.signer.decodeInstructions
import app.airvault.chains.solana.signer.signedFields
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.airvault.core.model.checked
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * FS-656 property 1 for Solana: the bytes that get signed are rebuilt from the fields the review accounts for (its rows and its
 * exclusions), and every signed field of the message is one of those. Each fixture is one of the vectors in vectors/solana that the review
 * tests use. The values come from the decoded message. The bytes are rebuilt by [SolanaTestEncoder], which lays out the instruction data itself
 * but frames the message with the production [SolanaMessageEncoder.encode], so the framing is not checked here.
 */
class SolanaSignedBytesFromReviewTest {
    private val payer = Base58.decode(SolanaVectors.PAYER)

    /** The fixtures the review refuses, with the reason it gives. Nothing is signed from them, so they are checked for that refusal only. */
    private val refused = mapOf(
        "v0-sol-transfer-alt" to SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL,
        "v0-alt-readonly-raw" to SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL,
    )

    @Test
    fun everyReviewedFixtureIsRebuiltFromItsShownAndExcludedFields() {
        for (name in SolanaVectors.WELL_FORMED) {
            val review = reviewed(name) ?: continue
            val covered = review.toReview().coveredFields()
            val carried = carried(review)
            assertEquals(emptySet(), carried.paths - covered, "$name: signed fields that no row shows and no exclusion names")
            assertContentEquals(SolanaVectors[name], carried.rebuild(covered), "$name: rebuilt bytes differ")
        }
    }

    /**
     * The production encoder lays out each decoded instruction the way the test encoder does, from the same values, on every encoder fixture.
     * The review is not needed: a fixture the review refuses still decodes, and its instructions are laid out the same way.
     */
    @Test
    fun everyDecodedInstructionHasTheSameDataFromTheProductionAndTheTestEncoder() {
        for (name in encoderFixtures) {
            val message = assertIs<SolanaMessage.Result.Ok>(SolanaMessage.decode(SolanaVectors[name]), name).message
            val decoded = message.decodeInstructions()
            val groups = compiledGroups(message, decoded)
            decoded.forEachIndexed { index, instruction ->
                if (instruction is SolanaInstruction.Raw) return@forEachIndexed
                val testData = SolanaTestEncoder.dataOf(carriedInstruction(instruction, groups[index], message))
                val productionData = SolanaMessageEncoder.data(instruction)
                assertEquals(
                    testData.map { it.toList() },
                    productionData.map { it.toList() },
                    "$name: the data of ${instruction.javaClass.simpleName} differs",
                )
            }
        }
    }

    /**
     * The review's decoded set, which comes from the signed list and the encoder's path-tagged segments, is exactly the set of fields this test
     * reads from each message on its own, plus the cluster the request states. A segment written without its path, or under another path, fails here.
     */
    @Test
    fun theDecodedSetIsTheSignedFieldsOfEachFixture() {
        for (name in SolanaVectors.WELL_FORMED) {
            val review = reviewed(name) ?: continue
            assertEquals(carried(review).paths + FieldPath("solana.cluster"), review.toReview().coverage.decoded, name)
        }
    }

    /** A review with the rows of one data segment's path removed blocks the request: each segment the encoder writes is a decoded field. */
    @Test
    fun removingTheRowsOfAnyDataSegmentBlocksTheReview() {
        for (name in SolanaVectors.WELL_FORMED) {
            val review = reviewed(name) ?: continue
            val shown = review.toReview()
            val paths = review.signedFields().filterIsInstance<SolanaSignedField.Instruction>()
                .flatMap { field -> SolanaMessageEncoder.segments(field.decoded).flatten().map { it.first } }
                .filterNot { it in shown.coverage.excluded }
                .toSet()
            assertTrue(paths.isNotEmpty(), "$name: no data segment is shown")
            for (path in paths) {
                val without = shown.copy(
                    facts = shown.facts.filter { it.field != path },
                    sections = shown.sections.map { section -> section.copy(rows = section.rows.filter { it.field != path }) },
                ).checked()
                assertTrue(
                    without.warnings.any { it.code == "coverage" && it.level == Danger.BLOCK },
                    "$name: removing the rows of $path does not block",
                )
            }
        }
    }

    /** The check has teeth: a signed field the review leaves out is named, and the bytes cannot be rebuilt without it. */
    @Test
    fun aSignedFieldTheReviewLeavesOutIsNamedAndNotRebuilt() {
        val lamports = FieldPath("solana.lamports")
        val review = assertNotNull(reviewed("legacy-sol-transfer"))
        val covered = review.toReview().coveredFields() - lamports
        val carried = carried(review)
        assertEquals(setOf(lamports), carried.paths - covered)
        val refusal = assertFailsWith<IllegalStateException> { carried.rebuild(covered) }
        assertTrue(refusal.message.orEmpty().contains("solana.lamports"), refusal.message)
    }

    /** A reviewed value that changes changes the rebuilt bytes: one more lamport in the same transfer. */
    @Test
    fun aChangedReviewedValueChangesTheRebuiltBytes() {
        val lamports = FieldPath("solana.lamports")
        val review = assertNotNull(reviewed("legacy-sol-transfer"))
        val covered = review.toReview().coveredFields()
        val carried = carried(review)
        val changed = Carried(
            carried.message,
            carried.instructions.map { values ->
                if (values.containsKey(lamports)) values + (lamports to ((values.getValue(lamports) as ULong) + 1UL)) else values
            },
        )
        assertFalse(changed.rebuild(covered).contentEquals(SolanaVectors["legacy-sol-transfer"]), "a changed amount rebuilds the same bytes")
    }

    /** The guard sees the full set: without any one exclusion, the review of each fixture blocks the request. */
    @Test
    fun removingAnyExclusionBlocksTheReview() {
        for (name in SolanaVectors.WELL_FORMED) {
            val review = reviewed(name)?.toReview() ?: continue
            for (field in review.coverage.excluded.keys) {
                val without = review.copy(coverage = Coverage(review.coverage.decoded, review.coverage.excluded - field)).checked()
                assertTrue(
                    without.warnings.any { it.code == "coverage" && it.level == Danger.BLOCK },
                    "$name: removing the exclusion of $field does not block",
                )
            }
        }
    }

    /**
     * Pins the claim the read-only signer exclusion rests on. A constructed TransferChecked has two signers: the payer, and the authority,
     * which TransferChecked does not write. Flipping the authority from writable to read-only changes the signed bytes, and the rows stay
     * identical, because the header count that encodes the flip is not shown. The exclusion is what covers it.
     */
    @Test
    fun flippingAWritableSignerToReadOnlyLeavesTheRowsIdentical() {
        val writable = transferChecked(readOnlySigners = 0)
        val readOnly = transferChecked(readOnlySigners = 1)
        val original = reviewOf(writable)
        val flipped = reviewOf(readOnly)
        assertTrue(original.instructions.single() is SolanaInstruction.TokenTransferChecked, "the fixture is a TransferChecked")
        assertFalse(writable.contentEquals(readOnly), "the flip changes the signed bytes")
        assertEquals(original.toReview().facts, flipped.toReview().facts, "a flipped signer changes the facts")
        assertEquals(original.toReview().sections, flipped.toReview().sections, "a flipped signer changes the rows")
        assertEquals(original.toReview().summary, flipped.toReview().summary, "a flipped signer changes the summary")
        assertTrue(
            flipped.toReview().coverage.excluded.containsKey(FieldPath("solana.numReadonlySignedAccounts")),
            "the read-only signer count is excluded, not shown",
        )
    }

    /** The review of a fixture, or null when the review refuses it for the reason [refused] names. */
    private fun reviewed(name: String): SolanaRequestReview? =
        when (val outcome = SolanaRequestCheck.check(request(SolanaVectors[name]), listOf(payer))) {
            is SolanaRequestCheck.Result.Ok -> outcome.review
            is SolanaRequestCheck.Result.Refused -> {
                assertEquals(refused[name], outcome.reason, "$name is refused for another reason")
                null
            }
        }

    private fun request(signData: ByteArray) = SolSignRequest(
        requestId = null,
        signData = signData,
        derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
        sourceFingerprint = null,
        address = null,
        origin = null,
        signType = SolSignType.TRANSACTION,
    )

    /** The review of signed bytes that the review accepts, for the payer's account. */
    private fun reviewOf(signData: ByteArray): SolanaRequestReview =
        assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request(signData), listOf(payer))).review

    /**
     * A 1.5 USDC TransferChecked from the source token account to the destination, signed by the payer and by the authority. [readOnlySigners]
     * is the header's count of read-only signers: 0 makes the authority writable, 1 makes it read-only. Only that count differs between them.
     */
    private fun transferChecked(readOnlySigners: Int): ByteArray {
        val amount = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(1_500_000L).array()
        return SolanaMessageEncoder.encode(
            SolanaMessage(
                version = SolanaMessage.Version.LEGACY,
                header = SolanaMessage.Header(
                    numRequiredSignatures = 2,
                    numReadonlySignedAccounts = readOnlySigners,
                    numReadonlyUnsignedAccounts = 2,
                ),
                accountKeys = listOf(
                    payer,
                    Base58.decode(SolanaVectors.OWNER),
                    Base58.decode(SolanaVectors.SOURCE),
                    Base58.decode(SolanaVectors.ATA_DST),
                    Base58.decode(SolanaVectors.USDC),
                    Base58.decode(SolanaVectors.TOKEN),
                ),
                recentBlockhash = Base58.decode(SolanaVectors.BLOCKHASH),
                instructions = listOf(
                    SolanaMessage.CompiledInstruction(
                        programIdIndex = 5,
                        accountIndices = listOf(2, 4, 3, 1),
                        data = byteArrayOf(12) + amount + byteArrayOf(6),
                    ),
                ),
                addressTableLookups = emptyList(),
            ),
        )
    }

    /** Every path a row shows or an exclusion names. */
    private fun Review.coveredFields(): Set<FieldPath> =
        (facts + sections.flatMap { it.rows } + listOfNotNull(network.row)).mapNotNullTo(HashSet()) { it.field } + coverage.excluded.keys

    /** The values a reviewed transaction carries: its own, and one map for each decoded instruction, each named by its field path. */
    private class Carried(val message: Map<FieldPath, Any>, val instructions: List<Map<FieldPath, Any>>) {
        val paths: Set<FieldPath> get() = message.keys + instructions.flatMap { it.keys }

        /** The bytes rebuilt from the values on the [covered] paths only. */
        fun rebuild(covered: Set<FieldPath>): ByteArray = SolanaTestEncoder.rebuild(
            message.filterKeys { it in covered },
            instructions.map { values -> values.filterKeys { it in covered } },
        )
    }

    private fun carried(review: SolanaRequestReview): Carried {
        val message = checkNotNull(review.message) { "not a transaction" }
        val groups = compiledGroups(message, review.instructions)
        return Carried(
            message = carriedMessage(review, message),
            instructions = review.instructions.mapIndexed { index, instruction -> carriedInstruction(instruction, groups[index], message) },
        )
    }

    /** The compiled instructions each decoded instruction stands for, in order: a nonce setup stands for its two. */
    private fun compiledGroups(
        message: SolanaMessage,
        decoded: List<SolanaInstruction>,
    ): List<List<SolanaMessage.CompiledInstruction>> {
        var position = 0
        val groups = decoded.map { instruction ->
            val span = if (instruction is SolanaInstruction.CreateNonceAccount) 2 else 1
            message.instructions.subList(position, position + span).also { position += span }
        }
        check(position == message.instructions.size) { "the decoded instructions do not cover the message" }
        return groups
    }

    /** The message's own values: its version and header, its keys, its blockhash, its instruction count, and the accounts its rows name. */
    private fun carriedMessage(review: SolanaRequestReview, message: SolanaMessage): Map<FieldPath, Any> {
        val used = message.instructions.flatMapTo(HashSet()) { it.accountIndices + it.programIdIndex }
        val unused = (message.header.numRequiredSignatures until message.accountCount).filter { it !in used }
        val values = HashMap<FieldPath, Any>()
        values.field("solana.version", message.version == SolanaMessage.Version.V0)
        values.field("solana.numRequiredSignatures", message.header.numRequiredSignatures)
        values.field("solana.numReadonlySignedAccounts", message.header.numReadonlySignedAccounts)
        values.field("solana.numReadonlyUnsignedAccounts", message.header.numReadonlyUnsignedAccounts)
        values.field("solana.accountKeys", message.accountKeys)
        values.field("solana.recentBlockhash", message.recentBlockhash)
        values.field("solana.instructions", message.instructions.size)
        values.field("solana.feePayer", message.account(0))
        values.field("solana.signer", SolanaMessageAccount.Static(review.signerAddress))
        values.field("solana.writable", (0 until message.accountCount).filter { it !in unused }.map { message.isWritable(it) })
        if (review.otherRequiredSigners.isNotEmpty()) values.field("solana.otherSigner", review.otherRequiredSigners)
        if (unused.isNotEmpty()) {
            values.field("solana.unusedAccount", unused.map { message.account(it) })
            values.field("solana.unusedWritable", unused.map { message.isWritable(it) })
        }
        if (message.version == SolanaMessage.Version.V0) {
            values.field("solana.addressTableLookups", message.addressTableLookups)
        }
        return values
    }

    /** The values one decoded instruction carries, each named as its row shows it. A raw instruction carries its bytes and its accounts. */
    private fun carriedInstruction(
        instruction: SolanaInstruction,
        compiled: List<SolanaMessage.CompiledInstruction>,
        message: SolanaMessage,
    ): Map<FieldPath, Any> {
        val values = HashMap<FieldPath, Any>()
        values.field("solana.programIndex", compiled.map { it.programIdIndex })
        values.field("solana.accountIndices", compiled.map { it.accountIndices })
        values.field("solana.program", instruction.programId)
        if (instruction is SolanaInstruction.Raw) {
            values.field("solana.data", instruction.dataHex)
            if (instruction.accounts.isNotEmpty()) values.field("solana.accounts", instruction.accounts)
            return values
        }
        values.field("solana.instructionKind", instruction.javaClass.simpleName)
        val accounts = compiled.map { entry -> entry.accountIndices.map { message.account(it) } }
        when (instruction) {
            is SolanaInstruction.SystemTransfer -> {
                values.field("solana.from", instruction.from)
                values.field("solana.to", instruction.to)
                values.field("solana.lamports", instruction.lamports)
            }
            is SolanaInstruction.TokenTransfer -> {
                values.field("solana.source", instruction.source)
                values.field("solana.destination", instruction.destination)
                values.field("solana.authority", instruction.authority)
                values.field("solana.amount", instruction.amount)
            }
            is SolanaInstruction.TokenTransferChecked -> {
                values.field("solana.source", instruction.source)
                values.field("solana.mint", instruction.mint)
                values.field("solana.destination", instruction.destination)
                values.field("solana.authority", instruction.authority)
                values.field("solana.amount", instruction.amount)
                values.field("solana.decimals", instruction.decimals)
            }
            is SolanaInstruction.AssociatedTokenCreate -> {
                values.field("solana.payer", instruction.payer)
                values.field("solana.account", instruction.account)
                values.field("solana.owner", instruction.owner)
                values.field("solana.mint", instruction.mint)
                values.field("solana.idempotent", instruction.idempotent)
                values.field("solana.createPrograms", accounts.single().drop(4))
            }
            is SolanaInstruction.SetComputeUnitLimit -> values.field("solana.computeUnitLimit", instruction.units)
            is SolanaInstruction.SetComputeUnitPrice -> values.field("solana.computeUnitPrice", instruction.microLamports)
            is SolanaInstruction.SetHeapSize -> values.field("solana.heapSize", instruction.bytes)
            is SolanaInstruction.SetAccountDataLimit -> values.field("solana.accountDataLimit", instruction.bytes)
            is SolanaInstruction.AdvanceNonce -> {
                values.field("solana.nonceAccount", instruction.nonceAccount)
                values.field("solana.authority", instruction.authority)
                values.field("solana.sysvar", accounts.single().drop(1).take(1))
            }
            is SolanaInstruction.CreateNonceAccount -> {
                values.field("solana.funder", instruction.funder)
                values.field("solana.account", instruction.account)
                values.field("solana.lamports", instruction.lamports)
                values.field("solana.authority", instruction.authority)
                values.field("solana.sysvar", accounts[1].drop(1))
                instruction.seed?.let {
                    values.field("solana.seedBase", it.base)
                    values.field("solana.seedText", it.text)
                }
            }
            is SolanaInstruction.TokenApprove -> {
                values.field("solana.source", instruction.source)
                values.field("solana.delegate", instruction.delegate)
                values.field("solana.owner", instruction.owner)
                values.field("solana.amount", instruction.amount)
                instruction.mint?.let { values.field("solana.mint", it) }
                instruction.decimals?.let { values.field("solana.decimals", it) }
            }
            is SolanaInstruction.TokenSetAuthority -> {
                values.field("solana.account", instruction.account)
                values.field("solana.authorityType", instruction.authorityType)
                values.field("solana.newAuthority", instruction.newAuthority ?: "")
                values.field("solana.authority", instruction.currentAuthority)
            }
            is SolanaInstruction.TokenCloseAccount -> {
                values.field("solana.account", instruction.account)
                values.field("solana.destination", instruction.destination)
                values.field("solana.owner", instruction.owner)
            }
            is SolanaInstruction.TokenBurn -> {
                values.field("solana.account", instruction.account)
                values.field("solana.mint", instruction.mint)
                values.field("solana.authority", instruction.authority)
                values.field("solana.amount", instruction.amount)
                instruction.decimals?.let { values.field("solana.decimals", it) }
            }
            is SolanaInstruction.SystemCreateAccount -> {
                values.field("solana.funder", instruction.funder)
                values.field("solana.account", instruction.account)
                values.field("solana.lamports", instruction.lamports)
                values.field("solana.space", instruction.space)
                values.field("solana.owner", instruction.owner)
            }
            is SolanaInstruction.SystemAssign -> {
                values.field("solana.account", instruction.account)
                values.field("solana.owner", instruction.owner)
            }
            is SolanaInstruction.WithdrawNonce -> {
                values.field("solana.nonceAccount", instruction.nonceAccount)
                values.field("solana.to", instruction.to)
                values.field("solana.authority", instruction.authority)
                values.field("solana.lamports", instruction.lamports)
                values.field("solana.sysvar", accounts.single().subList(2, 4))
            }
            is SolanaInstruction.AuthorizeNonce -> {
                values.field("solana.nonceAccount", instruction.nonceAccount)
                values.field("solana.authority", instruction.currentAuthority)
                values.field("solana.newAuthority", instruction.newAuthority)
            }
            is SolanaInstruction.Raw -> Unit
        }
        return values
    }

    private fun MutableMap<FieldPath, Any>.field(path: String, value: Any) {
        put(FieldPath(path), value)
    }
}
