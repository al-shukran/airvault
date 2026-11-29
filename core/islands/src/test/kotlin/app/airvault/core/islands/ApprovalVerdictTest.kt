package app.airvault.core.islands

import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The island's verdict against the comparison that Approval.approves made before the island, MessageDigest.isEqual: the same length and the
 * same bytes. The proof in islands/src/approval.rs covers the rule; this test covers the JNI mapping of the two byte arrays.
 */
class ApprovalVerdictTest {
    /** [digest] with one byte, at a random position, changed to another value. */
    private fun oneByteChanged(random: Random, digest: ByteArray): ByteArray {
        val changed = digest.copyOf()
        val position = random.nextInt(changed.size)
        changed[position] = (changed[position] + random.nextInt(1, 256)).toByte()
        return changed
    }

    @Test
    fun theVerdictEqualsMessageDigestIsEqualOnGeneratedDigests() {
        val random = Random(656)
        repeat(1_000) {
            val approved = random.nextBytes(random.nextInt(1, 40))
            val requested = when (random.nextInt(4)) {
                0 -> approved.copyOf()
                1 -> oneByteChanged(random, approved)
                2 -> approved.copyOf(random.nextInt(0, 40))
                else -> random.nextBytes(random.nextInt(0, 40))
            }
            assertEquals(
                MessageDigest.isEqual(approved, requested),
                Islands.approvalVerdict(approved, requested) == Islands.APPROVED,
                "approved=${approved.toList()} requested=${requested.toList()}",
            )
        }
    }

    @Test
    fun anEmptyDigestIsApprovedOnlyByAnEmptyDigest() {
        assertEquals(Islands.APPROVED, Islands.approvalVerdict(ByteArray(0), ByteArray(0)))
        assertEquals(Islands.NOT_APPROVED_REQUEST, Islands.approvalVerdict(ByteArray(0), byteArrayOf(0)))
    }
}
