package app.lumio.market.sign

import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestReview
import app.airvault.chains.solana.signer.SolanaToken
import app.airvault.chains.solana.signer.SolanaTokenList
import app.airvault.chains.solana.signer.SolanaWarning
import app.airvault.chains.solana.signer.solanaWarningText
import app.lumio.market.provider.solanaMessageOf
import app.lumio.market.sign.message.SignRefusal
import java.math.BigDecimal
import java.math.BigInteger

private const val SIGNATURE_BYTES = 64
private const val SOL_DECIMALS = 9

/** What Lumio makes of one Solana transaction of a site: ready for its sheet, or refused before Lensly sees it. */
sealed interface SolanaReading {
    /** [transaction] as the site built it, the [request] that asks Lensly for this account's signature, and what the [sheet] shows. */
    class Ready(
        val request: LenslyRequest.Solana,
        val sheet: SolanaSheet,
        private val transaction: ByteArray,
        private val slot: Int,
    ) : SolanaReading {
        /** The site's transaction with [signature] in this account's slot. Every other byte, and every other signature, is the site's own. */
        fun signed(signature: ByteArray): ByteArray = transaction.copyOf().also { signature.copyInto(it, slot) }
    }

    data class Refused(val refusal: SignRefusal) : SolanaReading
}

/**
 * The sign sheet of a transaction: the [warnings] that come first, what each instruction does, the network fee, the footer's [notes] and, when another
 * account pays the fee or signs too, the [payers].
 */
data class SolanaSheet(val warnings: List<String>, val blocks: List<SolanaBlock>, val fee: String, val notes: List<String>, val payers: SolanaBlock? = null)

/** One part of the sheet: its [title], if it has one, and its lines. */
data class SolanaBlock(val title: String?, val lines: List<SolanaLine> = emptyList())

sealed interface SolanaLine {
    /** A value beside its key, such as an amount. */
    data class Value(val key: String, val value: String) : SolanaLine

    /** A whole address under its key. A null key stands under the block's title. */
    data class Address(val key: String?, val address: String) : SolanaLine

    /** An account that an address lookup table holds: the table's whole address and the account's index in it. Neither app can check it offline. */
    data class Lookup(val key: String, val tableAddress: String, val index: Int) : SolanaLine
}

/**
 * Reads the serialized [transaction] that the site [host] asks the account at [accountIndex] of [accountKeys], the public keys of the wallet's
 * Solana accounts, to sign. Lensly's own request check runs first, so a transaction that Lensly refuses never reaches it. Everything on the sheet
 * comes from the bytes. A mint that [tokens], the bundled list, holds is named; any other keeps the warning that it has no name.
 */
fun readSolanaTransaction(
    host: String,
    transaction: ByteArray,
    accountKeys: List<ByteArray>,
    accountIndex: Int,
    fingerprint: Long,
    tokens: SolanaTokenList = SolanaTokenList.EMPTY,
    mayAddSignatureKeys: Boolean = false,
): SolanaReading {
    val message = solanaMessageOf(transaction) ?: return SolanaReading.Refused(SignRefusal.unreadable(host))
    val key = accountKeys[accountIndex]
    val request = LenslyRequest.Solana(accountIndex, key, fingerprint, message, host, mayAddSignatureKeys)
    val review = when (val checked = SolanaRequestCheck.check(request.request(ByteArray(16)), accountKeys, tokens)) {
        is SolanaRequestCheck.Result.Ok -> checked.review
        is SolanaRequestCheck.Result.Refused -> return SolanaReading.Refused(refusalOf(checked.reason))
    }
    val parsed = checkNotNull(review.message)
    val signer = parsed.accountKeys.indexOfFirst { it.contentEquals(key) }
    val slot = transaction.size - message.size - (parsed.header.numRequiredSignatures - signer) * SIGNATURE_BYTES
    return SolanaReading.Ready(request, sheetOf(host, review), transaction.copyOf(), slot)
}

private fun refusalOf(reason: String) = SignRefusal(
    if (reason == SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL) {
        "This transaction moves funds or control using an account from an address lookup table. Lensly cannot check that account offline and " +
            "refuses it, so Lumio did not pass it to Lensly."
    } else {
        "Lensly refuses this transaction, so Lumio did not pass it to Lensly. $reason"
    },
)

private const val UNREAD_WARNING = "Neither Lumio nor Lensly can confirm the amounts. This request can move funds from this account."
private const val KNOWN_UNREAD_WARNING = "Lumio could not read this instruction, so it cannot confirm what it moves."
private const val SEND_WARNING = "This sends your SOL to the address below. A sent amount cannot be taken back."
private const val MOVE_WARNING = "This request can move funds from this account."
private const val UNNAMED_TOKEN_WARNING = "Lumio cannot name this token. Check its mint address on Lensly."
private const val BASE_UNITS_WARNING = "This token transfer does not name its token, so its amount is in base units."

private fun sheetOf(host: String, review: SolanaRequestReview): SolanaSheet {
    val me = SolanaMessageAccount.Static(review.signerAddress)
    // Any instruction Lumio does not read keeps the sheet unread: its amount is not shown, whatever its program.
    val raw = review.instructions.filterIsInstance<SolanaInstruction.Raw>()
    val unread = raw.isNotEmpty()
    val blocks = review.instructions.mapNotNull { blockOf(it, me, review::tokenOf) }
        // The same program that Lumio does not read, called twice, is named once.
        .distinctBy { if (it.title == UNREAD_PROGRAM || it.title == UNREAD_INSTRUCTION) it else Any() }
    val transfer = review.instructions.filterIsInstance<SolanaInstruction.SystemTransfer>().singleOrNull()
    val onlySend = transfer != null && transfer.from == me && blocks.size == 1
    // A compute budget setting has no block, so these are the instructions that do something.
    val acting = review.instructions.filter { blockOf(it, me, review::tokenOf) != null }
    val removalOnly = acting.isNotEmpty() && acting.all(::removes)
    val first = when {
        // Lensly reads a known program's other instructions, so "neither app" is true only when a program neither reads is called.
        raw.any { !it.knownProgram } -> UNREAD_WARNING
        unread -> KNOWN_UNREAD_WARNING
        onlySend -> SEND_WARNING
        // The removal's own warning says what it does; nothing in it moves funds (#4083).
        removalOnly -> null
        else -> MOVE_WARNING
    }
    val rest = review.warnings.mapNotNull {
        when (it) {
            SolanaWarning.UNKNOWN_PROGRAM -> null
            SolanaWarning.UNKNOWN_TOKEN -> UNNAMED_TOKEN_WARNING
            SolanaWarning.DECIMALS_UNKNOWN -> BASE_UNITS_WARNING
            else -> solanaWarningText(it)
        }
    }
    val payers = buildList {
        val feePayer = SolanaMessageAccount.Static(checkNotNull(review.feePayer))
        if (feePayer != me) add(line("Fee Paid By", feePayer))
        review.otherRequiredSigners.forEach { add(SolanaLine.Address("Also Signed By", it)) }
    }
    val notes = if (unread) {
        listOf("Amounts shown on $host are the site's own claim.", "Lensly can show warnings and raw data instead of amounts.")
    } else {
        listOf("These come from the transaction itself, not from the page.", "Check the addresses and the amounts on Lensly before you sign.")
    }
    return SolanaSheet(
        warnings = listOfNotNull(first) + rest,
        blocks = blocks,
        fee = (if (review.priorityFeeIsBound) "Up to " else "") + sol(review.maxFeeLamports),
        notes = notes,
        payers = payers.takeIf { it.isNotEmpty() }?.let { SolanaBlock(null, it) },
    )
}

/** Whether [instruction] only takes something away: an approval of 0, or an authority change that names no new authority. */
private fun removes(instruction: SolanaInstruction): Boolean =
    (instruction is SolanaInstruction.TokenApprove && instruction.amount == 0uL) ||
        (instruction is SolanaInstruction.TokenSetAuthority && instruction.newAuthority == null)

private const val UNREAD_PROGRAM = "Program Lumio does not read"
private const val UNREAD_INSTRUCTION = "Instruction Lumio does not read"

/**
 * What [instruction] does, for the account [me], with each mint under the name [tokenOf] gives it. Null for a compute budget setting, whose whole
 * effect is in the network fee.
 */
private fun blockOf(
    instruction: SolanaInstruction,
    me: SolanaMessageAccount,
    tokenOf: (SolanaMessageAccount) -> SolanaToken?,
): SolanaBlock? = when (instruction) {
    is SolanaInstruction.SetComputeUnitLimit, is SolanaInstruction.SetComputeUnitPrice,
    is SolanaInstruction.SetHeapSize, is SolanaInstruction.SetAccountDataLimit,
    -> null
    // No amount and no account of a program Lumio does not read is shown: only the program that it calls.
    is SolanaInstruction.Raw -> SolanaBlock(
        if (instruction.knownProgram) UNREAD_INSTRUCTION else UNREAD_PROGRAM,
        listOf(line(null, instruction.programId)),
    )
    is SolanaInstruction.SystemTransfer -> SolanaBlock(
        null,
        listOfNotNull(
            SolanaLine.Value("Amount", sol(instruction.lamports)),
            line("From", instruction.from).takeIf { instruction.from != me },
            line("To", instruction.to),
        ),
    )
    is SolanaInstruction.TokenTransfer -> SolanaBlock(
        "Send a Token",
        listOfNotNull(
            SolanaLine.Value("Amount", "${instruction.amount} base units"),
            line("From Token Account", instruction.source),
            line("To Token Account", instruction.destination),
            line("Authority", instruction.authority).takeIf { instruction.authority != me },
        ),
    )
    is SolanaInstruction.TokenTransferChecked -> SolanaBlock(
        "Send a Token",
        listOfNotNull(
            SolanaLine.Value("Amount", decimal(instruction.amount, instruction.decimals)),
            name(tokenOf(instruction.mint)),
            line("Token Mint", instruction.mint),
            line("From Token Account", instruction.source),
            line("To Token Account", instruction.destination),
            line("Authority", instruction.authority).takeIf { instruction.authority != me },
        ),
    )
    is SolanaInstruction.AssociatedTokenCreate -> SolanaBlock(
        "Create a Token Account",
        listOfNotNull(
            line("Owner", instruction.owner),
            name(tokenOf(instruction.mint)),
            line("Token Mint", instruction.mint),
            line("Deposit Paid By", instruction.payer).takeIf { instruction.payer != me },
        ),
    )
    is SolanaInstruction.TokenApprove -> SolanaBlock(
        if (removes(instruction)) "Approval of 0" else "Approve a Spender",
        listOfNotNull(
            SolanaLine.Value(
                "Up To",
                instruction.decimals?.let { decimal(instruction.amount, it) } ?: "${instruction.amount} base units",
            ),
            instruction.mint?.let { name(tokenOf(it)) },
            instruction.mint?.let { line("Token Mint", it) },
            line("Token Account", instruction.source),
            line("Spender", instruction.delegate),
        ),
    )
    is SolanaInstruction.TokenSetAuthority -> SolanaBlock(
        "Change a Token Authority",
        listOf(
            SolanaLine.Value("Authority", authorityName(instruction.authorityType)),
            line("Account", instruction.account),
            instruction.newAuthority?.let { line("New Authority", it) } ?: SolanaLine.Value("New Authority", "None"),
        ),
    )
    is SolanaInstruction.TokenCloseAccount -> SolanaBlock(
        "Close a Token Account",
        listOf(line("Account", instruction.account), line("Remaining SOL To", instruction.destination)),
    )
    is SolanaInstruction.TokenBurn -> SolanaBlock(
        "Burn Tokens",
        listOfNotNull(
            SolanaLine.Value("Amount", instruction.decimals?.let { decimal(instruction.amount, it) } ?: "${instruction.amount} base units"),
            name(tokenOf(instruction.mint)),
            line("Token Mint", instruction.mint),
            line("Account", instruction.account),
        ),
    )
    is SolanaInstruction.AdvanceNonce -> SolanaBlock("Use a Durable Nonce", listOf(line("Nonce Account", instruction.nonceAccount)))
    is SolanaInstruction.CreateNonceAccount -> SolanaBlock(
        "Create a Nonce Account",
        listOf(
            SolanaLine.Value("Deposit", sol(instruction.lamports)),
            line("Nonce Account", instruction.account),
            line("Authority", instruction.authority),
        ),
    )
    is SolanaInstruction.SystemCreateAccount -> SolanaBlock(
        "Create an Account",
        listOf(
            SolanaLine.Value("Deposit", sol(instruction.lamports)),
            line("Account", instruction.account),
            SolanaLine.Address("Owner Program", instruction.owner),
        ),
    )
    is SolanaInstruction.SystemAssign -> SolanaBlock(
        "Hand an Account to a Program",
        listOf(line("Account", instruction.account), SolanaLine.Address("Program", instruction.owner)),
    )
    is SolanaInstruction.WithdrawNonce -> SolanaBlock(
        "Withdraw From a Nonce Account",
        listOf(
            SolanaLine.Value("Amount", sol(instruction.lamports)),
            line("Nonce Account", instruction.nonceAccount),
            line("To", instruction.to),
        ),
    )
    is SolanaInstruction.AuthorizeNonce -> SolanaBlock(
        "Change a Nonce Authority",
        listOf(line("Nonce Account", instruction.nonceAccount), line("New Authority", instruction.newAuthority)),
    )
}

private fun name(token: SolanaToken?): SolanaLine? = token?.let { SolanaLine.Value("Token", it.symbol) }

private fun line(key: String?, account: SolanaMessageAccount): SolanaLine = when (account) {
    is SolanaMessageAccount.Static -> SolanaLine.Address(key, account.address)
    is SolanaMessageAccount.Lookup -> SolanaLine.Lookup(key ?: "Program", account.tableAddress, account.tableIndex)
}

/** The names of the token program's authority types 0 to 3. A later type of Token-2022 is shown by its number. */
private fun authorityName(type: Int): String = listOf("Mint Tokens", "Freeze Accounts", "Account Owner", "Close Account").getOrNull(type) ?: "Type $type"

private fun sol(lamports: ULong): String = "${decimal(lamports, SOL_DECIMALS)} SOL"

private fun decimal(amount: ULong, decimals: Int): String =
    BigDecimal(BigInteger(amount.toString()), decimals).stripTrailingZeros().toPlainString()
