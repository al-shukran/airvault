package app.lumio.market.positions

import java.math.BigDecimal

/** An account of the current wallet that positions are read for, by the name the wallet gives it and its address. */
data class PositionAccount(val name: String, val address: String)

/** One thing an account holds in an app. A value in dollars is null when Lumio has no price for it, never zero. */
sealed interface Position {
    val account: PositionAccount

    /** An amount of one token, which a row sums over the accounts. */
    sealed interface Tokens : Position {
        val symbol: String
        val amount: BigDecimal
        val usd: Double?
    }

    data class Supplied(override val account: PositionAccount, override val symbol: String, override val amount: BigDecimal, override val usd: Double?) : Tokens

    data class Borrowed(override val account: PositionAccount, override val symbol: String, override val amount: BigDecimal, override val usd: Double?) : Tokens

    data class Staked(override val account: PositionAccount, override val symbol: String, override val amount: BigDecimal, override val usd: Double?) : Tokens

    /** A token that stands for the position by being held, such as a yield or asset token. */
    data class Held(override val account: PositionAccount, override val symbol: String, override val amount: BigDecimal, override val usd: Double?) : Tokens

    /** One open perpetual trade: [size] in the [asset], with its profit or loss, notional value and liquidation price in dollars. */
    data class Perp(
        override val account: PositionAccount,
        val asset: String,
        val long: Boolean,
        val size: BigDecimal,
        val pnlUsd: Double?,
        val notionalUsd: Double?,
        val liquidationUsd: Double?,
    ) : Position

    /** The health factor of an account's loan in [market], such as "V3 Core". A reader leaves it out for an account with no debt. */
    data class HealthFactor(override val account: PositionAccount, val market: String, val value: BigDecimal) : Position

    /** The loan to value of an account's loan in [market], such as "JLP Market", in percent. */
    data class LoanToValue(override val account: PositionAccount, val market: String, val percent: BigDecimal) : Position
}
