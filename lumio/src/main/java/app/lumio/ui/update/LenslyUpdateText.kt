package app.lumio.ui.update

import app.lumio.update.LenslyPairing
import app.lumio.update.LenslyVersion
import app.lumio.update.WarningStage

internal const val HOW_TO_UPDATE = "How to Update"
internal const val PAIR_AGAIN = "Pair Again"
internal const val KEEP_WORD = "KEEP"

/** The wallets of [affected] as a version panel lists them: a lone one as "Paired Lensly", several by their names, each with its version or null. */
internal fun pairedRows(affected: List<LenslyPairing>): List<Pair<String, String?>> =
    affected.map { (if (affected.size == 1) "Paired Lensly" else it.name) to it.version?.toString() }

/**
 * The sentences of the warning at [stage] for the [affected] wallets. The wallet that is selected, [selectedId], is "this wallet" when it is the only
 * one, and every other is named. For a wallet without a version Lumio cannot say that the fix is missing, only that it may be.
 */
internal fun warningBody(stage: WarningStage, affected: List<LenslyPairing>, selectedId: String?): String {
    val unknown = affected.any { it.version == null }
    val several = affected.size > 1
    val first = stage == WarningStage.FIRST
    val who = if (affected.singleOrNull()?.id == selectedId) "this wallet" else listed(affected.map { it.name })
    val still = if (first) "" else "still "
    val lead = when {
        several && unknown -> "$who were paired with a Lensly that may lack a security fix."
        several -> "$who were paired with a Lensly that ${still}lacks a security fix."
        unknown -> "Lumio ${still}has no version for the Lensly that paired $who" + if (first) ", so it may lack a security fix." else "."
        else -> "The Lensly that paired $who ${still}lacks a security fix."
    }
    return lead + when {
        stage == WarningStage.GATE -> " Check your recovery words before you update."
        !first -> " Check your recovery words first. At the next warning, your wallet waits until you type $KEEP_WORD."
        unknown -> " Your funds could be at risk."
        else -> " Until it is updated, your funds could be at risk."
    }
}

/** The title and the line of the banner that stays after KEEP. */
internal fun keptText(affected: List<LenslyPairing>, safe: LenslyVersion): Pair<String, String> {
    val known = affected.mapNotNull { it.version }.distinct().sorted().map { it.toString() }
    if (known.isEmpty()) return "A Paired Lensly May Not Be Safe" to "Version unknown. ${safeLine(safe)}"
    val versions = known + if (affected.any { it.version == null }) listOf("unknown") else emptyList()
    return "A Paired Lensly Is Not Safe" to "Paired version${if (versions.size > 1) "s" else ""} ${listed(versions)}. ${safeLine(safe)}"
}

/** The line of the review of a scanned code whose Lensly, at [version], is below [safe], or null when it is not, or when no fix is known. */
internal fun outdatedLine(version: LenslyVersion?, safe: LenslyVersion?): String? = when {
    safe == null || version != null && version >= safe -> null
    version == null -> "Too old to send its version. ${safeLine(safe)}"
    else -> "Version $version. ${safeLine(safe)}"
}

private fun safeLine(safe: LenslyVersion) = "Safe: $safe or newer."

/** "A", "A and B", or "A, B and C". */
private fun listed(names: List<String>): String =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()
