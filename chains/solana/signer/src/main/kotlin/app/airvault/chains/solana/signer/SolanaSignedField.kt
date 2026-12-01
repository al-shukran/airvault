package app.airvault.chains.solana.signer

import app.airvault.core.model.FieldPath
import app.lensly.core.solana.SolanaMessageEncoder

/**
 * One value a Solana transaction signature commits to: the wire bytes of the message are the encoding of these values and nothing else.
 * [signedFields] lists every one of a reviewed transaction, and [SolanaSigned] encodes that list alone. The `when` in [paths] has no `else`,
 * so a new kind does not compile until it names the review fields that show it, and the review's decoded set is those paths.
 */
sealed interface SolanaSignedField {
    /** The message version. A v0 message also carries its address-table lookups, which may be none. */
    data class Version(val version: SolanaMessage.Version) : SolanaSignedField

    /** The number of signatures the message requires: the first account keys sign. */
    data class RequiredSignatures(val count: Int) : SolanaSignedField

    /** The number of read-only accounts among the signing accounts. */
    data class ReadonlySigned(val count: Int) : SolanaSignedField

    /** The number of read-only accounts among the other accounts. */
    data class ReadonlyUnsigned(val count: Int) : SolanaSignedField

    /** The static account keys in the order the message lists them. The instruction indices point into this order. */
    data class AccountKeys(val keys: List<ByteArray>) : SolanaSignedField

    /** The recent blockhash, or the stored value of a durable nonce. */
    data class RecentBlockhash(val hash: ByteArray) : SolanaSignedField

    /**
     * The decoded instruction at [index] of the review, and the compiled instructions it stands for: [programIndex] and [accountIndices] hold
     * one entry per compiled instruction, which is two for a nonce setup. The data of each one comes from [decoded].
     */
    data class Instruction(
        val index: Int,
        val programIndex: List<Int>,
        val accountIndices: List<List<Int>>,
        val decoded: SolanaInstruction,
    ) : SolanaSignedField

    /** The address-table lookup of a v0 message at [index]: its table, and the indexes it loads writable and read-only accounts from. */
    data class Lookup(
        val index: Int,
        val tableKey: ByteArray,
        val writable: List<Int>,
        val readonly: List<Int>,
    ) : SolanaSignedField
}

/**
 * The review's decoded set for this signed list of a transaction that [signer] signs: the paths of every field, from one exhaustive `when`
 * over the field kinds, so a new kind does not compile until it names its paths. The data of an instruction names the path of each segment
 * the encoder writes, from the same `when` branch that writes it ([SolanaMessageEncoder.segments]). The set is never computed from the rows
 * (FS-656-P1): a value no row shows and no exclusion names blocks the review.
 */
fun List<SolanaSignedField>.paths(signer: ByteArray): Set<FieldPath> {
    val required = filterIsInstance<SolanaSignedField.RequiredSignatures>().single().count
    val instructions = filterIsInstance<SolanaSignedField.Instruction>()
    val used = instructions.flatMapTo(HashSet()) { it.programIndex + it.accountIndices.flatten() }
    val slots = filterIsInstance<SolanaSignedField.Lookup>().sumOf { it.writable.size + it.readonly.size }
    return flatMapTo(LinkedHashSet()) { field ->
        when (field) {
            // A v0 message always carries its lookup list, empty or not, so its version names the lookups too.
            is SolanaSignedField.Version ->
                if (field.version == SolanaMessage.Version.V0) setOf(Fields.version, Fields.addressTableLookups) else setOf(Fields.version)
            is SolanaSignedField.RequiredSignatures -> setOf(Fields.numRequiredSignatures)
            is SolanaSignedField.ReadonlySigned -> setOf(Fields.numReadonlySigned)
            is SolanaSignedField.ReadonlyUnsigned -> setOf(Fields.numReadonlyUnsigned)
            is SolanaSignedField.AccountKeys -> keyPaths(field.keys, required, used, field.keys.size + slots, signer)
            is SolanaSignedField.RecentBlockhash -> setOf(Fields.recentBlockhash)
            is SolanaSignedField.Instruction -> field.paths
            is SolanaSignedField.Lookup -> setOf(Fields.addressTableLookups)
        }
    }
}

/**
 * The paths of the key table: the fee payer (the first key), the table's order and the instruction indices into it, and the writable flags.
 * A required signer that is neither the fee payer nor [signer] is an other signer. An account past the signers that no instruction uses, a
 * key or a lookup slot of the [accountCount], is an unused account, with its writable flag.
 */
private fun keyPaths(keys: List<ByteArray>, required: Int, used: Set<Int>, accountCount: Int, signer: ByteArray): Set<FieldPath> = buildSet {
    addAll(listOf(Fields.feePayer, Fields.accountKeys, Fields.writable, Fields.programIndex, Fields.accountIndices))
    if ((0 until required).any { !keys[it].contentEquals(signer) && !keys[it].contentEquals(keys[0]) }) add(Fields.otherSigner)
    if ((required until accountCount).any { it !in used }) addAll(listOf(Fields.unusedAccount, Fields.unusedWritable))
}

/**
 * The paths of one decoded instruction: its program and its indices, its kind when the decoder read it, the path of each data segment the
 * encoder writes, and the accounts the decoder reads by position.
 */
internal val SolanaSignedField.Instruction.paths: Set<FieldPath>
    get() = buildSet {
        addAll(listOf(Fields.program, Fields.programIndex, Fields.accountIndices))
        if (decoded !is SolanaInstruction.Raw) add(Fields.instructionKind)
        SolanaMessageEncoder.segments(decoded).forEach { segments -> segments.forEach { (path, _) -> add(path) } }
        addAll(accountPaths(decoded))
    }

/** The accounts each decoder reads, by the path of the row that shows each one or of the exclusion that names it. */
private fun accountPaths(ix: SolanaInstruction): List<FieldPath> = when (ix) {
    is SolanaInstruction.SystemTransfer -> listOf(Fields.from, Fields.to)
    is SolanaInstruction.TokenTransfer -> listOf(Fields.source, Fields.destination, Fields.authority)
    is SolanaInstruction.TokenTransferChecked -> listOf(Fields.source, Fields.mint, Fields.destination, Fields.authority)
    is SolanaInstruction.AssociatedTokenCreate -> listOf(Fields.payer, Fields.account, Fields.owner, Fields.mint, Fields.createPrograms)
    is SolanaInstruction.SetComputeUnitLimit, is SolanaInstruction.SetComputeUnitPrice, is SolanaInstruction.SetHeapSize,
    is SolanaInstruction.SetAccountDataLimit -> emptyList()
    is SolanaInstruction.AdvanceNonce -> listOf(Fields.nonceAccount, Fields.sysvar, Fields.authority)
    is SolanaInstruction.CreateNonceAccount -> listOfNotNull(Fields.funder, Fields.account, ix.seed?.let { Fields.seedBase }, Fields.sysvar)
    is SolanaInstruction.TokenApprove -> listOfNotNull(Fields.source, ix.mint?.let { Fields.mint }, Fields.delegate, Fields.owner)
    is SolanaInstruction.TokenSetAuthority -> listOf(Fields.account, Fields.authority)
    is SolanaInstruction.TokenCloseAccount -> listOf(Fields.account, Fields.destination, Fields.owner)
    is SolanaInstruction.TokenBurn -> listOf(Fields.account, Fields.mint, Fields.authority)
    is SolanaInstruction.SystemCreateAccount -> listOf(Fields.funder, Fields.account)
    is SolanaInstruction.SystemAssign -> listOf(Fields.account)
    is SolanaInstruction.WithdrawNonce -> listOf(Fields.nonceAccount, Fields.to, Fields.sysvar, Fields.authority)
    is SolanaInstruction.AuthorizeNonce -> listOf(Fields.nonceAccount, Fields.authority)
    is SolanaInstruction.Raw -> if (ix.accounts.isEmpty()) emptyList() else listOf(Fields.accounts)
}

/**
 * Every signed value of this review, in the order the message encodes them. The review must be of a transaction: a message to sign has none.
 */
fun SolanaRequestReview.signedFields(): List<SolanaSignedField> = buildList {
    val tx = checkNotNull(message) { "a message to sign has no transaction fields" }
    add(SolanaSignedField.Version(tx.version))
    add(SolanaSignedField.RequiredSignatures(tx.header.numRequiredSignatures))
    add(SolanaSignedField.ReadonlySigned(tx.header.numReadonlySignedAccounts))
    add(SolanaSignedField.ReadonlyUnsigned(tx.header.numReadonlyUnsignedAccounts))
    add(SolanaSignedField.AccountKeys(tx.accountKeys))
    add(SolanaSignedField.RecentBlockhash(tx.recentBlockhash))
    // A decoded instruction stands for its compiled instructions in order: one, or two for a nonce setup (see decodeInstructions).
    var position = 0
    instructions.forEachIndexed { index, decoded ->
        val span = if (decoded is SolanaInstruction.CreateNonceAccount) 2 else 1
        val compiled = tx.instructions.subList(position, position + span)
        position += span
        add(SolanaSignedField.Instruction(index, compiled.map { it.programIdIndex }, compiled.map { it.accountIndices }, decoded))
    }
    tx.addressTableLookups.forEachIndexed { index, lookup ->
        add(SolanaSignedField.Lookup(index, lookup.tableKey, lookup.writableIndexes, lookup.readonlyIndexes))
    }
}

/**
 * What a Solana transaction signature covers, built from [fields] and nothing else: the wire bytes of the message they spell out. A list that
 * lacks a field, or repeats one, is refused, and so is a lookup in a legacy message, so no byte reaches the signature unless it is one of [fields].
 */
class SolanaSigned(fields: List<SolanaSignedField>) {
    /** The wire bytes of the message, as [SolanaMessageEncoder.encode] writes them. The account signs these. */
    val bytes: ByteArray

    init {
        val version = fields.one<SolanaSignedField.Version>().version
        val lookups = fields.filterIsInstance<SolanaSignedField.Lookup>()
        require(version == SolanaMessage.Version.V0 || lookups.isEmpty()) { INCOMPLETE }
        val instructions = fields.filterIsInstance<SolanaSignedField.Instruction>().flatMap { field ->
            val payloads = SolanaMessageEncoder.data(field.decoded)
            require(field.programIndex.size == payloads.size && field.accountIndices.size == payloads.size) { INCOMPLETE }
            payloads.mapIndexed { n, payload -> SolanaMessage.CompiledInstruction(field.programIndex[n], field.accountIndices[n], payload) }
        }
        bytes = SolanaMessageEncoder.encode(
            SolanaMessage(
                version = version,
                header = SolanaMessage.Header(
                    numRequiredSignatures = fields.one<SolanaSignedField.RequiredSignatures>().count,
                    numReadonlySignedAccounts = fields.one<SolanaSignedField.ReadonlySigned>().count,
                    numReadonlyUnsignedAccounts = fields.one<SolanaSignedField.ReadonlyUnsigned>().count,
                ),
                accountKeys = fields.one<SolanaSignedField.AccountKeys>().keys,
                recentBlockhash = fields.one<SolanaSignedField.RecentBlockhash>().hash,
                instructions = instructions,
                addressTableLookups = lookups.map { SolanaMessage.AddressTableLookup(it.tableKey, it.writable, it.readonly) },
            ),
        )
    }
}

private const val INCOMPLETE = "The signed fields of this request are incomplete."

/** The one field of kind [T] in this list. A list without one, or with several, is incomplete. */
private inline fun <reified T : SolanaSignedField> List<SolanaSignedField>.one(): T =
    filterIsInstance<T>().also { require(it.size == 1) { INCOMPLETE } }.single()
