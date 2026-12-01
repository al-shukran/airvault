package app.airvault.chains.solana.signer

import app.airvault.core.model.FieldPath
import app.lensly.core.solana.SolanaMessageEncoder

/**
 * One value a Solana transaction signature commits to: the wire bytes of the message are the encoding of these values and nothing else.
 * [signedFields] lists every one of a reviewed transaction, and [SolanaSigned] encodes that list alone. The `when` in [paths] has no `else`,
 * so a new kind does not compile until it names the review fields that show it.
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
 * The review fields that show this value, as its row or its exclusion names them. A v0 version also names the lookups, since a v0 message
 * always carries its lookup list, empty or not, and each lookup names them too.
 */
val SolanaSignedField.paths: Set<FieldPath>
    get() = when (this) {
        is SolanaSignedField.Version ->
            if (version == SolanaMessage.Version.V0) setOf(Fields.version, Fields.addressTableLookups) else setOf(Fields.version)
        is SolanaSignedField.RequiredSignatures -> setOf(Fields.numRequiredSignatures)
        is SolanaSignedField.ReadonlySigned -> setOf(Fields.numReadonlySigned)
        is SolanaSignedField.ReadonlyUnsigned -> setOf(Fields.numReadonlyUnsigned)
        is SolanaSignedField.AccountKeys -> setOf(Fields.accountKeys)
        is SolanaSignedField.RecentBlockhash -> setOf(Fields.recentBlockhash)
        is SolanaSignedField.Instruction -> instructionPaths(decoded) + setOf(Fields.programIndex, Fields.accountIndices)
        is SolanaSignedField.Lookup -> setOf(Fields.addressTableLookups)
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
