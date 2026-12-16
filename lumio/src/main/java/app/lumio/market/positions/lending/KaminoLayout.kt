package app.lumio.market.positions.lending

import fr.acinq.bitcoin.Base58
import java.math.BigInteger
import java.security.MessageDigest

/**
 * The account layouts of Kamino Lending, the program [KaminoLayout.PROGRAM]. They are those of github.com/Kamino-Finance/klend at commit
 * c3258aaa (release 1.28.1), `programs/klend/src/state`, and were checked against accounts of the deployed program on Solana mainnet on
 * 2026-12-14 (resources/positions/kamino-*.json). An account with another owner, size or discriminator is not read.
 *
 * Amounts that end in "sf" are fixed point numbers with 60 fraction bits.
 */
internal object KaminoLayout {
    const val PROGRAM = "KLend2g3cP87fffoy8q1mQqGKjrxjC8boSyAYavgmjD"

    const val OBLIGATION_SIZE = 3344

    /** Where an obligation names the account that owns it. */
    const val OBLIGATION_OWNER_AT = 64

    private const val RESERVE_SIZE = 8624
    private const val MARKET_SIZE = 4664
    private const val KEY = 32
    private const val MAX_DECIMALS = 18

    /**
     * ReserveConfig.elevation_groups, 20 bytes. It follows token_info (384 bytes) and the two withdrawal caps (32 bytes each), which start
     * at borrow_factor_pct (5008) plus 24 bytes, so it is at 5480 in klend c3258aaa. A mainnet reserve lists its groups there (KaminoReadTest).
     */
    private const val ELEVATION_GROUPS_AT = 5480
    private const val ELEVATION_GROUPS = 20

    /**
     * LendingMarket.elevation_groups: 32 entries of 72 bytes from byte 200; group n is entry n - 1. An entry is max_liquidation_bonus_bps (2), id (1),
     * ltv_pct, liquidation_threshold_pct, allow_new_loans, max_reserves_as_collateral and one pad byte, then debt_reserve (32) at 8 and 32 bytes of
     * padding. Group 0 is none. Read on the main market of Kamino (KaminoReadTest).
     */
    private const val GROUPS_AT = 200
    private const val GROUP_SIZE = 72
    private const val GROUP_COUNT = 32
    private const val GROUP_ID = 2
    private const val GROUP_LTV = 3
    private const val GROUP_THRESHOLD = 4
    private const val GROUP_DEBT_AT = 8

    /** One deposit of an obligation: [shares] of the reserve's collateral token. */
    class Deposit(val reserve: String, val shares: BigInteger)

    /** One borrow of an obligation: [amountSf] base units as of the cumulative borrow rate [rate]. */
    class Borrow(val reserve: String, val amountSf: BigInteger, val rate: BigInteger)

    /** An account's lending account in one market. [elevationGroup] is 0 when the account is in no elevation group. */
    class Obligation(val market: String, val owner: String, val elevationGroup: Int, val deposits: List<Deposit>, val borrows: List<Borrow>)

    /**
     * One token of a market. The collateral token stands for [liquiditySf] / [shareSupply] base units each. [priceSf] is the price of one whole
     * token in the market's quote currency, last updated at [pricedAtS], and [borrowFactorPct] weighs a debt of this token, unless the
     * obligation's elevation group is one of [elevationGroups] (0 is none) and the market allows this reserve as the debt of that group.
     */
    class Reserve(
        val market: String,
        val mint: String,
        val name: String,
        val decimals: Int,
        val liquiditySf: BigInteger,
        val shareSupply: BigInteger,
        val rate: BigInteger,
        val priceSf: BigInteger,
        val pricedAtS: Long,
        val borrowFactorPct: BigInteger,
        val elevationGroups: Set<Int>,
    )

    /** A lending market: its [name], such as "JLP Market", and the one reserve each elevation group of it allows as debt. */
    class Market(val name: String, val debtReserves: Map<Int, String>)

    fun obligation(owner: String, data: ByteArray): Obligation {
        check(owner, data, OBLIGATION_SIZE, "Obligation")
        val deposits = (0 until 8).map { 96 + it * 136 }.filter { data.hasKey(it) }
            .map { Deposit(data.key(it), data.uint(it + KEY, 8)) }
        val borrows = (0 until 5).map { 1208 + it * 200 }.filter { data.hasKey(it) }
            .map { Borrow(data.key(it), data.uint(it + 88, 16), data.uint(it + KEY, 32)) }
        return Obligation(data.key(32), data.key(OBLIGATION_OWNER_AT), data[2285].toInt() and 0xff, deposits, borrows)
    }

    fun reserve(owner: String, data: ByteArray): Reserve {
        check(owner, data, RESERVE_SIZE, "Reserve")
        if (data.uint(8, 8) != BigInteger.ONE) throw KaminoLayoutException()
        val decimals = data.uint(272, 8)
        if (decimals > MAX_DECIMALS.toBigInteger()) throw KaminoLayoutException()
        // Available and borrowed, less the protocol's and the referrers' fees: what the collateral tokens stand for.
        val liquiditySf = data.uint(224, 8).shiftLeft(60) + data.uint(232, 16) - data.uint(344, 16) - data.uint(360, 16) - data.uint(376, 16)
        if (liquiditySf.signum() < 0) throw KaminoLayoutException()
        return Reserve(
            market = data.key(32),
            mint = data.key(128),
            name = data.text(5032),
            decimals = decimals.toInt(),
            liquiditySf = liquiditySf,
            shareSupply = data.uint(2592, 8),
            rate = data.uint(296, 32),
            priceSf = data.uint(248, 16),
            pricedAtS = data.uint(264, 8).toLong(),
            borrowFactorPct = data.uint(5008, 8),
            elevationGroups = (ELEVATION_GROUPS_AT until ELEVATION_GROUPS_AT + ELEVATION_GROUPS).map { data[it].toInt() and 0xff }.filter { it != 0 }.toSet(),
        )
    }

    fun market(owner: String, data: ByteArray): Market {
        check(owner, data, MARKET_SIZE, "LendingMarket")
        // klend refuses a group with no loan to value or no liquidation threshold. A group with another id, or no debt reserve, allows no debt.
        val debtReserves = (1..GROUP_COUNT).map { it to GROUPS_AT + (it - 1) * GROUP_SIZE }
            .filter { (group, at) ->
                (data[at + GROUP_ID].toInt() and 0xff) == group && data[at + GROUP_LTV].toInt() != 0 && data[at + GROUP_THRESHOLD].toInt() != 0 &&
                    data.hasKey(at + GROUP_DEBT_AT)
            }
            .associate { (group, at) -> group to data.key(at + GROUP_DEBT_AT) }
        return Market(data.text(3248), debtReserves)
    }

    private fun check(owner: String, data: ByteArray, size: Int, name: String) {
        val discriminator = MessageDigest.getInstance("SHA-256").digest("account:$name".toByteArray()).copyOf(8)
        if (owner != PROGRAM || data.size != size || !data.copyOf(8).contentEquals(discriminator)) throw KaminoLayoutException()
    }

    /** The little-endian number of [length] bytes at [at]. */
    private fun ByteArray.uint(at: Int, length: Int): BigInteger = BigInteger(1, copyOfRange(at, at + length).reversedArray())

    private fun ByteArray.hasKey(at: Int): Boolean = (at until at + KEY).any { this[it].toInt() != 0 }

    private fun ByteArray.key(at: Int): String = Base58.encode(copyOfRange(at, at + KEY))

    /** A name padded with zeros. It is set by a market's admin, so only printable ASCII of it is kept. */
    private fun ByteArray.text(at: Int): String =
        String(copyOfRange(at, at + KEY).takeWhile { it.toInt() != 0 }.toByteArray(), Charsets.US_ASCII).filter { it in ' '..'~' }.trim()
}

/** An account that does not have the layout Lumio reads. */
internal class KaminoLayoutException : Exception("A Kamino account has another layout.")
