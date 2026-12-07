package app.lumio

import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict

/**
 * A signature with the island's acceptance for facts that are all true, for a test that broadcasts bytes it did not sign. The code under
 * test does not read the facts again.
 */
internal fun <T> acceptedSignature(value: T): PairedSignature<T> {
    val verdict = PairedSignature.decide(answersThisRequest = true, signatureVerifies = true, signerIsPairedAccount = true) { value }
    return (verdict as Verdict.Accepted<PairedSignature<T>>).acceptance
}
