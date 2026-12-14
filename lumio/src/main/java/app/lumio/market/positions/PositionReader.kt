package app.lumio.market.positions

import app.lumio.portfolio.ChainFamily

/** Reads the positions of one app. */
interface PositionReader {
    /** The listed app's name, such as "Aave". One reader reads an app. */
    val app: String

    /** The family whose accounts [read] is given. */
    val family: ChainFamily

    /**
     * The positions of [accounts] in [app]. [PositionRead.Read] means that every account was read on every network the reader covers: a read that
     * misses any of them is [PositionRead.Failed], so a partial answer never shows as a complete one. An empty list means that no position was found.
     * A reader ends on its own (its requests time out); an exception counts as a failure.
     */
    suspend fun read(accounts: List<PositionAccount>): PositionRead
}

/** What one read gave. */
sealed interface PositionRead {
    data class Read(val positions: List<Position>, val atMs: Long) : PositionRead

    data object Failed : PositionRead

    /** These accounts cannot be read by this reader, so its app shows as not read. */
    data object NotSupported : PositionRead
}
