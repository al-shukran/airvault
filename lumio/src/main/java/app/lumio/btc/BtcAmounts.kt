package app.lumio.btc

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
