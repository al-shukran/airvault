package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.OUTSIDE_BASIC_LATIN_NOTE
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.Warning
import app.airvault.core.model.checked
import app.airvault.core.model.outsideBasicLatin
import app.airvault.core.model.printableText
import app.airvault.core.model.text
import app.airvault.core.model.trimmedAmount
import app.airvault.core.model.unsignedBig
import app.airvault.core.model.unsignedText
import app.airvault.chains.algorand.AlgoAddress
import java.math.BigInteger
import java.util.Base64
import java.util.Locale

/** The characters of the base64 genesis hash that name an Algorand network in a CAIP-2 ID (the manifest's two chain IDs have this form). */
private const val GENESIS_REFERENCE_CHARS = 32

/** The decimal places of a microAlgo: one ALGO is 10^6 microAlgos. */
private const val MICRO_ALGO_DECIMALS = 6

/** The label the owner ticks before a close-to payment or transfer, which sends the rest of the balance away. Sentence case, beside its checkbox. */
private const val ACK_CLOSE_TO = "I understand this sends the remaining balance to the close-to address."

/** The note under the origin the wallet names: the origin is the wallet's word, so Lensly cannot check it. Same as the Solana review. */
private const val ORIGIN_NOTE = "Named by the wallet. Lensly cannot verify it."

/** The label of the origin a request names. The request sets it, so the review does not vouch for it. Same as the EVM and Solana reviews. */
private const val CLAIMED_ORIGIN_LABEL = "Claimed by Request (Not Verified)"

/**
 * The CAIP-2 chain ID of the network whose genesis hash is [genesisHash]: `algorand:` and the first 32 characters of the URL-safe base64
 * hash. The CAIP-2 reference alphabet has no `+` or `/`, which standard base64 uses.
 */
fun algorandChainId(genesisHash: ByteArray): ChainId =
    ChainId("algorand:" + Base64.getUrlEncoder().withoutPadding().encodeToString(genesisHash).take(GENESIS_REFERENCE_CHARS))

/** The decoded fields of an Algorand transaction, as the review names them. */
private object Fields {
    val type = FieldPath("algorand.type")
    val sender = FieldPath("algorand.sender")
    val receiver = FieldPath("algorand.receiver")
    val amount = FieldPath("algorand.amount")
    val assetId = FieldPath("algorand.assetId")
    val fee = FieldPath("algorand.fee")
    val firstValid = FieldPath("algorand.firstValid")
    val lastValid = FieldPath("algorand.lastValid")
    val genesisId = FieldPath("algorand.genesisId")
    val genesisHash = FieldPath("algorand.genesisHash")
    val note = FieldPath("algorand.note")
    val lease = FieldPath("algorand.lease")
    val group = FieldPath("algorand.group")
    val closeTo = FieldPath("algorand.closeTo")
    val origin = FieldPath("algorand.origin")
}

/**
 * The review of this request (spec 3.2), with the coverage check applied: a signed value that no row shows and no exclusion names is a BLOCK.
 * The decoded set is the path of every signed value the signed bytes carry ([written]), plus the claimed origin, never what the rows name.
 * The title, the sentence, the rows and the warnings are the ones the Algorand review has always shown.
 */
fun AlgorandRequestReview.toReview(): Review {
    val chain = algorandChainId(network.genesisHash)
    val items = accounting(chain)
    return Review(
        title = if ((txn as? AssetTransfer)?.isOptIn == true) "Opt In to Asset" else "Review",
        chain = chain,
        network = NetworkLabel(name = network.displayName, testnet = network.testnet, detail = "Genesis ID ${network.genesisId}"),
        summary = listOf(sentence()),
        // The fee is a row of the Transaction section. The Review Record keeps the rows, so the fee is recorded once, there. A cancel also shows
        // its fee, rounds and lease under the sentence, as the approved frame lensly-algo draws it (#2798).
        facts = if (isCancel) cancelFacts() else emptyList(),
        sections = listOf(ReviewSection("Transaction", items.flatMap { it.rows })),
        warnings = warnings.map { warningOf(it) },
        coverage = Coverage(
            decoded = signedFields().written().mapTo(LinkedHashSet()) { it.path } + listOfNotNull(origin?.let { Fields.origin }),
            excluded = items.mapNotNull { item -> item.exclusion?.let { item.path to it } }.toMap(),
        ),
    ).checked()
}

/** The text of one warning the review shows. A close-to warning says what leaves the account and where it goes. */
fun AlgorandRequestReview.warningText(warning: AlgorandWarning): String = when (warning) {
    AlgorandWarning.CLOSE_TO -> when (txn) {
        is Payment ->
            "This closes the account. All of its remaining ALGO goes to the close-to address below, and the account is removed."
        is AssetTransfer ->
            "This sends all of the remaining units of this asset to the close-to address below and removes the asset from the account."
    }
    AlgorandWarning.UNKNOWN_ASSET -> when (val t = txn) {
        is AssetTransfer ->
            "Unknown asset #${unsignedText(t.assetId)}: Lensly does not know its name or decimals, so its amount is shown in base units."
        is Payment -> "Lensly does not know this asset."
    }
    AlgorandWarning.GROUP -> "Part of a group: other transactions in the group are not shown"
    AlgorandWarning.LEASE -> "This transaction carries a lease: once it confirms, another transaction from the same sender with the same lease cannot be " +
        "confirmed until round ${unsignedText(txn.lastValid)}."
    AlgorandWarning.HIGH_FEE -> "High fee: this transaction pays ${feeText()} ALGO to the network. Lensly warns above 0.1 ALGO."
    AlgorandWarning.CANCEL -> "This uses a lease and sends 0 ALGO to this same account. A pending transaction from the same sender with the same lease " +
        "can no longer confirm if this one confirms first. Once this one confirms, no other transaction from the same sender with this lease can " +
        "confirm until round ${roundText(txn.lastValid)}."
}

/** The fee's number exactly as the Fee row prints it, without the unit, so the warning, its tick and the row show the same digits. */
private fun AlgorandRequestReview.feeText(): String = algoAmount(txn.fee).text().removeSuffix(" ALGO")

private fun AlgorandRequestReview.warningOf(warning: AlgorandWarning): Warning = when (warning) {
    AlgorandWarning.CLOSE_TO -> Warning(Danger.DANGER, "algorand.close-to", warningText(warning), Fields.closeTo, acknowledge = ACK_CLOSE_TO)
    AlgorandWarning.UNKNOWN_ASSET -> Warning(Danger.CAUTION, "algorand.unknown-asset", warningText(warning), Fields.assetId)
    AlgorandWarning.GROUP -> Warning(Danger.CAUTION, "algorand.group", warningText(warning), Fields.group)
    AlgorandWarning.LEASE -> Warning(Danger.CAUTION, "algorand.lease", warningText(warning), Fields.lease)
    AlgorandWarning.HIGH_FEE ->
        Warning(Danger.DANGER, "algorand.high-fee", warningText(warning), Fields.fee, acknowledge = "I understand the fee is ${feeText()} ALGO.")
    AlgorandWarning.CANCEL -> Warning(Danger.CAUTION, "algorand.cancel", warningText(warning), Fields.lease)
}

/**
 * The facts under the sentence of a cancel, as the approved frame lensly-algo draws them (#2798): its fee as the Fee row prints it, its valid rounds,
 * and the start of its lease in base64, in groups of 4, as Lumio's cancel review shows it. The Transaction section keeps every row in full.
 */
private fun AlgorandRequestReview.cancelFacts(): List<ReviewRow> {
    val lease = txn.lease ?: return emptyList()
    return listOf(
        ReviewRow("Fee", algoAmount(txn.fee), Fields.fee),
        ReviewRow("Valid Rounds", DisplayValue.Text("${roundText(txn.firstValid)} – ${roundText(txn.lastValid)}", mono = true), Fields.lastValid),
        ReviewRow("Lease", DisplayValue.Text("${leaseStart(lease)} …", mono = true), Fields.lease),
    )
}

/** The first [LEASE_SHOWN] characters of [lease] in base64, in groups of [LEASE_GROUP]: the start Lumio's cancel review shows. A lease is no address. */
private fun leaseStart(lease: ByteArray): String = Base64.getEncoder().encodeToString(lease).take(LEASE_SHOWN).chunked(LEASE_GROUP).joinToString(" ")

private const val LEASE_SHOWN = 8
private const val LEASE_GROUP = 4

/** A round with its thousands grouped by commas, as the approved frame lensly-algo writes it: 47,812,340. */
private fun roundText(round: ULong): String = String.format(Locale.ROOT, "%,d", round.toBig())

/**
 * The summary at the top of the review. A payment or an asset transfer to one receiver is a [SummaryPart.Send] of its amount, from the
 * signing account, or from the holding a clawback takes. One that also closes the account or holding, and an opt-in or an opt-out, keep
 * their sentence, since the rest of the balance goes elsewhere.
 */
private fun AlgorandRequestReview.sentence(): SummaryPart = when (val t = txn) {
    is Payment -> when (val closeTo = t.closeTo) {
        null -> SummaryPart.Send(
            trimmedAmount(t.amount.toBig(), MICRO_ALGO_DECIMALS),
            "ALGO",
            signerAddress,
            AlgoAddress.encode(t.receiver),
        )
        else -> SummaryPart.Text(
            "Sends ${trimmedAmount(t.amount.toBig(), MICRO_ALGO_DECIMALS)} ALGO to ${AlgoAddress.encode(t.receiver)}. " +
                "The rest goes to ${AlgoAddress.encode(closeTo)}, and the account is removed.",
        )
    }
    is AssetTransfer -> assetSummary(t, asset)
}

/**
 * The summary of an asset transfer. An opt-in adds the asset to the account. An opt-out removes it and sends what it holds to the
 * close-to address. Any other transfer that also closes the holding says where the rest goes. An asset the catalog does not name is
 * called by its ID, and its amount is in base units.
 */
private fun AlgorandRequestReview.assetSummary(txn: AssetTransfer, asset: Asa?): SummaryPart {
    val name = asset?.unitName ?: "asset ${unsignedText(txn.assetId)}"
    val receiver = AlgoAddress.encode(txn.receiver)
    val closeTo = txn.closeTo?.let { AlgoAddress.encode(it) }
    return when {
        txn.isOptIn -> SummaryPart.Text("Opt in to $name.")
        txn.isOptOut && closeTo != null -> SummaryPart.Text("Opt out of $name, remaining balance goes to $closeTo.")
        closeTo != null -> {
            val amount = if (asset == null) "${unsignedText(txn.amount)} base units of asset ${unsignedText(txn.assetId)}" else assetAmount(txn.amount, asset).text()
            SummaryPart.Text("Sends $amount to $receiver. The rest goes to $closeTo, and the asset is removed.")
        }
        else -> {
            val from = txn.assetSender?.let { AlgoAddress.encode(it) } ?: signerAddress
            if (asset == null) {
                SummaryPart.Send(unsignedText(txn.amount), "base units of asset ${unsignedText(txn.assetId)}", from, receiver)
            } else {
                SummaryPart.Send(trimmedAmount(txn.amount.toBig(), asset.decimals), asset.unitName, from, receiver)
            }
        }
    }
}

/**
 * The path the review decodes this signed value as, which its row or its exclusion must name (FS-656-P1). The `when` is exhaustive, so a new
 * kind of signed value does not compile until it has a path.
 */
private val AlgoSignedField.path: FieldPath
    get() = when (this) {
        is AlgoSignedField.Type -> Fields.type
        is AlgoSignedField.Sender -> Fields.sender
        is AlgoSignedField.Fee -> Fields.fee
        is AlgoSignedField.FirstValid -> Fields.firstValid
        is AlgoSignedField.LastValid -> Fields.lastValid
        is AlgoSignedField.GenesisId -> Fields.genesisId
        is AlgoSignedField.GenesisHash -> Fields.genesisHash
        is AlgoSignedField.Lease -> Fields.lease
        is AlgoSignedField.Group -> Fields.group
        is AlgoSignedField.Note -> Fields.note
        is AlgoSignedField.Receiver -> Fields.receiver
        is AlgoSignedField.Amount -> Fields.amount
        is AlgoSignedField.AssetId -> Fields.assetId
        is AlgoSignedField.CloseTo -> Fields.closeTo
    }

/**
 * What the review does with one signed value. [path] is the field the rows and the exclusion name it by. [rows] are the rows it shows, none when
 * the transaction has no such value. [exclusion] is the reason the review does not show it, when it does not.
 */
private class Accounted(val path: FieldPath, val rows: List<ReviewRow>, val exclusion: String? = null)

/**
 * The accounting of every signed value, in the order the Transaction section shows them: the sender, then the rest, then the claimed origin,
 * so it is below each recipient and amount of the transaction. The section of a send's cancel ([AlgorandCancelShape.shownIn]), which pays the
 * signing account with value 0, is added after it. The origin is claimed by the request and is not signed, so it is no field. It is counted
 * here beside the signed values, with its row.
 */
private fun AlgorandRequestReview.accounting(chain: ChainId): List<Accounted> {
    val (sender, signed) = signedFields().map { accounted(it, chain) }.partition { it.path == Fields.sender }
    // The claimed origin from the request, not signed: shown last. The review counts it as decoded.
    val claimedOrigin = origin?.let {
        Accounted(Fields.origin, listOf(ReviewRow(CLAIMED_ORIGIN_LABEL, DisplayValue.Text(it), Fields.origin, notes = listOf(ORIGIN_NOTE) + basicLatinNotes(DisplayValue.Text(it)))))
    }
    return sender + signed + listOfNotNull(claimedOrigin)
}

/**
 * The rows and the coverage of one signed value. The `when` is exhaustive over the sealed type, so a new kind does not compile until it is
 * accounted for here. The value comes from [field]; the review supplies only the context a value cannot give, such as the asset or an opt-in.
 */
private fun AlgorandRequestReview.accounted(field: AlgoSignedField, chain: ChainId): Accounted = when (field) {
    is AlgoSignedField.Type ->
        Accounted(Fields.type, emptyList(), exclusion = "the title and the summary name the transaction type")
    is AlgoSignedField.Sender -> Accounted(
        Fields.sender,
        listOf(ReviewRow("Sender", DisplayValue.Address(chain, AlgoAddress.encode(field.address)), Fields.sender)),
    )
    is AlgoSignedField.Fee -> Accounted(
        Fields.fee,
        listOf(ReviewRow("Fee", algoAmount(field.microAlgos), Fields.fee)),
    )
    is AlgoSignedField.FirstValid -> Accounted(
        Fields.firstValid,
        listOf(ReviewRow("Valid from Round", DisplayValue.Number(field.round.toBig()), Fields.firstValid)),
    )
    is AlgoSignedField.LastValid -> Accounted(
        Fields.lastValid,
        listOf(ReviewRow("Valid until Round", DisplayValue.Number(field.round.toBig()), Fields.lastValid)),
    )
    // An omitted genesis ID is not signed, so it needs no exclusion. The network is then the one its genesis hash names.
    is AlgoSignedField.GenesisId -> Accounted(
        Fields.genesisId,
        emptyList(),
        exclusion = "the header names the network by its genesis ID".takeIf { field.id.isNotEmpty() },
    )
    is AlgoSignedField.GenesisHash -> Accounted(
        Fields.genesisHash,
        emptyList(),
        exclusion = "the genesis hash is checked against the network, and a transaction for another network is refused",
    )
    is AlgoSignedField.Lease -> Accounted(
        Fields.lease,
        listOfNotNull(field.lease?.let { ReviewRow("Lease", DisplayValue.Bytes(it), Fields.lease) }),
    )
    is AlgoSignedField.Group -> Accounted(
        Fields.group,
        listOfNotNull(field.group?.let { ReviewRow("Group ID", DisplayValue.Bytes(it), Fields.group) }),
    )
    is AlgoSignedField.Note -> Accounted(
        Fields.note,
        listOfNotNull(
            noteValue(field.note)?.let {
                ReviewRow(if (it is DisplayValue.Text) "Note (Text)" else "Note (Hex)", it, Fields.note, notes = basicLatinNotes(it))
            },
        ),
    )
    // An opt-in sends to the sender's own address, so the review shows no receiver.
    is AlgoSignedField.Receiver -> if (optIn) {
        Accounted(Fields.receiver, emptyList(), exclusion = "an opt-in sends to the sender's own address, so the review shows no receiver")
    } else {
        Accounted(Fields.receiver, listOf(ReviewRow("Receiver", addressOf(chain, field.address), Fields.receiver)))
    }
    // An opt-in moves no units, so the review shows no amount.
    is AlgoSignedField.Amount -> Accounted(
        Fields.amount,
        if (optIn) emptyList() else listOf(ReviewRow("Amount", amountValue(field.units), Fields.amount)),
    )
    is AlgoSignedField.AssetId -> Accounted(
        Fields.assetId,
        listOf(
            ReviewRow("Asset", DisplayValue.Text(assetName(field.id, asset)), Fields.assetId),
            ReviewRow("Asset ID", DisplayValue.Number(field.id.toBig()), Fields.assetId),
        ),
    )
    is AlgoSignedField.CloseTo -> Accounted(
        Fields.closeTo,
        listOfNotNull(field.address?.let { ReviewRow(if (txn is Payment) "Close Remainder To" else "Close Holding To", addressOf(chain, it), Fields.closeTo) }),
    )
}

/** An opt-in: an asset transfer of no units to the sender's own address, which adds the asset to the account. */
private val AlgorandRequestReview.optIn: Boolean get() = (txn as? AssetTransfer)?.isOptIn == true

/** The amount a row shows: microAlgos for a payment, and the asset's own units for an asset transfer. */
private fun AlgorandRequestReview.amountValue(units: ULong): DisplayValue.Amount = when (txn) {
    is Payment -> algoAmount(units)
    is AssetTransfer -> assetAmount(units, asset)
}

private fun addressOf(chain: ChainId, key: ByteArray): DisplayValue = DisplayValue.Address(chain, AlgoAddress.encode(key))

/** The note as text when every character can be read, as Solana messages are. Any other note shows its bytes as hex. Null when it is empty. */
private fun noteValue(note: ByteArray): DisplayValue? = when {
    note.isEmpty() -> null
    else -> printableText(note)?.let { DisplayValue.Text(it) } ?: DisplayValue.Bytes(note)
}

/** The note of a row that shows [value] as text (the note or the claimed origin): with a character outside basic Latin, other text can look the same. */
private fun basicLatinNotes(value: DisplayValue): List<String> =
    if (value is DisplayValue.Text && outsideBasicLatin(value.text)) listOf(OUTSIDE_BASIC_LATIN_NOTE) else emptyList()

internal fun algoAmount(microAlgos: ULong): DisplayValue.Amount = DisplayValue.Amount(microAlgos.toBig(), MICRO_ALGO_DECIMALS, "ALGO")

/** An asset amount in its unit, with exactly the asset's decimal places, when the catalog gives them. Otherwise in base units. */
private fun assetAmount(amount: ULong, asset: Asa?): DisplayValue.Amount =
    DisplayValue.Amount(amount.toBig(), asset?.decimals, asset?.unitName)

/** The name of an asset in a row: its unit name, with its name in brackets when the two differ, or "Unknown asset #id". */
private fun assetName(assetId: ULong, asset: Asa?): String = when {
    asset == null -> "Unknown asset #${unsignedText(assetId)}"
    asset.name.isEmpty() || asset.name == asset.unitName -> asset.unitName
    else -> "${asset.unitName} (${asset.name})"
}

private fun ULong.toBig(): BigInteger = unsignedBig(this)
