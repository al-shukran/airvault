package app.lensly.core.solana

import app.airvault.chains.solana.signer.CreateForm
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestReview
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.text
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * FS-656 property 2 for Solana: each value a review row shows is read back from the text of that row, and the transaction is rebuilt from
 * those values and the exclusions the review names. The rebuilt bytes must equal the signed bytes. The fixtures are those of
 * [SolanaSignedBytesFromReviewTest], which covers property 1. The rebuild is [SolanaTestEncoder], which frames the message with the
 * production [SolanaMessageEncoder.encode], so the framing is not checked here.
 *
 * Read back from the rows: the recent blockhash, each amount, count, seed, authority and data, and the fee payer, signer and other signers,
 * which must name accounts of the message. The required-signature count is the number of distinct addresses those signer rows show
 * ([theNumberOfSignerRowsIsTheRequiredSignatureCount]); the base fee is checked as a fee, never read as that count. An account row of an
 * instruction must name an account of that instruction, and a raw instruction's account rows must name its accounts in the order of their
 * indices.
 *
 * Named exclusions, taken from the decoder: the version, the read-only header counts, the key table, the lookup tables, the program and
 * account indices of each instruction, and its kind. Their values are not on screen, so the test does not read them back.
 *
 * A token amount is read back in base units. A plain row shows base units. A checked row for a token the list does not hold names its decimal
 * places in brackets, and the test scales the amount by them (see [Rows.tokenAmount]).
 */
class SolanaSignedBytesFromRowTextTest {
    private val payer = Base58.decode(SolanaVectors.PAYER)

    /** The fixtures the review refuses, with the reason it gives. Nothing is signed from them, so they have no rows to read. */
    private val refused = mapOf(
        "v0-sol-transfer-alt" to SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL,
        "v0-alt-readonly-raw" to SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL,
    )

    @Test
    fun everyReviewedFixtureIsRebuiltFromTheValuesItsRowsShow() {
        val failures = SolanaVectors.WELL_FORMED.mapNotNull { name ->
            val review = reviewed(name) ?: return@mapNotNull null
            runCatching { assertContentEquals(SolanaVectors[name], rebuildFrom(review, review.toReview()), "rebuilt bytes differ") }
                .exceptionOrNull()?.let { "$name: ${it.message}" }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    /**
     * An Associated Token Account create in each of its three data forms (no data, the Create tag 0, the CreateIdempotent tag 1) is rebuilt
     * from its rows as it was sent, and the three forms show three texts (#2197).
     */
    @Test
    fun eachFormOfAnAssociatedTokenCreateIsRebuiltFromItsRows() {
        val texts = listOf(byteArrayOf(), byteArrayOf(0), byteArrayOf(1)).map { data ->
            val signed = ataCreate(data)
            val review = checkNotNull(reviewedBytes(signed)) { "the create with data ${data.toList()} is refused" }
            val shown = review.toReview()
            assertContentEquals(signed, rebuildFrom(review, shown), "the create with data ${data.toList()} is rebuilt as other bytes")
            shown.textOf("Create Token Account")
        }
        assertEquals(listOf("fails if it exists", "fails if it exists (form 0)", "only if missing"), texts)
    }

    /**
     * The review leaves the header's required-signature count out under the reason that the count is the number of signer addresses it
     * shows. For every transaction fixture of this test and of [SolanaReviewSnapshotTest], the distinct addresses of the signer, fee payer
     * and other required signer rows are the header's required signers, as many as the header counts. One address under two labels is
     * one signer.
     */
    @Test
    fun theNumberOfSignerRowsIsTheRequiredSignatureCount() {
        val reviewedNames = ArrayList<String>()
        for ((name, request) in SolanaReviewSnapshotTest().cases()) {
            if (request.signType != SolSignType.TRANSACTION) continue
            val outcome = SolanaRequestCheck.check(request, listOf(payer))
            val review = (outcome as? SolanaRequestCheck.Result.Ok)?.review ?: continue
            reviewedNames += name
            val message = checkNotNull(review.message) { "$name: not a transaction" }
            val shown = review.toReview()
            val signers = shown.signerAddresses()
            assertEquals(message.header.numRequiredSignatures, signers.size, "$name: signer addresses shown $signers")
            val required = (0 until message.header.numRequiredSignatures).mapTo(HashSet()) { Base58.encode(message.accountKeys[it]) }
            assertEquals(required, signers, "$name: the signer rows name accounts other than the required signers")
            assertEquals(REQUIRED_SIGNATURES_REASON, shown.coverage.excluded[FieldPath("solana.numRequiredSignatures")], "$name: exclusion reason")
        }
        assertTrue(reviewedNames.containsAll(listOf(VERIFY_FIXTURE, TWO_SIGNER_FIXTURE)), "reviewed: $reviewedNames")
    }

    /** One character of a shown recipient changed names no account of its instruction, so the rebuild refuses. */
    @Test
    fun aChangedCharacterOfAShownRecipientIsRefused() {
        val review = reviewed(SOL_FIXTURE)!!
        val shown = review.toReview()
        val signed = SolanaVectors[SOL_FIXTURE]
        assertContentEquals(signed, rebuildFrom(review, shown))
        val to = shown.textOf("To")
        val altered = shown.withRowText("To", (if (to.first() == '1') "2" else "1") + to.drop(1))
        val outcome = runCatching { rebuildFrom(review, altered) }
        assertTrue(outcome.isFailure, "a changed recipient rebuilt bytes")
        assertTrue(outcome.exceptionOrNull()?.message.orEmpty().contains("\"To\""), outcome.exceptionOrNull()?.message)
    }

    /** One digit of a shown amount changes the amount, so the rebuild differs from the signed bytes and does not refuse. */
    @Test
    fun aChangedDigitOfAShownAmountRebuildsOtherBytes() {
        val review = reviewed(SOL_FIXTURE)!!
        val shown = review.toReview()
        val signed = SolanaVectors[SOL_FIXTURE]
        assertContentEquals(signed, rebuildFrom(review, shown))
        val altered = shown.withRowText("SOL Transfer", bumpFirstDigit(shown.textOf("SOL Transfer")))
        val rebuilt = rebuildFrom(review, altered)
        assertFalse(rebuilt.contentEquals(signed), "a changed amount rebuilt the signed bytes")
    }

    /** One digit of a shown compute-unit price changes the price, so the rebuild differs from the signed bytes and does not refuse. */
    @Test
    fun aChangedDigitOfAShownComputePriceRebuildsOtherBytes() {
        val review = reviewed(PRICE_FIXTURE)!!
        val shown = review.toReview()
        val signed = SolanaVectors[PRICE_FIXTURE]
        assertContentEquals(signed, rebuildFrom(review, shown))
        val altered = shown.withRowText("Compute Price", bumpFirstDigit(shown.textOf("Compute Price")))
        val rebuilt = rebuildFrom(review, altered)
        assertFalse(rebuilt.contentEquals(signed), "a changed compute price rebuilt the signed bytes")
    }

    /**
     * A cancel (#2807): the advance of the payer's own nonce account, a compute price, and 0 SOL from the payer to itself. Its facts show the
     * nonce account in place of the fee payer, and the transaction is still rebuilt from its rows.
     */
    @Test
    fun aCancelIsRebuiltFromItsRows() {
        val keys = listOf(
            payer,
            SolanaNonce.accountOf(payer),
            Base58.decode(SolanaVectors.SYSTEM),
            Base58.decode("SysvarRecentB1ockHashes11111111111111111111"),
            SolanaPriorityFee.programKey(),
        )
        val le = { size: Int -> ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN) }
        val signed = SolanaNonce.compile(
            keys = keys,
            readonlyUnsigned = 3,
            recentBlockhash = Base58.decode(SolanaVectors.BLOCKHASH),
            instructions = listOf(
                SolanaNonce.Instruction(program = 2, accounts = listOf(1, 3, 0), data = le(4).putInt(4).array()),
                SolanaNonce.Instruction(program = 4, accounts = emptyList(), data = SolanaPriorityFee.instructionData()),
                SolanaNonce.Instruction(program = 2, accounts = listOf(0, 0), data = le(12).putInt(2).putLong(0L).array()),
            ),
        )
        val review = checkNotNull(reviewedBytes(signed)) { "the cancel is refused" }
        assertTrue(review.isCancel, "the fixture is not a cancel")
        val shown = review.toReview()
        assertEquals(listOf("Instructions", "Nonce Account"), shown.facts.take(2).map { it.label })
        assertContentEquals(signed, rebuildFrom(review, shown))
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

    /** The review of the message [signed], or null when the review refuses it. */
    private fun reviewedBytes(signed: ByteArray): SolanaRequestReview? =
        (SolanaRequestCheck.check(request(signed), listOf(payer)) as? SolanaRequestCheck.Result.Ok)?.review

    /**
     * A legacy message whose one instruction is an Associated Token Account create paid by the payer, with the instruction data [data]
     * written as bytes, so the fixture does not rest on the encoder's choice of form.
     */
    private fun ataCreate(data: ByteArray): ByteArray = SolanaMessageEncoder.encode(
        SolanaMessage(
            version = SolanaMessage.Version.LEGACY,
            header = SolanaMessage.Header(1, 0, 4),
            accountKeys = listOf(
                SolanaVectors.PAYER,
                SolanaVectors.ATA_DST,
                SolanaVectors.OWNER,
                SolanaVectors.MINT,
                SolanaVectors.SYSTEM,
                SolanaVectors.TOKEN,
                SolanaVectors.ATA,
            ).map { Base58.decode(it) },
            recentBlockhash = Base58.decode(SolanaVectors.BLOCKHASH),
            instructions = listOf(SolanaMessage.CompiledInstruction(6, listOf(0, 1, 2, 3, 4, 5), data)),
            addressTableLookups = emptyList(),
        ),
    )

    /** The text with its first digit changed to the next digit, so the number it shows changes and stays a number. */
    private fun bumpFirstDigit(text: String): String {
        val digit = Regex("\\d").find(text) ?: error("\"$text\" shows no digit")
        return text.replaceRange(digit.range, ((digit.value.toInt() + 1) % 10).toString())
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

    /**
     * The bytes rebuilt from the values [shown] shows, and the exclusions of [review]. A row that names an account the instruction does not
     * use fails here, with its label named.
     */
    private fun rebuildFrom(review: SolanaRequestReview, shown: Review): ByteArray {
        val message = checkNotNull(review.message) { "not a transaction" }
        val rows = shown.sections.single().rows
        val starts = rows.indices.filter { isInstructionStart(rows[it].label) }
        check(starts.size == review.instructions.size) { "${starts.size} instruction rows for ${review.instructions.size} instructions" }
        val everyAccount = (0 until message.accountCount).map { accountText(message, it) }.toSet()
        val head = Rows(rows.subList(0, starts.firstOrNull() ?: rows.size), everyAccount)
        for (row in head.all) {
            if (row.label in ACCOUNT_LABELS) check(row.value.text() in everyAccount) { "\"${row.label}\" names no account of the message" }
        }
        check(head.text("Fee Payer") == accountText(message, 0)) { "the fee payer row does not name the first account" }

        val facts = Rows(shown.facts, everyAccount)
        val lamportsPerSignature = review.fees.lamportsPerSignature
        val base = facts.lamportsFact("Base Fee")
        val priority = facts.lamportsFact("Priority Fee")
        val max = facts.lamportsFact("Max Fee")
        check(base % lamportsPerSignature == 0L) { "the base fee is not a whole number of signatures" }
        check(max == base + priority) { "the max fee is not the base fee plus the priority fee" }
        assertEquals(review.baseFeeLamports, base.toULong(), "the base fee row differs from the review")
        assertEquals(review.priorityFeeLamports, priority.toULong(), "the priority fee row differs from the review")
        assertEquals(review.maxFeeLamports, max.toULong(), "the max fee row differs from the review")
        assertEquals(review.priorityFeeIsBound, facts.text("Priority Fee").startsWith(UP_TO), "the priority fee bound differs")
        assertEquals(message.instructions.size.toString(), facts.text("Instructions"), "the instruction count differs")

        val values = HashMap<FieldPath, Any>()
        values.field("solana.version", message.version == SolanaMessage.Version.V0)
        values.field("solana.numRequiredSignatures", shown.signerAddresses().size)
        values.field("solana.numReadonlySignedAccounts", message.header.numReadonlySignedAccounts)
        values.field("solana.numReadonlyUnsignedAccounts", message.header.numReadonlyUnsignedAccounts)
        values.field("solana.accountKeys", message.accountKeys)
        values.field("solana.recentBlockhash", Base58.decode(head.text("Recent Blockhash")))
        if (message.version == SolanaMessage.Version.V0) {
            values.field("solana.addressTableLookups", message.addressTableLookups)
        }

        val groups = compiledGroups(message, review.instructions)
        val instructions = review.instructions.mapIndexed { index, instruction ->
            val compiled = groups[index]
            val members = compiled.flatMapTo(HashSet()) { c -> (listOf(c.programIdIndex) + c.accountIndices).map { accountText(message, it) } }
            val end = starts.getOrNull(index + 1) ?: rows.size
            instructionValues(instruction, compiled, Rows(rows.subList(starts[index], end), members), message)
        }
        return SolanaTestEncoder.rebuild(values, instructions)
    }

    /**
     * The values one instruction carries, read from its rows, and the exclusions its compiled instructions name. The program row is the
     * first row, and it and every account row must name an account of the compiled instructions.
     */
    private fun instructionValues(
        instruction: SolanaInstruction,
        compiled: List<SolanaMessage.CompiledInstruction>,
        rows: Rows,
        message: SolanaMessage,
    ): Map<FieldPath, Any> {
        val values = HashMap<FieldPath, Any>()
        values.field("solana.programIndex", compiled.map { it.programIdIndex })
        values.field("solana.accountIndices", compiled.map { it.accountIndices })
        rows.firstAccount()
        if (instruction !is SolanaInstruction.Raw) values.field("solana.instructionKind", instruction.javaClass.simpleName)
        when (instruction) {
            is SolanaInstruction.SystemTransfer -> {
                values.field("solana.lamports", rows.lamports("SOL Transfer"))
                rows.account("From")
                rows.account("To")
            }
            is SolanaInstruction.TokenTransfer -> {
                values.amount(rows, "Token Transfer")
                rows.account("From Token Account")
                rows.account("To Token Account")
                rows.account("Authority")
            }
            is SolanaInstruction.TokenTransferChecked -> {
                values.amount(rows, "Token Transfer")
                check(values.containsKey(FieldPath("solana.decimals"))) { "\"Token Transfer\" shows base units, but a checked transfer names its decimals" }
                rows.account("Mint")
                rows.account("From Token Account")
                rows.account("To Token Account")
                rows.account("Authority")
            }
            is SolanaInstruction.AssociatedTokenCreate -> {
                values.field("solana.idempotent", createFormOf(rows.text("Create Token Account")))
                rows.account("Owner")
                rows.account("Mint")
                rows.account("Token Account")
                rows.account("Paid by")
            }
            is SolanaInstruction.SetComputeUnitLimit -> values.field("solana.computeUnitLimit", rows.number("Compute Limit", "units").toUInt())
            is SolanaInstruction.SetComputeUnitPrice ->
                values.field("solana.computeUnitPrice", rows.number("Compute Price", "micro-lamports per unit").toULong())
            is SolanaInstruction.SetHeapSize -> values.field("solana.heapSize", rows.number("Heap Size", "bytes").toUInt())
            is SolanaInstruction.SetAccountDataLimit ->
                values.field("solana.accountDataLimit", rows.number("Account Data Limit", "bytes").toUInt())
            is SolanaInstruction.AdvanceNonce -> {
                rows.account("Uses Durable Nonce Account")
                rows.account("Nonce Authority")
            }
            is SolanaInstruction.CreateNonceAccount -> {
                rows.account("Create a Nonce Account")
                if (rows.has("Base Account")) {
                    values.field("solana.seedBase", rows.account("Base Account"))
                    values.field("solana.seedText", rows.text("Seed"))
                }
                values.field("solana.lamports", rows.lamports("Deposit"))
                values.field("solana.authority", rows.account("Nonce Authority"))
                rows.account("Paid by")
            }
            is SolanaInstruction.TokenApprove -> {
                values.amount(rows, "Token Approval")
                rows.account("Delegate")
                rows.account("Token Account")
                rows.account("Owner")
                if (rows.has("Mint")) rows.account("Mint")
            }
            is SolanaInstruction.TokenSetAuthority -> {
                values.field("solana.authorityType", authorityTypeOf(rows.text("Change Authority")))
                rows.account("Token Account")
                val newAuthority = rows.text("New Authority")
                values.field("solana.newAuthority", if (newAuthority in NO_NEW_AUTHORITY) "" else rows.account("New Authority"))
                rows.account("Current Authority")
            }
            is SolanaInstruction.TokenCloseAccount -> {
                rows.account("Close Token Account")
                rows.account("Remaining SOL To")
                rows.account("Owner")
            }
            is SolanaInstruction.TokenBurn -> {
                values.amount(rows, "Token Burn")
                rows.account("Mint")
                rows.account("From Token Account")
                rows.account("Authority")
            }
            is SolanaInstruction.SystemCreateAccount -> {
                rows.account("Create Account")
                values.field("solana.lamports", rows.lamports("Deposit"))
                values.field("solana.space", rows.number("Space", "bytes").toULong())
                values.field("solana.owner", rows.account("Owner Program"))
                rows.account("Paid by")
            }
            is SolanaInstruction.SystemAssign -> {
                rows.account("Assign Account")
                values.field("solana.owner", rows.account("New Owner Program"))
            }
            is SolanaInstruction.WithdrawNonce -> {
                values.field("solana.lamports", rows.lamports("Nonce Withdrawal"))
                rows.account("From Nonce Account")
                rows.account("To")
                rows.account("Nonce Authority")
            }
            is SolanaInstruction.AuthorizeNonce -> {
                rows.account("Change Nonce Authority")
                values.field("solana.newAuthority", rows.account("New Nonce Authority"))
                rows.account("Current Nonce Authority")
            }
            is SolanaInstruction.Raw -> rawValues(values, compiled.single(), rows, message)
        }
        return values
    }

    /** The data of an instruction Lensly does not read, and its accounts: each account row names the account at its index, with its roles. */
    private fun rawValues(
        values: MutableMap<FieldPath, Any>,
        compiled: SolanaMessage.CompiledInstruction,
        rows: Rows,
        message: SolanaMessage,
    ) {
        val data = rows.text("Instruction Data")
        check(data.startsWith("0x")) { "\"Instruction Data\" shows \"$data\", which is not hex" }
        values.field("solana.data", data.removePrefix("0x"))
        val accountRows = rows.all.filter { it.label == "Account" || it.label.startsWith("Account (") }
        check(accountRows.size == compiled.accountIndices.size) { "${accountRows.size} account rows for ${compiled.accountIndices.size} accounts" }
        for ((row, index) in accountRows.zip(compiled.accountIndices)) {
            check(row.value.text() == accountText(message, index)) { "an account row names another account than its index" }
            check(row.label == "Account (${message.roles(index)})") { "an account row shows roles other than the signed flags" }
        }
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

    /** The text a row shows for an account: its base58 address, or for a lookup-table account, the table and index the row names. */
    private fun accountText(message: SolanaMessage, index: Int): String = when (val account = message.account(index)) {
        is SolanaMessageAccount.Static -> account.address
        is SolanaMessageAccount.Lookup -> "lookup table ${account.tableAddress}, index ${account.tableIndex} (can't be checked offline)"
    }

    /** The distinct addresses the signer, fee payer and other required signer rows show. One address under two labels counts once. */
    private fun Review.signerAddresses(): Set<String> =
        sections.single().rows.filter { it.label in SIGNER_LABELS }.mapTo(HashSet()) { it.value.text() }

    private fun Review.textOf(label: String): String = sections.single().rows.single { it.label == label }.value.text()

    /** The review with the text of every row labelled [label] replaced by [text]. */
    private fun Review.withRowText(label: String, text: String): Review = copy(
        facts = facts.map { if (it.label == label) it.copy(value = DisplayValue.Text(text)) else it },
        sections = sections.map { section ->
            section.copy(rows = section.rows.map { if (it.label == label) it.copy(value = DisplayValue.Text(text)) else it })
        },
    )

    /** The rows of one part of a review, read by label. [accounts] holds the account texts a row may name. */
    private class Rows(val all: List<ReviewRow>, private val accounts: Set<String>) {
        /** The one row with [label]. Each label names one row in a part, except the account rows of a raw instruction. */
        private fun one(label: String): ReviewRow {
            val matching = all.filter { it.label == label }
            check(matching.size == 1) { "\"$label\" is shown ${matching.size} times, not once" }
            return matching.single()
        }

        fun text(label: String): String = one(label).value.text()

        fun has(label: String): Boolean = all.any { it.label == label }

        /** The text of the one row with [label], which must name one of the accounts. */
        fun account(label: String): String = text(label).also { check(it in accounts) { "\"$label\" names \"$it\", which is none of its accounts" } }

        /** The first row, which names the program of an instruction, must name one of its accounts. */
        fun firstAccount(): String = all.first().value.text().also { check(it in accounts) { "the program row names no account of the instruction" } }

        /** A count the row shows before [unit], with no fraction. */
        fun number(label: String, unit: String): String {
            val text = text(label)
            check(text.endsWith(" $unit")) { "\"$label\" shows \"$text\", not a count of $unit" }
            return text.removeSuffix(" $unit")
        }

        /** A SOL amount the row shows, in lamports. Nine decimal places, and the decimal form is exact. */
        fun lamports(label: String): ULong = scaled(number(label, "SOL"), LAMPORT_DECIMALS)

        /**
         * A token amount the row shows, in base units, with the decimal places a checked row names. A plain row names no mint and shows base
         * units. A checked row for a token the list does not hold shows its amount and its decimal places in brackets, which scale it.
         */
        fun tokenAmount(label: String): Pair<ULong, Int?> {
            val text = text(label)
            if (text.endsWith(BASE_UNITS_SUFFIX)) return text.removeSuffix(BASE_UNITS_SUFFIX).toULong() to null
            val match = UNKNOWN_TOKEN_AMOUNT.matchEntire(text) ?: error("\"$label\" shows \"$text\", which is no token amount the review writes")
            val (number, places) = match.destructured
            return scaled(number, places.toInt()) to places.toInt()
        }

        /** A fee the fact row shows in lamports, with the "up to" a bound prints in front of it. */
        fun lamportsFact(label: String): Long = text(label).removePrefix(UP_TO).removeSuffix(" lamports").toLong()
    }

    private fun MutableMap<FieldPath, Any>.field(path: String, value: Any) {
        put(FieldPath(path), value)
    }

    /** The amount a token row shows, in base units, and the decimal places it names when it is checked. */
    private fun MutableMap<FieldPath, Any>.amount(rows: Rows, label: String) {
        val (amount, decimals) = rows.tokenAmount(label)
        field("solana.amount", amount)
        if (decimals != null) field("solana.decimals", decimals)
    }

    private companion object {
        /** The fixture with one SOL transfer, and no token or compute budget instruction. */
        const val SOL_FIXTURE = "legacy-sol-transfer"

        /** The fixture with a compute limit of 300,000 units and a price of 25,000 micro-lamports per unit, and a checked transfer of an unknown token. */
        const val PRICE_FIXTURE = "spl-compute-transfer-checked"

        /** A transfer behind an Ed25519 verify instruction of 2 signatures: 1 required signer, and a base fee of 3 signatures. */
        const val VERIFY_FIXTURE = "ed25519-verify-transfer"

        /** A token transfer whose authority is a second required signer. */
        const val TWO_SIGNER_FIXTURE = "spl-two-signer-transfer-checked"

        const val LAMPORT_DECIMALS = 9
        const val UP_TO = "up to "
        val NO_NEW_AUTHORITY = setOf("None (the authority is removed for good)", "None (the authority is removed)")
        const val BASE_UNITS_SUFFIX = " base units, decimals unknown"

        /** A checked amount of a token the list does not hold: its number, and the decimal places in brackets. */
        val UNKNOWN_TOKEN_AMOUNT = Regex("([0-9.]+) of an unknown token \\((\\d+) decimals?\\)")

        /** The exclusion reason of the required-signature count, word for word (#2219). */
        const val REQUIRED_SIGNATURES_REASON = "the count of required signers is the number of signer addresses this review shows"

        /** The rows that show the address of a required signer. */
        val SIGNER_LABELS = setOf("Signer", "Fee Payer", "Other Required Signer")

        /** The rows that name an account of the message as a whole. */
        val ACCOUNT_LABELS = setOf("Signer", "Fee Payer", "Other Required Signer", "Unused Account", "Unused Lookup Account")

        /** Whether a row starts an instruction: a known program's row, or a raw instruction's program row. */
        fun isInstructionStart(label: String): Boolean =
            label == "Program" || label == "Unknown Program" || label.startsWith("Program not decoded")

        /** A decimal amount, written with [decimals] places, as its exact integer count. */
        fun scaled(number: String, decimals: Int): ULong = BigDecimal(number).movePointRight(decimals).toBigIntegerExact().toString().toULong()

        /** The data form a Create Token Account row names: each of the three forms has its own text. */
        fun createFormOf(text: String): CreateForm = when (text) {
            "fails if it exists" -> CreateForm.BARE
            "fails if it exists (form 0)" -> CreateForm.CREATE
            "only if missing" -> CreateForm.IDEMPOTENT
            else -> error("\"$text\" is not a create form the review shows")
        }

        /** The authority type a SetAuthority row names: the four SPL types by name, and any other by its number. */
        fun authorityTypeOf(text: String): Int = when (text) {
            "Mint tokens" -> 0
            "Freeze account" -> 1
            "Account owner" -> 2
            "Close account" -> 3
            else -> text.removePrefix("Authority type ").toInt()
        }
    }
}
