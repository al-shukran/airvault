package app.lensly.core.parse

import app.airvault.abi.AbiDecoder
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.chains.installedSigners

/**
 * Every reason a refusal can carry across the Parser Sandbox boundary, in a fixed order. The wire carries a reason as its index in this list,
 * never as text, so no text built from a scan can reach the refusal screen or the history through the boundary (#3672). The sandbox sends no
 * reason that is not here: it answers [CANNOT_BE_READ] instead. The app refuses an index the list does not have as a malformed reply, which is
 * [CANNOT_BE_READ] too. The list holds the sandbox's own reasons, the calldata decoder's, and the closed list of each installed app's parser.
 * Both processes run the same build, so they build the same list.
 */
internal val SANDBOX_REFUSALS: List<String> = (
    listOf(CANNOT_BE_READ, SCAN_NOT_HELD, UNKNOWN_REQUEST) +
        listOf(
            AbiDecoder.LENGTH_REFUSAL,
            AbiDecoder.SHORT_REFUSAL,
            AbiDecoder.OFFSET_REFUSAL,
            AbiDecoder.LENGTH_RUN_REFUSAL,
            AbiDecoder.RANGE_REFUSAL,
            AbiDecoder.BOOL_REFUSAL,
            AbiDecoder.PADDING_REFUSAL,
            AbiDecoder.TEXT_REFUSAL,
            AbiDecoder.CANONICAL_REFUSAL,
            DecodeBudget.timeUpReason("ABI"),
            DecodeBudget.overReason("ABI", ParserLimits.MAX_ABI_VALUES),
        ) +
        installedSigners.flatMap { it.parser.refusals }
    ).distinct()
