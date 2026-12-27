package app.airvault.chains.solana.signer

import app.airvault.chains.solana.SOLANA_DEVNET
import app.airvault.chains.solana.SOLANA_MAINNET
import app.airvault.chains.solana.SOLANA_TESTNET
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NOT_PRINTABLE_NOTE
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.OUTSIDE_BASIC_LATIN_NOTE
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.Warning
import app.airvault.core.model.checked
import app.airvault.core.model.outsideBasicLatin
import app.airvault.core.model.printableEscaped
import app.airvault.core.model.trimmedText
import app.airvault.core.model.unsignedBig
import app.airvault.core.model.unsignedText
import app.airvault.core.model.utf8Hex
import fr.acinq.bitcoin.Base58

/** The label the owner ticks for an instruction Lensly does not read. Sentence case, beside its checkbox. */
private const val UNDERSTAND = "I understand Lensly cannot say what this does."

/** The label the owner ticks for an instruction that hands control to another address. Sentence case, beside its checkbox. */
private const val ACK_CONTROL = "I understand this gives another address control."

/** The label the owner ticks for a durable nonce whose authority is not this account. Sentence case, beside its checkbox. */
private const val ACK_NONCE_AUTHORITY = "I understand the nonce authority is not this account."

/** The longest address shown whole in a fact. A longer one is shortened to its first and last characters. */
private const val SHORT_ADDRESS_LIMIT = 16

/** The decimal places of a lamport: one SOL is 10^9 lamports. */
private const val LAMPORT_DECIMALS = 9

/** The note under the origin the wallet names. The origin is the wallet's word, so the review says Lensly cannot check it. */
private const val ORIGIN_NOTE = "Named by the wallet. Lensly cannot verify it."

/** The label of the origin a request names. The request sets it, so the review does not vouch for it. Same label as the EVM review. */
private const val CLAIMED_ORIGIN_LABEL = "Claimed by Request (Not Verified)"

/** The decoded fields of a Solana request, as the review names them. */
internal object Fields {
    val signer = FieldPath("solana.signer")
    val origin = FieldPath("solana.origin")
    val cluster = FieldPath("solana.cluster")
    val applicationDomain = FieldPath("solana.applicationDomain")
    val text = FieldPath("solana.text")
    val feePayer = FieldPath("solana.feePayer")
    val otherSigner = FieldPath("solana.otherSigner")
    val unusedAccount = FieldPath("solana.unusedAccount")
    val format = FieldPath("solana.format")
    val recentBlockhash = FieldPath("solana.recentBlockhash")
    val numRequiredSignatures = FieldPath("solana.numRequiredSignatures")
    val baseFee = FieldPath("solana.baseFee")
    val instructions = FieldPath("solana.instructions")
    val maxFee = FieldPath("solana.maxFee")
    val priorityFee = FieldPath("solana.priorityFee")
    val program = FieldPath("solana.program")
    val from = FieldPath("solana.from")
    val to = FieldPath("solana.to")
    val lamports = FieldPath("solana.lamports")
    val source = FieldPath("solana.source")
    val destination = FieldPath("solana.destination")
    val authority = FieldPath("solana.authority")
    val amount = FieldPath("solana.amount")
    val decimals = FieldPath("solana.decimals")
    val mint = FieldPath("solana.mint")
    val owner = FieldPath("solana.owner")
    val payer = FieldPath("solana.payer")
    val account = FieldPath("solana.account")
    val idempotent = FieldPath("solana.idempotent")
    val nonceAccount = FieldPath("solana.nonceAccount")
    val funder = FieldPath("solana.funder")
    val seedBase = FieldPath("solana.seedBase")
    val seedText = FieldPath("solana.seedText")
    val units = FieldPath("solana.computeUnitLimit")
    val microLamports = FieldPath("solana.computeUnitPrice")
    val heapBytes = FieldPath("solana.heapSize")
    val dataLimitBytes = FieldPath("solana.accountDataLimit")
    val delegate = FieldPath("solana.delegate")
    val newAuthority = FieldPath("solana.newAuthority")
    val authorityType = FieldPath("solana.authorityType")
    val space = FieldPath("solana.space")
    val data = FieldPath("solana.data")
    val accounts = FieldPath("solana.accounts")
    val version = FieldPath("solana.version")
    val numReadonlySigned = FieldPath("solana.numReadonlySignedAccounts")
    val numReadonlyUnsigned = FieldPath("solana.numReadonlyUnsignedAccounts")
    val accountKeys = FieldPath("solana.accountKeys")
    val writable = FieldPath("solana.writable")
    val unusedWritable = FieldPath("solana.unusedWritable")
    val programIndex = FieldPath("solana.programIndex")
    val accountIndices = FieldPath("solana.accountIndices")
    val addressTableLookups = FieldPath("solana.addressTableLookups")
    val instructionKind = FieldPath("solana.instructionKind")
    val sysvar = FieldPath("solana.sysvar")
    val createPrograms = FieldPath("solana.createPrograms")
}

/**
 * The review of this request (spec 3.2), with the coverage check applied: a field the parser read that no row shows is a BLOCK. The header,
 * the sentence, the facts, the rows and the warnings are the ones the Solana review has always shown.
 */
fun SolanaRequestReview.toReview(): Review {
    val chain = clusterChain(cluster)
    val parts = accounting(chain)
    val decoded = decodedPaths()
    val excluded = parts.flatMap { it.excluded.entries }.associate { it.key to it.value }
    require(decoded.containsAll(excluded.keys)) { "an excluded field is not decoded" }
    return Review(
        title = "Review",
        chain = chain,
        // A message commits to no cluster, so the cluster the request states is shown only in its own row, never as a testnet mark.
        network = NetworkLabel(name = "Solana", testnet = false, detail = null, row = clusterRow()),
        summary = listOf(sentence()),
        facts = facts(),
        sections = listOf(ReviewSection(if (message == null) "Message" else "Instructions", parts.flatMap { it.rows })),
        warnings = warnings.map(::warningOf),
        coverage = Coverage(decoded, excluded),
    ).checked()
}

/**
 * The decoded set (FS-656-P1): the paths of the signed list, the transaction's ([paths]) or the off-chain message's, and the few the review
 * reads from the request beside the signed bytes: the signer, the origin the wallet names, the cluster and the instruction count. It is never
 * computed from the rows, so a signed value that no row shows and no exclusion names blocks the review.
 */
private fun SolanaRequestReview.decodedPaths(): Set<FieldPath> = buildSet {
    add(Fields.signer)
    if (origin != null) add(Fields.origin)
    add(Fields.cluster)
    offchainMessage?.let { offchain -> offchain.signedFields().forEach { addAll(it.paths(signer)) } }
    if (message != null) {
        add(Fields.instructions)
        addAll(signedFields().paths(signer))
    }
}

/** The text of each warning the review shows, in the order the review holds them. */
fun solanaWarningText(warning: SolanaWarning): String = when (warning) {
    SolanaWarning.UNKNOWN_PROGRAM ->
        "Unknown or undecoded instruction. Lensly does not read it, so Lensly cannot say what it does. Its raw bytes are shown below."
    SolanaWarning.NONCE_AUTHORITY_NOT_SIGNER ->
        "Nonce authority is not this account. Only the authority can advance a durable nonce, and this account is not the authority. " +
            "For a new nonce account, the authority can also withdraw all of its deposit."
    SolanaWarning.DURABLE_NONCE ->
        "Durable nonce. This transaction has no expiry. It stays valid until the nonce advances, and advancing the nonce cancels it."
    SolanaWarning.LOOKUP_TABLE ->
        "Some accounts come from address lookup tables. Lensly cannot check those addresses offline."
    SolanaWarning.UNKNOWN_TOKEN ->
        "Unknown token. This mint is not in Lensly's token list, so Lensly shows its address and cannot name the token."
    SolanaWarning.DECIMALS_UNKNOWN ->
        "Decimals unknown. A plain token Transfer does not name its mint, so its amount is shown in base units."
    SolanaWarning.TOKEN_2022 ->
        "Token-2022 token. Its mint may carry extensions that Lensly cannot read offline. A transfer fee means the recipient can get " +
            "less than the amount shown. A transfer hook runs another program on each transfer. A permanent delegate can move the tokens later."
    SolanaWarning.HANDS_OVER_CONTROL ->
        "This gives another address control. An approval lets its delegate spend the tokens, and an authority change lets the new authority " +
            "act as the owner. Check that you trust the address shown."
    SolanaWarning.ZERO_APPROVAL ->
        "Approval of 0. It gives its delegate no amount to spend, and it takes the place of any earlier approval on the same token account."
    SolanaWarning.REMOVES_AUTHORITY ->
        "Authority removal. An authority change here names no new authority. It can be permanent: a removed mint or freeze authority " +
            "cannot be set again."
    SolanaWarning.NEW_ACCOUNT_OWNER ->
        "New account for another program. The account is given to a program that is not the System Program or a token program. That " +
            "program decides what the deposit can do. Check the owner program shown."
    // Word for word from the approved frame lensly-sol (#2807).
    SolanaWarning.CANCEL ->
        "This uses the durable nonce of your nonce account and sends 0 SOL to this same account. A pending send that uses the same nonce can " +
            "no longer land if this one lands first."
    SolanaWarning.CLOSE_TO_OTHER_ADDRESS ->
        "Remaining SOL goes to another address. Closing the token account sends its remaining SOL to an address that is not this account. " +
            "Check the address shown."
}

/** The chain a cluster is: mainnet-beta when the request states none, as Lensly's Solana family is. */
private fun clusterChain(cluster: SolCluster?): ChainId = when (cluster) {
    SolCluster.DEVNET -> SOLANA_DEVNET
    SolCluster.TESTNET -> SOLANA_TESTNET
    SolCluster.MAINNET_BETA, null -> SOLANA_MAINNET
}

/** The network row of the header: the cluster that Lumio states, marked as stated by Lumio, or "Not stated" when the request names none. */
private fun SolanaRequestReview.clusterRow(): ReviewRow {
    val value = cluster?.let { "${clusterName(it)} (stated by Lumio)" } ?: "Not stated"
    return ReviewRow("Network", DisplayValue.Text(value), Fields.cluster)
}

/** The name of a cluster a request states. Mainnet-beta is named as the mainnet, and devnet and testnet as the test networks. */
private fun clusterName(cluster: SolCluster): String = when (cluster) {
    SolCluster.MAINNET_BETA -> "Solana Mainnet"
    SolCluster.DEVNET -> "Solana Devnet"
    SolCluster.TESTNET -> "Solana Testnet"
}

/**
 * The summary at the top of the review. It is a [SummaryPart.Send] when there is exactly one transfer, in SOL or in a token, sent from its
 * authority to its receiving account. Otherwise it says what is signed.
 */
private fun SolanaRequestReview.sentence(): SummaryPart {
    if (offchainMessage != null) return SummaryPart.Text("Signs a message as text.")
    // A send is named only when it is the one instruction that moves value or control, so no deposit or approval hides behind it. An
    // instruction Lensly does not read could do anything, so with one beside it the headline stays neutral.
    val only = if (instructions.any { it is SolanaInstruction.Raw }) null else instructions.filter { it.movesValueOrControl }.singleOrNull()
    return when (only) {
        is SolanaInstruction.CreateNonceAccount -> SummaryPart.Text(
            "Create a nonce account ${accountText(only.account)}, deposit ${lamportsText(only.lamports)} SOL, " +
                "authority ${accountText(only.authority)}.",
        )
        is SolanaInstruction.SystemTransfer ->
            SummaryPart.Send(lamportsText(only.lamports), "SOL", accountText(only.from), accountText(only.to))
        is SolanaInstruction.TokenTransferChecked -> SummaryPart.Send(
            decimalText(only.amount, only.decimals),
            tokenOf(only.mint)?.symbol ?: unknownTokenText(only.decimals),
            accountText(only.authority),
            accountText(only.destination),
        )
        is SolanaInstruction.TokenTransfer ->
            SummaryPart.Send("${unsignedText(only.amount)}", "base units", accountText(only.authority), accountText(only.destination))
        else -> messageInstructionCount().let { SummaryPart.Text("Signs a transaction with $it ${if (it == 1) "instruction" else "instructions"}.") }
    }
}

/** Whether this instruction moves SOL or tokens, or hands control of an account over. A decoded instruction that does neither is not one. */
private val SolanaInstruction.movesValueOrControl: Boolean
    get() = this !is SolanaInstruction.Raw && this !is SolanaInstruction.AdvanceNonce && this !is SolanaInstruction.SetComputeUnitLimit &&
        this !is SolanaInstruction.SetComputeUnitPrice && this !is SolanaInstruction.SetHeapSize &&
        this !is SolanaInstruction.SetAccountDataLimit && this !is SolanaInstruction.AssociatedTokenCreate

/**
 * The short facts under the sentence: the instruction count, the fee payer, the base, priority and most fee in lamports, and the mint when a
 * single mint is named. A priority fee and a maximum fee that rest on the default compute limit say "up to", since the default is an upper
 * bound. The fee payer and the mint are shortened here, as the sentence shortens addresses. A cancel ([SolanaRequestReview.isCancel]) shows
 * its nonce account in place of the fee payer, as the approved frame lensly-sol draws it (#2807); the Fee Payer row stays in its section.
 */
private fun SolanaRequestReview.facts(): List<ReviewRow> {
    val feePayer = feePayer ?: return emptyList()
    val bound = if (priorityFeeIsBound) "up to " else ""
    return buildList {
        add(ReviewRow("Instructions", DisplayValue.Text(messageInstructionCount().toString()), Fields.instructions))
        val nonce = (instructions.firstOrNull() as? SolanaInstruction.AdvanceNonce)?.nonceAccount?.takeIf { isCancel }
        if (nonce is SolanaMessageAccount.Static) {
            // In groups of 4 cut to its two ends, as the frame draws it.
            add(ReviewRow("Nonce Account", DisplayValue.Text(AddressGroups.ends(nonce.address), mono = true), Fields.nonceAccount))
        } else {
            add(ReviewRow("Fee Payer", DisplayValue.Text(shortAddress(feePayer), mono = true), Fields.feePayer))
        }
        add(ReviewRow("Base Fee", DisplayValue.Text("${unsignedText(baseFeeLamports)} lamports", mono = true), Fields.baseFee))
        add(ReviewRow("Priority Fee", DisplayValue.Text("$bound${unsignedText(priorityFeeLamports)} lamports", mono = true), Fields.priorityFee))
        add(ReviewRow("Max Fee", DisplayValue.Text("$bound${unsignedText(maxFeeLamports)} lamports", mono = true), Fields.maxFee))
        mints.singleOrNull()?.let { add(ReviewRow("Mint", DisplayValue.Text(mintText(it), mono = true), Fields.mint)) }
    }
}

/** How many instructions the message holds. A nonce setup is two of them and one decoded instruction, so this counts the message. */
private fun SolanaRequestReview.messageInstructionCount(): Int = message?.instructions?.size ?: instructions.size

/** The rows one instruction shows. A known instruction names its program first, by its ID. A raw instruction names its program in its own rows. */
private fun SolanaRequestReview.instructionRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> {
    val details = detailRows(instruction, chain)
    if (instruction is SolanaInstruction.Raw) return details
    return listOf(accountRow("Program", chain, instruction.programId, Fields.program)) + details
}

private fun SolanaRequestReview.detailRows(instruction: SolanaInstruction, chain: ChainId): List<ReviewRow> = when (instruction) {
    is SolanaInstruction.SystemTransfer -> listOf(
        textRow("SOL Transfer", "${lamportsText(instruction.lamports)} SOL", Fields.lamports),
        accountRow("From", chain, instruction.from, Fields.from),
        accountRow("To", chain, instruction.to, Fields.to),
    )
    // A plain Transfer names no mint, so its amount is in base units and its decimals are not known.
    is SolanaInstruction.TokenTransfer -> listOf(
        textRow("Token Transfer", "${unsignedText(instruction.amount)} base units, decimals unknown", Fields.amount),
        accountRow("From Token Account", chain, instruction.source, Fields.source),
        accountRow("To Token Account", chain, instruction.destination, Fields.destination),
        accountRow("Authority", chain, instruction.authority, Fields.authority),
    )
    is SolanaInstruction.TokenTransferChecked -> {
        val token = tokenOf(instruction.mint)
        listOf(
            textRow("Token Transfer", tokenAmountText(instruction.amount, instruction.decimals, token), Fields.amount),
            textRow("Token", tokenNameText(token), Fields.mint),
            accountRow("Mint", chain, instruction.mint, Fields.mint),
            accountRow("From Token Account", chain, instruction.source, Fields.source),
            accountRow("To Token Account", chain, instruction.destination, Fields.destination),
            accountRow("Authority", chain, instruction.authority, Fields.authority),
        )
    }
    // The owner is the wallet the token account is made for. The token account is the one the program creates.
    is SolanaInstruction.AssociatedTokenCreate -> {
        val token = tokenOf(instruction.mint)
        listOf(
            textRow("Create Token Account", createFormText(instruction.form), Fields.idempotent),
            accountRow("Owner", chain, instruction.owner, Fields.owner),
            textRow("Token", tokenNameText(token), Fields.mint),
            accountRow("Mint", chain, instruction.mint, Fields.mint),
            accountRow("Token Account", chain, instruction.account, Fields.account),
            accountRow("Paid by", chain, instruction.payer, Fields.payer),
        )
    }
    is SolanaInstruction.AdvanceNonce -> listOf(
        accountRow("Uses Durable Nonce Account", chain, instruction.nonceAccount, Fields.nonceAccount),
        accountRow("Nonce Authority", chain, instruction.authority, Fields.authority),
    )
    is SolanaInstruction.CreateNonceAccount -> nonceSetupRows(instruction, chain)
    is SolanaInstruction.TokenApprove -> buildList {
        val token = instruction.mint?.let(::tokenOf)
        add(textRow("Token Approval", approvalAmountText(instruction, token), Fields.amount))
        add(accountRow("Delegate", chain, instruction.delegate, Fields.delegate))
        if (instruction.mint != null) {
            add(textRow("Token", tokenNameText(token), Fields.mint))
            add(accountRow("Mint", chain, instruction.mint, Fields.mint))
        }
        add(accountRow("Token Account", chain, instruction.source, Fields.source))
        add(accountRow("Owner", chain, instruction.owner, Fields.owner))
    }
    is SolanaInstruction.TokenSetAuthority -> listOf(
        textRow("Change Authority", authorityTypeText(instruction.authorityType), Fields.authorityType),
        accountRow("Token Account", chain, instruction.account, Fields.account),
        instruction.newAuthority?.let { accountRow("New Authority", chain, it, Fields.newAuthority) }
            ?: textRow("New Authority", removedAuthorityText(instruction.authorityType), Fields.newAuthority),
        accountRow("Current Authority", chain, instruction.currentAuthority, Fields.authority),
    )
    is SolanaInstruction.TokenCloseAccount -> listOf(
        accountRow("Close Token Account", chain, instruction.account, Fields.account),
        accountRow("Remaining SOL To", chain, instruction.destination, Fields.destination),
        accountRow("Owner", chain, instruction.owner, Fields.owner),
    )
    is SolanaInstruction.TokenBurn -> {
        val token = tokenOf(instruction.mint)
        listOf(
            textRow(
                "Token Burn",
                instruction.decimals?.let { tokenAmountText(instruction.amount, it, token) } ?: "${unsignedText(instruction.amount)} base units, decimals unknown",
                Fields.amount,
            ),
            textRow("Token", tokenNameText(token), Fields.mint),
            accountRow("Mint", chain, instruction.mint, Fields.mint),
            accountRow("From Token Account", chain, instruction.account, Fields.account),
            accountRow("Authority", chain, instruction.authority, Fields.authority),
        )
    }
    is SolanaInstruction.SystemCreateAccount -> listOf(
        accountRow("Create Account", chain, instruction.account, Fields.account),
        textRow("Deposit", "${lamportsText(instruction.lamports)} SOL", Fields.lamports),
        textRow("Space", "${unsignedText(instruction.space)} bytes", Fields.space),
        accountRow("Owner Program", chain, SolanaMessageAccount.Static(instruction.owner), Fields.owner),
        accountRow("Paid by", chain, instruction.funder, Fields.funder),
    )
    is SolanaInstruction.SystemAssign -> listOf(
        accountRow("Assign Account", chain, instruction.account, Fields.account),
        accountRow("New Owner Program", chain, SolanaMessageAccount.Static(instruction.owner), Fields.owner),
    )
    is SolanaInstruction.WithdrawNonce -> listOf(
        textRow("Nonce Withdrawal", "${lamportsText(instruction.lamports)} SOL", Fields.lamports),
        accountRow("From Nonce Account", chain, instruction.nonceAccount, Fields.nonceAccount),
        accountRow("To", chain, instruction.to, Fields.to),
        accountRow("Nonce Authority", chain, instruction.authority, Fields.authority),
    )
    is SolanaInstruction.AuthorizeNonce -> listOf(
        accountRow("Change Nonce Authority", chain, instruction.nonceAccount, Fields.nonceAccount),
        accountRow("New Nonce Authority", chain, instruction.newAuthority, Fields.newAuthority),
        accountRow("Current Nonce Authority", chain, instruction.currentAuthority, Fields.authority),
    )
    is SolanaInstruction.SetComputeUnitLimit -> listOf(textRow("Compute Limit", "${unsignedText(instruction.units)} units", Fields.units))
    is SolanaInstruction.SetComputeUnitPrice ->
        listOf(textRow("Compute Price", "${unsignedText(instruction.microLamports)} micro-lamports per unit", Fields.microLamports))
    is SolanaInstruction.SetHeapSize -> listOf(textRow("Heap Size", "${unsignedText(instruction.bytes)} bytes", Fields.heapBytes))
    is SolanaInstruction.SetAccountDataLimit -> listOf(textRow("Account Data Limit", "${unsignedText(instruction.bytes)} bytes", Fields.dataLimitBytes))
    is SolanaInstruction.Raw -> rawRows(instruction, chain)
}

/**
 * The rows of an instruction Lensly does not read: its program, its data, and each account with the roles the message gives it, so the
 * owner sees which accounts sign and which are writable. A program Lensly reads in other instructions is not called unknown.
 */
private fun SolanaRequestReview.rawRows(raw: SolanaInstruction.Raw, chain: ChainId): List<ReviewRow> = buildList {
    add(accountRow(if (raw.knownProgram) NOT_DECODED else "Unknown Program", chain, raw.programId, Fields.program))
    add(textRow("Instruction Data", "0x" + raw.dataHex, Fields.data))
    if (raw.accounts.isEmpty()) add(textRow("Accounts", "none", Fields.accounts))
    raw.accounts.zip(raw.accountIndices).forEach { (account, index) ->
        val roles = message?.roles(index)
        add(accountRow(if (roles == null) "Account" else "Account ($roles)", chain, account, Fields.accounts))
    }
}

/** The label of a program Lensly reads in other instructions, for an instruction it does not read. */
private const val NOT_DECODED = "Program not decoded: instruction is not read"

/**
 * The rows of a nonce setup: the account it creates, and when the account is derived from a seed, the base and the seed. Then its deposit,
 * its authority, and who pays for it. The deposit is not rent: the authority can withdraw all of it.
 */
private fun nonceSetupRows(instruction: SolanaInstruction.CreateNonceAccount, chain: ChainId): List<ReviewRow> = buildList {
    add(accountRow("Create a Nonce Account", chain, instruction.account, Fields.account))
    instruction.seed?.let {
        add(accountRow("Base Account", chain, it.base, Fields.seedBase))
        add(seedRow(it.text))
    }
    add(textRow("Deposit", "${lamportsText(instruction.lamports)} SOL", Fields.lamports))
    add(accountRow("Nonce Authority", chain, instruction.authority, Fields.authority))
    add(accountRow("Paid by", chain, instruction.funder, Fields.funder))
}

/** The amount an approval lets the delegate spend. An unchecked approval names no mint, so its amount is in base units. */
private fun approvalAmountText(approval: SolanaInstruction.TokenApprove, token: SolanaToken?): String =
    approval.decimals?.let { tokenAmountText(approval.amount, it, token) } ?: "${unsignedText(approval.amount)} base units, decimals unknown"

/** A removed mint or freeze authority cannot be set again. A close authority can, and other types are not known to Lensly (#4083). */
private fun removedAuthorityText(type: Int): String =
    if (type == 0 || type == 1) "None (the authority is removed for good)" else "None (the authority is removed)"

/** The authority an SPL Token SetAuthority changes. Token-2022 adds more types, which are shown by number. */
private fun authorityTypeText(type: Int): String = when (type) {
    0 -> "Mint tokens"
    1 -> "Freeze account"
    2 -> "Account owner"
    3 -> "Close account"
    else -> "Authority type $type"
}

private fun textRow(label: String, value: String, field: FieldPath) = ReviewRow(label, DisplayValue.Text(value), field)

/**
 * The nonce seed as the review shows it: its text with a backslash, line break, tab and Unicode line or paragraph separator escaped, so a
 * seed cannot wrap the row. A seed with a character outside basic Latin carries the note that other text can look the same. Otherwise its
 * UTF-8 bytes in hex, with the note that says so.
 */
private fun seedRow(seed: String): ReviewRow =
    printableEscaped(seed)?.let { ReviewRow("Seed", DisplayValue.Text(it), Fields.seedText, notes = basicLatinNotes(seed)) }
        ?: ReviewRow("Seed", DisplayValue.Text(utf8Hex(seed)), Fields.seedText, notes = listOf(NOT_PRINTABLE_NOTE))

/** The note of a row that shows [text] as text (signed text or the claimed origin): with a character outside basic Latin, other text can look the same. */
private fun basicLatinNotes(text: String): List<String> = if (outsideBasicLatin(text)) listOf(OUTSIDE_BASIC_LATIN_NOTE) else emptyList()

private fun accountRow(label: String, chain: ChainId, account: SolanaMessageAccount, field: FieldPath) =
    ReviewRow(label, accountValue(chain, account), field)

/** An account as a value: its base58 address, or for an account from a lookup table, the table and index, which Lensly cannot check offline. */
private fun accountValue(chain: ChainId, account: SolanaMessageAccount): DisplayValue = when (account) {
    is SolanaMessageAccount.Static -> DisplayValue.Address(chain, account.address)
    is SolanaMessageAccount.Lookup -> DisplayValue.Text(accountText(account))
}

/** The text an account shows as: its base58 address. A lookup-table account shows the table, the index and the note that Lensly cannot check it offline. */
private fun accountText(account: SolanaMessageAccount): String = when (account) {
    is SolanaMessageAccount.Static -> account.address
    is SolanaMessageAccount.Lookup ->
        "lookup table ${account.tableAddress}, index ${account.tableIndex} (can't be checked offline)"
}

private fun mintText(mint: SolanaMessageAccount): String = when (mint) {
    is SolanaMessageAccount.Static -> shortAddress(mint.address)
    is SolanaMessageAccount.Lookup -> accountText(mint)
}

/** An address shortened to its first and last characters, for a fact with no room for the full one. */
private fun shortAddress(address: String): String =
    if (address.length <= SHORT_ADDRESS_LIMIT) address else "${address.take(10)}...${address.takeLast(6)}"

/** A lamport count as SOL, with no trailing zeros. */
private fun lamportsText(lamports: ULong): String = decimalText(lamports, LAMPORT_DECIMALS)

private fun decimalText(amount: ULong, decimals: Int): String = trimmedText(unsignedBig(amount), decimals)

/**
 * An amount in a token's units, with the token's symbol when the token is known. An unknown token's amount keeps the decimals the
 * transfer names, which the chain checks, says the token is unknown, and names the decimal places the amount is written with.
 */
private fun tokenAmountText(amount: ULong, decimals: Int, token: SolanaToken?): String {
    val number = decimalText(amount, decimals)
    return if (token == null) "$number ${unknownTokenText(decimals)}" else "$number ${token.symbol}"
}

/** The name of an unlisted token, with the decimal places its amount is written with. */
private fun unknownTokenText(decimals: Int): String {
    val places = if (decimals == 1) "1 decimal" else "$decimals decimals"
    return "of an unknown token ($places)"
}

/** The name of a token, with its symbol in brackets. When the name is the symbol, the symbol alone. */
private fun tokenNameText(token: SolanaToken?): String = when {
    token == null -> "Unknown token"
    token.name.equals(token.symbol, ignoreCase = true) -> token.symbol
    else -> "${token.name} (${token.symbol})"
}

private fun warningOf(warning: SolanaWarning): Warning = when (warning) {
    SolanaWarning.UNKNOWN_PROGRAM ->
        Warning(Danger.DANGER, "solana.unknown-program", solanaWarningText(warning), acknowledge = UNDERSTAND)
    SolanaWarning.NONCE_AUTHORITY_NOT_SIGNER ->
        Warning(Danger.DANGER, "solana.nonce-authority", solanaWarningText(warning), acknowledge = ACK_NONCE_AUTHORITY)
    SolanaWarning.DURABLE_NONCE -> Warning(Danger.INFO, "solana.durable-nonce", solanaWarningText(warning))
    SolanaWarning.LOOKUP_TABLE -> Warning(Danger.CAUTION, "solana.lookup-table", solanaWarningText(warning))
    SolanaWarning.UNKNOWN_TOKEN -> Warning(Danger.CAUTION, "solana.unknown-token", solanaWarningText(warning))
    SolanaWarning.DECIMALS_UNKNOWN -> Warning(Danger.CAUTION, "solana.decimals-unknown", solanaWarningText(warning))
    SolanaWarning.TOKEN_2022 -> Warning(Danger.CAUTION, "solana.token-2022", solanaWarningText(warning))
    SolanaWarning.HANDS_OVER_CONTROL ->
        Warning(Danger.DANGER, "solana.hands-over-control", solanaWarningText(warning), acknowledge = ACK_CONTROL)
    SolanaWarning.ZERO_APPROVAL -> Warning(Danger.INFO, "solana.zero-approval", solanaWarningText(warning))
    SolanaWarning.REMOVES_AUTHORITY -> Warning(Danger.CAUTION, "solana.removes-authority", solanaWarningText(warning))
    SolanaWarning.NEW_ACCOUNT_OWNER -> Warning(Danger.CAUTION, "solana.new-account-owner", solanaWarningText(warning))
    SolanaWarning.CLOSE_TO_OTHER_ADDRESS -> Warning(Danger.CAUTION, "solana.close-to-other-address", solanaWarningText(warning))
    SolanaWarning.CANCEL -> Warning(Danger.CAUTION, "solana.cancel", solanaWarningText(warning))
}

/** The signers of an off-chain message other than the signing account, in the order the message gives them. */
private fun SolanaRequestReview.offchainOtherSigners(keys: List<ByteArray>): List<ByteArray> =
    keys.filterNot { it.contentEquals(signer) }

/** The Create Token Account row: each data form of the create has its own text, so the row reads back to the signed bytes. */
private fun createFormText(form: CreateForm): String = when (form) {
    CreateForm.BARE -> "fails if it exists"
    CreateForm.CREATE -> "fails if it exists (form 0)"
    CreateForm.IDEMPOTENT -> "only if missing"
}

/** The format of an off-chain message, as the review names it. */
private fun formatText(format: SolanaOffchainMessage.Format): String = when (format) {
    SolanaOffchainMessage.Format.RESTRICTED_ASCII -> "Restricted ASCII"
    SolanaOffchainMessage.Format.LIMITED_UTF8 -> "Limited UTF-8"
}

/**
 * One part of the review: the rows it shows, and the decoded fields it excludes, each under its reason. A decoded field that no row shows
 * must be excluded here, or the review blocks the request. The decoded fields come from the signed list ([decodedPaths]), not from here.
 */
private class Accounted(val rows: List<ReviewRow>, val excluded: Map<FieldPath, String> = emptyMap())

/**
 * The parts of the review, in the order its rows show them: the signer, an off-chain message, for a transaction each signed field in the
 * order the message encodes them, and last the origin the wallet names, so it is below each recipient and amount of the transaction. The
 * section of a send's cancel ([SolanaCancelShape.shownIn]), which pays the signing account with value 0, is added after it.
 */
private fun SolanaRequestReview.accounting(chain: ChainId): List<Accounted> = buildList {
    add(Accounted(listOf(ReviewRow("Signer", DisplayValue.Address(chain, signerAddress), Fields.signer))))
    offchainMessage?.let { add(offchainAccounted(it, chain)) }
    if (message != null) signedFields().forEach { add(accounted(it, chain)) }
    origin?.let { add(Accounted(listOf(ReviewRow(CLAIMED_ORIGIN_LABEL, DisplayValue.Text(it), Fields.origin, notes = listOf(ORIGIN_NOTE) + basicLatinNotes(it))))) }
}

/**
 * What one signed field accounts for: the rows that show it, and the exclusions it names with their reasons. The version
 * and the lookups, the header counts and the writable flags are excluded under their reasons; the key table has its own part.
 */
private fun SolanaRequestReview.accounted(field: SolanaSignedField, chain: ChainId): Accounted = when (field) {
    is SolanaSignedField.Version -> if (field.version == SolanaMessage.Version.V0) {
        Accounted(emptyList(), mapOf(Fields.version to VERSION_REASON, Fields.addressTableLookups to LOOKUP_REASON))
    } else {
        Accounted(emptyList(), mapOf(Fields.version to VERSION_REASON))
    }
    is SolanaSignedField.RequiredSignatures -> Accounted(emptyList(), mapOf(Fields.numRequiredSignatures to REQUIRED_SIGNATURES_REASON))
    is SolanaSignedField.ReadonlySigned -> Accounted(emptyList(), mapOf(Fields.numReadonlySigned to ROLE_REASON))
    is SolanaSignedField.ReadonlyUnsigned -> Accounted(emptyList(), mapOf(Fields.numReadonlyUnsigned to ROLE_REASON))
    is SolanaSignedField.AccountKeys -> keysAccounted(field, chain)
    is SolanaSignedField.RecentBlockhash ->
        Accounted(listOf(ReviewRow("Recent Blockhash", DisplayValue.Text(Base58.encode(field.hash)), Fields.recentBlockhash)))
    is SolanaSignedField.Instruction -> Accounted(instructionRows(field.decoded, chain), instructionExclusions(field.paths))
    is SolanaSignedField.Lookup -> Accounted(emptyList(), mapOf(Fields.addressTableLookups to LOOKUP_REASON))
}

/**
 * The key table's part: the fee payer, the other required signers and the accounts no instruction uses, each shown by address, and the
 * table's order and writable flags, excluded under their reasons. The addresses are the field's own keys, which the message encodes.
 */
private fun SolanaRequestReview.keysAccounted(field: SolanaSignedField.AccountKeys, chain: ChainId): Accounted {
    val others = otherRequiredSigners
    val unused = unusedAccounts
    val rows: List<ReviewRow> = buildList {
        add(ReviewRow("Fee Payer", DisplayValue.Address(chain, Base58.encode(field.keys[0])), Fields.feePayer))
        others.forEach { add(ReviewRow("Other Required Signer", DisplayValue.Address(chain, it), Fields.otherSigner)) }
        unused.forEach {
            add(accountRow(if (it is SolanaMessageAccount.Lookup) "Unused Lookup Account" else "Unused Account", chain, it, Fields.unusedAccount))
        }
    }
    val excluded: Map<FieldPath, String> = buildMap {
        put(Fields.accountKeys, KEY_ORDER_REASON)
        put(Fields.programIndex, KEY_ORDER_REASON)
        put(Fields.accountIndices, KEY_ORDER_REASON)
        put(Fields.writable, ROLE_REASON)
        if (unused.isNotEmpty()) put(Fields.unusedWritable, UNUSED_REASON)
    }
    return Accounted(rows, excluded)
}

/** The part of an off-chain message: its other signers, its application domain, its format and its text. Each one is shown, so none is excluded. */
private fun SolanaRequestReview.offchainAccounted(offchain: SolanaOffchainMessage, chain: ChainId): Accounted {
    // The other signers come first, as the review has always shown them, then the application domain, the format and the message.
    val fields = offchain.signedFields()
    val rows: List<ReviewRow> = fields.filterIsInstance<SolanaOffchainField.Signers>().flatMap { offchainRows(it, chain) } +
        fields.filterNot { it is SolanaOffchainField.Signers }.flatMap { offchainRows(it, chain) }
    return Accounted(rows)
}

/** The rows that one off-chain field shows: each other signer, or the application domain, the format or the message. */
private fun SolanaRequestReview.offchainRows(field: SolanaOffchainField, chain: ChainId): List<ReviewRow> = when (field) {
    is SolanaOffchainField.ApplicationDomain ->
        listOf(ReviewRow("Application Domain", DisplayValue.Address(chain, Base58.encode(field.bytes)), Fields.applicationDomain))
    is SolanaOffchainField.Format -> listOf(ReviewRow("Format", DisplayValue.Text(formatText(field.format)), Fields.format))
    is SolanaOffchainField.Signers -> offchainOtherSigners(field.keys).map {
        ReviewRow("Other Signer", DisplayValue.Address(chain, Base58.encode(it)), Fields.otherSigner)
    }
    is SolanaOffchainField.Text -> listOf(ReviewRow("Message", DisplayValue.Text(field.text), Fields.text, notes = basicLatinNotes(field.text)))
}

/** The exclusions of an instruction: each of its decoded paths that the review does not show, under its reason. */
private fun instructionExclusions(decodedPaths: Set<FieldPath>): Map<FieldPath, String> = mapOf(
    Fields.decimals to DECIMALS_REASON,
    Fields.instructionKind to KIND_REASON,
    Fields.sysvar to SYSVAR_REASON,
    Fields.createPrograms to CREATE_PROGRAMS_REASON,
).filterKeys { it in decodedPaths }

/** The reason for an amount's decimal places: the amount row shows the amount in the places the instruction names. */
private const val DECIMALS_REASON =
    "the amount row (Token Transfer, Token Approval or Token Burn) shows the amount in the decimal places the instruction names: " +
        "a known token by its symbol, an unknown token as 'an unknown token' with its decimal count in brackets"

/**
 * The reason for the read-only header counts, the account roles and the writable flags. They decide only whether an account may be
 * written. The decoded programs never branch on the flag, so another flag makes the transaction fail or leaves its effect unchanged.
 */
private const val ROLE_REASON =
    "these decide only whether an account may be written; the shown program, data and accounts decide what each instruction does, " +
        "so another flag either makes the transaction fail or leaves its effect unchanged; it cannot change where value goes"

/**
 * The reason for the header's count of required signatures: the signer, fee payer and other required signer rows show each required
 * signer's address once, so their number is the count (#2219).
 */
private const val REQUIRED_SIGNATURES_REASON = "the count of required signers is the number of signer addresses this review shows"

/** The reason for the key table and the indices: each key is shown by its row or excluded under its own reason. */
private const val KEY_ORDER_REASON =
    "each key is shown by address in its row or is excluded under its own reason; the order only encodes which key a row names"

/** The reason for the version byte: a v0 message with no lookups means the same as a legacy one, and its lookups are shown in their rows. */
private const val VERSION_REASON = "same meaning, encoding only: a v0 message names its lookup tables in its rows"

/** The reason for a v0 message's lookup tables: each slot is shown by table and index in its row, and the grouping only encodes it. */
private const val LOOKUP_REASON = "each slot is shown by table and index in its account row; the grouping and order only encode it"

/** The reason for an account that no instruction uses: no program receives it, so its writable flag changes nothing it does. */
private const val UNUSED_REASON = "referenced by no instruction, so no program receives the account"

/** The reason for an instruction's kind and layout: its row names the kind, and the decoder reads only that exact layout. */
private const val KIND_REASON =
    "the row names the instruction's kind, and the decoder reads only that kind's exact layout, whose values the rows show"

/** The reason for a sysvar account: the decoder reads the instruction only when the account is that sysvar. */
private const val SYSVAR_REASON = "the decoder reads this instruction only when the account is the named system sysvar"

/** The reason for the accounts a create calls: the decoder reads the create only with the System Program and an SPL token program. */
private const val CREATE_PROGRAMS_REASON = "the decoder reads this create only with the System Program and an SPL token program"
