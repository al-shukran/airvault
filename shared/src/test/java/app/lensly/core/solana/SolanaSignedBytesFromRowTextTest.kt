package app.lensly.core.solana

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
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test

/**
 * FS-656 property 2 for Solana: each value a review row shows is read back from the text of that row, and the transaction is rebuilt from
 * those values and the exclusions the review names. The rebuilt bytes must equal the signed bytes. The fixtures are those of
 * [SolanaSignedBytesFromReviewTest], which covers property 1, and the encoder is [SolanaTestEncoder].
 *
 * Read back from the rows: the recent blockhash, the base fee (as a signature count), each amount, count, seed, authority and data, and the
 * fee payer, signer and other signers, which must name accounts of the message. An account row of an instruction must name an account of
 * that instruction, and a raw instruction's account rows must name its accounts in the order of their indices.
 *
 * Named exclusions, taken from the decoder: the version, the header counts, the key table, the lookup tables, the program and account
 * indices of each instruction, and its kind. Their values are not on screen, so the test does not read them back.
 *
 * Not read back: a checked token amount. It shows its amount in the decimal places of its token, and for a token the list does not hold no
 * row names those places, so its base units are not on screen. The test reads the base units of a plain amount only, and fails on a checked
 * one (see [Rows.baseUnits]).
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

    /** One digit of a shown amount changed rebuilds other bytes. */
    @Test
    fun aChangedDigitOfAShownAmountRebuildsOtherBytes() {
        val review = reviewed(SOL_FIXTURE)!!
        val shown = review.toReview()
        val signed = SolanaVectors[SOL_FIXTURE]
        assertContentEquals(signed, rebuildFrom(review, shown))
        val altered = shown.withRowText("SOL Transfer", bumpFirstDigit(shown.textOf("SOL Transfer")))
        val outcome = runCatching { rebuildFrom(review, altered) }
        assertTrue(outcome.isFailure || !outcome.getOrThrow().contentEquals(signed), "a changed amount rebuilt the signed bytes")
    }

    /**
     * One digit of a shown compute-unit price changed rebuilds other bytes. No reviewed fixture sets a price without also a checked token
     * transfer, whose base units the rows do not show, so the transfer here is built alone: a SOL transfer with a price.
     */
    @Test
    fun aChangedDigitOfAShownComputePriceRebuildsOtherBytes() {
        val signed = priceAndTransfer(price = 1_000L)
        val review = reviewOf(signed)
        val shown = review.toReview()
        assertContentEquals(signed, rebuildFrom(review, shown))
        val altered = shown.withRowText("Compute Price", bumpFirstDigit(shown.textOf("Compute Price")))
        val outcome = runCatching { rebuildFrom(review, altered) }
        assertTrue(outcome.isFailure || !outcome.getOrThrow().contentEquals(signed), "a changed compute price rebuilt the signed bytes")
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

    /** The review of signed bytes the review accepts, for the payer's account. */
    private fun reviewOf(signData: ByteArray): SolanaRequestReview =
        assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(request(signData), listOf(payer))).review

    /** A legacy message: a 1.5 SOL transfer from the payer, and a compute-unit price of [price] micro-lamports, set before it. */
    private fun priceAndTransfer(price: Long): ByteArray = SolanaTestEncoder.encode(
        v0 = false,
        numRequiredSignatures = 1,
        numReadonlySigned = 0,
        numReadonlyUnsigned = 2,
        keys = listOf(
            payer,
            Base58.decode(SolanaVectors.RECIPIENT),
            Base58.decode(SolanaVectors.SYSTEM),
            Base58.decode(SolanaVectors.COMPUTE_BUDGET),
        ),
        recentBlockhash = Base58.decode(SolanaVectors.BLOCKHASH),
        instructions = listOf(
            SolanaTestEncoder.Compiled(programIndex = 3, accountIndices = emptyList(), data = byteArrayOf(3) + le(price, 8)),
            SolanaTestEncoder.Compiled(programIndex = 2, accountIndices = listOf(0, 1), data = le(2, 4) + le(1_500_000_000L, 8)),
        ),
        lookups = emptyList(),
    )

    /** [value] in [bytes] little-endian bytes. */
    private fun le(value: Long, bytes: Int): ByteArray =
        ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN).apply { if (bytes == 4) putInt(value.toInt()) else putLong(value) }.array()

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
        values.field("solana.numRequiredSignatures", (base / lamportsPerSignature).toInt())
        values.field("solana.numReadonlySignedAccounts", message.header.numReadonlySignedAccounts)
        values.field("solana.numReadonlyUnsignedAccounts", message.header.numReadonlyUnsignedAccounts)
        values.field("solana.accountKeys", message.accountKeys)
        values.field("solana.recentBlockhash", Base58.decode(head.text("Recent Blockhash")))
        if (message.version == SolanaMessage.Version.V0) {
            values.field(
                "solana.addressTableLookups",
                message.addressTableLookups.map { SolanaTestEncoder.Lookup(it.tableKey, it.writableIndexes, it.readonlyIndexes) },
            )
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
                values.field("solana.amount", rows.baseUnits("Token Transfer"))
                rows.account("From Token Account")
                rows.account("To Token Account")
                rows.account("Authority")
            }
            is SolanaInstruction.TokenTransferChecked -> {
                values.field("solana.amount", rows.baseUnits("Token Transfer"))
                rows.account("Mint")
                rows.account("From Token Account")
                rows.account("To Token Account")
                rows.account("Authority")
            }
            is SolanaInstruction.AssociatedTokenCreate -> {
                values.field("solana.idempotent", idempotentOf(rows.text("Create Token Account")))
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
                values.field("solana.amount", rows.baseUnits("Token Approval"))
                rows.account("Delegate")
                rows.account("Token Account")
                rows.account("Owner")
                if (rows.has("Mint")) rows.account("Mint")
            }
            is SolanaInstruction.TokenSetAuthority -> {
                values.field("solana.authorityType", authorityTypeOf(rows.text("Change Authority")))
                rows.account("Token Account")
                val newAuthority = rows.text("New Authority")
                values.field("solana.newAuthority", if (newAuthority == NO_NEW_AUTHORITY) "" else rows.account("New Authority"))
                rows.account("Current Authority")
            }
            is SolanaInstruction.TokenCloseAccount -> {
                rows.account("Close Token Account")
                rows.account("Remaining SOL To")
                rows.account("Owner")
            }
            is SolanaInstruction.TokenBurn -> {
                values.field("solana.amount", rows.baseUnits("Token Burn"))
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
         * The base units of a token amount, read from a plain row, which names no mint and so shows base units. A checked row shows its
         * amount in the decimal places of its token. For a token the list does not hold, no row names those places, so its base units are
         * not on screen, and the read fails here.
         */
        fun baseUnits(label: String): ULong {
            val text = text(label)
            check(text.endsWith(BASE_UNITS_SUFFIX)) {
                "\"$label\" shows \"$text\", not base units: its decimal places are on screen for no token the list does not hold, so its " +
                    "base units are not read back"
            }
            return text.removeSuffix(BASE_UNITS_SUFFIX).toULong()
        }

        /** A fee the fact row shows in lamports, with the "up to" a bound prints in front of it. */
        fun lamportsFact(label: String): Long = text(label).removePrefix(UP_TO).removeSuffix(" lamports").toLong()
    }

    private fun MutableMap<FieldPath, Any>.field(path: String, value: Any) {
        put(FieldPath(path), value)
    }

    private companion object {
        /** The fixture with one SOL transfer, and no token or compute budget instruction. */
        const val SOL_FIXTURE = "legacy-sol-transfer"

        const val LAMPORT_DECIMALS = 9
        const val UP_TO = "up to "
        const val NO_NEW_AUTHORITY = "None (the authority is removed for good)"
        const val BASE_UNITS_SUFFIX = " base units, decimals unknown"

        /** The rows that name an account of the message as a whole. */
        val ACCOUNT_LABELS = setOf("Signer", "Fee Payer", "Other Required Signer", "Unused Account", "Unused Lookup Account")

        /** Whether a row starts an instruction: a known program's row, or a raw instruction's program row. */
        fun isInstructionStart(label: String): Boolean =
            label == "Program" || label == "Unknown Program" || label.startsWith("Program not decoded")

        /** A decimal amount, written with [decimals] places, as its exact integer count. */
        fun scaled(number: String, decimals: Int): ULong = BigDecimal(number).movePointRight(decimals).toBigIntegerExact().toString().toULong()

        fun idempotentOf(text: String): Boolean = when (text) {
            "only if missing" -> true
            "fails if it exists" -> false
            else -> error("\"$text\" is not a create mode the review shows")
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
