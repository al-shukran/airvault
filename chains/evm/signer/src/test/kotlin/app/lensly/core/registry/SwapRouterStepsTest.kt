package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.CallDecode
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertEquals import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.crypto.Hash
import org.web3j.utils.Numeric

private const val SWAP_ROUTER = "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45"
private const val SINGLE = "(address,address,uint24,address,uint256,uint256,uint160)"
private const val PATH = "(bytes,address,uint256,uint256)"
private const val EXACT_INPUT_SINGLE = "0x04e45aaf"
private const val EXACT_INPUT_SINGLE_SIG = "exactInputSingle($SINGLE)"
private const val EXACT_OUTPUT_SINGLE = "0x5023b4df"
private const val EXACT_OUTPUT_SINGLE_SIG = "exactOutputSingle($SINGLE)"
private const val EXACT_INPUT = "0xb858183f"
private const val EXACT_INPUT_SIG = "exactInput($PATH)"
private const val EXACT_OUTPUT = "0x09b81346"
private const val EXACT_OUTPUT_SIG = "exactOutput($PATH)"
private const val MULTICALL = "0xac9650d8"
private const val MULTICALL_SIG = "multicall(bytes[])"
private const val MULTICALL_DEADLINE = "0x5ae401dc"
private const val MULTICALL_DEADLINE_SIG = "multicall(uint256,bytes[])"
private const val FLAG_SIGNER = "0x0000000000000000000000000000000000000001"
private const val FLAG_ROUTER = "0x0000000000000000000000000000000000000002"
private const val FUZZ_ROUNDS = 1000
private const val SELECTOR_CHARS = 10

/** The sender of each vector. The steps name the sender as "you", so a vector is read as its sender signed it. */
private const val SENDER_EXACT_INPUT_SINGLE = "0x75465a384de0bad0733ff1f8398f6de4d3230ecf"
private const val SENDER_EXACT_OUTPUT_SINGLE = "0xd3f40f56ad262514abb1da7ad565697a7d79ae31"
private const val SENDER_TWO_POOLS = "0x6f858f383842c887a82d30b392cfc686938413ec"
private const val SENDER_UNWRAP = "0xebd7958db820717dca5b26a5aa31e27c442b7ed4"
private const val SENDER_REFUND = "0x20414830660bd39e6245978452ce4ac188524100"
private const val SENDER_UNREAD = "0x3d63c340fa1735637e962e3b0b7d0f7cf1f722a1"

private val SINGLE_PARAMS = listOf(WhitelistParam("params", SINGLE))
private val PATH_PARAMS = listOf(WhitelistParam("params", PATH))
private val MULTICALL_PARAMS = listOf(WhitelistParam("data", "bytes[]"))
private val DEADLINE_PARAMS = listOf(WhitelistParam("deadline", "uint256"), WhitelistParam("data", "bytes[]"))

/** The steps of the real [calldata] sent to the SwapRouter02 by [from], decoded with [params] as the sandbox decodes an approved call. */
private fun stepsOf(calldata: String, selector: String, signature: String, params: List<WhitelistParam>, from: String): ShownSteps? {
    val decoded = (AbiDecoder.decode(Numeric.hexStringToByteArray(calldata), params) as CallDecode.Ok).params
    return CallSteps.describe(STEP_REGISTRY, 1, SWAP_ROUTER, selector, signature, from, BigInteger.ZERO, decoded)
}

/** The one argument of a single-pool swap: a tuple of seven words, read as the sandbox decodes it. */
private fun singlePoolArgs(
    tokenIn: String,
    tokenOut: String,
    fee: BigInteger,
    recipient: String,
    amount: BigInteger,
    limit: BigInteger,
    sqrtPriceLimit: BigInteger,
): List<DecodedParam> = listOf(
    DecodedParam(
        SINGLE_PARAMS[0],
        AbiValue.Items(
            listOf(
                addressWord(tokenIn),
                addressWord(tokenOut),
                word(fee),
                addressWord(recipient),
                word(amount),
                word(limit),
                word(sqrtPriceLimit),
            ),
        ),
    ),
)

private fun word(value: BigInteger): AbiValue = AbiValue.Word(value.toString(16).padStart(ABI_WORD * 2, '0'))

private fun addressWord(address: String): AbiValue = AbiValue.Word(address.removePrefix("0x").padStart(ABI_WORD * 2, '0'))

/** A 256-bit word of random bits, as an argument a malformed call might carry. */
private fun randomWord(random: Random): BigInteger = BigInteger(1, random.nextBytes(ABI_WORD))

private fun randomAddress(random: Random): String = "0x" + random.nextBytes(20).toHex()

class SwapRouterStepsTest {

    @Test
    fun anExactInputSingleSwapNamesTheTokensTheAmountAndTheMinimum() {
        // Transaction 0xa3c2ae3b: 93.6 USDT to USDC through the 0.01% pool.
        val steps = assertNotNull(
            stepsOf(
                StepVectors.SWAP_ROUTER_EXACT_INPUT_SINGLE,
                EXACT_INPUT_SINGLE,
                EXACT_INPUT_SINGLE_SIG,
                SINGLE_PARAMS,
                SENDER_EXACT_INPUT_SINGLE,
            ),
        )

        assertEquals(listOf("Swap up to 93.6 USDT for ≥ 93.056291 USDC via Uniswap v3 (0.01%)"), steps.lines)
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun anExactOutputSingleSwapNamesTheMaximumPaidAndTheExactAmountBought() {
        // Transaction 0x34f17f0f: buys 40,000,000,000 base units of an unregistered token for at most 6.513472 USDT, through the 0.3% pool.
        val steps = assertNotNull(
            stepsOf(
                StepVectors.SWAP_ROUTER_EXACT_OUTPUT_SINGLE,
                EXACT_OUTPUT_SINGLE,
                EXACT_OUTPUT_SINGLE_SIG,
                SINGLE_PARAMS,
                SENDER_EXACT_OUTPUT_SINGLE,
            ),
        )

        assertEquals(
            listOf("Swap up to 6.513472 USDT for exactly 40000000000 base units of 0x972a 7A92 D927 96a9 8801 A881 8bcF 91f1 648f 2F68 via Uniswap v3 (0.3%)"),
            steps.lines,
        )
    }

    /**
     * #2375: the pool stops at the router's price limit, which is the widest, so it may take less than an exact input. An exact input says
     * "up to" its amount, the whole balance the router holds included, and an exact output says "exactly" what it buys, because the router
     * reverts unless it buys all of it.
     */
    @Test
    fun anExactInputSaysUpToItsAmountAndAnExactOutputSaysExactly() {
        fun line(selector: String, signature: String, amount: BigInteger, limit: BigInteger): String = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                SWAP_ROUTER,
                selector,
                signature,
                SENDER_EXACT_INPUT_SINGLE,
                BigInteger.ZERO,
                singlePoolArgs(USDT, USDC, BigInteger.valueOf(100), FLAG_SIGNER, amount, limit, BigInteger.ZERO),
            ),
        ).lines.single()

        assertEquals(
            "Swap up to 93.6 USDT for ≥ 93.056291 USDC via Uniswap v3 (0.01%)",
            line(EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE_SIG, BigInteger.valueOf(93_600_000), BigInteger.valueOf(93_056_291)),
        )
        assertEquals(
            "Swap up to all USDT the router holds for ≥ 93.056291 USDC via Uniswap v3 (0.01%)",
            line(EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE_SIG, BigInteger.ZERO, BigInteger.valueOf(93_056_291)),
        )
        assertEquals(
            "Swap up to 93.6 USDT for exactly 93.056291 USDC via Uniswap v3 (0.01%)",
            line(EXACT_OUTPUT_SINGLE, EXACT_OUTPUT_SINGLE_SIG, BigInteger.valueOf(93_056_291), BigInteger.valueOf(93_600_000)),
        )
    }

    @Test
    fun anExactInputAcrossTwoPoolsNamesEachPoolsFee() {
        // Transaction 0xdf441b7a: 50 USDT through WETH to 0x8CD4 1041 … BE8a ae7E, through the 0.01% pool and then the 1% pool.
        val steps = assertNotNull(
            stepsOf(StepVectors.SWAP_ROUTER_EXACT_INPUT, EXACT_INPUT, EXACT_INPUT_SIG, PATH_PARAMS, SENDER_TWO_POOLS),
        )

        assertEquals(
            listOf(
                "Swap up to 50 USDT for ≥ 1356863935555867246592 base units of 0x8CD4 1041 5058 85EF 0aD3 8581 81D6 6f17 BE8a ae7E via Uniswap v3: " +
                    "USDT → WETH (0.01%), WETH → 0x8CD4 1041 5058 85EF 0aD3 8581 81D6 6f17 BE8a ae7E (1%)",
            ),
            steps.lines,
        )
    }

    @Test
    fun anExactOutputAcrossTwoPoolsReadsThePathFromTheTokenBoughtBack() {
        // Transaction 0x6aa08d4b: buys 100 USDT through WETH, paying 0x8CD4 1041 … BE8a ae7E, for at most 2919943589650316656640 base units.
        // The path of an exact output lists the token bought first, so the steps read it from the other end.
        val steps = assertNotNull(
            stepsOf(StepVectors.SWAP_ROUTER_EXACT_OUTPUT, EXACT_OUTPUT, EXACT_OUTPUT_SIG, PATH_PARAMS, SENDER_TWO_POOLS),
        )

        assertEquals(
            listOf(
                "Swap up to 2919943589650316656640 base units of 0x8CD4 1041 5058 85EF 0aD3 8581 81D6 6f17 BE8a ae7E for exactly 100 USDT via Uniswap v3: " +
                    "0x8CD4 1041 5058 85EF 0aD3 8581 81D6 6f17 BE8a ae7E → WETH (1%), WETH → USDT (0.01%)",
            ),
            steps.lines,
        )
    }

    @Test
    fun anExactInputAcrossTwoPoolsMayLeaveItsMiddleTokenInTheRouterThatThePoolMayNotTake() {
        // The middle token, WETH, is the first pool's output and the second pool's input: the router keeps it, and the second pool may take
        // less of it (#2405). The output goes to the signer, so nothing is surely left.
        val twoPools = assertNotNull(stepsOf(StepVectors.SWAP_ROUTER_EXACT_INPUT, EXACT_INPUT, EXACT_INPUT_SIG, PATH_PARAMS, SENDER_TWO_POOLS))
        assertTrue(twoPools.mayStayInRouter)
        assertFalse(twoPools.leavesInRouter)
        // One pool has no middle token, and an exact output pays pool to pool, so neither is changed.
        val onePool = assertNotNull(
            stepsOf(StepVectors.SWAP_ROUTER_EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE_SIG, SINGLE_PARAMS, SENDER_EXACT_INPUT_SINGLE),
        )
        assertFalse(onePool.mayStayInRouter)
        assertFalse(onePool.leavesInRouter)
        val exactOut = assertNotNull(stepsOf(StepVectors.SWAP_ROUTER_EXACT_OUTPUT, EXACT_OUTPUT, EXACT_OUTPUT_SIG, PATH_PARAMS, SENDER_TWO_POOLS))
        assertFalse(exactOut.mayStayInRouter)
        assertFalse(exactOut.leavesInRouter)
    }

    @Test
    fun aWethMiddleTokenMayStayWithNoEthButIsASureLeftoverWhenTheRouterHoldsEth() {
        val dai = "0x6b175474e89094c44da98b954eedeac495271d0f"
        val viaWeth = exactInputItem(BigInteger.valueOf(93_600_000), USDC, WETH, dai)

        // With no ETH in the router, the first pool pays its WETH to the router and the second pool takes up to all of it, so part may stay (#2405).
        multicallWith(BigInteger.ZERO, viaWeth).let {
            assertTrue(it.mayStayInRouter)
            assertFalse(it.leavesInRouter)
        }
        // With ETH held, WRAP_ETH strands the WETH for this hop, so the WETH is a sure leftover (DANGER), not a caution (#2405).
        multicallWith(oneEth, viaWeth, refundEth).let {
            assertTrue(it.leavesInRouter)
            assertFalse(it.mayStayInRouter)
        }
    }

    @Test
    fun aTokenKeptInTheRouterIsStillASureLeftoverAfterASwapThatPassesItBetweenTwoPools() {
        val dai = "0x6b175474e89094c44da98b954eedeac495271d0f"

        // The first call keeps its USDC in the router. The second pool of the second call takes at most the USDC the first pool paid out.
        multicallOf(swapItem(FLAG_ROUTER), exactInputItem(oneEth, dai, USDC, WETH)).let {
            assertTrue(it.leavesInRouter)
            assertFalse(it.mayStayInRouter)
        }
    }

    @Test
    fun aMulticallOfASwapThatKeepsItsWethInTheRouterAndAnUnwrapNamesEachCall() {
        // Transaction 0x0188e534: an exactInputSingle that keeps its output in the router, then unwrapWETH9 to the sender.
        val steps = assertNotNull(
            stepsOf(StepVectors.SWAP_ROUTER_MULTICALL_UNWRAP, MULTICALL, MULTICALL_SIG, MULTICALL_PARAMS, SENDER_UNWRAP),
        )

        assertEquals(
            listOf(
                "Swap up to 421723804899518709760 base units of 0xE7E7 E741 C23a 4767 831A 56A8 C99F 522c 5aC1 E7E7 for ≥ 0 WETH via Uniswap v3 (1%), kept in the router",
                "Unwrap all WETH the router holds → ETH for you",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aDeadlineMulticallOfAnExactOutputAndARefundNamesEachCall() {
        // Transaction 0x227d6d9e: buys 8.378456 USDC with WETH for the sender, then refunds the router's ETH to the sender.
        val steps = assertNotNull(
            stepsOf(
                StepVectors.SWAP_ROUTER_DEADLINE_MULTICALL_REFUND,
                MULTICALL_DEADLINE,
                MULTICALL_DEADLINE_SIG,
                DEADLINE_PARAMS,
                SENDER_REFUND,
            ),
        )

        assertEquals(
            listOf(
                "Swap up to 0.004719151327006032 WETH for exactly 8.378456 USDC via Uniswap v3 (0.05%)",
                "Refund all ETH the router holds to you",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aCallInsideAMulticallLenslyDoesNotReadIsShownRawWithAWarning() {
        // Transaction 0x03eb2514: command 0x472b43f3 is swapExactTokensForTokens, a Uniswap v2 swap that Lensly does not read.
        val steps = assertNotNull(
            stepsOf(
                StepVectors.SWAP_ROUTER_DEADLINE_MULTICALL_UNREAD,
                MULTICALL_DEADLINE,
                MULTICALL_DEADLINE_SIG,
                DEADLINE_PARAMS,
                SENDER_UNREAD,
            ),
        )

        assertTrue(steps.lines.single().startsWith("Unknown router call 0x472b43f3: raw input 0x472b43f3"), steps.lines.single())
        assertEquals(listOf("Lensly cannot read router call 0x472b43f3 in this multicall. Its raw input is under Details."), steps.warnings)
    }

    @Test
    fun everyValueTheDeadlineMulticallLeavesUnshownHasOneCautionRow() {
        // The deadline is the value the steps leave unshown: one row, and the ledger counts exactly that one exemption.
        val ledger = StepLedger()
        val params = (AbiDecoder.decode(Numeric.hexStringToByteArray(StepVectors.SWAP_ROUTER_DEADLINE_MULTICALL_REFUND), DEADLINE_PARAMS) as CallDecode.Ok).params
        val call = StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), SWAP_ROUTER, SENDER_REFUND, BigInteger.ZERO, params, ledger = ledger)

        assertNotNull(SwapRouterSteps.describe(call, MULTICALL_DEADLINE, MULTICALL_DEADLINE_SIG))

        assertEquals(1, ledger.exemptCount())
        assertEquals(listOf("Router deadline not shown. The router checks it before it runs the calls."), ledger.unshownRows())
    }

    @Test
    fun aMulticallInsideAMulticallIsNotReadAndWarns() {
        // No real transaction holds a multicall inside a multicall, so the inner one stays raw. This input is built to test that path.
        val inner = MULTICALL.removePrefix("0x") + "00".repeat(ABI_WORD * 2)
        val args = listOf(DecodedParam(MULTICALL_PARAMS[0], AbiValue.Items(listOf(AbiValue.Dynamic(inner)))))

        val steps = assertNotNull(
            CallSteps.describe(STEP_REGISTRY, 1, SWAP_ROUTER, MULTICALL, MULTICALL_SIG, SENDER_UNREAD, BigInteger.ZERO, args),
        )

        assertEquals(listOf("Router call 0xac9650d8 could not be read: raw input 0x$inner"), steps.lines)
        assertEquals(listOf("Lensly cannot read the input of router call 0xac9650d8. Its raw input is under Details."), steps.warnings)
    }

    @Test
    fun aSwapWithAPriceLimitWarnsAsUnreadable() {
        // The USDT to USDC swap of the vector, with a price limit set. The limit can stop the swap before its amount is spent.
        val args = singlePoolArgs(
            USDT,
            USDC,
            BigInteger.valueOf(100),
            SENDER_EXACT_INPUT_SINGLE,
            BigInteger.valueOf(93_600_000),
            BigInteger.valueOf(93_056_291),
            BigInteger.ONE,
        )

        val steps = assertNotNull(
            CallSteps.describe(STEP_REGISTRY, 1, SWAP_ROUTER, EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE_SIG, SENDER_EXACT_INPUT_SINGLE, BigInteger.ZERO, args),
        )

        assertEquals(emptyList(), steps.lines)
        assertEquals(listOf(UNREADABLE_CALL), steps.warnings)
    }

    @Test
    fun aFeeWiderThanAUint24WarnsAsUnreadable() {
        val args = singlePoolArgs(
            USDT,
            USDC,
            BigInteger.ONE.shiftLeft(24),
            SENDER_EXACT_INPUT_SINGLE,
            BigInteger.valueOf(93_600_000),
            BigInteger.valueOf(93_056_291),
            BigInteger.ZERO,
        )

        val steps = assertNotNull(
            CallSteps.describe(STEP_REGISTRY, 1, SWAP_ROUTER, EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE_SIG, SENDER_EXACT_INPUT_SINGLE, BigInteger.ZERO, args),
        )

        assertEquals(emptyList(), steps.lines)
        assertEquals(listOf(UNREADABLE_CALL), steps.warnings)
    }

    @Test
    fun theRecipientFlagsNameTheSignerAndTheRouter() {
        // V3SwapRouter.sol reads address(1) as the signer and address(2) as the router, so the steps name them that way.
        fun steps(recipient: String): ShownSteps? = CallSteps.describe(
            STEP_REGISTRY,
            1,
            SWAP_ROUTER,
            EXACT_INPUT_SINGLE,
            EXACT_INPUT_SINGLE_SIG,
            SENDER_EXACT_INPUT_SINGLE,
            BigInteger.ZERO,
            singlePoolArgs(
                USDT,
                USDC,
                BigInteger.valueOf(100),
                recipient,
                BigInteger.valueOf(93_600_000),
                BigInteger.valueOf(93_056_291),
                BigInteger.ZERO,
            ),
        )

        assertEquals(
            listOf("Swap up to 93.6 USDT for ≥ 93.056291 USDC via Uniswap v3 (0.01%)"),
            assertNotNull(steps(FLAG_SIGNER)).lines,
        )
        assertEquals(
            listOf("Swap up to 93.6 USDT for ≥ 93.056291 USDC via Uniswap v3 (0.01%), kept in the router"),
            assertNotNull(steps(FLAG_ROUTER)).lines,
        )
    }

    @Test
    fun aRecipientOtherThanTheSignerWarnsAndNamesItsFullAddress() {
        // A lookalike of the signer: the same first and last four hex characters.
        val lookalike = "0x7546" + "00000000000000000000000000000000" + "0ecf"
        val multicall3 = "0xca11bde05977b3631167028862be2a173976ca11"
        fun steps(recipient: String, caller: String = SENDER_EXACT_INPUT_SINGLE): ShownSteps = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                SWAP_ROUTER,
                EXACT_INPUT_SINGLE,
                EXACT_INPUT_SINGLE_SIG,
                SENDER_EXACT_INPUT_SINGLE,
                BigInteger.ZERO,
                singlePoolArgs(USDT, USDC, BigInteger.valueOf(100), recipient, BigInteger.valueOf(93_600_000), BigInteger.ZERO, BigInteger.ZERO),
                caller,
            ),
        )

        val other = steps(lookalike)
        assertEquals(listOf("This pays the swap output to ${shortAddress(lookalike)}, not you"), other.warnings)
        assertAddressesInGroupsOfFour(other)
        assertEquals(listOf(lookalike), other.addresses)
        assertTrue(other.lines.single().endsWith(", sent to ${fullAddress(lookalike)}"), other.lines.single())
        listOf(SENDER_EXACT_INPUT_SINGLE, FLAG_SIGNER, FLAG_ROUTER).forEach { own ->
            assertEquals(emptyList(), steps(own).warnings, own)
            assertEquals(emptyList(), steps(own).addresses, own)
        }
        // Inside a Multicall3 batch the flag 0x...01 is Multicall3.
        val batched = steps(FLAG_SIGNER, caller = multicall3)
        assertEquals(listOf("This pays the swap output to 0xcA11 bde0 … 3976 CA11, not you"), batched.warnings)
        assertEquals(listOf(multicall3), batched.addresses)
        assertTrue(batched.lines.single().endsWith(", sent to Multicall3"), batched.lines.single())
    }

    @Test
    fun aSignatureOtherThanTheApprovedOneIsShownAsUnreadable() {
        // The flattened form of exactInputSingle is not the approved signature, so Lensly does not describe the call.
        val args = singlePoolArgs(
            USDT,
            USDC,
            BigInteger.valueOf(100),
            SENDER_EXACT_INPUT_SINGLE,
            BigInteger.valueOf(93_600_000),
            BigInteger.valueOf(93_056_291),
            BigInteger.ZERO,
        )

        assertEquals(
            listOf(UNREADABLE_CALL),
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                SWAP_ROUTER,
                EXACT_INPUT_SINGLE,
                "exactInputSingle(address,address,uint24,address,uint256,uint256,uint160)",
                SENDER_EXACT_INPUT_SINGLE,
                BigInteger.ZERO,
                args,
            ).lines,
        )
    }

    @Test
    fun aCallToAnotherContractWithTheSameSelectorIsShownAsUnreadable() {
        val args = singlePoolArgs(
            USDT,
            USDC,
            BigInteger.valueOf(100),
            SENDER_EXACT_INPUT_SINGLE,
            BigInteger.valueOf(93_600_000),
            BigInteger.valueOf(93_056_291),
            BigInteger.ZERO,
        )

        assertEquals(
            listOf(UNREADABLE_CALL),
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                "0x0000000000000000000000000000000000000abc",
                EXACT_INPUT_SINGLE,
                EXACT_INPUT_SINGLE_SIG,
                SENDER_EXACT_INPUT_SINGLE,
                BigInteger.ZERO,
                args,
            ).lines,
        )
    }

    @Test
    fun randomSwapArgumentsAreReadOrWarnAndNeverThrow() {
        val random = Random(20261116)
        val network = assertNotNull(STEP_REGISTRY.network(1L))
        repeat(FUZZ_ROUNDS) { round ->
            val exactIn = round % 2 == 0
            val fee = if (round % 4 == 0) BigInteger.valueOf(random.nextLong(0, 1L shl 24)) else randomWord(random)
            val sqrtPriceLimit = if (round % 3 == 0) BigInteger.ZERO else randomWord(random)
            val args = singlePoolArgs(
                randomAddress(random),
                randomAddress(random),
                fee,
                randomAddress(random),
                randomWord(random),
                randomWord(random),
                sqrtPriceLimit,
            )
            val call = StepCall(STEP_REGISTRY, network, SWAP_ROUTER, SENDER_EXACT_INPUT_SINGLE, BigInteger.ZERO, args)

            val steps = CallSteps(
                assertNotNull(
                    if (exactIn) {
                        SwapRouterSteps.describe(call, EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE_SIG)
                    } else {
                        SwapRouterSteps.describe(call, EXACT_OUTPUT_SINGLE, EXACT_OUTPUT_SINGLE_SIG)
                    },
                ),
            )
            assertTrue(steps.lines.isNotEmpty() || steps.warnings.isNotEmpty())
        }
    }

    @Test
    fun randomMulticallsAreReadOrWarnAndNeverThrow() {
        val random = Random(20261117)
        val network = assertNotNull(STEP_REGISTRY.network(1L))
        val selectors = listOf(
            "04e45aaf", "b858183f", "5023b4df", "09b81346", "49404b7c", "49616997", "df2ab5bb", "e90a182f", "12210e8a", "472b43f3",
            "ac9650d8", "5ae401dc",
        )
        repeat(FUZZ_ROUNDS) {
            val items = List(random.nextInt(0, 4)) {
                val selector = if (random.nextInt(4) == 0) random.nextBytes(4).toHex() else selectors[random.nextInt(selectors.size)]
                AbiValue.Dynamic(selector + random.nextBytes(random.nextInt(0, 260)).toHex())
            }
            val args = listOf(DecodedParam(MULTICALL_PARAMS[0], AbiValue.Items(items)))
            val call = StepCall(STEP_REGISTRY, network, SWAP_ROUTER, SENDER_EXACT_INPUT_SINGLE, BigInteger.ZERO, args)

            val steps = CallSteps(assertNotNull(SwapRouterSteps.describe(call, MULTICALL, MULTICALL_SIG)))
            assertTrue(steps.lines.isNotEmpty() || steps.warnings.isNotEmpty())
        }
    }

    /** A call to the router's [selector] with static [args], as one item of a multicall. */
    private fun item(selector: String, vararg args: ByteArray): ByteArray = Numeric.hexStringToByteArray(selector) + args.fold(ByteArray(0)) { a, b -> a + b }

    private fun swapItem(recipient: String): ByteArray = item(
        EXACT_INPUT_SINGLE,
        abiAddressWord(USDT),
        abiAddressWord(USDC),
        abiWord(BigInteger.valueOf(100)),
        abiAddressWord(recipient),
        abiWord(BigInteger.valueOf(93_600_000)),
        abiWord(BigInteger.ZERO),
        abiWord(BigInteger.ZERO),
    )

    private fun unwrapItem(recipient: String): ByteArray = item("0x49404b7c", abiWord(BigInteger.ZERO), abiAddressWord(recipient))

    private fun sweepItem(token: String, recipient: String): ByteArray =
        item("0xdf2ab5bb", abiAddressWord(token), abiWord(BigInteger.ZERO), abiAddressWord(recipient))

    /** The steps of a multicall of [items], sent by the signer. */
    private fun multicallOf(vararg items: ByteArray): ShownSteps = multicallWith(BigInteger.ZERO, *items)

    /** The steps of a multicall of [items], sent by the signer with [value] ETH. */
    private fun multicallWith(value: BigInteger, vararg items: ByteArray): ShownSteps = assertNotNull(
        CallSteps.describe(
            STEP_REGISTRY,
            1,
            SWAP_ROUTER,
            MULTICALL,
            MULTICALL_SIG,
            SENDER_EXACT_INPUT_SINGLE,
            value,
            listOf(DecodedParam(MULTICALL_PARAMS[0], AbiValue.Items(items.map { AbiValue.Dynamic(it.toHex()) }))),
        ),
    )

    /**
     * One SwapRouter02 call of the ETH-clause test: its item, whether it is a swap paid in WETH (whose line names the router's ETH when the
     * router may hold some), and what it leaves of that ETH: [ethAfter] maps "may hold ETH" before the call to after it.
     */
    private class EthKind(val name: String, val item: ByteArray, val swapsWeth: Boolean, val ethAfter: (Boolean) -> Boolean = { it })

    /**
     * The calls of the ETH-clause test: the three swaps paid in WETH, a swap that keeps WETH in the router, refundETH, sweepToken of the
     * zero address and of USDC to the caller, to the router and with a fee paid to the router, and unwrapWETH9.
     */
    private fun ethKinds(): List<EthKind> {
        val zero = abiWord(BigInteger.ZERO)
        val oneEth = abiWord(BigInteger.TEN.pow(18))
        val fee500 = abiWord(BigInteger.valueOf(500))
        fun sweep(token: String, recipient: String) = item("0xdf2ab5bb", abiAddressWord(token), zero, abiAddressWord(recipient))
        fun sweepFeeToRouter(token: String) =
            item("0xe0e189a0", abiAddressWord(token), zero, abiAddressWord(sender), fee50, abiAddressWord(SWAP_ROUTER))
        return listOf(
            EthKind("WETH exact input", item(EXACT_INPUT_SINGLE, abiAddressWord(WETH), abiAddressWord(USDC), fee500, abiAddressWord(sender), oneEth, zero, zero), true),
            EthKind("WETH all in", item(EXACT_INPUT_SINGLE, abiAddressWord(WETH), abiAddressWord(USDC), fee500, abiAddressWord(sender), zero, zero, zero), true),
            EthKind(
                "WETH exact output",
                item(EXACT_OUTPUT_SINGLE, abiAddressWord(WETH), abiAddressWord(USDC), fee500, abiAddressWord(sender), abiWord(BigInteger.valueOf(1000)), oneEth, zero),
                true,
            ),
            EthKind("swap keeping WETH", item(EXACT_INPUT_SINGLE, abiAddressWord(USDC), abiAddressWord(WETH), fee500, abiAddressWord(FLAG_ROUTER), oneEth, zero, zero), false),
            EthKind("refundETH", item("0x12210e8a"), false) { false },
            EthKind("sweep ETH to the caller", sweep(NATIVE_COIN, sender), false) { false },
            EthKind("sweep ETH to the router", sweep(NATIVE_COIN, SWAP_ROUTER), false),
            EthKind("sweep ETH, fee to the router", sweepFeeToRouter(NATIVE_COIN), false) { true },
            EthKind("sweep USDC to the caller", sweep(USDC, sender), false),
            EthKind("sweep USDC to the router", sweep(USDC, SWAP_ROUTER), false),
            EthKind("sweep USDC, fee to the router", sweepFeeToRouter(USDC), false),
            EthKind("unwrapWETH9", unwrapItem(sender), false),
        )
    }

    /**
     * The swap display is unchanged by the router ledger's deletion (FS-660 L): a SwapRouter02 swap paid in WETH says it may be paid with
     * the router's ETH exactly when the value sent, or a fee of a zero-address sweep paid to the router, put ETH there and no refundETH or
     * zero-address sweep to another account took it out since. Every sequence of up to 3 calls, with no value and with 1 ETH.
     */
    @Test
    fun theEthClauseFollowsTheValueSentARefundAndAZeroAddressSweep() {
        val kinds = ethKinds()
        var sequences = listOf(emptyList<Int>())
        var checked = 0
        repeat(3) {
            sequences = sequences.flatMap { seq -> kinds.indices.map { seq + it } }
            for (seq in sequences) {
                for (value in listOf(BigInteger.ZERO, BigInteger.TEN.pow(18))) {
                    val names = seq.map { kinds[it].name }
                    val steps = multicallWith(value, *seq.map { kinds[it].item }.toTypedArray())
                    assertTrue(steps.described, "$names $value")
                    assertEquals(seq.size, steps.lines.size, "$names $value: ${steps.lines}")
                    var holds = value.signum() > 0
                    seq.forEachIndexed { index, k ->
                        val line = steps.lines[index]
                        assertFalse(line.contains("could not be read"), "$names $value: $line")
                        if (kinds[k].swapsWeth) {
                            assertEquals(holds, line.contains("ETH when it holds enough,"), "$names $value line $index: $line")
                            checked++
                        }
                        holds = kinds[k].ethAfter(holds)
                    }
                }
            }
        }
        assertTrue(checked > 0)
    }

    @Test
    fun aSwapToTheRouterWithNoUnwrapOrSweepLeavesItsOutputThereInAMulticallAndOnItsOwn() {
        assertTrue(multicallOf(swapItem(FLAG_ROUTER)).leavesInRouter)
        assertFalse(multicallOf(swapItem(FLAG_SIGNER)).leavesInRouter)
        assertFalse(multicallOf(swapItem(SENDER_EXACT_INPUT_SINGLE)).leavesInRouter)
        val alone = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                SWAP_ROUTER,
                EXACT_INPUT_SINGLE,
                EXACT_INPUT_SINGLE_SIG,
                SENDER_EXACT_INPUT_SINGLE,
                BigInteger.ZERO,
                singlePoolArgs(USDT, USDC, BigInteger.valueOf(100), FLAG_ROUTER, BigInteger.valueOf(93_600_000), BigInteger.ZERO, BigInteger.ZERO),
            ),
        )
        assertTrue(alone.leavesInRouter)
    }

    @Test
    fun anUnwrapOrASweepOfTheOutputTakesItOutOfTheRouter() {
        val signer = SENDER_EXACT_INPUT_SINGLE
        assertFalse(multicallOf(swapItem(FLAG_ROUTER), sweepItem(USDC, signer)).leavesInRouter)
        assertTrue(multicallOf(swapItem(FLAG_ROUTER), sweepItem(WETH, signer)).leavesInRouter)
        // An unwrap takes WETH out, so it takes a swap of WETH out, and a swap of another token it leaves.
        val toWeth = item(
            EXACT_INPUT_SINGLE,
            abiAddressWord(USDC),
            abiAddressWord(WETH),
            abiWord(BigInteger.valueOf(500)),
            abiAddressWord(FLAG_ROUTER),
            abiWord(BigInteger.TEN),
            abiWord(BigInteger.ZERO),
            abiWord(BigInteger.ZERO),
        )
        assertFalse(multicallOf(toWeth, unwrapItem(signer)).leavesInRouter)
        assertTrue(multicallOf(swapItem(FLAG_ROUTER), unwrapItem(signer)).leavesInRouter)
        // The refund of the native coin takes none of the swap output.
        assertTrue(multicallOf(swapItem(FLAG_ROUTER), item("0x12210e8a")).leavesInRouter)
    }

    @Test
    fun aSweepOfTheRouterToTheMessageSenderNamesThemAndTakesTheOutputOut() {
        val steps = multicallOf(swapItem(FLAG_ROUTER), item("0xe90a182f", abiAddressWord(USDC), abiWord(BigInteger.ZERO)))

        assertEquals("Sweep all USDC held by the router to you, the sender", steps.lines.last())
        assertFalse(steps.leavesInRouter)
        assertEquals(emptyList(), steps.warnings)
        val other = multicallOf(sweepItem(USDC, "0x7546" + "00000000000000000000000000000000" + "0ecf"))
        assertEquals(1, other.warnings.size)
    }

    private val feeRecipient = "0x" + "ab".repeat(20)
    private val sender = SENDER_EXACT_INPUT_SINGLE
    private val fee50 = abiWord(BigInteger.valueOf(50))

    /** One fee call of the router: its signature, its selector as keccak gives it, and the item that calls it with a 0.5% fee. */
    private class FeeCall(val signature: String, val selector: String, val item: (recipient: String) -> ByteArray)

    private val feeCalls = listOf(
        FeeCall("unwrapWETH9(uint256)", "0x49616997") { item("0x49616997", abiWord(BigInteger.ZERO)) },
        FeeCall("unwrapWETH9WithFee(uint256,address,uint256,address)", "0x9b2c0a37") {
            item("0x9b2c0a37", abiWord(BigInteger.ZERO), abiAddressWord(it), fee50, abiAddressWord(feeRecipient))
        },
        FeeCall("unwrapWETH9WithFee(uint256,uint256,address)", "0xd4ef38de") {
            item("0xd4ef38de", abiWord(BigInteger.ZERO), fee50, abiAddressWord(feeRecipient))
        },
        FeeCall("sweepTokenWithFee(address,uint256,address,uint256,address)", "0xe0e189a0") {
            item("0xe0e189a0", abiAddressWord(USDC), abiWord(BigInteger.ZERO), abiAddressWord(it), fee50, abiAddressWord(feeRecipient))
        },
        FeeCall("sweepTokenWithFee(address,uint256,uint256,address)", "0x3068c554") {
            item("0x3068c554", abiAddressWord(USDC), abiWord(BigInteger.ZERO), fee50, abiAddressWord(feeRecipient))
        },
    )

    /** A swap of USDT into [token] that keeps the output in the router. */
    /** A swap of USDT, or of USDC into USDT, as no pool swaps a token for itself (#2478), that leaves its output in the router. */
    private fun swapInto(token: String): ByteArray = item(
        EXACT_INPUT_SINGLE,
        abiAddressWord(if (token == USDT) USDC else USDT),
        abiAddressWord(token),
        abiWord(BigInteger.valueOf(100)),
        abiAddressWord(FLAG_ROUTER),
        abiWord(BigInteger.valueOf(93_600_000)),
        abiWord(BigInteger.ZERO),
        abiWord(BigInteger.ZERO),
    )

    @Test
    fun theSwapRouterFeeSelectorsAreTheKeccakOfTheirSignatures() {
        feeCalls.forEach { assertEquals(it.selector, Hash.sha3String(it.signature).take(SELECTOR_CHARS), it.signature) }
    }

    @Test
    fun aFeeCallTakesTheSwapOutputOutOfTheRouterAndNamesTheFeeRecipientAndBips() {
        feeCalls.forEach { call ->
            val output = if (call.signature.startsWith("unwrap")) WETH else USDC
            val steps = multicallOf(swapInto(output), call.item(sender))

            assertFalse(steps.leavesInRouter, call.signature)
            assertEquals(2, steps.lines.size, call.signature)
            if (call.signature.contains("WithFee")) {
                assertTrue(steps.lines.last().contains("less a 0.5% fee for ${fullAddress(feeRecipient)}"), steps.lines.last())
                assertEquals(listOf("This pays the fee to ${shortAddress(feeRecipient)}, not you"), steps.warnings, call.signature)
                assertEquals(listOf(feeRecipient), steps.addresses, call.signature)
            } else {
                assertEquals(emptyList(), steps.warnings, call.signature)
            }
        }
    }

    @Test
    fun eachOfTwoCallsThatCanDoTheSameThingTellsItsLineApart() {
        // Each pair names one effect two ways: a swap through one pool by its own call or by a path of that one pool, and a payout to the
        // signer by a call that names no recipient (the sender) or by one that names the signer. The selector a line shows must tell which.
        val zero = abiWord(BigInteger.ZERO)
        val amount = BigInteger.valueOf(93_600_000)
        fun single(selector: String) =
            item(selector, abiAddressWord(USDT), abiAddressWord(USDC), abiWord(BigInteger.valueOf(500)), abiAddressWord(sender), abiWord(amount), zero, zero)
        val pairs = listOf(
            single(EXACT_INPUT_SINGLE) to exactInputItem(amount, USDT, USDC),
            single(EXACT_OUTPUT_SINGLE) to exactOutputItem(amount, USDC, USDT),
            item("0x49616997", zero) to item("0x49404b7c", zero, abiAddressWord(sender)),
            item("0xd4ef38de", zero, fee50, abiAddressWord(feeRecipient)) to item("0x9b2c0a37", zero, abiAddressWord(sender), fee50, abiAddressWord(feeRecipient)),
            item("0xe90a182f", abiAddressWord(USDC), zero) to item("0xdf2ab5bb", abiAddressWord(USDC), zero, abiAddressWord(sender)),
            item("0x3068c554", abiAddressWord(USDC), zero, fee50, abiAddressWord(feeRecipient)) to
                item("0xe0e189a0", abiAddressWord(USDC), zero, abiAddressWord(sender), fee50, abiAddressWord(feeRecipient)),
        )
        pairs.forEach { (first, second) ->
            val one = multicallOf(first).lines.single()
            val other = multicallOf(second).lines.single()
            assertNotEquals(one, other)
        }
    }

    @Test
    fun aSweepWithANonZeroMinimumShowsIt() {
        val minimum = abiWord(BigInteger.valueOf(93_056_291))

        assertEquals(
            "Sweep all USDC held by the router to you (at least 93.056291 USDC)",
            multicallOf(swapInto(USDC), item("0xdf2ab5bb", abiAddressWord(USDC), minimum, abiAddressWord(sender))).lines.last(),
        )
        assertEquals(
            "Sweep all USDC held by the router to you, the sender, less a 0.5% fee for ${fullAddress(feeRecipient)} (at least 93.056291 USDC)",
            multicallOf(swapInto(USDC), item("0x3068c554", abiAddressWord(USDC), minimum, fee50, abiAddressWord(feeRecipient))).lines.last(),
        )
    }

    @Test
    fun anUnwrapWithANonZeroMinimumShowsIt() {
        val minimum = abiWord(BigInteger.TEN.pow(17))

        assertEquals(
            "Unwrap all WETH the router holds → ETH for you (at least 0.1 WETH)",
            multicallOf(swapInto(WETH), item("0x49404b7c", minimum, abiAddressWord(sender))).lines.last(),
        )
        assertEquals(
            "Unwrap all WETH the router holds → ETH for you, the sender, less a 0.5% fee for ${fullAddress(feeRecipient)} (at least 0.1 WETH)",
            multicallOf(swapInto(WETH), item("0xd4ef38de", minimum, fee50, abiAddressWord(feeRecipient))).lines.last(),
        )
    }

    @Test
    fun aFeeCallEmptiesOnlyTheTokenItMoves() {
        assertTrue(multicallOf(swapInto(USDT), feeCalls[1].item(sender)).leavesInRouter)
        assertTrue(multicallOf(swapInto(WETH), feeCalls[3].item(sender)).leavesInRouter)
    }

    @Test
    fun aFeeCallToAnotherRecipientNamesThemAndWarnsOfBothAddresses() {
        val other = "0x" + "cd".repeat(20)
        val steps = multicallOf(swapInto(USDC), feeCalls[3].item(other))

        assertTrue(steps.lines.last().startsWith("Sweep all USDC held by the router to ${fullAddress(other)}, less a 0.5% fee"), steps.lines.last())
        assertEquals(
            listOf("This sweeps the router's tokens to ${shortAddress(other)}, not you", "This pays the fee to ${shortAddress(feeRecipient)}, not you"),
            steps.warnings,
        )
        assertEquals(listOf(other, feeRecipient), steps.addresses)
    }

    @Test
    fun theMessageSenderFormsPayTheBatchContractInsideABatchAndYouOtherwise() {
        val multicall3 = "0xca11bde05977b3631167028862be2a173976ca11"
        val calls = listOf(feeCalls[0], feeCalls[2], feeCalls[4])
        calls.forEach { call ->
            val args = listOf(DecodedParam(MULTICALL_PARAMS[0], AbiValue.Items(listOf(AbiValue.Dynamic(call.item(sender).toHex())))))
            fun steps(caller: String) = assertNotNull(
                CallSteps.describe(STEP_REGISTRY, 1, SWAP_ROUTER, MULTICALL, MULTICALL_SIG, sender, BigInteger.ZERO, args, caller),
            )
            assertTrue(" for you" in steps(sender).lines.single() || " to you" in steps(sender).lines.single(), call.signature)
            assertTrue(steps(multicall3).lines.single().contains("Multicall3"), call.signature)
            assertTrue(steps(multicall3).warnings.any { it.contains(shortAddress(multicall3)) }, call.signature)
            assertTrue(steps(sender).warnings.none { it.contains(shortAddress(multicall3)) }, call.signature)
        }
    }

    @Test
    fun aFeeOutsideOneToAHundredBipsIsNotReadAndWarns() {
        listOf(BigInteger.ZERO, BigInteger.valueOf(101)).forEach { bips ->
            val steps = multicallOf(item("0xd4ef38de", abiWord(BigInteger.ZERO), abiWord(bips), abiAddressWord(feeRecipient)))
            assertTrue(steps.lines.single().startsWith("Router call 0xd4ef38de could not be read"), steps.lines.single())
            assertEquals(1, steps.warnings.size)
        }
    }

    @Test
    fun aRouterCallWithAnUnknownSelectorStillWarnsAndLeavesTheOutput() {
        val steps = multicallOf(swapInto(USDC), item("0x12345678"))

        assertTrue(steps.lines.last().startsWith("Unknown router call 0x12345678"), steps.lines.last())
        assertEquals(listOf("Lensly cannot read router call 0x12345678 in this multicall. Its raw input is under Details."), steps.warnings)
        // The review gives the unread call its own check, which the owner ticks before signing (#2079).
        assertEquals(listOf("router call 0x12345678"), steps.unreadCommands)
        assertTrue(steps.leavesInRouter)
    }

    @Test
    fun aSwapOrASweepToTheRoutersOwnAddressLeavesTheOutputInTheRouter() {
        assertTrue(multicallOf(swapItem(SWAP_ROUTER)).leavesInRouter)
        assertTrue(multicallOf(swapItem(FLAG_ROUTER), sweepItem(USDC, SWAP_ROUTER)).leavesInRouter)
        assertTrue(multicallOf(swapItem(FLAG_ROUTER), unwrapItem(SWAP_ROUTER)).leavesInRouter)
        assertFalse(multicallOf(swapItem(SWAP_ROUTER), sweepItem(USDC, SENDER_EXACT_INPUT_SINGLE)).leavesInRouter)
    }

    @Test
    fun anUnwrapToTheRouterItselfLeavesNoWethAndNoEth() {
        // The router takes ETH only from WETH9 (PeripheryPayments.sol:14-16), so an unwrap of any WETH to itself reverts: a call that
        // succeeds leaves neither the WETH nor ETH in the router (#2456). The deployed router answers an eth_call of
        // multicall([wrapETH(1), unwrapWETH9(0, router)]) with "STE".
        val unwrapWithFee = item(
            "0x9b2c0a37",
            abiWord(BigInteger.ZERO),
            abiAddressWord(SWAP_ROUTER),
            abiWord(BigInteger.ONE),
            abiAddressWord(SENDER_EXACT_INPUT_SINGLE),
        )
        listOf(unwrapItem(SWAP_ROUTER), unwrapWithFee).forEach { unwrap ->
            listOf(
                multicallOf(swapInto(WETH), unwrap, sweepItem(WETH, SENDER_EXACT_INPUT_SINGLE)),
                multicallOf(swapInto(WETH), unwrap),
            ).forEach { steps ->
                assertFalse(steps.leavesInRouter, steps.lines.toString())
                assertFalse(steps.mayStayInRouter, steps.lines.toString())
            }
        }
    }

    /** A swap of WETH to USDC through one pool, paid to the signer: an exact input or output of [amount] for [selector]. */
    /** A WETH to USDC swap of [amount] through the 0.05% pool, paid to the signer; an exact output pays at most 0.4 WETH. */
    private fun wethSwapItem(selector: String, amount: BigInteger): ByteArray = item(
        selector,
        abiAddressWord(WETH),
        abiAddressWord(USDC),
        abiWord(BigInteger.valueOf(500)),
        abiAddressWord(FLAG_SIGNER),
        abiWord(amount),
        abiWord(if (selector == EXACT_OUTPUT_SINGLE) fourTenthsEth else BigInteger.ZERO),
        abiWord(BigInteger.ZERO),
    )

    private val oneEth: BigInteger = BigInteger.TEN.pow(18)
    private val fourTenthsEth: BigInteger = BigInteger.valueOf(4).multiply(BigInteger.TEN.pow(17))
    private val refundEth = item("0x12210e8a")

    @Test
    fun ethSentWithAMulticallThatNoStepUsesIsLeftInTheRouter() {
        assertTrue(multicallWith(oneEth, swapItem(FLAG_SIGNER)).leavesInRouter)
        assertFalse(multicallWith(BigInteger.ZERO, swapItem(FLAG_SIGNER)).leavesInRouter)
        assertFalse(multicallWith(oneEth, swapItem(FLAG_SIGNER), refundEth).leavesInRouter)
    }

    @Test
    fun aSwapPaidInWethSpendsOnlyTheEthItNeedsAndTheRestIsLeftUntilARefund() {
        val exactIn = wethSwapItem(EXACT_INPUT_SINGLE, fourTenthsEth)

        // 1 ETH sent and 0.4 spent: 0.6 ETH stays in the router, and refundETH sends it back.
        assertTrue(multicallWith(oneEth, exactIn).leavesInRouter)
        assertFalse(multicallWith(oneEth, exactIn, refundEth).leavesInRouter)
        // The ETH sent is the amount swapped: nothing surely stays, but the pool may take less, and pay() wraps only what it takes, so the
        // rest may stay (#2375) until a refund. When it is less than the amount the router does not wrap it on a full fill, so it stays:
        // a part fill may still take it, so this warning is deliberate (#2434).
        assertFalse(multicallWith(fourTenthsEth, exactIn).leavesInRouter)
        assertTrue(multicallWith(fourTenthsEth, exactIn).mayStayInRouter)
        assertFalse(multicallWith(fourTenthsEth, exactIn, refundEth).mayStayInRouter)
        assertFalse(multicallWith(oneEth, exactIn).mayStayInRouter)
        val half = fourTenthsEth.divide(BigInteger.TWO)
        assertTrue(multicallWith(half, exactIn).leavesInRouter)
        assertFalse(multicallWith(half, exactIn, refundEth).leavesInRouter)
        // The same for a second swap of more than the first leaves on a full fill.
        assertTrue(multicallWith(fourTenthsEth + half, exactIn, exactIn).leavesInRouter)
        assertFalse(multicallWith(fourTenthsEth + half, exactIn, exactIn, refundEth).leavesInRouter)
        // An exact output spends some of the ETH, how much is not known, so only a refund takes the rest out.
        val exactOut = wethSwapItem(EXACT_OUTPUT_SINGLE, fourTenthsEth)
        assertTrue(multicallWith(oneEth, exactOut).leavesInRouter)
        assertFalse(multicallWith(oneEth, exactOut, refundEth).leavesInRouter)
    }

    @Test
    fun aSwapPaidInWethSpendsItsAmountOfTheEthSentOnce() {
        val exactIn = wethSwapItem(EXACT_INPUT_SINGLE, fourTenthsEth)
        val twice = fourTenthsEth.multiply(BigInteger.TWO)

        // 0.8 ETH sent and one swap of 0.4: the other 0.4 stays in the router, so a spend counted twice would hide it.
        assertTrue(multicallWith(twice, exactIn).leavesInRouter)
        // Two swaps of 0.4 spend all 0.8, but either pool may take less, so part may stay.
        assertFalse(multicallWith(twice, exactIn, exactIn).leavesInRouter)
        assertTrue(multicallWith(twice, exactIn, exactIn).mayStayInRouter)
    }

    @Test
    fun aSingleSwapPaidInWethWithMoreEthThanItSpendsLeavesTheExcessInTheRouter() {
        fun alone(value: BigInteger) = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                SWAP_ROUTER,
                EXACT_INPUT_SINGLE,
                EXACT_INPUT_SINGLE_SIG,
                SENDER_EXACT_INPUT_SINGLE,
                value,
                singlePoolArgs(WETH, USDC, BigInteger.valueOf(500), FLAG_SIGNER, fourTenthsEth, BigInteger.ZERO, BigInteger.ZERO),
            ),
        )

        assertTrue(alone(oneEth).leavesInRouter)
        assertFalse(alone(fourTenthsEth).leavesInRouter)
        assertTrue(alone(fourTenthsEth).mayStayInRouter)
    }

    /** An exactInput of [tokens] through 0.05% pools, paid to the signer: (path, recipient, amountIn, amountOutMinimum). */
    private fun exactInputItem(amount: BigInteger, vararg tokens: String): ByteArray = pathItem(EXACT_INPUT, amount, BigInteger.ZERO, *tokens)

    /** A swap [selector] along [tokens] through 0.05% pools, paid to the signer: (path, recipient, [amount], [limit]). */
    private fun pathItem(selector: String, amount: BigInteger, limit: BigInteger, vararg tokens: String): ByteArray {
        val fee = byteArrayOf(0, 1, 0xf4.toByte())
        val path = tokens.map { Numeric.hexStringToByteArray(it) }.reduce { a, b -> a + fee + b }
        val padded = path + ByteArray((ABI_WORD - path.size % ABI_WORD) % ABI_WORD)
        return item(
            selector,
            abiWord(BigInteger.valueOf(32)),
            abiWord(BigInteger.valueOf(128)),
            abiAddressWord(FLAG_SIGNER),
            abiWord(amount),
            abiWord(limit),
            abiWord(BigInteger.valueOf(path.size.toLong())),
            padded,
        )
    }

    @Test
    fun aWethHopPaidWithTheRoutersEthLeavesTheWethInTheRouterEvenWithARefund() {
        val dai = "0x6b175474e89094c44da98b954eedeac495271d0f"
        val viaWeth = exactInputItem(BigInteger.valueOf(93_600_000), USDC, WETH, dai)

        // pay() wraps the router's ETH for the second pool, so the WETH from the first pool stays: refundETH does not take it out.
        assertTrue(multicallWith(oneEth, viaWeth, refundEth).leavesInRouter)
        // With no ETH sent the router pays the second pool with that WETH, and nothing stays.
        assertFalse(multicallWith(BigInteger.ZERO, viaWeth).leavesInRouter)
        // A route that starts in WETH has no WETH hop: an ordinary ETH swap with a refund stays clean.
        assertFalse(multicallWith(oneEth, exactInputItem(fourTenthsEth, WETH, USDC, dai), refundEth).leavesInRouter)
    }

    @Test
    fun anExactOutputThroughAWethHopWithEthSentLeavesNothingAfterARefund() {
        // Transaction 0x6aa08d4b, a real exactOutput through WETH, as an item of a multicall that sends 1 ETH and ends in refundETH.
        // The pools pay each other for an exact output, so the WETH hop is never in the router and the refund empties it.
        val exactOut = Numeric.hexStringToByteArray(StepVectors.SWAP_ROUTER_EXACT_OUTPUT)

        assertFalse(multicallWith(oneEth, exactOut, refundEth).leavesInRouter)
        // Without the refund the ETH sent is still in the router, so the call is still flagged.
        assertTrue(multicallWith(oneEth, exactOut).leavesInRouter)
    }

    @Test
    fun anExactOutputThroughAWethHopStillFlagsTheEthSentUnlessRefunded() {
        val exactOut = Numeric.hexStringToByteArray(StepVectors.SWAP_ROUTER_EXACT_OUTPUT)
        val unwrapAll = item("0x49616997", abiWord(BigInteger.ZERO))

        // unwrapWETH9 takes WETH out, not the ETH sent: the ETH stays in the router.
        assertTrue(multicallWith(oneEth, exactOut, unwrapAll).leavesInRouter)
        // A route paid in WETH wraps some of the ETH sent, an unknown amount: only the refund clears the rest.
        val paidInWeth = exactOutputItem(BigInteger.valueOf(1_000_000), "0x6b175474e89094c44da98b954eedeac495271d0f", USDC, WETH)
        assertTrue(multicallWith(oneEth, paidInWeth).leavesInRouter)
        assertFalse(multicallWith(oneEth, paidInWeth, refundEth).leavesInRouter)
    }

    /**
     * An exactOutput of [amount] along [tokens] through 0.05% pools, bought first and paid last, to the signer, for at most 0.4 of the
     * last token (4 * 10^17): (path, recipient, amountOut, amountInMaximum).
     */
    private fun exactOutputItem(amount: BigInteger, vararg tokens: String): ByteArray = pathItem(EXACT_OUTPUT, amount, fourTenthsEth, *tokens)

    /**
     * #2469: no Uniswap v3 pool holds the zero address (v3-core UniswapV3Factory.sol :41-42), so the router's call to the pool of a hop
     * that names it reverts. Each v3 swap whose route names it, first, in the middle or last, is shown raw with its reason, on its own and
     * inside a multicall, where the rest of the multicall is still read; the same routes through WETH are read.
     */
    @Test
    fun aSwapThroughTheZeroAddressAtAnyHopIsShownRawWithItsReason() {
        val reason = "SwapRouter02 cannot swap through a pool with the zero address, which cannot exist, so this call would revert. Its raw input is under Details."
        val dai = "0x6b175474e89094c44da98b954eedeac495271d0f"
        val amount = BigInteger.valueOf(1_000_000)
        fun single(selector: String, tokenIn: String, tokenOut: String): ByteArray = item(
            selector,
            abiAddressWord(tokenIn),
            abiAddressWord(tokenOut),
            abiWord(BigInteger.valueOf(500)),
            abiAddressWord(FLAG_SIGNER),
            abiWord(amount),
            abiWord(amount),
            abiWord(BigInteger.ZERO),
        )
        /** A call to the router: its bytes, its selector, and the signature and layout it is decoded with on its own. */
        class Swap(val bytes: ByteArray, val selector: String, val signature: String, val params: List<WhitelistParam>)
        val singles = listOf(EXACT_INPUT_SINGLE to EXACT_INPUT_SINGLE_SIG, EXACT_OUTPUT_SINGLE to EXACT_OUTPUT_SINGLE_SIG)
        val zeroRoutes = listOf(listOf(NATIVE_COIN, USDC), listOf(USDC, NATIVE_COIN), listOf(NATIVE_COIN, WETH, USDC), listOf(WETH, NATIVE_COIN, USDC), listOf(WETH, USDC, NATIVE_COIN))
        val refused = singles.flatMap { (selector, signature) ->
            listOf(single(selector, NATIVE_COIN, USDC), single(selector, USDC, NATIVE_COIN)).map { Swap(it, selector, signature, SINGLE_PARAMS) }
        } + zeroRoutes.flatMap { route ->
            listOf(
                Swap(exactInputItem(amount, *route.toTypedArray()), EXACT_INPUT, EXACT_INPUT_SIG, PATH_PARAMS),
                Swap(exactOutputItem(amount, *route.toTypedArray()), EXACT_OUTPUT, EXACT_OUTPUT_SIG, PATH_PARAMS),
            )
        }
        refused.forEach { swap ->
            val alone = assertNotNull(stepsOf(swap.bytes.toHex(), swap.selector, swap.signature, swap.params, SENDER_EXACT_INPUT_SINGLE))
            assertEquals(emptyList(), alone.lines, swap.selector)
            assertEquals(listOf(reason), alone.warnings, swap.selector)
            // In a multicall the call is shown raw with the reason and its own check, and the swap after it is still read.
            val batch = multicallOf(swap.bytes, swapItem(FLAG_SIGNER))
            assertTrue(batch.lines[0].startsWith("Router call ${swap.selector} could not be read: raw input 0x"), batch.lines[0])
            assertEquals("Swap up to 93.6 USDT for ≥ 0 USDC via Uniswap v3 (0.01%)", batch.lines[1])
            assertEquals(listOf(reason), batch.warnings, swap.selector)
            assertEquals(listOf("router call ${swap.selector}"), batch.unreadCommands, swap.selector)
        }
        // The same routes through WETH are read.
        (singles.map { (selector, _) -> single(selector, WETH, USDC) } + exactInputItem(amount, WETH, USDC, dai) + exactOutputItem(amount, WETH, USDC, dai))
            .forEach { assertTrue(multicallOf(it).lines.single().startsWith("Swap up to "), multicallOf(it).lines.toString()) }
    }

    /**
     * #2478: each swap SwapRouter02 always reverts on is shown raw with its reason, on its own and inside a multicall, where the rest of
     * the multicall is still read: a hop from a token to itself, for which PoolAddress.computeAddress (v3-periphery :34) finds no pool;
     * an amount of 2^255 or more, which SafeCast.toInt256 refuses; an exact output of 0, which the pool refuses ('AS'); and an exact
     * output whose maximum input is 0, below any payment a pool asks (V3SwapRouter.sol :51, :220, :235). An exact input of 0, which
     * swaps the router's balance, an exact output of 1 for at most 1, and a round trip back to a token it left are still read.
     */
    @Test
    fun aSwapTheRouterAlwaysRevertsOnIsShownRawWithItsReason() {
        fun reason(why: String) = "$why Its raw input is under Details."
        val sameToken = reason("SwapRouter02 cannot swap a token for itself, which no pool allows, so this call would revert.")
        val tooLarge = reason("SwapRouter02 cannot swap more than a Uniswap v3 pool can take, so this call would revert.")
        val zeroAmount = reason("SwapRouter02 cannot swap an amount of 0, so this call would revert.")
        val zeroMaximum = reason("This call sets a maximum input of 0, so SwapRouter02 would revert.")
        val dai = "0x6b175474e89094c44da98b954eedeac495271d0f"
        val amount = BigInteger.valueOf(1_000_000)
        val int256 = BigInteger.ONE.shiftLeft(255)
        fun single(selector: String, tokenIn: String, tokenOut: String, amount: BigInteger, limit: BigInteger): ByteArray = item(
            selector,
            abiAddressWord(tokenIn),
            abiAddressWord(tokenOut),
            abiWord(BigInteger.valueOf(500)),
            abiAddressWord(FLAG_SIGNER),
            abiWord(amount),
            abiWord(limit),
            abiWord(BigInteger.ZERO),
        )
        /** A call to the router: its bytes, its selector, and the signature and layout it is decoded with on its own. */
        class Swap(val bytes: ByteArray, val selector: String, val signature: String, val params: List<WhitelistParam>)
        fun single(selector: String, signature: String, tokenIn: String, tokenOut: String, amount: BigInteger, limit: BigInteger) =
            Swap(single(selector, tokenIn, tokenOut, amount, limit), selector, signature, SINGLE_PARAMS)
        fun path(selector: String, signature: String, amount: BigInteger, limit: BigInteger, vararg tokens: String) =
            Swap(pathItem(selector, amount, limit, *tokens), selector, signature, PATH_PARAMS)
        val sameTokenRoutes = listOf(listOf(USDC, USDC), listOf(WETH, WETH, USDC), listOf(USDC, WETH, WETH, dai), listOf(WETH, USDC, USDC))
        val refused: List<Pair<Swap, String>> =
            listOf(EXACT_INPUT_SINGLE to EXACT_INPUT_SINGLE_SIG, EXACT_OUTPUT_SINGLE to EXACT_OUTPUT_SINGLE_SIG).flatMap { (selector, signature) ->
                listOf(
                    single(selector, signature, USDC, USDC, amount, amount) to sameToken,
                    single(selector, signature, WETH, USDC, int256, amount) to tooLarge,
                    single(selector, signature, WETH, USDC, int256.shiftLeft(1).subtract(BigInteger.ONE), amount) to tooLarge,
                )
            } + listOf(EXACT_INPUT to EXACT_INPUT_SIG, EXACT_OUTPUT to EXACT_OUTPUT_SIG).flatMap { (selector, signature) ->
                sameTokenRoutes.map { route -> path(selector, signature, amount, amount, *route.toTypedArray()) to sameToken } +
                    (path(selector, signature, int256, amount, WETH, USDC, dai) to tooLarge)
            } + listOf(
                single(EXACT_OUTPUT_SINGLE, EXACT_OUTPUT_SINGLE_SIG, WETH, USDC, BigInteger.ZERO, amount) to zeroAmount,
                single(EXACT_OUTPUT_SINGLE, EXACT_OUTPUT_SINGLE_SIG, WETH, USDC, amount, BigInteger.ZERO) to zeroMaximum,
                path(EXACT_OUTPUT, EXACT_OUTPUT_SIG, BigInteger.ZERO, amount, WETH, USDC, dai) to zeroAmount,
                path(EXACT_OUTPUT, EXACT_OUTPUT_SIG, amount, BigInteger.ZERO, WETH, USDC, dai) to zeroMaximum,
                path(EXACT_OUTPUT, EXACT_OUTPUT_SIG, amount, BigInteger.ZERO, WETH, USDC) to zeroMaximum,
            )
        refused.forEach { (swap, why) ->
            val alone = assertNotNull(stepsOf(swap.bytes.toHex(), swap.selector, swap.signature, swap.params, SENDER_EXACT_INPUT_SINGLE))
            assertEquals(emptyList(), alone.lines, swap.selector)
            assertEquals(listOf(why), alone.warnings, swap.selector)
            // In a multicall the call is shown raw with the reason and its own check, and the swap after it is still read.
            val batch = multicallOf(swap.bytes, swapItem(FLAG_SIGNER))
            assertTrue(batch.lines[0].startsWith("Router call ${swap.selector} could not be read: raw input 0x"), batch.lines[0])
            assertEquals("Swap up to 93.6 USDT for ≥ 0 USDC via Uniswap v3 (0.01%)", batch.lines[1])
            assertEquals(listOf(why), batch.warnings, swap.selector)
            assertEquals(listOf("router call ${swap.selector}"), batch.unreadCommands, swap.selector)
        }
        // An exact input of 0, the largest amount below 2^255, an exact output of 1 for at most 1, and a round trip are read.
        val below = int256.subtract(BigInteger.ONE)
        listOf(
            single(EXACT_INPUT_SINGLE, WETH, USDC, BigInteger.ZERO, BigInteger.ZERO),
            single(EXACT_INPUT_SINGLE, WETH, USDC, below, BigInteger.ZERO),
            single(EXACT_OUTPUT_SINGLE, WETH, USDC, below, below),
            single(EXACT_OUTPUT_SINGLE, WETH, USDC, BigInteger.ONE, BigInteger.ONE),
            pathItem(EXACT_INPUT, BigInteger.ZERO, BigInteger.ZERO, WETH, USDC, dai),
            pathItem(EXACT_OUTPUT, BigInteger.ONE, BigInteger.ONE, WETH, USDC, dai),
            pathItem(EXACT_INPUT, amount, BigInteger.ZERO, WETH, USDC, WETH),
            pathItem(EXACT_OUTPUT, amount, amount, WETH, USDC, WETH),
        ).forEach { swap ->
            val read = multicallOf(swap)
            assertTrue(read.lines.single().startsWith("Swap up to "), read.lines.toString())
            assertEquals(emptyList(), read.unreadCommands, read.lines.toString())
        }
    }

    /**
     * #2482: no Uniswap v3 pool pays out 2^255 or more (v3-core UniswapV3Pool.sol :641-675), and an exact input reverts when it receives
     * less than its minimum (V3SwapRouter.sol :128, :167). An exactInputSingle or exactInput whose minimum output is 2^255 or more is
     * shown raw with its reason, on its own and inside a multicall, for a stated amount or the router's balance (0); a minimum of
     * 2^255 - 1 is still read, and so is an exact output whose maximum input is 2^255, which has no minimum.
     */
    @Test
    fun anExactInputWhoseMinimumNoPoolPaysOutIsShownRawWithItsReason() {
        val why = "This call asks for more than a Uniswap v3 pool can ever pay out, so SwapRouter02 would revert. Its raw input is under Details."
        val dai = "0x6b175474e89094c44da98b954eedeac495271d0f"
        val int256 = BigInteger.ONE.shiftLeft(255)
        fun single(selector: String, amount: BigInteger, limit: BigInteger): ByteArray = item(
            selector,
            abiAddressWord(WETH),
            abiAddressWord(USDC),
            abiWord(BigInteger.valueOf(500)),
            abiAddressWord(FLAG_SIGNER),
            abiWord(amount),
            abiWord(limit),
            abiWord(BigInteger.ZERO),
        )
        listOf(BigInteger.valueOf(1_000_000), BigInteger.ZERO).forEach { amount ->
            listOf(int256, int256.shiftLeft(1).subtract(BigInteger.ONE)).forEach { minimum ->
                listOf(
                    Triple(single(EXACT_INPUT_SINGLE, amount, minimum), EXACT_INPUT_SINGLE, EXACT_INPUT_SINGLE_SIG to SINGLE_PARAMS),
                    Triple(pathItem(EXACT_INPUT, amount, minimum, WETH, USDC), EXACT_INPUT, EXACT_INPUT_SIG to PATH_PARAMS),
                    Triple(pathItem(EXACT_INPUT, amount, minimum, WETH, USDC, dai), EXACT_INPUT, EXACT_INPUT_SIG to PATH_PARAMS),
                ).forEach { (bytes, selector, call) ->
                    val alone = assertNotNull(stepsOf(bytes.toHex(), selector, call.first, call.second, SENDER_EXACT_INPUT_SINGLE))
                    assertEquals(emptyList(), alone.lines, selector)
                    assertEquals(listOf(why), alone.warnings, "$selector ${minimum.bitLength()}")
                    // In a multicall the call is shown raw with the reason and its own check, and the swap after it is still read.
                    val batch = multicallOf(bytes, swapItem(FLAG_SIGNER))
                    assertTrue(batch.lines[0].startsWith("Router call $selector could not be read: raw input 0x"), batch.lines[0])
                    assertEquals("Swap up to 93.6 USDT for ≥ 0 USDC via Uniswap v3 (0.01%)", batch.lines[1])
                    assertEquals(listOf(why), batch.warnings, selector)
                    assertEquals(listOf("router call $selector"), batch.unreadCommands, selector)
                }
            }
            val below = int256.subtract(BigInteger.ONE)
            listOf(single(EXACT_INPUT_SINGLE, amount, below), pathItem(EXACT_INPUT, amount, below, WETH, USDC, dai)).forEach { swap ->
                val read = multicallOf(swap)
                assertTrue(read.lines.single().startsWith("Swap up to "), read.lines.toString())
                assertEquals(emptyList(), read.unreadCommands, read.lines.toString())
            }
        }
        listOf(single(EXACT_OUTPUT_SINGLE, BigInteger.valueOf(1_000_000), int256), pathItem(EXACT_OUTPUT, BigInteger.valueOf(1_000_000), int256, WETH, USDC, dai))
            .forEach { swap -> assertTrue(multicallOf(swap).lines.single().startsWith("Swap up to "), multicallOf(swap).lines.toString()) }
    }

    @Test
    fun anExactInputOfZeroOnWethWithEthSentLeavesTheRoutersWethInTheRouterEvenWithARefund() {
        val allWeth = wethSwapItem(EXACT_INPUT_SINGLE, BigInteger.ZERO)
        val wethToRouter = item(
            EXACT_INPUT_SINGLE,
            abiAddressWord(USDC),
            abiAddressWord(WETH),
            abiWord(BigInteger.valueOf(500)),
            abiAddressWord(FLAG_ROUTER),
            abiWord(BigInteger.valueOf(93_600_000)),
            abiWord(BigInteger.ZERO),
            abiWord(BigInteger.ZERO),
        )

        // The earlier swap leaves WETH in the router, and the zero-amount swap wraps the ETH sent instead of spending it.
        assertTrue(multicallWith(oneEth, wethToRouter, allWeth, refundEth).leavesInRouter)
        // With no ETH sent the zero-amount swap spends the WETH, and nothing stays.
        assertFalse(multicallWith(BigInteger.ZERO, wethToRouter, allWeth).leavesInRouter)
    }

    @Test
    fun anExactInputOfZeroOnWethPaidWithTheRoutersEthNamesTheEth() {
        val allWeth = wethSwapItem(EXACT_INPUT_SINGLE, BigInteger.ZERO)
        val wethToRouter = item(
            EXACT_INPUT_SINGLE,
            abiAddressWord(USDC),
            abiAddressWord(WETH),
            abiWord(BigInteger.valueOf(500)),
            abiAddressWord(FLAG_ROUTER),
            abiWord(BigInteger.valueOf(93_600_000)),
            abiWord(BigInteger.ZERO),
            abiWord(BigInteger.ZERO),
        )

        // pay() wraps the router's ETH instead of spending its WETH when it holds as much ETH as the pool asks (PeripheryPayments.sol
        // :58-61), so the line names the ETH that pays.
        assertEquals(
            "Swap up to all WETH the router holds, paid with its ETH when it holds enough, for ≥ 0 USDC via Uniswap v3 (0.05%)",
            multicallWith(oneEth, wethToRouter, allWeth).lines[1],
        )
        // With no ETH sent the router pays with its WETH.
        assertEquals("Swap up to all WETH the router holds for ≥ 0 USDC via Uniswap v3 (0.05%)", multicallWith(BigInteger.ZERO, wethToRouter, allWeth).lines[1])
    }

    @Test
    fun aSwapOfAStatedAmountOfWethNamesTheEthOnlyWhereTheRouterMayHoldIt() {
        val tenUsdc = BigInteger.valueOf(10_000_000)
        val exactInputs = listOf(
            wethSwapItem(EXACT_INPUT_SINGLE, fourTenthsEth) to "≥ 0 USDC via Uniswap v3 (0.05%)",
            exactInputItem(fourTenthsEth, WETH, USDC, USDT) to "≥ 0 USDT via Uniswap v3: WETH → USDC (0.05%), USDC → USDT (0.05%)",
        )
        val exactOutputs = listOf(
            wethSwapItem(EXACT_OUTPUT_SINGLE, tenUsdc) to "exactly 10 USDC via Uniswap v3 (0.05%)",
            exactOutputItem(tenUsdc, USDC, USDT, WETH) to "exactly 10 USDC via Uniswap v3: WETH → USDT (0.05%), USDT → USDC (0.05%)",
        )
        val swaps = (exactInputs + exactOutputs).map { (swap, words) -> Triple(swap, "Swap up to 0.4 WETH", words) }

        swaps.forEach { (swap, head, words) ->
            // pay() wraps the router's ETH instead of taking the payer's WETH when it holds as much ETH as the pool asks
            // (PeripheryPayments.sol :58-61), which may be less than the amount of the swap.
            listOf(oneEth, BigInteger.ONE).forEach { value ->
                assertEquals("$head, paid with the router's ETH when it holds enough, for $words", multicallWith(value, swap).lines.single())
            }
            // With no ETH sent, or the ETH refunded before the swap, the payer's WETH pays.
            assertEquals("$head for $words", multicallWith(BigInteger.ZERO, swap).lines.single())
            assertEquals("$head for $words", multicallWith(oneEth, refundEth, swap).lines.last())
        }
        // A swap of another token never names the ETH.
        assertFalse("ETH" in multicallWith(oneEth, swapItem(FLAG_SIGNER)).lines.single())
    }
}
