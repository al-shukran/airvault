package app.airvault.core.signer

import app.airvault.core.model.Curve
import app.airvault.core.model.KeyScope
import app.airvault.core.model.PathPart
import app.airvault.core.model.PathTemplate
import app.lensly.core.ur.PathStep
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Compares the island's decision (`allows`, islands/src/scope.rs) with the rule that ScopedKeyAccess.kt decided before the island did,
 * on seeded random scopes and paths of one to sixteen steps, the domain of a key path. The rule is copied here, in this test source set
 * only, so that a change to the island that alters an answer inside that domain fails this test.
 */
class ScopedKeyAccessDifferentialTest {
    @Test
    fun theIslandAgreesWithTheRuleItReplaced() {
        val random = Random(657)
        var allowed = 0
        repeat(CASES) {
            val scopes = randomScopes(random)
            val curve = Curve.entries.random(random)
            val path = randomPath(random, scopes.flatMap { it.pathPrefixes })
            val expected = oldAllows(scopes, curve, path)
            if (expected) allowed++
            assertEquals(expected, scopes.allows(curve, path), "curve=$curve path=$path scopes=$scopes")
        }
        assertTrue(allowed in 1 until CASES, "both answers must occur, but $allowed of $CASES cases were allowed")
    }

    private fun randomScopes(random: Random): List<KeyScope> = List(random.nextInt(0, 4)) {
        KeyScope(
            curve = Curve.entries.random(random),
            pathPrefixes = List(random.nextInt(1, 4)) { randomTemplate(random) },
            purpose = "generated",
        )
    }

    /** A prefix of zero to six levels, and once in fifty a prefix of 17 levels, which no key path reaches. */
    private fun randomTemplate(random: Random): PathTemplate {
        val levels = if (random.nextInt(50) == 0) 17 else random.nextInt(0, 7)
        return PathTemplate("m" + List(levels) { "/" + randomLevelText(random) }.joinToString(separator = ""))
    }

    private fun randomLevelText(random: Random): String {
        val hardened = if (random.nextBoolean()) "'" else ""
        return if (random.nextInt(3) == 0) "*$hardened" else "${randomIndex(random)}$hardened"
    }

    /** A path that follows one of the prefixes for most levels, so that the cases include covered paths and near misses. */
    private fun randomPath(random: Random, prefixes: List<PathTemplate>): Path {
        val template = prefixes.randomOrNull(random)
        return Path(
            List(random.nextInt(1, MAX_PATH_STEPS + 1)) { level ->
                val part = template?.parts?.getOrNull(level)
                when {
                    part is PathPart.Fixed && random.nextInt(4) != 0 -> PathStep(part.index, part.hardened)
                    part is PathPart.Wildcard && random.nextInt(4) != 0 -> PathStep(randomIndex(random), part.hardened)
                    else -> PathStep(randomIndex(random), random.nextBoolean())
                }
            },
        )
    }

    private fun randomIndex(random: Random): Int =
        if (random.nextInt(4) == 0) random.nextInt(0, Int.MAX_VALUE) else COMMON_INDEXES[random.nextInt(COMMON_INDEXES.size)]

    private companion object {
        const val CASES = 500
        const val MAX_PATH_STEPS = 16
        val COMMON_INDEXES = intArrayOf(0, 1, 2, 44, 60, 283, Int.MAX_VALUE)
    }
}

/** The rule as ScopedKeyAccess.kt wrote it before the island decided it. */
private fun oldCovers(prefix: PathTemplate, path: Path): Boolean =
    path.steps.size >= prefix.parts.size && prefix.parts.withIndex().all { (level, part) ->
        val step = path.steps[level]
        part.hardened == step.hardened && (part !is PathPart.Fixed || part.index == step.index)
    }

private fun oldAllows(scopes: List<KeyScope>, curve: Curve, path: Path): Boolean =
    scopes.any { scope -> scope.curve == curve && scope.pathPrefixes.any { oldCovers(it, path) } }
