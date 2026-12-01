package app.lensly.core

import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.toReview
import app.airvault.core.model.Review
import app.lensly.core.algorand.AlgoReviewCorpus
import app.lensly.core.algorand.AlgoTxnVectors
import app.lensly.core.btc.BtcSignedFixtures
import java.io.File
import kotlin.test.assertNotNull
import kotlin.test.fail
import org.junit.Test

/**
 * Pins the decoded and excluded sets of every Bitcoin and Algorand review fixture (#656). The sets are sorted, because their order is not
 * part of the contract, and each exclusion keeps its reason. The test fails when any of that text changes and names the first line that
 * differs.
 *
 * To regenerate the snapshot after an intended change, run the test once. It writes the actual text to `build/decoded-set-snapshot.txt`
 * (in the shared module directory) and fails. Review that file, copy it over `src/test/resources/vectors/decoded-set-snapshot.txt`, and
 * run the test again.
 */
class DecodedSetSnapshotTest {
    @Test
    fun everyFixtureDecodesAndExcludesAsTheSnapshotSays() {
        val actual = bitcoin() + algorand()
        val expected = DecodedSetSnapshotTest::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().decodeToString() }
        if (expected == actual) return
        File(ACTUAL).apply {
            parentFile.mkdirs()
            writeText(actual)
        }
        assertNotNull(expected, "no snapshot: actual written to $ACTUAL")
        val want = expected.lines()
        val got = actual.lines()
        val line = (0 until maxOf(want.size, got.size)).first { want.getOrNull(it) != got.getOrNull(it) }
        fail(
            "snapshot differs at line ${line + 1}\n  snapshot: ${want.getOrNull(line)}\n  actual:   ${got.getOrNull(line)}\n" +
                "the actual text is in $ACTUAL",
        )
    }

    /** Every Bitcoin signed-bytes fixture, reviewed as its tests review it. */
    private fun bitcoin(): String = BtcSignedFixtures.fixtures().joinToString("") { fixture ->
        render("bitcoin ${fixture.name}", BtcSignedFixtures.reviewOf(BtcSignedFixtures.signedRequest(fixture).second, fixture))
    }

    /** Every py-algorand-sdk vector and constructed transaction, reviewed for its sender, then one with a claimed origin. */
    private fun algorand(): String {
        val fixtures = AlgoTxnVectors.valid().map { it.name to it.raw } + AlgoReviewCorpus.constructed()
        val plain = fixtures.joinToString("") { (name, raw) -> algorandCase(name, raw, origin = null) }
        val (name, raw) = fixtures.first { it.first !in AlgoReviewCorpus.refused }
        return plain + algorandCase("$name with a claimed origin", raw, origin = "https://example.org")
    }

    private fun algorandCase(name: String, raw: ByteArray, origin: String?): String =
        when (val result = AlgorandRequestCheck.checkSigner(raw, 0, AlgoTxnDecoder.decode(raw).sender, origin = origin)) {
            is AlgorandRequestCheck.Result.Refused -> "== algorand $name\nrefused ${result.reason}\n"
            is AlgorandRequestCheck.Result.Ok -> render("algorand $name", result.review.toReview())
        }

    /** The sorted decoded set, and the sorted exclusions with their reasons, of [review]. */
    private fun render(name: String, review: Review): String {
        val decoded = review.coverage.decoded.map { it.value }.sorted().joinToString(",")
        val excluded = review.coverage.excluded.entries.sortedBy { it.key.value }.joinToString(" | ") { "${it.key.value}=${it.value}" }
        return "== $name\ndecoded $decoded\nexcluded $excluded\n"
    }

    private companion object {
        const val RESOURCE = "/vectors/decoded-set-snapshot.txt"
        const val ACTUAL = "build/decoded-set-snapshot.txt"
    }
}
