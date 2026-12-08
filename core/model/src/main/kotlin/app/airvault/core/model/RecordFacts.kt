package app.airvault.core.model

/**
 * What a review record keeps of one request (spec 8.6). Every chain app gives the same shape, so the record format is chain-blind. It holds
 * the chain and network, the title, the facts and rows the owner read in order, every address in full, the warnings shown and the checks
 * ticked. It holds no key material.
 */
data class RecordFacts(
    val chain: ChainId,
    val network: NetworkLabel,
    val title: String,
    /** The summary facts with a value, as [RecordRow]s, in order. The network's header row comes first. */
    val facts: List<RecordRow>,
    /**
     * The section rows with a value, as [RecordRow]s, in display order. Headings and steps show no value and are left out. The
     * [EMPTY_ARRAY_LABEL] row of an empty array is kept where the review showed it, as the label of the array's heading with the text "(none)".
     */
    val rows: List<RecordRow>,
    /** Every address the review shows, in full. */
    val addresses: List<String>,
    /** The warnings the owner was shown, with their level and message. */
    val warnings: List<Pair<Danger, String>>,
    /** The checks the owner ticked, by label. */
    val acknowledged: List<String>,
)

/**
 * One row a record keeps: its [label], its [text] as the review showed it, and [isAddress], true exactly when the review showed the value as an
 * address ([DisplayValue.Address]). The history shows the row by [isAddress] alone and never reads [text] to decide it.
 */
data class RecordRow(val label: String, val text: String, val isAddress: Boolean)

/** The record facts of this review, with the checks [acknowledged] by the owner (spec 8.6). */
fun Review.recordFacts(acknowledged: Collection<String> = emptyList()): RecordFacts {
    val header = listOfNotNull(network.row) + facts
    val rows = sections.flatMap { it.rows }
    return RecordFacts(
        chain = chain,
        network = network,
        title = title,
        facts = header.withValue(),
        rows = rows.withValue(),
        addresses = (header + rows).mapNotNull { (it.value as? DisplayValue.Address)?.address },
        warnings = warnings.map { it.level to it.message },
        acknowledged = acknowledged.toList(),
    )
}

/**
 * The rows that show a value, as [RecordRow]s that keep the kind of their value. A row without a value is left out, except the [EMPTY_ARRAY_LABEL] row of an empty array. It is
 * kept as the label of its heading, the nearest earlier row of smaller depth, with the text "(none)", so the record says which array was empty.
 */
private fun List<ReviewRow>.withValue(): List<RecordRow> =
    mapIndexedNotNull { index, row ->
        val value = row.value
        when {
            value != null -> RecordRow(row.label, value.text(), isAddress = value is DisplayValue.Address)
            row.label == EMPTY_ARRAY_LABEL ->
                RecordRow(subList(0, index).lastOrNull { it.depth < row.depth }?.label ?: row.label, EMPTY_ARRAY_LABEL, isAddress = false)
            else -> null
        }
    }
