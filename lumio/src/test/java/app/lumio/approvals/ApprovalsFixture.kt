package app.lumio.approvals

import app.lumio.tokens.Token
import java.math.BigInteger

/**
 * The sample data of the approved Token Approvals frames (#2762, spec-round2 §6.2): five networks, three wallets with six accounts, and the 23 open
 * approvals of frame t-list. The spender names stand for names Lumio holds (its address book); the full spender addresses are the public deployments
 * the frames shorten, and made-up addresses with the frames' ends for the unknown spenders and the accounts.
 */
internal object ApprovalsFixture {
    val ETHEREUM = ApprovalNetwork(1L, "Ethereum", 59, 59)
    val BASE = ApprovalNetwork(8453L, "Base", 31, 31)
    val ARBITRUM = ApprovalNetwork(42161L, "Arbitrum One", 27, 27)
    val OPTIMISM = ApprovalNetwork(10L, "Optimism", 32, 32)
    val POLYGON = ApprovalNetwork(137L, "Polygon PoS", 23, 23)
    val NETWORKS = listOf(ETHEREUM, BASE, ARBITRUM, OPTIMISM, POLYGON)

    private fun address(head: String, tail: String): String = "0x" + head + "0".repeat(40 - head.length - tail.length) + tail

    private const val AIR_1 = "Air 1"
    private const val FAMILY = "Family Savings and Travel Wallet"
    private const val AIR_2 = "Air 2"

    val PULSAR = ApprovalAccount("w1", AIR_1, "PulsarNova", 5, address("10203040", "8191122b"))
    val NOTHING = ApprovalAccount("w1", AIR_1, "NothingLess", 1, address("10203040", "2b4c127a"))
    val FELIX = ApprovalAccount("w1", AIR_1, "FelixStone", 0, address("10203040", "8c9d122d"))
    val SAVINGS = ApprovalAccount("w2", FAMILY, "Long Term Savings for the Family", 0, address("f278cf59", "f25c1cdb"))
    val ACCOUNT_2 = ApprovalAccount("w2", FAMILY, "Account 2", 1, address("f278cf59", "7c420f9a"))
    val TRADING = ApprovalAccount("w3", AIR_2, "Trading", 0, address("a1b2c3d4", "a1b2c3d4"))
    val ACCOUNTS = listOf(PULSAR, NOTHING, FELIX, SAVINGS, ACCOUNT_2, TRADING)

    val PERMIT2 = "0x000000000022d473030f116ddee9f6b43ac78ba3"
    val ONE_INCH = "0x111111125421ca6dc452d289314280a0f8842a65"
    val AAVE_ETHEREUM = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
    val AAVE_BASE = "0xa238dd80c259a72e81d7e4664a9801593f98d1c5"
    val AAVE_POLYGON = "0x794a61358d6845594f94dc1db02a252b5b4814ad"
    val ROUTER_ETHEREUM = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"
    val ROUTER_BASE = "0x6ff5693b99212da76ad316178a184ab56d299b43"
    val ROUTER_ARBITRUM = "0xa51afafe0263b40edaef0df8781ea9aa03e381a3"
    val STRANGER = address("9c2b7a41", "58e6d70b")
    val OTHER_STRANGER = address("4e7f1c9a", "d2c5e91a")

    /** The names Lumio holds for the drawn spenders, as the address book would name them. The two strangers have none. */
    val NAMES: Map<String, String> = mapOf(
        PERMIT2 to "Uniswap Permit2",
        ONE_INCH to "1inch Aggregation Router v6",
        AAVE_ETHEREUM to "Aave v3 Pool",
        AAVE_BASE to "Aave v3 Pool",
        AAVE_POLYGON to "Aave v3 Pool",
        ROUTER_ETHEREUM to "Uniswap Universal Router",
        ROUTER_BASE to "Uniswap Universal Router",
        ROUTER_ARBITRUM to "Uniswap Universal Router",
    )

    private val DECIMALS = mapOf("USDT" to 6, "USDC" to 6, "USD₮0" to 6, "WBTC" to 8)

    /** A made-up contract for [symbol] on [chainId]: the same pair always gives the same contract. */
    fun contractOf(chainId: Long, symbol: String): String = "0x" + "%040x".format(BigInteger.valueOf(chainId).shiftLeft(64).add(BigInteger(1, symbol.toByteArray())))

    private val TOKENS = HashMap<Pair<Long, String>, Token>()

    /** The token of a lower-case contract, as the route's lookup gives it. */
    fun tokenOf(chainId: Long, contract: String): Token? = TOKENS[chainId to contract]

    val UNLIMITED: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)

    /** [amount] whole tokens of [symbol] (decimals included), or [UNLIMITED] for null. */
    fun row(network: ApprovalNetwork, symbol: String, owner: ApprovalAccount, spender: String, amount: String? = null): ApprovalRow {
        val decimals = DECIMALS[symbol] ?: 18
        val contract = contractOf(network.chainId, symbol)
        TOKENS[network.chainId to contract] = Token(network.chainId, contract, symbol, symbol, decimals)
        val allowance = amount?.let { java.math.BigDecimal(it).movePointRight(decimals).toBigIntegerExact() } ?: UNLIMITED
        return ApprovalRow(network.chainId, contract, owner.address.lowercase(), spender, allowance)
    }

    /** The 23 open approvals of frame t-list. */
    val LIST: List<ApprovalRow> = listOf(
        row(ETHEREUM, "USDT", PULSAR, STRANGER),
        row(ETHEREUM, "USDC", PULSAR, PERMIT2),
        row(BASE, "cbETH", PULSAR, AAVE_BASE),
        row(BASE, "WETH", PULSAR, ROUTER_BASE),
        row(ARBITRUM, "LINK", PULSAR, ONE_INCH),
        row(ETHEREUM, "UNI", PULSAR, PERMIT2, "1250"),
        row(ETHEREUM, "CRV", PULSAR, ONE_INCH, "18400.5"),
        row(ETHEREUM, "AAVE", PULSAR, AAVE_ETHEREUM, "40"),
        row(ETHEREUM, "DAI", NOTHING, PERMIT2),
        row(BASE, "USDC", NOTHING, PERMIT2),
        row(ETHEREUM, "COMP", NOTHING, ROUTER_ETHEREUM, "75"),
        row(ARBITRUM, "ARB", FELIX, PERMIT2),
        row(ARBITRUM, "WETH", FELIX, ROUTER_ARBITRUM),
        row(ARBITRUM, "USD₮0", FELIX, ONE_INCH, "500"),
        row(OPTIMISM, "USDT", SAVINGS, PERMIT2),
        row(POLYGON, "USDC", SAVINGS, PERMIT2),
        row(POLYGON, "LINK", SAVINGS, AAVE_POLYGON),
        row(POLYGON, "WETH", SAVINGS, ONE_INCH, "0.75"),
        row(OPTIMISM, "DAI", ACCOUNT_2, OTHER_STRANGER, "3000"),
        row(ETHEREUM, "WBTC", TRADING, PERMIT2),
        row(ARBITRUM, "PENDLE", TRADING, OTHER_STRANGER),
        row(ETHEREUM, "WETH", TRADING, ROUTER_ETHEREUM, "2.5"),
        row(ARBITRUM, "USDC", TRADING, PERMIT2, "10000"),
    )

    /** Each network done, with its rows of [rows]. */
    fun done(rows: List<ApprovalRow>, networks: List<ApprovalNetwork> = NETWORKS): Map<Long, ApprovalCheck> =
        networks.associate { network -> network.chainId to ApprovalCheck.Done(rows.filter { it.chainId == network.chainId }) }

    /** Frame t-scanning: Ethereum and Base read, Arbitrum One being read, Optimism and Polygon PoS waiting. */
    val SCANNING: Map<Long, ApprovalCheck> = done(LIST, listOf(ETHEREUM, BASE)) +
        mapOf(ARBITRUM.chainId to ApprovalCheck.Checking(), OPTIMISM.chainId to ApprovalCheck.Waiting, POLYGON.chainId to ApprovalCheck.Waiting)

    /** Frame t-failed: every network read but Arbitrum One. */
    val FAILED: Map<Long, ApprovalCheck> = done(LIST) + (ARBITRUM.chainId to ApprovalCheck.Incomplete)

    /** Frame t-one: the cbETH approval of PulsarNova on Base. */
    val ONE: Map<Long, ApprovalCheck> = done(LIST.filter { it.chainId == BASE.chainId && it.owner == PULSAR.address.lowercase() && it.spender == AAVE_BASE })

    /** The page of [checks], with the frames' check time. */
    fun page(checks: Map<Long, ApprovalCheck>, revoking: Set<ApprovalKey> = emptySet(), marks: Map<ApprovalKey, RevokeMark> = emptyMap()): ApprovalsPage =
        ApprovalsPages.pageOf(
            NETWORKS, ACCOUNTS, checks, ::tokenOf, { _, spender -> NAMES[spender] }, revoking.associateWith { RevokeMark.CONFIRMING } + marks, checkedAt = "12:41",
        )

    /** Frame t-list's row being revoked: PulsarNova's USDT approval for the unknown spender. */
    val REVOKING: Set<ApprovalKey> = setOf(LIST.first().key())
}
