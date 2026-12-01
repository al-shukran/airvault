package app.airvault.core.islands

/**
 * The island's answer to one message. [Verdict.Accepted] holds the token that proves the island accepted it. [Verdict.Refused] holds the
 * reason bits of the rule that refused it, which are never [Islands.ACCEPT]. The only factories are [RequestAcceptance.decide] and
 * [ResponseAcceptance.decide], so code that requires a token cannot be given a message the island did not accept.
 */
sealed interface Verdict<out A> {
    /** The island answered ACCEPT for the facts of the message. [acceptance] is the proof. */
    class Accepted<T> internal constructor(val acceptance: T) : Verdict<T>

    /** The island refused the message for [reasons], the bits of [Islands.acceptRequest] or [Islands.acceptResponse]. */
    class Refused internal constructor(val reasons: Int) : Verdict<Nothing>
}

/** Proof that the island accepted a sign request on Lensly. The constructor is private, so only [decide] makes one. */
class RequestAcceptance private constructor() {
    companion object {
        /** The island's verdict on a request with these facts, as [Islands.acceptRequest] states them. */
        fun decide(walletMatches: Boolean, accountKnown: Boolean, addressMatches: Boolean): Verdict<RequestAcceptance> {
            val reasons = Islands.acceptRequest(walletMatches, accountKnown, addressMatches)
            return if (reasons == Islands.ACCEPT) Verdict.Accepted(RequestAcceptance()) else Verdict.Refused(reasons)
        }

        /**
         * The island's verdict on a Solana or Algorand request. [account] is the account number its path names, or null for a path not of
         * the chain's form; [keys] the wallet's stored public keys, in account order; [named] the public key of the address it names, or
         * null when it names none. The island decides whether the account is known and the address matches ([Islands.acceptKeyRequest]).
         */
        fun decideForKeys(walletMatches: Boolean, account: Int?, keys: List<ByteArray>, named: ByteArray?): Verdict<RequestAcceptance> {
            val flat = ByteArray(keys.sumOf { it.size })
            var at = 0
            for (key in keys) {
                key.copyInto(flat, at)
                at += key.size
            }
            val reasons = Islands.acceptKeyRequest(walletMatches, account?.toLong() ?: -1L, flat, named)
            return if (reasons == Islands.ACCEPT) Verdict.Accepted(RequestAcceptance()) else Verdict.Refused(reasons)
        }
    }
}

/**
 * Proof that the island accepted a signature that answers a request on Lumio. The constructor is private, so only [decide] makes one.
 * [PairedSignature] carries it to the broadcast.
 */
class ResponseAcceptance private constructor() {
    companion object {
        /** The island's verdict on a signature with these facts, as [Islands.acceptResponse] states them. */
        fun decide(answersThisRequest: Boolean, signatureVerifies: Boolean, signerIsPairedAccount: Boolean): Verdict<ResponseAcceptance> {
            val reasons = Islands.acceptResponse(answersThisRequest, signatureVerifies, signerIsPairedAccount)
            return if (reasons == Islands.ACCEPT) Verdict.Accepted(ResponseAcceptance()) else Verdict.Refused(reasons)
        }
    }
}

/**
 * A signature that Lumio may broadcast, with the [acceptance] that the island gave for it. The constructor is private, so only [of] makes
 * one, and [of] needs the token. A broadcast therefore takes only a signature the island accepted.
 */
class PairedSignature<out T> private constructor(val value: T, val acceptance: ResponseAcceptance) {
    companion object {
        /** [value], the signed bytes or transaction that [acceptance] proves. */
        fun <T> of(acceptance: ResponseAcceptance, value: T): PairedSignature<T> = PairedSignature(value, acceptance)
    }
}
