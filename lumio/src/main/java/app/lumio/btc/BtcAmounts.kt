package app.lumio.btc

import java.math.BigInteger

/** The whole supply of 21 million bitcoin, in sats. No amount that Lumio reads from a server may hold more. */
internal const val MAX_SATS = 2_100_000_000_000_000L

/**
 * [sats] when it is an amount: between 0 and the coin supply. [name] says which amount, for the refusal. Anything else is refused with an
 * [IllegalArgumentException], which each answer parser turns into its own unreadable answer.
 */
internal fun requireAmount(sats: Long, name: String): Long = sats.also { require(it in 0..MAX_SATS) { "$name is out of range" } }

/** [sats] when it is an unconfirmed balance: a pending spend may make it negative, but never below minus the coin supply. */
internal fun requireUnconfirmed(sats: Long, name: String): Long = sats.also { require(it in -MAX_SATS..MAX_SATS) { "$name is out of range" } }

/** [sats] when it is a combined balance, confirmed plus unconfirmed: between 0 and the coin supply. */
internal fun requireBalance(sats: Long, name: String): Long = sats.also { require(it in 0..MAX_SATS) { "$name is out of range" } }

/**
 * [sats] when it is what one transaction does to an account: what it receives less what it spends, each between 0 and the coin supply, so between minus
 * the supply and the supply.
 */
internal fun requireNet(sats: Long, name: String): Long = sats.also { require(it in -MAX_SATS..MAX_SATS) { "$name is out of range" } }

/**
 * The exact sum of [values] when it is an amount: between 0 and the coin supply. Null when it is not. The sum never overflows, so a total past
 * [Long.MAX_VALUE] cannot wrap back into range. Every Bitcoin total that Lumio shows or plans with is taken with it (issue #2276).
 */
internal fun sumSats(values: Iterable<Long>): Long? = exactSum(values, 0L..MAX_SATS)

/** The exact sum of [values] when it is an unconfirmed balance: between minus the coin supply and the supply. Null when it is not. */
internal fun sumUnconfirmedSats(values: Iterable<Long>): Long? = exactSum(values, -MAX_SATS..MAX_SATS)

private fun exactSum(values: Iterable<Long>, range: LongRange): Long? {
    val sum = values.fold(BigInteger.ZERO) { total, value -> total + BigInteger.valueOf(value) }
    return if (sum >= BigInteger.valueOf(range.first) && sum <= BigInteger.valueOf(range.last)) sum.toLong() else null
}
