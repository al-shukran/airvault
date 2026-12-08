package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoTxn
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.lensly.core.algorand.AlgoTxnEncoder

/**
 * One value an Algorand signature commits to: the canonical msgpack the account signs is the encoding of these values and nothing else
 * (FS-656-P2). [signedFields] lists every one of a review, [AlgoSigned] encodes that list alone, and the review turns each one into rows or
 * an exclusion with an exhaustive `when` (AlgorandReview.kt). A new kind of signed value therefore does not compile until the review shows it
 * or says why it does not.
 *
 * Every kind is present in a reviewed transaction, with the value the encoding gives where the canonical encoding leaves a field out: a zero
 * fee, an empty note, a null lease. Rekey and clawback are refused before a review exists, so they are not fields.
 */
sealed interface AlgoSignedField {
    /** `type`: an asset transfer, or else a payment. */
    data class Type(val assetTransfer: Boolean) : AlgoSignedField

    /** `snd`: the account the transaction is for. */
    data class Sender(val address: ByteArray) : AlgoSignedField

    /** `fee`, in microAlgos. Zero when omitted. */
    data class Fee(val microAlgos: ULong) : AlgoSignedField

    /** `fv`: the first round in which the transaction is valid. */
    data class FirstValid(val round: ULong) : AlgoSignedField

    /** `lv`: the last round in which the transaction is valid. */
    data class LastValid(val round: ULong) : AlgoSignedField

    /** `gen`: the genesis ID of the network. Empty when omitted, and then left out of the signed bytes. */
    data class GenesisId(val id: String) : AlgoSignedField

    /** `gh`: the genesis hash of the network. */
    data class GenesisHash(val hash: ByteArray) : AlgoSignedField

    /** `lx`: the lease, or null when the transaction has none. */
    data class Lease(val lease: ByteArray?) : AlgoSignedField

    /** `grp`: the group ID, or null when the transaction is not part of a group. */
    data class Group(val group: ByteArray?) : AlgoSignedField

    /** `note`: up to 1024 bytes, empty when there is none. */
    data class Note(val note: ByteArray) : AlgoSignedField

    /**
     * `rcv` of a payment, `arcv` of an asset transfer: the receiving account. The zero address when omitted, and then left out of the signed
     * bytes.
     */
    data class Receiver(val address: ByteArray) : AlgoSignedField

    /** `amt` of a payment, in microAlgos, or `aamt` of an asset transfer, in asset units. Zero when omitted. */
    data class Amount(val units: ULong) : AlgoSignedField

    /** `xaid`: the asset ID of an asset transfer. */
    data class AssetId(val id: ULong) : AlgoSignedField

    /** `close` of a payment, `aclose` of an asset transfer: the account that takes the rest, or null. */
    data class CloseTo(val address: ByteArray?) : AlgoSignedField
}

/** Every signed value of this review, in the order the Transaction section shows their rows. */
fun AlgorandRequestReview.signedFields(): List<AlgoSignedField> = buildList {
    val t = txn
    add(AlgoSignedField.Type(t is AssetTransfer))
    add(AlgoSignedField.Sender(t.sender))
    when (t) {
        is Payment -> {
            add(AlgoSignedField.Receiver(t.receiver))
            add(AlgoSignedField.Amount(t.amount))
        }
        is AssetTransfer -> {
            add(AlgoSignedField.AssetId(t.assetId))
            add(AlgoSignedField.Amount(t.amount))
            add(AlgoSignedField.Receiver(t.receiver))
        }
    }
    add(AlgoSignedField.Fee(t.fee))
    add(AlgoSignedField.FirstValid(t.firstValid))
    add(AlgoSignedField.LastValid(t.lastValid))
    add(AlgoSignedField.GenesisId(t.genesisId))
    add(AlgoSignedField.GenesisHash(t.genesisHash))
    add(AlgoSignedField.Lease(t.lease))
    add(AlgoSignedField.Group(t.group))
    add(AlgoSignedField.Note(t.note))
    add(AlgoSignedField.CloseTo(closeTo))
}

/**
 * The msgpack key [AlgoTxnEncoder] writes this value under, in an asset transfer when [assetTransfer] is true and in a payment otherwise. The
 * `when` is exhaustive, so a new kind of signed value does not compile until it names its key.
 */
internal fun AlgoSignedField.key(assetTransfer: Boolean): String = when (this) {
    is AlgoSignedField.Type -> "type"
    is AlgoSignedField.Sender -> "snd"
    is AlgoSignedField.Fee -> "fee"
    is AlgoSignedField.FirstValid -> "fv"
    is AlgoSignedField.LastValid -> "lv"
    is AlgoSignedField.GenesisId -> "gen"
    is AlgoSignedField.GenesisHash -> "gh"
    is AlgoSignedField.Lease -> "lx"
    is AlgoSignedField.Group -> "grp"
    is AlgoSignedField.Note -> "note"
    is AlgoSignedField.Receiver -> if (assetTransfer) "arcv" else "rcv"
    is AlgoSignedField.Amount -> if (assetTransfer) "aamt" else "amt"
    is AlgoSignedField.AssetId -> "xaid"
    is AlgoSignedField.CloseTo -> if (assetTransfer) "aclose" else "close"
}

/**
 * The fields of this list that the signed bytes carry: those whose key [AlgoTxnEncoder] writes for the transaction [AlgoSigned] builds from
 * this list, so a zero fee or an empty note, which the canonical encoding leaves out, is not among them. Every key the encoding writes is the
 * key of one of these fields.
 */
internal fun List<AlgoSignedField>.written(): List<AlgoSignedField> {
    val txn = AlgoSigned(this).txn
    val keys = AlgoTxnEncoder.writtenKeys(txn)
    val written = filter { it.key(txn is AssetTransfer) in keys }
    check(written.mapTo(HashSet()) { it.key(txn is AssetTransfer) } == keys) { "a key the encoding writes is no signed field's key" }
    return written
}

/**
 * What an Algorand signature hashes, built from [fields] and nothing else: the canonical msgpack of the transaction they spell out. A field
 * that is missing or repeated is refused, and so is an asset ID on a payment, so no value reaches the signature unless it is one of [fields].
 */
class AlgoSigned(fields: List<AlgoSignedField>) {
    /** The transaction [fields] spell out, and nothing else. */
    val txn: AlgoTxn

    /** The canonical msgpack of [txn]. An account signs it after the "TX" tag. */
    val bytes: ByteArray

    init {
        val type = fields.one<AlgoSignedField.Type>()
        require(type.assetTransfer || fields.none { it is AlgoSignedField.AssetId }) { INCOMPLETE }
        val sender = fields.one<AlgoSignedField.Sender>().address
        val fee = fields.one<AlgoSignedField.Fee>().microAlgos
        val firstValid = fields.one<AlgoSignedField.FirstValid>().round
        val lastValid = fields.one<AlgoSignedField.LastValid>().round
        val genesisId = fields.one<AlgoSignedField.GenesisId>().id
        val genesisHash = fields.one<AlgoSignedField.GenesisHash>().hash
        val lease = fields.one<AlgoSignedField.Lease>().lease
        val group = fields.one<AlgoSignedField.Group>().group
        val note = fields.one<AlgoSignedField.Note>().note
        val receiver = fields.one<AlgoSignedField.Receiver>().address
        val amount = fields.one<AlgoSignedField.Amount>().units
        val closeTo = fields.one<AlgoSignedField.CloseTo>().address
        txn = if (type.assetTransfer) {
            AssetTransfer(
                sender = sender,
                fee = fee,
                firstValid = firstValid,
                lastValid = lastValid,
                genesisId = genesisId,
                genesisHash = genesisHash,
                note = note,
                lease = lease,
                group = group,
                rekeyTo = null,
                assetId = fields.one<AlgoSignedField.AssetId>().id,
                amount = amount,
                receiver = receiver,
                closeTo = closeTo,
                assetSender = null,
            )
        } else {
            Payment(
                sender = sender,
                fee = fee,
                firstValid = firstValid,
                lastValid = lastValid,
                genesisId = genesisId,
                genesisHash = genesisHash,
                note = note,
                lease = lease,
                group = group,
                rekeyTo = null,
                receiver = receiver,
                amount = amount,
                closeTo = closeTo,
            )
        }
        bytes = when (val t = txn) {
            is Payment -> AlgoTxnEncoder.encodePayment(t)
            is AssetTransfer -> AlgoTxnEncoder.encodeAssetTransfer(t)
        }
    }
}

private const val INCOMPLETE = "The signed fields of this request are incomplete."

/** The one field of kind [T] in this list. A list without one, or with several, is incomplete. */
private inline fun <reified T : AlgoSignedField> List<AlgoSignedField>.one(): T =
    filterIsInstance<T>().also { require(it.size == 1) { INCOMPLETE } }.single()
