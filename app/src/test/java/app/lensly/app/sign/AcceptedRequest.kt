package app.lensly.app.sign

import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict

/**
 * The acceptance of a request for a fixture whose request is not checked here. The island accepts the facts given, all true, so the factory
 * gives the token; the code under test does not read the facts again.
 */
internal fun acceptedRequest(): RequestAcceptance {
    val verdict = RequestAcceptance.decide(walletMatches = true, accountKnown = true, addressMatches = true)
    return (verdict as Verdict.Accepted<RequestAcceptance>).acceptance
}
