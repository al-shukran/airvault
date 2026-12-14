package app.lumio.market.positions

import app.lumio.portfolio.ChainFamily

/** Reads the positions of one app. */
interface PositionReader {
    /** The listed app's name, such as "Aave". One reader reads an app. */
    val app: String

    /** The family whose accounts [read] is given. */
    val family: ChainFamily

    /** The networks this reader needs that are switched off now, named as a person reads them. */
    fun switchedOff(): List<String> = emptyList()

    /**
     * The positions of [accounts] in [app]. [PositionRead.Read] means that every account was read on every network the reader covers: a read that
     * misses any of them is [PositionRead.Failed], so a partial answer never shows as a complete one. An empty list means that no position was found.
     * An exception counts as a failure, and so does a read that the board gives up on after its time limit, which cancels it: a reader suspends and
     * does not block its thread.
     */
    suspend fun read(accounts: List<PositionAccount>): PositionRead
}

/** What one read gave. */
sealed interface PositionRead {
    data class Read(val positions: List<Position>, val atMs: Long) : PositionRead

    data object Failed : PositionRead

    /** These accounts cannot be read by this reader, so its app shows as not read. */
    data object NotSupported : PositionRead

    /** Nothing was asked, because [networks], named as a person reads them, are switched off. */
    data class NetworkOff(val networks: List<String>) : PositionRead
}
