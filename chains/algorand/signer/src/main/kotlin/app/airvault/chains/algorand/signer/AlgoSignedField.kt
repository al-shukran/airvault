package app.airvault.chains.algorand.signer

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

    /** `gen`: the genesis ID of the network. */
    data class GenesisId(val id: String) : AlgoSignedField

    /** `gh`: the genesis hash of the network. */
    data class GenesisHash(val hash: ByteArray) : AlgoSignedField

    /** `lx`: the lease, or null when the transaction has none. */
    data class Lease(val lease: ByteArray?) : AlgoSignedField

    /** `grp`: the group ID, or null when the transaction is not part of a group. */
    data class Group(val group: ByteArray?) : AlgoSignedField

    /** `note`: up to 1024 bytes, empty when there is none. */
    data class Note(val note: ByteArray) : AlgoSignedField

    /** `rcv` of a payment, `arcv` of an asset transfer: the receiving account. */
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
 * What an Algorand signature hashes, built from [fields] and nothing else: the canonical msgpack of the transaction they spell out. A field
 * that is missing or repeated is refused, and so is an asset ID on a payment, so no value reaches the signature unless it is one of [fields].
 */
class AlgoSigned(fields: List<AlgoSignedField>) {
    /** The canonical msgpack of the transaction. An account signs it after the "TX" tag. */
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
        bytes = if (type.assetTransfer) {
            AlgoTxnEncoder.encodeAssetTransfer(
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
                ),
            )
        } else {
            AlgoTxnEncoder.encodePayment(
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
                ),
            )
        }
    }
}

private const val INCOMPLETE = "The signed fields of this request are incomplete."

/** The one field of kind [T] in this list. A list without one, or with several, is incomplete. */
private inline fun <reified T : AlgoSignedField> List<AlgoSignedField>.one(): T =
    filterIsInstance<T>().also { require(it.size == 1) { INCOMPLETE } }.single()
