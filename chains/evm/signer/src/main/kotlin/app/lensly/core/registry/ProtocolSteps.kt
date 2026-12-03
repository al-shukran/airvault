package app.lensly.core.registry

import app.airvault.chains.evm.signer.ContractCall
import java.math.BigInteger

/**
 * Steps for the calls the signed whitelist approves on Aave V3 pools, Compound V3 markets, the Lido contracts and the wrapped native
 * coins. A call is described only when its network, contract and selector are one of the entries here, and its signature is the one the
 * entry approved. Addresses and selectors are the candidate entries in tools/registry-data/approved-contracts. Each Compound market's name
 * and base token were read on its network with `symbol()` and `baseToken()`.
 *
 * The Aave pool runs only interest rate mode 2, variable, so a borrow or repayment at any other mode is shown as one the pool refuses. An
 * amount of 2^256 - 1 is the whole balance for a withdrawal or a repayment, and it is shown as "all"; the pool repays it only for the
 * sender's own debt, so a repayment of it on behalf of another account is shown as refused. A Compound market reads that amount
 * only for its base token: a supply of it repays the whole debt, a withdrawal takes the whole balance, and for collateral the market
 * refuses the call (comet f766f515 CometWithExtendedAssetList.sol :741-747, :963-969). The permit variants of the Aave pool,
 * the Aave WETH gateway, the Compound withdrawal to another account and the Lido withdrawal queue are approved on Ethereum only, and the
 * Compound calls that move a balance to or from another account on the cUSDCv3 market on Ethereum only.
 */
internal object ProtocolSteps {
    /** A call the approval names: its signature, and the step it reads (one action, or the Lido withdrawal requests as a batch). */
    private class Known(val signature: String, val describe: (StepCall) -> Step)

    /** A Compound V3 market: its name, and the base token it lends. An asset that is not the base token is collateral. */
    internal class CompoundMarket(val symbol: String, val base: String)

    private const val AAVE_V3 = "Aave V3"
    private const val AAVE_POOL_MAINNET = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
    private const val AAVE_WETH_GATEWAY = "0xd01607c3c5ecaba394d8be377a08590149325722"
    private const val SUPPLIES_TO = "supplies to"
    private const val WITHDRAWS_TO = "withdraws to"
    private const val REPAYS_DEBT_OF = "repays the debt of"
    internal const val NO_ADDRESS = "0x0000000000000000000000000000000000000000"

    /** The deadline (index 4) and the signature (v, r, s: indices 5..7) of a permit, which the pool checks against the approval. */
    private const val PERMIT_DEADLINE = 4
    private val PERMIT_SIGNATURE = 5..7
    private val PERMIT_DEADLINE_EXEMPTION = Exemption("Permit deadline", "The pool checks it before it uses the permit.")
    private val PERMIT_SIGNATURE_EXEMPTION = Exemption("Permit signature", "The pool checks it against the permit.")
    private val GATEWAY_EXEMPTION = Exemption("Gateway argument", "The gateway does not use it.")
    /** Each withdrawal hint is one value, so each gets its own [Exemption] at its call. */
    private const val HINT_NAME = "Withdrawal hint"
    private const val HINT_REASON = "The queue checks it, and it cannot change what you receive."

    /**
     * Aave's variable interest rate mode, the only mode the pool runs (aave-v3-origin 8305565a ValidationLogic.sol :139, :177).
     * `BigInteger.TWO` needs a newer API level than the module's minimum, so it is built here.
     */
    private val VARIABLE_RATE: BigInteger = BigInteger.valueOf(2)
    private val RATE = Display.Choice(mapOf(VARIABLE_RATE to "a variable rate"))

    /** The wordings that name a value: the whole balance, the collateral flag and the e-mode category 0. */
    private val ALL = Display.Choice(mapOf(ContractCall.MAX_UINT256 to "all"))
    private val ALL_ETH_OWED = Display.Choice(mapOf(ContractCall.MAX_UINT256 to "all ETH owed"))

    /** A Compound supply of 2^256 - 1 of the base token, which the market reads as the borrow balance of the account it supplies to. */
    internal val WHOLE_DEBT = Display.Choice(mapOf(ContractCall.MAX_UINT256 to "the whole debt"))

    /** Why a Compound call or bulker action of 2^256 - 1 of a collateral token is refused: the market reverts on it. */
    private const val COLLATERAL_MAXIMUM_REFUSED =
        "Compound V3 refuses this call: it asks for the maximum of a collateral token, which the market allows only for its base token"
    private val COLLATERAL = Display.Choice(mapOf(BigInteger.ONE to "Use", BigInteger.ZERO to "Stop using"))
    private val EMODE_OFF = Display.Choice(mapOf(BigInteger.ZERO to "Turn off"))
    private fun emodeWarning(c: StepCall) = "Efficiency mode changes the limits and liquidation thresholds of ${c.callerOwn} Aave V3 positions"

    private val AAVE_POOLS: List<Pair<Long, String>> = listOf(
        1L to "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2",
        10L to "0x794a61358d6845594f94dc1db02a252b5b4814ad",
        56L to "0x6807dc923806fe8fd134338eabca509979a7e0cb",
        137L to "0x794a61358d6845594f94dc1db02a252b5b4814ad",
        8453L to "0xa238dd80c259a72e81d7e4664a9801593f98d1c5",
        42161L to "0x794a61358d6845594f94dc1db02a252b5b4814ad",
        43114L to "0x794a61358d6845594f94dc1db02a252b5b4814ad",
    )

    private val COMPOUND_MARKETS: Map<Pair<Long, String>, CompoundMarket> = mapOf(
        (1L to "0xc3d688b66703497daa19211eedff47f25384cdc3") to CompoundMarket("cUSDCv3", "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"),
        (1L to "0xa17581a9e3356d9a858b789d68b4d866e593ae94") to CompoundMarket("cWETHv3", "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"),
        (10L to "0x2e44e174f7d53f0212823acc11c01a11d58c5bcb") to CompoundMarket("cUSDCv3", "0x0b2c639c533813f4aa9d7837caf62653d097ff85"),
        (137L to "0xf25212e676d1f7f89cd72ffee66158f541246445") to CompoundMarket("cUSDCv3", "0x2791bca1f2de4661ed88a30c99a7a9449aa84174"),
        (8453L to "0xb125e6687d4313864e53df431d5425969c15eb2f") to CompoundMarket("cUSDCv3", "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913"),
        (42161L to "0x9c4ec768c28520b50860ea7a15bd7213a9ff58bf") to CompoundMarket("cUSDCv3", "0xaf88d065e77c8cc2239327c5edb3a432268e5831"),
    )

    /** The one market where the candidate entries approve the calls that move a balance to or from another account: cUSDCv3 on Ethereum. */
    private val COMPOUND_ACCOUNTS_MARKET: Pair<Long, String> = 1L to "0xc3d688b66703497daa19211eedff47f25384cdc3"

    /** The wrapped native coin on each network: WETH, WBNB or WAVAX, with the same decimals as the native coin. */
    private val WRAPPED_NATIVE: List<Pair<Long, String>> = listOf(
        1L to "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2",
        10L to "0x4200000000000000000000000000000000000006",
        56L to "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c",
        8453L to "0x4200000000000000000000000000000000000006",
        42161L to "0x82af49447d8a07e3bd95bd0d56f35241523fbab1",
        43114L to "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7",
    )

    private const val LIDO_CONTRACT = "0xae7ab96520de3a18e5e111b5eaab095312d7fe84"
    private const val LIDO_WSTETH = "0x7f39c581f595b53c5cb19bd0b3f8da6c935e2ca0"
    private const val LIDO_QUEUE = "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"

    private val AAVE: Map<String, Known> = mapOf(
        "0x617ba037" to Known("supply(address,uint256,address,uint16)") { c ->
            c.steps(SUPPLIES_TO to c.arg(2).peekAddress()) {
                text("Supply ")
                shown(c.arg(1), Display.Amount(c, c.arg(0)))
                text(" to $AAVE_V3 on behalf of ")
                shown(c.arg(2), Display.Who(c))
                referral(c, c.arg(3))
            }
        },
        "0x69328dec" to Known("withdraw(address,uint256,address)") { c ->
            c.steps(WITHDRAWS_TO to c.arg(2).peekAddress()) {
                text("Withdraw ")
                amountOrAll(c, c.arg(1), c.arg(0))
                text(" from $AAVE_V3 to ")
                shown(c.arg(2), Display.Who(c))
            }
        },
        "0xa415bcad" to Known("borrow(address,uint256,uint256,uint16,address)") { c ->
            refusedRate(c.arg(2)) ?: c.steps("sends the borrowed funds to" to c.caller) {
                text("Borrow ")
                shown(c.arg(1), Display.Amount(c, c.arg(0)))
                text(" from $AAVE_V3 at ")
                shown(c.arg(2), RATE)
                text(" on behalf of ")
                shown(c.arg(4), Display.Who(c))
                referral(c, c.arg(3))
            }
        },
        "0x573ade81" to Known("repay(address,uint256,uint256,address)") { c ->
            refusedRate(c.arg(2)) ?: refusedRepayAll(c, c.arg(1), c.arg(3)) ?: c.steps(REPAYS_DEBT_OF to c.arg(3).peekAddress()) {
                text("Repay ")
                amountOrAll(c, c.arg(1), c.arg(0))
                text(" to $AAVE_V3 at ")
                shown(c.arg(2), RATE)
                text(" on behalf of ")
                shown(c.arg(3), Display.Who(c))
            }
        },
        "0x5a3b74b9" to Known("setUserUseReserveAsCollateral(address,bool)") { c ->
            line {
                shown(c.arg(1), COLLATERAL)
                text(" ")
                shown(c.arg(0), Display.Symbol(c))
                text(" as collateral on $AAVE_V3")
            }
        },
        "0x28530a47" to Known("setUserEMode(uint8)") { c ->
            val category = c.arg(0)
            line {
                if (category.peekWord().signum() == 0) {
                    shown(category, EMODE_OFF)
                    text(" efficiency mode on $AAVE_V3")
                } else {
                    text("Set efficiency mode on $AAVE_V3 to category ")
                    shown(category, Display.Raw)
                }
                warning(emodeWarning(c))
            }
        },
    )

    /** The permit variants of the pool's actions: the same action, approved by a signature in the call instead of an earlier approval. */
    private val AAVE_PERMIT: Map<String, Known> = mapOf(
        "0x02c205f0" to Known("supplyWithPermit(address,uint256,address,uint16,uint256,uint8,bytes32,bytes32)") { c ->
            c.exempt(PERMIT_DEADLINE, PERMIT_DEADLINE_EXEMPTION)
            c.exempt(PERMIT_SIGNATURE, PERMIT_SIGNATURE_EXEMPTION)
            c.steps(SUPPLIES_TO to c.arg(2).peekAddress()) {
                text("Supply ")
                shown(c.arg(1), Display.Amount(c, c.arg(0)))
                text(" to $AAVE_V3 on behalf of ")
                shown(c.arg(2), Display.Who(c))
                referral(c, c.arg(3))
                text(", approved by a signed permit")
            }
        },
        "0xee3e210b" to Known("repayWithPermit(address,uint256,uint256,address,uint256,uint8,bytes32,bytes32)") { c ->
            c.exempt(PERMIT_DEADLINE, PERMIT_DEADLINE_EXEMPTION)
            c.exempt(PERMIT_SIGNATURE, PERMIT_SIGNATURE_EXEMPTION)
            refusedRate(c.arg(2)) ?: refusedRepayAll(c, c.arg(1), c.arg(3)) ?: c.steps(REPAYS_DEBT_OF to c.arg(3).peekAddress()) {
                text("Repay ")
                amountOrAll(c, c.arg(1), c.arg(0))
                text(" to $AAVE_V3 at ")
                shown(c.arg(2), RATE)
                text(" on behalf of ")
                shown(c.arg(3), Display.Who(c))
                text(", approved by a signed permit")
            }
        },
        "0x2dad97d4" to Known("repayWithATokens(address,uint256,uint256)") { c ->
            refusedRate(c.arg(2)) ?: line {
                text("Repay ")
                if (c.arg(1).peekWord() == ContractCall.MAX_UINT256) text("up to ")
                amountOrAll(c, c.arg(1), c.arg(0))
                text(" to $AAVE_V3 at ")
                shown(c.arg(2), RATE)
                text(", paid from ${c.callerOwn} supplied ")
                shown(c.arg(0), Display.Symbol(c))
            }
        },
    )

    /**
     * Aave's WETH gateway on Ethereum, with the signatures of the contract that is deployed there (aave-dao/aave-v3-origin). Its
     * repayETH and borrowETH take no rate mode: the gateway always uses the variable rate. The first argument of each function is unused.
     */
    private val AAVE_GATEWAY: Map<String, Known> = mapOf(
        "0x474cf53d" to Known("depositETH(address,address,uint16)") { c ->
            c.exempt(0, GATEWAY_EXEMPTION)
            c.steps(SUPPLIES_TO to c.arg(1).peekAddress()) {
                text("Supply ${c.nativeAmount(c.sent)} to $AAVE_V3 as WETH on behalf of ")
                shown(c.arg(1), Display.Who(c))
                referral(c, c.arg(2))
            }
        },
        "0x80500d20" to Known("withdrawETH(address,uint256,address)") { c ->
            c.exempt(0, GATEWAY_EXEMPTION)
            c.steps(WITHDRAWS_TO to c.arg(2).peekAddress()) {
                text("Withdraw ")
                nativeOrAll(c, c.arg(1))
                text(" from $AAVE_V3 to ")
                shown(c.arg(2), Display.Who(c))
            }
        },
        "0xbcc3c255" to Known("repayETH(address,uint256,address)") { c ->
            c.exempt(0, GATEWAY_EXEMPTION)
            val amount = c.arg(1)
            c.steps(REPAYS_DEBT_OF to c.arg(2).peekAddress()) {
                text("Repay ")
                if (amount.peekWord() == ContractCall.MAX_UINT256) {
                    shown(amount, ALL_ETH_OWED)
                } else {
                    text("up to ")
                    shown(amount, Display.Native(c))
                }
                text(" to $AAVE_V3 at a variable rate on behalf of ")
                shown(c.arg(2), Display.Who(c))
                text(", sending ${c.nativeAmount(c.sent)} (any excess is refunded)")
            }
        },
        "0xe74f7b85" to Known("borrowETH(address,uint256,uint16)") { c ->
            c.exempt(0, GATEWAY_EXEMPTION)
            c.steps("sends the borrowed ETH to" to c.caller) {
                text("Borrow ")
                shown(c.arg(1), Display.Native(c))
                text(" from $AAVE_V3 at a variable rate, sent to ${c.callerName}")
                referral(c, c.arg(2))
            }
        },
    )

    private fun compound(market: CompoundMarket): Map<String, Known> = mapOf(
        "0xf2b9fdb8" to Known("supply(address,uint256)") { c ->
            val asset = c.arg(0)
            refusedMaximum(market, asset, c.arg(1)) ?: line {
                text("Supply ")
                amountOrRepayAll(c, c.arg(1), asset)
                text("${collateral(market, asset, " as collateral")} to Compound V3 (${market.symbol})")
            }
        },
        "0xf3fef3a3" to Known("withdraw(address,uint256)") { c ->
            val asset = c.arg(0)
            refusedMaximum(market, asset, c.arg(1)) ?: line {
                text("Withdraw ")
                amountOrAll(c, c.arg(1), asset)
                text("${collateral(market, asset, " collateral")} from Compound V3 (${market.symbol})")
            }
        },
    )

    /**
     * The withdrawal to another account of a Compound market, approved on Ethereum. It pays an address that may not be the signer, so the
     * review warns when it is not.
     */
    private fun compoundWithdrawTo(market: CompoundMarket): Map<String, Known> = mapOf(
        "0xc3b35a7e" to Known("withdrawTo(address,address,uint256)") { c ->
            val to = c.arg(0)
            val asset = c.arg(1)
            refusedMaximum(market, asset, c.arg(2)) ?: c.steps(WITHDRAWS_TO to to.peekAddress()) {
                text("Withdraw ")
                amountOrAll(c, c.arg(2), asset)
                text("${collateral(market, asset, " collateral")} from Compound V3 (${market.symbol}) to ")
                shown(to, Display.Who(c))
            }
        },
    )

    /**
     * The calls that move a Compound market balance to or from another account, approved on [COMPOUND_ACCOUNTS_MARKET] only. Each names the
     * account it pays or takes from, and the review warns when that account is not the signer.
     */
    private fun compoundAccounts(market: CompoundMarket): Map<String, Known> = mapOf(
        "0x4232cd63" to Known("supplyTo(address,address,uint256)") { c ->
            val dst = c.arg(0)
            val asset = c.arg(1)
            refusedMaximum(market, asset, c.arg(2)) ?: c.steps(SUPPLIES_TO to dst.peekAddress()) {
                text("Supply ")
                amountOrRepayAll(c, c.arg(2), asset)
                text("${collateral(market, asset, " as collateral")} to Compound V3 (${market.symbol})")
                if (dst.peekAddress() == c.caller) {
                    dst.unshownAsDefault(Default.COMPOUND_ACCOUNT_CALLER, c)
                } else {
                    text(" for ")
                    shown(dst, Display.Who(c))
                }
            }
        },
        "0x26441318" to Known("withdrawFrom(address,address,address,uint256)") { c ->
            val src = c.arg(0)
            val to = c.arg(1)
            val asset = c.arg(2)
            refusedMaximum(market, asset, c.arg(3)) ?: c.steps("withdraws from" to src.peekAddress(), WITHDRAWS_TO to to.peekAddress()) {
                text("Withdraw ")
                amountOrAll(c, c.arg(3), asset)
                text("${collateral(market, asset, " collateral")} from Compound V3 (${market.symbol})")
                if (src.peekAddress() == c.caller) {
                    src.unshownAsDefault(Default.COMPOUND_ACCOUNT_CALLER, c)
                } else {
                    text(" of ")
                    shown(src, Display.Who(c))
                }
                text(" to ")
                shown(to, Display.Who(c))
            }
        },
    )

    private val LIDO: Map<String, Known> = mapOf(
        "0xa1903eab" to Known("submit(address)") { c ->
            val referral = c.arg(0)
            line {
                text("Stake ${c.nativeAmount(c.sent)} with Lido for stETH")
                if (referral.peekAddress() == NO_ADDRESS) {
                    referral.unshownAsDefault(Default.LIDO_REFERRAL_NONE, c)
                } else {
                    text(" (referral ")
                    shown(referral, Display.FullAddress)
                    text(")")
                }
            }
        },
    )

    /** wstETH: the wrap of stETH into it, and its unwrap. Lido's stETH is the token the wrap takes, and it is named by its address. */
    private val WSTETH: Map<String, Known> = mapOf(
        "0xea598cb0" to Known("wrap(uint256)") { c ->
            line {
                text("Wrap ")
                shown(c.arg(0), Display.Amount(c, LIDO_CONTRACT))
                text(" into wstETH")
            }
        },
        "0xde0e9a3e" to Known("unwrap(uint256)") { c ->
            line {
                text("Unwrap ")
                shown(c.arg(0), Display.Amount(c, LIDO_WSTETH))
                text(" into stETH")
            }
        },
    )

    /** Lido's withdrawal queue: a request for stETH to be paid out as ETH, and the claim of a finished request. */
    private val LIDO_WITHDRAWALS: Map<String, Known> = mapOf(
        "0xd6681042" to Known("requestWithdrawals(uint256[],address)") { c ->
            val owner = c.arg(1)
            val amounts = c.items(0)
            // The queue makes its caller the owner of the requests when the owner is the zero address (WithdrawalQueue.sol :130).
            val callerOwns = owner.peekAddress() == NO_ADDRESS
            val ownerAddress = if (callerOwns) c.caller else owner.peekAddress()
            // One step per request. The owner of every request is the same account, so its warning is said once, by the first request.
            val warnings = if (ownerAddress == c.from) emptyList() else listOf(
                "The withdrawal belongs to ${shortAddress(ownerAddress)}, which claims the ETH, not you",
            )
            if (amounts.isEmpty()) {
                line {
                    text("Request no Lido withdrawals")
                    owner.unshownAsDefault(Default.WITHDRAWAL_OWNER_NO_REQUEST, c)
                }
            } else {
                if (callerOwns) owner.unshownAsDefault(Default.WITHDRAWAL_OWNER_CALLER, c)
                Step.Batch.each(amounts) { index, amount ->
                    line {
                        text("Request a withdrawal of ")
                        shown(amount, Display.Amount(c, LIDO_CONTRACT))
                        text(" as ETH for ")
                        if (callerOwns) text(c.who(ownerAddress)) else shown(owner, Display.Who(c))
                        if (index == 0) warnings.forEach { warning(it) }
                    }
                }
            }
        },
        "0xe3afe0a3" to Known("claimWithdrawals(uint256[],uint256[])") { c ->
            c.items(1).forEach { it.exempt(Exemption(HINT_NAME, HINT_REASON)) }
            val ids = c.items(0)
            c.steps("sends the claimed ETH to" to c.caller) {
                if (ids.isEmpty()) {
                    text("Claim no Lido withdrawals")
                } else {
                    text("Claim the ETH of Lido withdrawal ${if (ids.size == 1) "request" else "requests"} ")
                    ids.forEachIndexed { index, id ->
                        if (index > 0) text(", ")
                        text("#")
                        shown(id, Display.Raw)
                    }
                    text(" to ${c.callerName}")
                }
            }
        },
    )

    private val WRAPPED: Map<String, Known> = mapOf(
        "0xd0e30db0" to Known("deposit()") { c ->
            line { text("Wrap ${c.nativeAmount(c.sent)} → ${c.wrappedSymbol}") }
        },
        "0x2e1a7d4d" to Known("withdraw(uint256)") { c ->
            line {
                text("Unwrap ")
                shown(c.arg(0), Display.Wrapped(c))
                text(" → ${c.network.nativeSymbol}")
            }
        },
    )

    /**
     * Every approved call, by network and contract, then by selector. Built after the tables above, which it reads. The Aave pool's
     * permit variants and the gateway, the Compound withdrawal to another account, and the Lido queue are approved on Ethereum only, and
     * the other Compound calls that move a balance to or from another account on [COMPOUND_ACCOUNTS_MARKET] only.
     */
    private val BY_CONTRACT: Map<Pair<Long, String>, Map<String, Known>> = buildMap {
        AAVE_POOLS.forEach { put(it, AAVE) }
        put(1L to AAVE_POOL_MAINNET, AAVE + AAVE_PERMIT)
        put(1L to AAVE_WETH_GATEWAY, AAVE_GATEWAY)
        COMPOUND_MARKETS.forEach { (key, market) ->
            val mainnet = if (key.first == 1L) compoundWithdrawTo(market) else emptyMap()
            put(key, compound(market) + mainnet + if (key == COMPOUND_ACCOUNTS_MARKET) compoundAccounts(market) else emptyMap())
        }
        WRAPPED_NATIVE.forEach { put(it, WRAPPED) }
        put(1L to LIDO_CONTRACT, LIDO)
        put(1L to LIDO_WSTETH, WSTETH)
        put(1L to LIDO_QUEUE, LIDO_WITHDRAWALS)
    }

    /** The Compound V3 market at [comet] on [chainId], or null when Lensly does not know it. */
    internal fun compoundMarket(chainId: Long, comet: String): CompoundMarket? = COMPOUND_MARKETS[chainId to comet]

    /** The steps of [call] when it is an approved Aave, Compound, Lido or wrapped-coin call, and null for any other call. */
    fun describe(call: StepCall, selector: String, signature: String): CallSteps? {
        val known = BY_CONTRACT[call.chainId to call.contract]?.get(selector) ?: return null
        if (known.signature != signature) return null
        return CallSteps(known.describe(call))
    }

    /** An amount of the whole balance reads as "all" of the token, and any other as its quantity. */
    private fun Step.Line.Builder.amountOrAll(c: StepCall, amount: StepValue, token: StepValue) {
        if (amount.peekWord() == ContractCall.MAX_UINT256) {
            shown(amount, ALL)
            text(" ")
            shown(token, Display.Symbol(c))
        } else {
            shown(amount, Display.Amount(c, token))
        }
    }

    /**
     * A Compound supply amount: 2^256 - 1, which only the base token reaches, reads as enough of the token to repay the whole debt of the
     * account it supplies to, and any other as its quantity.
     */
    private fun Step.Line.Builder.amountOrRepayAll(c: StepCall, amount: StepValue, token: StepValue) {
        if (amount.peekWord() == ContractCall.MAX_UINT256) {
            text("enough ")
            shown(token, Display.Symbol(c))
            text(" to repay ")
            shown(amount, WHOLE_DEBT)
        } else {
            shown(amount, Display.Amount(c, token))
        }
    }

    /**
     * Null unless [amount] is 2^256 - 1 of an [asset] other than [market]'s base token, and then the unread step that says the market
     * refuses the call: it reads that amount only for the base token, and reverts on it for collateral (`safe128`, :747, :969).
     */
    internal fun refusedMaximum(market: CompoundMarket, asset: StepValue, amount: StepValue): Step? =
        if (amount.peekWord() == ContractCall.MAX_UINT256 && asset.peekAddress() != market.base) {
            Step.Unread(listOf(COLLATERAL_MAXIMUM_REFUSED))
        } else {
            null
        }

    /** An amount of the whole balance reads as "all" of the native coin, and any other as its quantity. */
    private fun Step.Line.Builder.nativeOrAll(c: StepCall, amount: StepValue) {
        if (amount.peekWord() == ContractCall.MAX_UINT256) {
            shown(amount, ALL)
            text(" ${c.network.nativeSymbol}")
        } else {
            shown(amount, Display.Native(c))
        }
    }

    /** A referral code other than 0 is shown after the action; 0, no referral, adds no text. */
    private fun Step.Line.Builder.referral(call: StepCall, code: StepValue) {
        if (code.peekWord().signum() == 0) {
            code.unshownAsDefault(Default.AAVE_REFERRAL_ZERO, call)
        } else {
            text(" (referral code ")
            shown(code, Display.Raw)
            text(")")
        }
    }

    /**
     * Null for Aave's variable rate [mode], which the line then shows by name, and for any other mode the unread step that says the pool
     * refuses the call: the pool runs no other mode.
     */
    private fun refusedRate(mode: StepValue): Step? = if (mode.peekWord() == VARIABLE_RATE) {
        null
    } else {
        val asked = mode.peekWord()
        Step.Unread(listOf("Aave V3 refuses this call: it asks for interest rate mode $asked, and the pool allows only the variable rate"))
    }

    /**
     * Null unless [amount] is 2^256 - 1 and [onBehalfOf] is not the account the pool sees as its message sender, and then the unread step
     * that says the pool refuses the call: it repays the maximum only of the sender's own debt (ValidationLogic.sol :180-183).
     */
    private fun refusedRepayAll(c: StepCall, amount: StepValue, onBehalfOf: StepValue): Step? =
        if (amount.peekWord() == ContractCall.MAX_UINT256 && onBehalfOf.peekAddress() != c.caller) {
            Step.Unread(listOf(repayAllRefusal(c)))
        } else {
            null
        }

    /** Why [refusedRepayAll] refuses a repayment, said from the signer's side: "your own debt", or the batch's own debt inside a batch. */
    private fun repayAllRefusal(c: StepCall) =
        "Aave V3 refuses this call: it asks to repay the maximum of another account's debt, which the pool allows only for ${c.callerOwn} own debt"

    /** [words] when [asset] is not the market's base token, which makes it collateral, and nothing for the base token. */
    private fun collateral(market: CompoundMarket, asset: StepValue, words: String): String =
        if (asset.peekAddress() == market.base) "" else words
}
