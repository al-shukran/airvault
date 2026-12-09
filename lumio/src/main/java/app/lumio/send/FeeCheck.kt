package app.lumio.send

import java.math.BigInteger

/**
 * The fee check of Lumio's send review (#1895). A fee above a tenth of the account's native balance, or, on a native send, above the amount sent,
 * needs the tick [TICK] before Show to Lensly. Each comparison is exact integer arithmetic in base units.
 */
object FeeCheck {
    /** The label of the tick box that lets a send with a large fee go to Lensly. */
    const val TICK = "I checked the fee."

    /** The hint under Show to Lensly while the box is not ticked. */
    const val HINT = "Tick the box to show this send."

    private val TEN = BigInteger.TEN
    private val HUNDRED = BigInteger.valueOf(100)

    /** Why a fee needs the tick. */
    sealed interface Finding {
        /** On a native send, the fee is above the amount sent. */
        object AboveAmount : Finding

        /** The fee is above a tenth of the native balance: [percent] of it, rounded down. Null when the balance is zero. */
        class AboveTenth(val percent: BigInteger?) : Finding
    }

    /**
     * The finding for [fee] against [balance], both in the native coin's base units, or null when the fee needs no tick. [nativeAmount] is the amount
     * of a native send, or null for a token or asset send, which only the balance rule checks. On a native send above both limits, the amount wins.
     */
    fun check(fee: BigInteger, balance: BigInteger, nativeAmount: BigInteger?): Finding? = when {
        nativeAmount != null && fee > nativeAmount -> Finding.AboveAmount
        fee * TEN > balance -> Finding.AboveTenth(if (balance.signum() > 0) fee * HUNDRED / balance else null)
        else -> null
    }

    /**
     * The warning of [finding]: [lead] (EVM: "The fee can be up to {fee}."; Algorand: "The fee is {fee}."), then what the fee is compared with.
     * [amount] is the amount sent as the Amount row writes it, and [symbol] the native symbol of the chain.
     */
    fun warning(lead: String, finding: Finding, amount: String, symbol: String): String = when (finding) {
        Finding.AboveAmount -> "$lead That is more than the $amount you send."
        is Finding.AboveTenth -> finding.percent?.let { "$lead That is $it% of your $symbol balance." } ?: "$lead That is more than your $symbol balance."
    }
}
