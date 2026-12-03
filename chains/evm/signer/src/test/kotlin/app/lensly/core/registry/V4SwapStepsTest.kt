package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.CallDecode
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

private const val UR_V2 = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"

/** Universal Router 2.1.1 and 2.1.2, whose sources pin v4-periphery 3231810e and 545a5d2a. */
private const val UR_2_1_1 = "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca"
private const val UR_2_1_2 = "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85"
private const val EXECUTE = "0x3593564c"
private const val EXECUTE_SIGNATURE = "execute(bytes,bytes[],uint256)"
private const val NO_HOOK = "0x0000000000000000000000000000000000000000"
private const val MULTICALL3 = "0xca11bde05977b3631167028862be2a173976ca11"
private const val OTHER = "0x00000000000000000000000000000000000000aa"

/** ActionConstants.CONTRACT_BALANCE: a settle amount for the router's whole balance. */
private val CONTRACT_BALANCE: BigInteger = BigInteger.ONE.shiftLeft(255)

private const val UNREAD_WARNING = "Lensly cannot read the input of command 0x10. Its raw input is under Details."

/** The arguments of `execute(bytes,bytes[],uint256)`, in the order the approved entry names them. */
private val EXECUTE_PARAMS = listOf(
    WhitelistParam("commands", "bytes"),
    WhitelistParam("inputs", "bytes[]"),
    WhitelistParam("deadline", "uint256"),
)

/** The steps of a real [calldata] that UR V2 runs for [from], decoded as the sandbox decodes an approved call. */
private fun stepsOf(calldata: String, from: String, value: BigInteger = BigInteger.ZERO): ShownSteps? {
    val decoded = (AbiDecoder.decode(Numeric.hexStringToByteArray(calldata), EXECUTE_PARAMS) as CallDecode.Ok).params
    return CallSteps.describe(STEP_REGISTRY, 1, UR_V2, EXECUTE, EXECUTE_SIGNATURE, from, value, decoded)
}

/**
 * The steps of a call to [router] (UR V2 by default) whose only command is V4_SWAP (0x10) with [input], sent by the signer, or by [caller]
 * when a batch makes the call.
 */
private fun stepsOfV4(
    input: ByteArray,
    caller: String = SIGNER,
    value: BigInteger = BigInteger.ZERO,
    router: String = UR_V2,
): ShownSteps? = CallSteps.describe(
    STEP_REGISTRY,
    1,
    router,
    EXECUTE,
    EXECUTE_SIGNATURE,
    SIGNER,
    value,
    listOf(
        DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic("10")),
        DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(listOf(AbiValue.Dynamic(input.toHex())))),
        DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
    ),
    caller,
)

/** Asserts that a V4_SWAP command with [input] is shown raw, with its warning, and no partial summary. */
private fun assertShownRaw(input: ByteArray, router: String = UR_V2) {
    val steps = assertNotNull(stepsOfV4(input, router = router))
    assertEquals(listOf("Command 0x10 could not be read: raw input 0x${input.toHex()}"), steps.lines)
    assertEquals(listOf(UNREAD_WARNING), steps.warnings)
}

private fun word(value: Long): ByteArray = abiWord(BigInteger.valueOf(value))

/** The ABI encoding of [data] as a bytes value: its length, then its bytes padded to whole words. */
private fun bytesOf(data: ByteArray): ByteArray =
    word(data.size.toLong()) + data + ByteArray((ABI_WORD - data.size % ABI_WORD) % ABI_WORD)

/** The ABI encoding of an array of dynamic [elements]: the count, an offset to each element, then the elements. */
private fun dynamicArray(elements: List<ByteArray>): ByteArray {
    var offset = (elements.size * ABI_WORD).toLong()
    var heads = ByteArray(0)
    var tails = ByteArray(0)
    for (element in elements) {
        heads += word(offset)
        tails += element
        offset += element.size
    }
    return word(elements.size.toLong()) + heads + tails
}

/** The input of command 0x10: the ABI encoding of (bytes actions, bytes[] params). */
private fun v4Input(actions: ByteArray, params: List<ByteArray>): ByteArray {
    val actionBytes = bytesOf(actions)
    return word(2L * ABI_WORD) + word(2L * ABI_WORD + actionBytes.size) + actionBytes + dynamicArray(params.map { bytesOf(it) })
}

/** A pool key (currency0, currency1, fee, tickSpacing 60, hooks), whose five static words sit inline in its struct. */
private fun poolKey(currency0: String, currency1: String, fee: Long, hooks: String = NO_HOOK): ByteArray =
    abiAddressWord(currency0) + abiAddressWord(currency1) + word(fee) + word(60) + abiAddressWord(hooks)

/** The argument of a single-pool swap: (poolKey, zeroForOne, amount, limit, hookData), as one dynamic struct. */
private fun singlePool(key: ByteArray, zeroForOne: Boolean, amount: BigInteger, limit: BigInteger, hookData: ByteArray = ByteArray(0)): ByteArray =
    word(ABI_WORD.toLong()) + key + word(if (zeroForOne) 1L else 0L) + abiWord(amount) + abiWord(limit) + word(9L * ABI_WORD) + bytesOf(hookData)

/** One hop of a path: (intermediate, fee, tickSpacing 60, hooks, hookData), as one dynamic struct. */
private fun hop(token: String, fee: Long, hooks: String = NO_HOOK, hookData: ByteArray = ByteArray(0)): ByteArray =
    abiAddressWord(token) + word(fee) + word(60) + abiAddressWord(hooks) + word(5L * ABI_WORD) + bytesOf(hookData)

/** The argument of a multi-pool swap: (currency, path, amount, limit), as one dynamic struct. */
private fun pathSwap(currency: String, hops: List<ByteArray>, amount: BigInteger, limit: BigInteger): ByteArray =
    word(ABI_WORD.toLong()) + abiAddressWord(currency) + word(4L * ABI_WORD) + abiWord(amount) + abiWord(limit) + dynamicArray(hops)

/** The argument of a two-word action, such as settle-all (currency, maximum) or take-all (currency, minimum). */
private fun pairParam(currency: String, amount: BigInteger): ByteArray = abiAddressWord(currency) + abiWord(amount)

/** The argument of a settle: (currency, amount, payerIsUser). */
private fun settleParam(currency: String, amount: BigInteger, payerIsUser: Boolean): ByteArray =
    abiAddressWord(currency) + abiWord(amount) + word(if (payerIsUser) 1L else 0L)

/** The argument of a take: (currency, recipient, amount). */
private fun takeParam(currency: String, recipient: String, amount: BigInteger): ByteArray =
    abiAddressWord(currency) + abiAddressWord(recipient) + abiWord(amount)

/** The argument of a take-portion: (currency, recipient, bips), with the recipient the signer's flag, so the share goes to the signer. */
private fun takePortionParam(bips: BigInteger): ByteArray = abiAddressWord(USDC) + abiAddressWord(MSG_SENDER) + abiWord(bips)

/** The argument of a single-pool swap from v4-periphery 3231810e on: (poolKey, zeroForOne, amount, limit, minHopPriceX36, hookData). */
private fun singlePoolWithPrice(key: ByteArray, zeroForOne: Boolean, amount: BigInteger, limit: BigInteger, price: BigInteger): ByteArray =
    word(ABI_WORD.toLong()) + key + word(if (zeroForOne) 1L else 0L) + abiWord(amount) + abiWord(limit) + abiWord(price) +
        word(10L * ABI_WORD) + word(0)

/** The argument of a multi-pool swap from v4-periphery 3231810e on: (currency, path, minHopPriceX36, amount, limit). */
private fun pathSwapWithPrices(currency: String, hops: List<ByteArray>, prices: List<Long>, amount: BigInteger, limit: BigInteger): ByteArray {
    val path = dynamicArray(hops)
    val priceList = word(prices.size.toLong()) + prices.fold(ByteArray(0)) { acc, price -> acc + word(price) }
    return word(ABI_WORD.toLong()) + abiAddressWord(currency) + word(5L * ABI_WORD) + word(5L * ABI_WORD + path.size) + abiWord(amount) +
        abiWord(limit) + path + priceList
}

/**
 * What V4SwapSteps reads from a lone V4_SWAP command with [input], sent by the signer, as [periphery] runs it: the step, and the steps the
 * review would show for it, with the router's deadline set aside (the router's own describer exempts it).
 */
private fun onPeriphery(input: ByteArray, periphery: V4SwapSteps.Periphery): Pair<Step?, ShownSteps> {
    val call = StepCall(
        STEP_REGISTRY,
        assertNotNull(STEP_REGISTRY.network(1)),
        UR_V2,
        SIGNER,
        BigInteger.ZERO,
        listOf(
            DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic("10")),
            DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(listOf(AbiValue.Dynamic(input.toHex())))),
            DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
        ),
    )
    call.exempt(2, Exemption("Router deadline", "The router checks it before it runs the commands."))
    call.keepSent()
    val step = call.ledger.nested { V4SwapSteps.describe(call.arg(0).eachByte().single(), call.items(1).single(), call, periphery) }
    return step to ShownSteps.of(call, step?.let(::CallSteps))
}

private const val TICK_SPACING_REASON =
    "not shown. The review shows the pool's tokens, fee and any hook, but two pools that share these can have different tick spacings."
private const val HOOK_DATA_ROW = "Hook data not shown. Only the pool's hook reads it, and a warning names the hook if the pool has one."

private const val HOP_PRICE_UNREAD =
    "Command 0x10 sets a minimum price for each pool of a v4 swap, which Lensly does not show yet. Its raw input is under Details."
private const val HOP_PRICE_COUNT_REVERTS =
    "Command 0x10 sets a different number of minimum prices than pools in a v4 swap, so the router would revert. Its raw input is under Details."

class V4SwapStepsTest {

    @Test
    fun anExactInputSwapFromEthReadsItsSwapSettleAndTakeAll() {
        // Transaction 0xcd9bb2ab02b0ae29c5c2db0b512faf598341a30eafee971ab7f3c6afbd733667, on Universal Router V2: a swap of 0.2985 ETH with no
        // minimum, then SETTLE_ALL and TAKE_ALL.
        val steps = assertNotNull(
            stepsOf(StepVectors.V4_SWAP_EXACT_IN_SINGLE_TAKE_ALL, "0x5ea7fcf5a8ac7a5d9aaa762ed9ffdd98323c703e"),
        )

        assertEquals(
            listOf(
                "Swap up to 0.2985 ETH for ≥ 0 base units of 0xf944 AbFB F83C 7063 1697 3e2C 47A1 5671 0c84 D7E9 via Uniswap v4 (0%)",
                "Pay all ETH the router owes to Uniswap v4 (at most 0.2985 ETH)",
                "Take all 0xf944 AbFB F83C 7063 1697 3e2C 47A1 5671 0c84 D7E9 owed to the router from Uniswap v4 to you, the sender",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aTakeToAnotherAddressWarnsAndATakeToTheSignerOrTheRouterDoesNot() {
        fun take(recipient: String) = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x0e), listOf(takeParam(USDC, recipient, BigInteger.TEN)))))

        assertEquals(listOf("This sends the swap output to ${shortAddress(OTHER)}, not you"), take(OTHER).warnings)
        assertEquals(listOf(OTHER), take(OTHER).addresses)
        listOf(SIGNER, MSG_SENDER, ADDRESS_THIS).forEach { own ->
            assertEquals(emptyList(), take(own).warnings, own)
            assertEquals(emptyList(), take(own).addresses, own)
        }
    }

    @Test
    fun eachOfTwoActionsThatCanDoTheSameThingTellsItsLineApart() {
        // A single-pool swap and a path of that one pool, in each direction, and a TAKE of the whole credit to the message sender flag and a
        // TAKE_ALL, which pays the message sender: the action a line shows must tell which.
        val key = poolKey(USDC, WETH, 500)
        val amount = BigInteger.TEN.pow(6)
        fun lines(action: Int, param: ByteArray) = assertNotNull(stepsOfV4(v4Input(byteArrayOf(action.toByte()), listOf(param)))).lines

        assertNotEquals(lines(0x06, singlePool(key, true, amount, BigInteger.ZERO)), lines(0x07, pathSwap(USDC, listOf(hop(WETH, 500)), amount, BigInteger.ZERO)))
        assertNotEquals(lines(0x08, singlePool(key, true, amount, BigInteger.ZERO)), lines(0x09, pathSwap(WETH, listOf(hop(USDC, 500)), amount, BigInteger.ZERO)))
        assertNotEquals(lines(0x0e, takeParam(USDC, MSG_SENDER, BigInteger.ZERO)), lines(0x0f, pairParam(USDC, BigInteger.ZERO)))
    }

    @Test
    fun aTakeInsideABatchPaysTheBatchContractWhereTheFlagOrTakeAllNamesTheMessageSender() {
        val take = v4Input(byteArrayOf(0x0e), listOf(takeParam(USDC, MSG_SENDER, BigInteger.TEN)))
        val takeAll = v4Input(byteArrayOf(0x0f), listOf(pairParam(USDC, BigInteger.ZERO)))
        val settleAll = v4Input(byteArrayOf(0x0c), listOf(pairParam(USDC, BigInteger.ONE)))

        val viaTake = assertNotNull(stepsOfV4(take, MULTICALL3))
        assertEquals(listOf("Take 0.00001 USDC from Uniswap v4 to Multicall3"), viaTake.lines)
        assertEquals(listOf("This sends the swap output to 0xcA11 bde0 … 3976 CA11, not you"), viaTake.warnings)
        assertEquals(listOf(MULTICALL3), viaTake.addresses)

        val viaTakeAll = assertNotNull(stepsOfV4(takeAll, MULTICALL3))
        assertEquals(listOf("Take all USDC owed to the router from Uniswap v4 to Multicall3, the sender"), viaTakeAll.lines)
        assertEquals(listOf(MULTICALL3), viaTakeAll.addresses)

        assertEquals(listOf("Pay all USDC the router owes from Multicall3 to Uniswap v4 (at most 0.000001 USDC)"), assertNotNull(stepsOfV4(settleAll, MULTICALL3)).lines)
        assertEquals(emptyList(), assertNotNull(stepsOfV4(takeAll)).addresses)
    }

    @Test
    fun anExactInputSwapToAnotherAccountNamesThatAccountInItsTake() {
        // Transaction 0x1ce3654a423cfd4fac1c3d63dc666eb141a21b2773b8304aa5073e44ba0ab93f, on Universal Router V2: a swap of a token for ETH,
        // then SETTLE_ALL, then TAKE of the whole credit to another account.
        val steps = assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_IN_SINGLE_TAKE, "0x15a8a988b7f130caa519a8b5d422eca4f124e9f6"))

        assertEquals(
            listOf(
                "Swap up to 48076295626582967852933 base units of 0xf944 AbFB F83C 7063 1697 3e2C 47A1 5671 0c84 D7E9 for ≥ 0 ETH via Uniswap v4 (0%)",
                "Pay all 0xf944 AbFB F83C 7063 1697 3e2C 47A1 5671 0c84 D7E9 the router owes from you to Uniswap v4 " +
                    "(at most 48076295626582967852933 base units of 0xf944 AbFB F83C 7063 1697 3e2C 47A1 5671 0c84 D7E9)",
                "Take all ETH owed to the router from Uniswap v4 to 0xFb35 6A46 179D Ad8E d90D 16d2 f340 Ef8F d352 AF75",
            ),
            steps.lines,
        )
        assertEquals(listOf("This sends the swap output to 0xFb35 6A46 … d352 AF75, not you"), steps.warnings)
        assertEquals("0xfb35", steps.addresses.single().take(6))
    }

    @Test
    fun anExactInputPathReadsEachPoolInTradeOrderWithItsFee() {
        // Transaction 0xef0ec9d21dc1a5a336e95e7a7d8aea1a8cc9cfe9881fd7d882947d78b34fc332, on Universal Router V2: an exact-input swap of 1,494 tokens
        // through USDC and then USDT, both pools without hooks, then SETTLE_ALL and TAKE_ALL.
        val steps = assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_IN_PATH, "0x5618ec2a0accfe92ea6c2b77676dee7342225797"))

        assertEquals(
            listOf(
                "Swap up to 1494000000000000000000 base units of 0x118B 70dF 4F06 Fa56 78E7 d543 e606 6e02 8C8e a0c0 for ≥ 197.899096 USDT " +
                    "via Uniswap v4: 0x118B 70dF 4F06 Fa56 78E7 d543 e606 6e02 8C8e a0c0 → USDC (0.25%), USDC → USDT (0.0007%)",
                "Pay all 0x118B 70dF 4F06 Fa56 78E7 d543 e606 6e02 8C8e a0c0 the router owes from you to Uniswap v4 (at most 1494000000000000000000 base units of 0x118B 70dF 4F06 Fa56 78E7 d543 e606 6e02 8C8e a0c0)",
                "Take all USDT owed to the router from Uniswap v4 to you, the sender (at least 197.899096 USDT)",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aSettleFromTheRouterNamesNoPayerForEth() {
        // Transaction 0xd03ddeb55a2196a335e78bd2258419110c593e0101d638bf24c4f2c3f3fa5336, on Universal Router V2: a swap of 0.121 ETH, then SETTLE
        // of that ETH with payerIsUser false, then TAKE_ALL. A native coin is paid from the router's balance, so the settle names no payer.
        val steps = assertNotNull(stepsOf(StepVectors.V4_SETTLE_ROUTER_PAYER, "0x813517f571f282af5a1902f94332bee8c2cbae51"))

        assertEquals(
            listOf(
                "Swap up to 0.121 ETH for ≥ 6551442498777280720010022 base units of 0x2273 0064 8f8F 6aB7 CE73 45C1 b711 3Bc2 ec2E 171b via Uniswap v4 (0.3%)",
                "Pay 0.121 ETH to Uniswap v4",
                "Take all 0x2273 0064 8f8F 6aB7 CE73 45C1 b711 3Bc2 ec2E 171b owed to the router from Uniswap v4 to you, the sender",
            ),
            steps.lines,
        )
        assertEquals(
            listOf(
                "A pool hook at 0x3Dc1 0d9E 655b DEc1 00EC 4C3D 5066 639d dc27 a145 runs its own code during this swap, so the amounts can differ from those shown.",
            ),
            steps.warnings,
        )
    }

    @Test
    fun aTakePortionOfTheWholeCreditNamesItsShareAndItsAccount() {
        // Transaction 0x367e8e9ae8b22bafa7afdf7abd85e54285d3cbbfe082a51336a0935fec41d15f, on Universal Router V2: a swap with no minimum, SETTLE_ALL
        // with no maximum, then TAKE_PORTION of 10000 basis points of the ETH to another account.
        val steps = assertNotNull(stepsOf(StepVectors.V4_TAKE_PORTION, "0xc7008295aa37e5c99e29dc52543364c5c102a403"))

        assertEquals(
            listOf(
                "Swap up to 7924186602868757900558336 base units of 0x2273 0064 8f8F 6aB7 CE73 45C1 b711 3Bc2 ec2E 171b for ≥ 0 ETH via Uniswap v4 (0.3%)",
                "Pay all 0x2273 0064 8f8F 6aB7 CE73 45C1 b711 3Bc2 ec2E 171b the router owes from you to Uniswap v4 (no limit)",
                "Take 100% of all ETH owed to the router from Uniswap v4 to 0xc509 5A64 4345 7994 9298 1c52 5D59 F9cA 2B60 d3d4",
            ),
            steps.lines,
        )
        assertEquals(
            listOf(
                "A pool hook at 0x3Dc1 0d9E 655b DEc1 00EC 4C3D 5066 639d dc27 a145 runs its own code during this swap, so the amounts can differ from those shown.",
                "This sends part of the swap output to 0xc509 5A64 … 2B60 d3d4, not you",
            ),
            steps.warnings,
        )
        assertAddressesInGroupsOfFour(steps)
    }

    @Test
    fun anExactOutputSingleSpendsUpToItsMaximumAndSaysThePoolMayDeliverMoreOrLess() {
        // Transaction 0x41e30ef205794db5dfa2d23a75433eaf16fd4da38604a703456400fce62fce05, on Universal Router V2: an exact-output swap of USDT
        // for a token, then SETTLE_ALL up to the maximum, and TAKE_ALL of the token at its minimum and of USDT with no minimum. V2's
        // v4-periphery (4d85e047) never checks what the pool delivered, so the line says neither "up to" nor "at least" its amount (#2442).
        val steps = assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_OUT_SINGLE, "0x5618ec2a0accfe92ea6c2b77676dee7342225797"))

        assertEquals(
            listOf(
                "Swap up to 200.402795 USDT for 12207000000000000000000 base units of 0xE76c 5b78 f939 09d3 4404 E9eb 4C1f 19e7 582a 5dE1 (the pool may deliver more or less) via Uniswap v4 (0.25%)",
                "Pay all USDT the router owes from you to Uniswap v4 (at most 200.402795 USDT)",
                "Take all 0xE76c 5b78 f939 09d3 4404 E9eb 4C1f 19e7 582a 5dE1 owed to the router from Uniswap v4 to you, the sender " +
                    "(at least 12207000000000000000000 base units of 0xE76c 5b78 f939 09d3 4404 E9eb 4C1f 19e7 582a 5dE1)",
                "Take all USDT owed to the router from Uniswap v4 to you, the sender",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun anExactOutputPathReadsItsPoolsFromTheInputToTheOutput() {
        // Transaction 0x560ccdb1bf042887de64bb2de90cee86a1cb169a0d0f529f9019dd43648edfb6, on Universal Router V2: a Permit2 permit, an
        // exact-output swap of USDT through USDC to 0xdeF1 b2D9 … 9017 5afe, then a balance check. The path lists the input of each pool first, so the
        // first pool is USDT to USDC at 0.0007% and the second is USDC to the output at 0.25%.
        val lines = assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_OUT_PATH, "0x8bb88a3eafd6ba0b6cce254c0c447c4cf5860afe")).lines

        assertEquals(6, lines.size)
        assertEquals(
            listOf(
                "Swap up to 225.631417 USDT for 67361000000000000000000 base units of 0xdeF1 b2D9 39Ed C0E4 d358 06c5 9b31 66F7 9017 5afe (the pool may deliver more or less) via Uniswap v4: " +
                    "USDT → USDC (0.0007%), USDC → 0xdeF1 b2D9 39Ed C0E4 d358 06c5 9b31 66F7 9017 5afe (0.25%)",
                "Pay all USDT the router owes from you to Uniswap v4 (at most 225.631417 USDT)",
                "Take all 0xdeF1 b2D9 39Ed C0E4 d358 06c5 9b31 66F7 9017 5afe owed to the router from Uniswap v4 to you, the sender " +
                    "(at least 67361000000000000000000 base units of 0xdeF1 b2D9 39Ed C0E4 d358 06c5 9b31 66F7 9017 5afe)",
                "Take all USDT owed to the router from Uniswap v4 to you, the sender",
            ),
            lines.subList(1, 5),
        )
    }

    @Test
    fun aZeroAmountSwapSaysItUsesTheRoutersCreditOrDebt() {
        // A zero amount is OPEN_DELTA: an exact input spends the router's whole credit, and an exact output buys its whole debt.
        val usdcWeth = poolKey(USDC, WETH, 500)
        val exactIn = v4Input(byteArrayOf(0x06), listOf(singlePool(usdcWeth, true, BigInteger.ZERO, BigInteger.ZERO)))
        val exactOut = v4Input(byteArrayOf(0x08), listOf(singlePool(usdcWeth, true, BigInteger.ZERO, BigInteger.valueOf(10_000_000))))

        assertEquals(
            listOf("Swap up to all USDC owed to the router for ≥ 0 WETH via Uniswap v4 (0.05%)"),
            assertNotNull(stepsOfV4(exactIn)).lines,
        )
        assertEquals(
            listOf("Swap up to 10 USDC for all WETH the router owes (the pool may deliver more or less) via Uniswap v4 (0.05%)"),
            assertNotNull(stepsOfV4(exactOut)).lines,
        )
    }

    @Test
    fun aSettleAndATakeNameTheRoutersBalanceDebtAndRecipients() {
        // Settle amounts: CONTRACT_BALANCE is the router's whole balance, and zero is its whole debt. The payer is the signer or the router.
        val settles = v4Input(
            byteArrayOf(0x0b, 0x0b, 0x0b),
            listOf(
                settleParam(USDC, CONTRACT_BALANCE, payerIsUser = true),
                settleParam(USDC, BigInteger.ZERO, payerIsUser = false),
                settleParam(USDC, BigInteger.valueOf(5_000_000), payerIsUser = true),
            ),
        )
        // Take recipients: the flag address(1) is the signer, address(2) is the router, and any other address is itself.
        val takes = v4Input(
            byteArrayOf(0x0e, 0x0e, 0x0e),
            listOf(
                takeParam(USDC, ADDRESS_THIS, BigInteger.ZERO),
                takeParam(USDC, SIGNER, BigInteger.valueOf(5_000_000)),
                takeParam(USDC, ADDRESS_THIS, BigInteger.valueOf(5_000_000)),
            ),
        )

        assertEquals(
            listOf(
                "Pay all USDC the router holds from you to Uniswap v4",
                "Pay all USDC the router owes from the router to Uniswap v4",
                "Pay 5 USDC from you to Uniswap v4",
            ),
            assertNotNull(stepsOfV4(settles)).lines,
        )
        assertEquals(
            listOf(
                "Take all USDC owed to the router from Uniswap v4 to the router",
                "Take 5 USDC from Uniswap v4 to you",
                "Take 5 USDC from Uniswap v4 to the router",
            ),
            assertNotNull(stepsOfV4(takes)).lines,
        )
    }

    @Test
    fun aPathOfFourPoolsIsReadAndAPathOfFiveFailsTheCommand() {
        val four = listOf(hop(WETH, 500), hop(USDC, 500), hop(WETH, 500), hop(USDT, 500))
        val steps = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x07), listOf(pathSwap(USDC, four, BigInteger.valueOf(1_000_000), BigInteger.ZERO)))))

        assertEquals(
            listOf(
                "Swap up to 1 USDC for ≥ 0 USDT via Uniswap v4: USDC → WETH (0.05%), WETH → USDC (0.05%), " +
                    "USDC → WETH (0.05%), WETH → USDT (0.05%)",
            ),
            steps.lines,
        )
        assertShownRaw(v4Input(byteArrayOf(0x07), listOf(pathSwap(USDC, four + hop(USDC, 500), BigInteger.ONE, BigInteger.ZERO))))
    }

    @Test
    fun aListOfSixteenActionsIsReadAndASeventeenthFailsTheCommand() {
        val sixteen = List(16) { pairParam(USDC, BigInteger.ZERO) }
        val steps = assertNotNull(stepsOfV4(v4Input(ByteArray(16) { 0x0f.toByte() }, sixteen)))

        assertEquals(List(16) { "Take all USDC owed to the router from Uniswap v4 to you, the sender" }, steps.lines)
        assertShownRaw(v4Input(ByteArray(17) { 0x0f.toByte() }, List(17) { pairParam(USDC, BigInteger.ZERO) }))
    }

    @Test
    fun aTakePortionAboveTheWholeCreditIsNotRead() {
        val whole = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x10), listOf(takePortionParam(BigInteger.valueOf(10_000))))))
        assertEquals(listOf("Take 100% of all USDC owed to the router from Uniswap v4 to you"), whole.lines)

        assertShownRaw(v4Input(byteArrayOf(0x10), listOf(takePortionParam(BigInteger.valueOf(10_001)))))
    }

    @Test
    fun aPoolFeeAboveTheStaticMaximumOrAPoolKeyOutOfOrderFailsTheCommand() {
        // 0x800000 is the dynamic-fee flag, and it is above MAX_LP_FEE, so a dynamic-fee pool is not read.
        assertShownRaw(v4Input(byteArrayOf(0x06), listOf(singlePool(poolKey(USDC, WETH, 0x800000), true, BigInteger.ONE, BigInteger.ZERO))))
        assertShownRaw(v4Input(byteArrayOf(0x06), listOf(singlePool(poolKey(USDC, WETH, 1_000_001), true, BigInteger.ONE, BigInteger.ZERO))))
        // The pool manager orders currency0 below currency1, so a key in any other order is not a pool.
        assertShownRaw(v4Input(byteArrayOf(0x06), listOf(singlePool(poolKey(WETH, USDC, 500), true, BigInteger.ONE, BigInteger.ZERO))))
    }

    @Test
    fun anUnreadActionFailsTheWholeCommandEvenAfterAReadableOne() {
        // The first action is readable, and the router reverts the batch at any other action ID, so none of the command is shown.
        val settle = pairParam(USDC, BigInteger.TEN)
        listOf(0x00, 0x03, 0x05, 0x0a, 0x0d, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18).forEach { id ->
            assertShownRaw(v4Input(byteArrayOf(0x0c, id.toByte()), listOf(settle, ByteArray(64))))
        }
    }

    @Test
    fun anActionWhoseParamsDoNotDecodeFailsTheWholeCommand() {
        // TAKE_ALL is two words, so 40 bytes do not decode. A settle payer flag is a bool, so 2 is not one.
        assertShownRaw(v4Input(byteArrayOf(0x0c, 0x0f), listOf(pairParam(USDC, BigInteger.TEN), ByteArray(40))))
        assertShownRaw(v4Input(byteArrayOf(0x0b), listOf(pairParam(USDC, BigInteger.TEN) + word(2L))))
    }

    @Test
    fun aCountMismatchBetweenActionsAndParamsFailsTheCommand() {
        assertShownRaw(v4Input(byteArrayOf(0x0c, 0x0f), listOf(pairParam(USDC, BigInteger.TEN))))
        assertShownRaw(v4Input(byteArrayOf(0x0c), listOf(pairParam(USDC, BigInteger.TEN), pairParam(USDC, BigInteger.TEN))))
    }

    @Test
    fun anEmptyListSaysTheRouterDoesNothing() {
        val steps = assertNotNull(stepsOfV4(v4Input(ByteArray(0), emptyList())))

        assertEquals(listOf("No actions: the router does nothing"), steps.lines)
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aTakeToTheRouterLeavesTheOutputThereUntilAnotherStepTakesItOut() {
        fun leaves(actions: ByteArray, params: List<ByteArray>) = assertNotNull(stepsOfV4(v4Input(actions, params))).leavesInRouter
        val toRouter = takeParam(USDC, ADDRESS_THIS, BigInteger.TEN)

        assertTrue(leaves(byteArrayOf(0x0e), listOf(toRouter)))
        // A portion of a credit that may be 0 may keep nothing, so it only may stay (#2571).
        assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x10), listOf(abiAddressWord(USDC) + abiAddressWord(ADDRESS_THIS) + abiWord(BigInteger.valueOf(50))))))
            .let { assertFalse(it.leavesInRouter); assertTrue(it.mayStayInRouter) }
        // A take to the signer or the message sender, and a take-all, leave nothing.
        assertFalse(leaves(byteArrayOf(0x0e), listOf(takeParam(USDC, SIGNER, BigInteger.TEN))))
        assertFalse(leaves(byteArrayOf(0x0e), listOf(takeParam(USDC, MSG_SENDER, BigInteger.TEN))))
        assertFalse(leaves(byteArrayOf(0x0f), listOf(pairParam(USDC, BigInteger.ZERO))))
        // The router pays the whole of it into the pool manager.
        assertFalse(leaves(byteArrayOf(0x0e, 0x0b), listOf(toRouter, settleParam(USDC, CONTRACT_BALANCE, payerIsUser = false))))
        assertTrue(leaves(byteArrayOf(0x0e, 0x0b), listOf(toRouter, settleParam(USDC, CONTRACT_BALANCE, payerIsUser = true))))
    }

    /** #2331: a take portion of 0 bips takes nothing (DeltaResolver `_take` returns at once), so it leaves nothing in the router. */
    @Test
    fun aTakePortionOfNothingToTheRouterLeavesNothingThere() {
        val steps = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x10), listOf(abiAddressWord(USDC) + abiAddressWord(ADDRESS_THIS) + abiWord(BigInteger.ZERO)))))

        assertEquals(listOf("Take 0% of all USDC owed to the router from Uniswap v4 to the router"), steps.lines)
        assertFalse(steps.leavesInRouter)
    }

    @Test
    fun aSweepAfterAV4TakeToTheRouterTakesTheOutputOut() {
        val take = v4Input(byteArrayOf(0x0e), listOf(takeParam(USDC, ADDRESS_THIS, BigInteger.TEN)))
        val sweep = abiAddressWord(USDC) + abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO)
        fun leaves(vararg inputs: ByteArray): Boolean = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                UR_V2,
                EXECUTE,
                EXECUTE_SIGNATURE,
                SIGNER,
                BigInteger.ZERO,
                listOf(
                    DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic(if (inputs.size == 1) "10" else "1004")),
                    DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(inputs.map { AbiValue.Dynamic(it.toHex()) })),
                    DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
                ),
            ),
        ).leavesInRouter

        assertTrue(leaves(take))
        assertFalse(leaves(take, sweep))
    }

    @Test
    fun aTakeToTheRoutersOwnAddressLeavesTheOutputThereAndAnExactSettleFromTheRouterTakesItOut() {
        fun leaves(actions: ByteArray, params: List<ByteArray>) = assertNotNull(stepsOfV4(v4Input(actions, params))).leavesInRouter
        val toRouter = takeParam(USDC, UR_V2, BigInteger.TEN)

        assertTrue(leaves(byteArrayOf(0x0e), listOf(toRouter)))
        // A portion of a credit that may be 0 may keep nothing, so it only may stay (#2571).
        assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x10), listOf(abiAddressWord(USDC) + abiAddressWord(UR_V2) + abiWord(BigInteger.valueOf(50))))))
            .let { assertFalse(it.leavesInRouter); assertTrue(it.mayStayInRouter) }
        assertFalse(leaves(byteArrayOf(0x0e, 0x0b), listOf(toRouter, settleParam(USDC, CONTRACT_BALANCE, payerIsUser = false))))
    }

    @Test
    fun ethSentWithAV4SwapIsSpentByTheSwapThatPaysItAndOtherwiseLeftInTheRouter() {
        val ethIn = BigInteger("2985").multiply(BigInteger.TEN.pow(14))
        val signer = "0x5ea7fcf5a8ac7a5d9aaa762ed9ffdd98323c703e"

        // The real swap of 0.2985 ETH, with exactly that sent, surely leaves nothing. More than that sent surely leaves the rest.
        assertFalse(assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_IN_SINGLE_TAKE_ALL, signer, ethIn)).leavesInRouter)
        assertTrue(assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_IN_SINGLE_TAKE_ALL, signer, ethIn + BigInteger.ONE)).leavesInRouter)
        // The pool may fill that swap in part (#2407): with exactly that sent, what it does not take may stay, which is a caution and no leftover.
        assertTrue(assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_IN_SINGLE_TAKE_ALL, signer, ethIn)).mayStayInRouter)
        assertFalse(assertNotNull(stepsOf(StepVectors.V4_SWAP_EXACT_IN_SINGLE_TAKE_ALL, signer, ethIn + BigInteger.ONE)).mayStayInRouter)
    }

    @Test
    fun aV4SwapPaysNoEthItselfSoOnlyANativeSettleTakesTheEthSentOut() {
        // #2418: a v4 swap leaves a delta in the pool manager, and only a native settle pays the router's ETH (DeltaResolver `_settle`).
        val five = BigInteger.valueOf(5).multiply(BigInteger.TEN.pow(18))
        val key = poolKey(NATIVE_COIN, USDC, 500)
        val buyEth = singlePool(key, zeroForOne = false, amount = five, limit = BigInteger.TEN.pow(12))
        val sellEth = singlePool(key, zeroForOne = true, amount = five, limit = BigInteger.ZERO)
        val settleUsdc = pairParam(USDC, BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE))
        val takeUsdc = pairParam(USDC, BigInteger.ZERO)
        fun steps(actions: ByteArray, vararg params: ByteArray) = assertNotNull(stepsOfV4(v4Input(actions, params.toList()), value = five))

        // The exact output's 5 ETH credit nets the exact input's 5 ETH debt, no native settle runs, and the 5 ETH sent surely stays.
        val netted = steps(byteArrayOf(0x08, 0x06, 0x0c, 0x0f), buyEth, sellEth, settleUsdc, takeUsdc)
        assertTrue(netted.leavesInRouter)
        assertFalse(netted.mayStayInRouter)
        // A settle of the whole native debt after an exact output of 5 ETH: UR V2 does not check what the pool delivers, which may be
        // nothing, so the settle may spend all 5 ETH and no part surely stays (#2555). 2.1.2 reverts below 5 ETH, so there the credit nets
        // the 5 ETH debt and the ETH surely stays (#2458).
        val nettedBySettle = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x08, 0x06, 0x0c, 0x0c, 0x0f),
            listOf(buyEth, sellEth, pairParam(NATIVE_COIN, five), settleUsdc, takeUsdc)), value = five))
        assertFalse(nettedBySettle.leavesInRouter)
        assertTrue(nettedBySettle.mayStayInRouter)
        val buyEthAtLeast = singlePoolWithPrice(key, zeroForOne = false, amount = five, limit = BigInteger.TEN.pow(12), price = BigInteger.ZERO)
        val sellEthPriced = singlePoolWithPrice(key, zeroForOne = true, amount = five, limit = BigInteger.ZERO, price = BigInteger.ZERO)
        assertTrue(assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x08, 0x06, 0x0c, 0x0c, 0x0f),
            listOf(buyEthAtLeast, sellEthPriced, pairParam(NATIVE_COIN, five), settleUsdc, takeUsdc)), value = five, router = UR_2_1_2)).leavesInRouter)
        // A settle-all reverts when the debt is above its maximum, so one of at most 1 ETH pays no more than 1 ETH, and the other 4 ETH
        // surely stay.
        assertTrue(steps(byteArrayOf(0x06, 0x0c, 0x0f), sellEth, pairParam(NATIVE_COIN, BigInteger.TEN.pow(18)), takeUsdc).leavesInRouter)
        // The usual swap: the settle of the whole debt pays up to the 5 ETH, so a part may stay, and no part surely does.
        listOf(pairParam(NATIVE_COIN, five) to 0x0c, settleParam(NATIVE_COIN, BigInteger.ZERO, payerIsUser = true) to 0x0b).forEach { (settle, id) ->
            val usual = steps(byteArrayOf(0x06, id.toByte(), 0x0f), sellEth, settle, takeUsdc)
            assertFalse(usual.leavesInRouter)
            assertTrue(usual.mayStayInRouter)
        }
        // A settle of a stated amount pays exactly it, or the unlock reverts on the open credit, so the 5 ETH settled first is all spent,
        // and a later exact input of the router's whole credit (OPEN_DELTA) spends that credit, not the router's ETH.
        val settledFirst = steps(byteArrayOf(0x0b, 0x06, 0x0f, 0x0f), settleParam(NATIVE_COIN, five, payerIsUser = false),
            singlePool(key, zeroForOne = true, amount = BigInteger.ZERO, limit = BigInteger.ZERO), takeUsdc, pairParam(NATIVE_COIN, BigInteger.ZERO))
        assertFalse(settledFirst.leavesInRouter)
        assertFalse(settledFirst.mayStayInRouter)
    }

    /** #2458: a stated native credit nets against the native debt, so a settle of the whole debt spends up to what is owed less it. */
    @Test
    fun aStatedNativeCreditNetsAgainstTheDebtSoTheSettlePaysTheRest() {
        val eth = BigInteger.TEN.pow(18)
        val key = poolKey(NATIVE_COIN, USDC, 500)
        val settleUsdc = pairParam(USDC, BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE))
        val takeUsdc = pairParam(USDC, BigInteger.ZERO)
        fun steps(value: BigInteger, actions: ByteArray, vararg params: ByteArray) =
            assertNotNull(stepsOfV4(v4Input(actions, params.toList()), value = value))

        // 1 ETH sent, an exact output of 5 ETH and an exact input of 6 ETH owe 1 ETH, which the settle-all spends up to: no ETH surely stays.
        val buyFive = singlePool(key, zeroForOne = false, amount = eth.multiply(BigInteger.valueOf(5)), limit = BigInteger.TEN.pow(12))
        val sellSix = singlePool(key, zeroForOne = true, amount = eth.multiply(BigInteger.valueOf(6)), limit = BigInteger.ZERO)
        val netDebt = steps(eth, byteArrayOf(0x08, 0x06, 0x0c, 0x0c, 0x0f), buyFive, sellSix, pairParam(NATIVE_COIN, eth.multiply(BigInteger.valueOf(6))),
            settleUsdc, takeUsdc)
        assertFalse(netDebt.leavesInRouter)
        assertTrue(netDebt.mayStayInRouter)

        // An exact output path of 5 ETH, 5 ETH taken to the sender (a debt), an exact input of 5 ETH: the settle-all of at most 10 ETH pays up
        // to 5 ETH, all that was sent.
        val five = eth.multiply(BigInteger.valueOf(5))
        val buyPath = pathSwap(NATIVE_COIN, listOf(hop(USDC, 500)), five, BigInteger.TEN.pow(12))
        val takeFive = takeParam(NATIVE_COIN, MSG_SENDER, five)
        val sellFive = singlePool(key, zeroForOne = true, amount = five, limit = BigInteger.ZERO)
        val settleTen = pairParam(NATIVE_COIN, eth.multiply(BigInteger.TEN))
        val taken = steps(five, byteArrayOf(0x09, 0x0e, 0x06, 0x0c, 0x0c, 0x0f), buyPath, takeFive, sellFive, settleTen, settleUsdc, takeUsdc)
        assertFalse(taken.leavesInRouter)
        assertTrue(taken.mayStayInRouter)
        val control = steps(five, byteArrayOf(0x0e, 0x06, 0x0c, 0x0c, 0x0f), takeFive, sellFive, settleTen, settleUsdc, takeUsdc)
        assertFalse(control.leavesInRouter)
        assertTrue(control.mayStayInRouter)

        // A take of the whole credit after the swaps leaves no debt, since `_getFullCredit` reverts on one, so the settle-all pays nothing
        // and the 1 ETH sent surely stays: the must-tick danger (#2571).
        val takeAll = steps(eth, byteArrayOf(0x06, 0x08, 0x0f, 0x0c, 0x0c, 0x0f), sellSix, buyFive, pairParam(NATIVE_COIN, BigInteger.ZERO),
            pairParam(NATIVE_COIN, eth.multiply(BigInteger.valueOf(6))), settleUsdc, takeUsdc)
        assertTrue(takeAll.leavesInRouter)
        assertFalse(takeAll.mayStayInRouter)
    }

    /**
     * #2555: 6 ETH sent, an exact output of 5 ETH, an exact input of 6 ETH, a SETTLE_ALL of ETH of at most 6 and a TAKE_ALL of USDC. Where
     * the router does not check what an exact output delivers (V2, 2.1.1), the pool may deliver none of the 5 ETH, the settle then pays all
     * 6 ETH, and no ETH surely stays: a caution, not a leftover. 2.1.2 reverts unless the 5 ETH arrive, so it pays at most 1 ETH and 5 ETH
     * surely stay.
     */
    @Test
    fun aSettleAfterAnExactOutputTheRouterDoesNotCheckMaySpendAllItHolds() {
        val eth = BigInteger.TEN.pow(18)
        val six = eth.multiply(BigInteger.valueOf(6))
        val key = poolKey(NATIVE_COIN, USDC, 500)
        val five = eth.multiply(BigInteger.valueOf(5))
        val limit = BigInteger.TEN.pow(12)
        // 4d85e047 (V2) has no minHopPriceX36; 3231810e (2.1.1) and 545a5d2a (2.1.2) add it to each swap struct.
        fun input(priced: Boolean) = v4Input(byteArrayOf(0x08, 0x06, 0x0c, 0x0f), listOf(
            if (priced) singlePoolWithPrice(key, false, five, limit, BigInteger.ZERO) else singlePool(key, false, five, limit),
            if (priced) singlePoolWithPrice(key, true, six, BigInteger.ZERO, BigInteger.ZERO) else singlePool(key, true, six, BigInteger.ZERO),
            pairParam(NATIVE_COIN, six),
            pairParam(USDC, BigInteger.ZERO),
        ))
        listOf(UR_V2 to false, UR_2_1_1 to true).forEach { (router, priced) ->
            val unchecked = assertNotNull(stepsOfV4(input(priced), value = six, router = router))
            assertFalse(unchecked.leavesInRouter, router)
            assertTrue(unchecked.mayStayInRouter, router)
        }
        val checked = assertNotNull(stepsOfV4(input(priced = true), value = six, router = UR_2_1_2))
        assertTrue(checked.leavesInRouter)
        assertFalse(checked.mayStayInRouter)
    }

    /** #2457: a SETTLE of 0 of a token, paid by the router, pays the router's whole debt of it from the router's own balance. */
    @Test
    fun aSettleOfZeroOfATokenFromTheRouterSpendsUpToItsDebt() {
        val hundred = BigInteger.valueOf(100_000_000)
        val key = poolKey(NATIVE_COIN, USDC, 500)
        // PERMIT2_TRANSFER_FROM: 100 USDC from the signer to the router.
        val transfer = abiAddressWord(USDC) + abiAddressWord(ADDRESS_THIS) + abiWord(hundred)
        val takeEth = pairParam(NATIVE_COIN, BigInteger.ZERO)
        fun steps(actions: ByteArray, vararg params: ByteArray): ShownSteps = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                UR_V2,
                EXECUTE,
                EXECUTE_SIGNATURE,
                SIGNER,
                BigInteger.ZERO,
                listOf(
                    DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic("0210")),
                    DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(listOf(transfer, v4Input(actions, params.toList())).map { AbiValue.Dynamic(it.toHex()) })),
                    DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
                ),
            ),
        )

        // The swap of the 100 USDC owes up to 100 USDC, which the settle pays from the router: none surely stays, and a part may.
        val sell = singlePool(key, zeroForOne = false, amount = hundred, limit = BigInteger.ZERO)
        val paid = steps(byteArrayOf(0x06, 0x0b, 0x0f), sell, settleParam(USDC, BigInteger.ZERO, payerIsUser = false), takeEth)
        assertFalse(paid.leavesInRouter)
        assertTrue(paid.mayStayInRouter)
        // Paid by the signer, the router keeps its 100 USDC.
        assertTrue(steps(byteArrayOf(0x06, 0x0b, 0x0f), sell, settleParam(USDC, BigInteger.ZERO, payerIsUser = true), takeEth).leavesInRouter)
        // After an exact output paid in USDC the router owes at most its maximum of 100 USDC, which the settle may spend: a part may stay,
        // and none surely does (#2571).
        val buy = singlePool(key, zeroForOne = false, amount = BigInteger.TEN, limit = hundred)
        val unknownDebt = steps(byteArrayOf(0x08, 0x0b, 0x0f), buy, settleParam(USDC, BigInteger.ZERO, payerIsUser = false), takeEth)
        assertFalse(unknownDebt.leavesInRouter)
        assertTrue(unknownDebt.mayStayInRouter)
    }

    /**
     * #2558: a V4_SWAP command that is not read leaves no router op, wherever its first unread action stands. The readable SETTLE before a
     * dynamic-fee swap, which the router runs and Lensly does not read, must not pay the router's 100 USDC in the report: the call reads as
     * the transfer alone, which leaves the USDC in the router.
     */
    @Test
    fun anUnreadV4SwapLeavesNoRouterOpOfTheActionsReadBeforeIt() {
        val hundred = BigInteger.valueOf(100_000_000)
        // PERMIT2_TRANSFER_FROM: 100 USDC from the signer to the router.
        val transfer = abiAddressWord(USDC) + abiAddressWord(ADDRESS_THIS) + abiWord(hundred)
        fun steps(commands: String, vararg inputs: ByteArray): ShownSteps = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                UR_V2,
                EXECUTE,
                EXECUTE_SIGNATURE,
                SIGNER,
                BigInteger.ZERO,
                listOf(
                    DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic(commands)),
                    DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(inputs.map { AbiValue.Dynamic(it.toHex()) })),
                    DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
                ),
            ),
        )
        val sell = singlePool(poolKey(NATIVE_COIN, USDC, 500), zeroForOne = false, amount = hundred, limit = BigInteger.ZERO)
        val settle = settleParam(USDC, BigInteger.ZERO, payerIsUser = false)
        // 0x800000 is the dynamic-fee flag: the router runs the swap, and Lensly does not read its pool.
        val dynamic = singlePool(poolKey(NATIVE_COIN, USDC, 0x800000), zeroForOne = false, amount = BigInteger.ONE, limit = BigInteger.ZERO)
        val takeEth = pairParam(NATIVE_COIN, BigInteger.ZERO)
        val unreadLast = v4Input(byteArrayOf(0x06, 0x0b, 0x06, 0x0f), listOf(sell, settle, dynamic, takeEth))
        val unreadFirst = v4Input(byteArrayOf(0x06, 0x06, 0x0b, 0x0f), listOf(dynamic, sell, settle, takeEth))

        val last = steps("0210", transfer, unreadLast)
        assertEquals("Command 0x10 could not be read: raw input 0x${unreadLast.toHex()}", last.lines.last())
        assertTrue(last.leavesInRouter)
        assertFalse(last.mayStayInRouter)
        val first = steps("0210", transfer, unreadFirst)
        val transferOnly = steps("02", transfer)
        listOf(first, transferOnly).forEach {
            assertEquals(last.leavesInRouter, it.leavesInRouter)
            assertEquals(last.mayStayInRouter, it.mayStayInRouter)
        }
    }

    @Test
    fun ethSentWithAV4CallThatNeverSpendsItIsLeftInTheRouterUnlessASettleOfTheWholeBalanceTakesIt() {
        fun leaves(actions: ByteArray, params: List<ByteArray>, value: BigInteger = BigInteger.TEN) =
            assertNotNull(stepsOfV4(v4Input(actions, params), value = value)).leavesInRouter
        val takeToSigner = takeParam(USDC, SIGNER, BigInteger.TEN)

        assertTrue(leaves(byteArrayOf(0x0e), listOf(takeToSigner)))
        assertFalse(leaves(byteArrayOf(0x0e), listOf(takeToSigner), value = BigInteger.ZERO))
        // A settle of the router's whole ETH balance takes all of it, and a settle of a stated amount does not, nor does a settle-all.
        assertFalse(leaves(byteArrayOf(0x0e, 0x0b), listOf(takeToSigner, settleParam(NATIVE_COIN, CONTRACT_BALANCE, payerIsUser = false))))
        assertTrue(leaves(byteArrayOf(0x0e, 0x0b), listOf(takeToSigner, settleParam(NATIVE_COIN, BigInteger.ONE, payerIsUser = false))))
        assertTrue(leaves(byteArrayOf(0x0e, 0x0c), listOf(takeToSigner, pairParam(NATIVE_COIN, BigInteger.TEN))))
    }

    @Test
    fun anExactOutputSwapFromEthSpendsNoneOfTheEthSentUntilASettle() {
        val key = poolKey(NATIVE_COIN, USDC, 500)
        val exactOut = singlePool(key, zeroForOne = true, amount = BigInteger.TEN, limit = BigInteger.TEN)
        val sweepNative = abiAddressWord(NATIVE_COIN) + abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO)
        fun steps(vararg inputs: ByteArray, commands: String) = assertNotNull(
            CallSteps.describe(
                STEP_REGISTRY,
                1,
                UR_V2,
                EXECUTE,
                EXECUTE_SIGNATURE,
                SIGNER,
                BigInteger.TEN,
                listOf(
                    DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic(commands)),
                    DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(inputs.map { AbiValue.Dynamic(it.toHex()) })),
                    DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
                ),
            ),
        )
        val swap = v4Input(byteArrayOf(0x08), listOf(exactOut))

        // A v4 swap moves no coin: only a settle spends the router's ETH, so with none the ETH stays until a sweep takes it out (#2571).
        assertTrue(steps(swap, commands = "10").leavesInRouter)
        assertFalse(steps(swap, sweepNative, commands = "1004").leavesInRouter)
        assertFalse(steps(swap, sweepNative, commands = "1004").mayStayInRouter)
    }

    /**
     * #2571: an exact output from ETH of at most 10 wei, a SETTLE_ALL of ETH of at most 10 and a TAKE_ALL of USDC, with no sweep. The settle
     * pays at most its maximum. Sent with 10 wei, it may pay all of them, so no ETH surely stays: the review cautions that a part may stay,
     * and never states a leftover the signer must confirm. Sent with 25 wei, 15 surely stay: the leftover stays the must-tick danger.
     */
    @Test
    fun anExactOutputFromEthSettledLeavesSurelyOnlyWhatTheEthSentExceedsTheMaximumBy() {
        val ten = BigInteger.TEN
        val key = poolKey(NATIVE_COIN, USDC, 500)
        // 4d85e047 (V2) has no minHopPriceX36; 3231810e (2.1.1) and 545a5d2a (2.1.2) add it to each swap struct.
        fun input(priced: Boolean) = v4Input(byteArrayOf(0x08, 0x0c, 0x0f), listOf(
            if (priced) singlePoolWithPrice(key, true, ten, ten, BigInteger.ZERO) else singlePool(key, true, ten, ten),
            pairParam(NATIVE_COIN, ten),
            pairParam(USDC, BigInteger.ZERO),
        ))
        listOf(UR_V2 to false, UR_2_1_1 to true, UR_2_1_2 to true).forEach { (router, priced) ->
            val all = assertNotNull(stepsOfV4(input(priced), value = ten, router = router))
            assertFalse(all.leavesInRouter, router)
            assertTrue(all.mayStayInRouter, router)
            val more = assertNotNull(stepsOfV4(input(priced), value = BigInteger.valueOf(25), router = router))
            assertTrue(more.leavesInRouter, router)
            assertFalse(more.mayStayInRouter, router)
        }
    }

    /**
     * #2571: a settle of the whole ETH debt pays at most an exact output's own amountInMaximum, whatever the settle's maximum, and after a
     * TAKE of OPEN_DELTA or a TAKE_ALL, which take the whole credit, nothing. What the ETH sent exceeds that by surely stays: the must-tick
     * danger, not the caution.
     */
    @Test
    fun aSettleOfTheEthDebtSpendsNoMoreThanTheExactOutputsMaximumOrTheDebtLeftAfterATakeOfTheWholeCredit() {
        val key = poolKey(NATIVE_COIN, USDC, 500)
        fun exactOut(maximum: Long) = singlePool(key, true, BigInteger.TEN, BigInteger.valueOf(maximum))
        fun steps(actions: ByteArray, params: List<ByteArray>, value: Long) =
            assertNotNull(stepsOfV4(v4Input(actions, params), value = BigInteger.valueOf(value)))
        val settleAll = listOf(exactOut(4), pairParam(NATIVE_COIN, BigInteger.TEN), pairParam(USDC, BigInteger.ZERO))
        steps(byteArrayOf(0x08, 0x0c, 0x0f), settleAll, 10).let { assertTrue(it.leavesInRouter, it.lines.toString()) }
        steps(byteArrayOf(0x08, 0x0c, 0x0f), settleAll, 4).let { assertFalse(it.leavesInRouter); assertTrue(it.mayStayInRouter) }
        val settleZero = listOf(exactOut(10), settleParam(NATIVE_COIN, BigInteger.ZERO, false), pairParam(USDC, BigInteger.ZERO))
        steps(byteArrayOf(0x08, 0x0b, 0x0f), settleZero, 25).let { assertTrue(it.leavesInRouter, it.lines.toString()) }
        steps(byteArrayOf(0x08, 0x0b, 0x0f), settleZero, 10).let { assertFalse(it.leavesInRouter); assertTrue(it.mayStayInRouter) }
        val takeThenSettle = listOf(takeParam(NATIVE_COIN, MSG_SENDER, BigInteger.ZERO), pairParam(NATIVE_COIN, BigInteger.TEN))
        steps(byteArrayOf(0x0e, 0x0c), takeThenSettle, 10).let { assertTrue(it.leavesInRouter, it.lines.toString()) }
        val takeAllThenSettle = listOf(pairParam(NATIVE_COIN, BigInteger.ZERO), pairParam(NATIVE_COIN, BigInteger.TEN))
        steps(byteArrayOf(0x0f, 0x0c), takeAllThenSettle, 10).let { assertTrue(it.leavesInRouter, it.lines.toString()) }
        // A settle maximum below the exact output's bounds the spend: of 4 wei sent, at most 3 are paid and 1 surely stays.
        val settleThree = listOf(exactOut(4), pairParam(NATIVE_COIN, BigInteger.valueOf(3)), pairParam(USDC, BigInteger.ZERO))
        steps(byteArrayOf(0x08, 0x0c, 0x0f), settleThree, 4).let { assertTrue(it.leavesInRouter, it.lines.toString()) }
        // Less sent than either maximum may all be paid; with none sent, nothing is in the router.
        steps(byteArrayOf(0x08, 0x0c, 0x0f), settleAll, 2).let { assertFalse(it.leavesInRouter); assertTrue(it.mayStayInRouter) }
        steps(byteArrayOf(0x08, 0x0c, 0x0f), settleAll, 0).let { assertFalse(it.leavesInRouter); assertFalse(it.mayStayInRouter) }
        // A TAKE of a stated 3 wei to the sender owes 3, so a settle of the whole debt pays at most 3 of the 10 wei sent.
        val takeThree = listOf(takeParam(NATIVE_COIN, MSG_SENDER, BigInteger.valueOf(3)), pairParam(NATIVE_COIN, BigInteger.TEN))
        steps(byteArrayOf(0x0e, 0x0c), takeThree, 10).let { assertTrue(it.leavesInRouter, it.lines.toString()) }
        steps(byteArrayOf(0x0e, 0x0c), takeThree, 3).let { assertFalse(it.leavesInRouter); assertTrue(it.mayStayInRouter) }
    }

    /** #2571: a TAKE of OPEN_DELTA or a TAKE_PORTION to the router may take a credit of 0, so what it keeps there only may stay. */
    @Test
    fun aTakeOfTheWholeCreditOrOfAPortionToTheRouterOnlyMayStay() {
        listOf(0x0e.toByte() to takeParam(USDC, ADDRESS_THIS, BigInteger.ZERO), 0x10.toByte() to takeParam(USDC, ADDRESS_THIS, BigInteger.ONE))
            .forEach { (action, param) ->
                val steps = assertNotNull(stepsOfV4(v4Input(byteArrayOf(action), listOf(param))))
                assertFalse(steps.leavesInRouter, steps.lines.toString())
                assertTrue(steps.mayStayInRouter, steps.lines.toString())
            }
        assertTrue(assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x0e), listOf(takeParam(USDC, ADDRESS_THIS, BigInteger.TEN))))).leavesInRouter)
    }

    /**
     * #2571 (review): a TAKE keeps in the router at least its stated amount, or of the whole credit, or a portion of it, at least that of
     * the stated credit less what is owed. A SETTLE of a stated amount nets against the debt, and an exact input of the whole credit leaves
     * none, so a later settle of the whole debt spends no more than what is left of it.
     */
    @Test
    fun aTakeKeepsAtLeastTheStatedCreditAndAStatedSettleOrAnInputOfTheWholeCreditBoundsTheDebt() {
        val key = poolKey(NATIVE_COIN, USDC, 500)
        val five = BigInteger.valueOf(5)
        val ten = BigInteger.TEN
        fun steps(actions: ByteArray, params: List<ByteArray>, value: BigInteger = BigInteger.ZERO, router: String = UR_V2) =
            assertNotNull(stepsOfV4(v4Input(actions, params), value = value, router = router))
        fun assertLeaves(steps: ShownSteps) = assertTrue(steps.leavesInRouter, steps.lines.toString())
        fun assertMayStay(steps: ShownSteps) {
            assertFalse(steps.leavesInRouter, steps.lines.toString())
            assertTrue(steps.mayStayInRouter, steps.lines.toString())
        }
        // An exact output of 5 wei of ETH, paid in USDC, then a TAKE of the whole ETH credit, or of half of it, to the router: 2.1.2
        // reverts below 5 wei, so at least 5, or 2, surely stay; 2.1.1 does not check, so the credit may be 0 and it only may stay.
        val buyEth = singlePoolWithPrice(key, zeroForOne = false, amount = five, limit = BigInteger.TEN.pow(12), price = BigInteger.ZERO)
        val payUsdc = pairParam(USDC, BigInteger.TEN.pow(12))
        val takeAll = takeParam(NATIVE_COIN, ADDRESS_THIS, BigInteger.ZERO)
        fun portion(bips: Long) = abiAddressWord(NATIVE_COIN) + abiAddressWord(ADDRESS_THIS) + word(bips)
        assertLeaves(steps(byteArrayOf(0x08, 0x0c, 0x0e), listOf(buyEth, payUsdc, takeAll), router = UR_2_1_2))
        assertMayStay(steps(byteArrayOf(0x08, 0x0c, 0x0e), listOf(buyEth, payUsdc, takeAll), router = UR_2_1_1))
        assertLeaves(steps(byteArrayOf(0x08, 0x0c, 0x10), listOf(buyEth, payUsdc, portion(5_000)), router = UR_2_1_2))
        assertMayStay(steps(byteArrayOf(0x08, 0x0c, 0x10), listOf(buyEth, payUsdc, portion(5_000)), router = UR_2_1_1))
        // A portion of 1 bip of 5 wei rounds down to 0, so it only may stay.
        assertMayStay(steps(byteArrayOf(0x08, 0x0c, 0x10), listOf(buyEth, payUsdc, portion(1)), router = UR_2_1_2))
        // A TAKE of 3 wei of ETH to the router, which a settle of the whole debt pays back: of 10 wei sent, 10 surely stay; of none, the
        // 3 taken may all be paid back.
        val takeThree = takeParam(NATIVE_COIN, ADDRESS_THIS, BigInteger.valueOf(3))
        val settleEth = pairParam(NATIVE_COIN, ten)
        assertLeaves(steps(byteArrayOf(0x0e, 0x0c), listOf(takeThree, settleEth), value = ten))
        assertMayStay(steps(byteArrayOf(0x0e, 0x0c), listOf(takeThree, settleEth)))
        // An exact output of 10 USDC from at most 10 wei of ETH, a SETTLE of 4 wei from the router, and a SETTLE_ALL of at most 100: the
        // settle-all pays at most the 6 left, so of 20 wei sent 10 surely stay, and of 10 sent all may be paid.
        val sellEth = singlePool(key, zeroForOne = true, amount = ten, limit = ten)
        val settleFour = settleParam(NATIVE_COIN, BigInteger.valueOf(4), payerIsUser = false)
        val settleAllHundred = pairParam(NATIVE_COIN, BigInteger.valueOf(100))
        val takeUsdc = pairParam(USDC, BigInteger.ZERO)
        val partSettled = listOf(sellEth, settleFour, settleAllHundred, takeUsdc)
        assertLeaves(steps(byteArrayOf(0x08, 0x0b, 0x0c, 0x0f), partSettled, value = BigInteger.valueOf(20)))
        assertMayStay(steps(byteArrayOf(0x08, 0x0b, 0x0c, 0x0f), partSettled, value = ten))
        // A SETTLE of 5 wei from the router, then an exact input of the whole ETH credit: no debt is left, so a SETTLE_ALL of at most 100
        // pays none, and of 20 wei sent the other 15 surely stay.
        val sellCredit = singlePool(key, zeroForOne = true, amount = BigInteger.ZERO, limit = BigInteger.ZERO)
        val creditSpent = listOf(settleParam(NATIVE_COIN, five, payerIsUser = false), sellCredit, settleAllHundred, takeUsdc)
        assertLeaves(steps(byteArrayOf(0x0b, 0x06, 0x0c, 0x0f), creditSpent, value = BigInteger.valueOf(20)))
        assertFalse(steps(byteArrayOf(0x0b, 0x06, 0x0c, 0x0f), creditSpent, value = five).mayStayInRouter)
    }

    /**
     * #2571 (review 3): once an amount of ETH is not stated, a settle of the whole ETH debt from the router spends nothing, so the ETH the
     * router holds keeps the must-tick danger. An exact input of 10 USDC pays out ETH, a credit of at least none that is not stated, and an
     * exact output of 10 USDC owes at most 10 wei of ETH: the debt is at most 10 wei, so of 20 wei sent at least 10 surely stay, whether a
     * SETTLE of 0 or a SETTLE_ALL of at most 100 pays it. Of 10 wei sent the settle may take all of it, and the danger is the named
     * over-warning of FS-660 property 3, never a missed leftover. A TAKE of the whole ETH credit, or of a portion of it, to the router after
     * an exact input whose minimum is 5 wei keeps at least 5 wei, or a part of them, that the ledger does not state: the danger too.
     */
    @Test
    fun anAmountNotStatedKeepsTheLeftoverDangerOfASettleOrATakeOfTheWholeCredit() {
        val key = poolKey(NATIVE_COIN, USDC, 500)
        val ten = BigInteger.TEN
        val sellUsdc = singlePool(key, zeroForOne = false, amount = ten, limit = BigInteger.ZERO)
        val buyUsdc = singlePool(key, zeroForOne = true, amount = ten, limit = ten)
        val settleZero = settleParam(NATIVE_COIN, BigInteger.ZERO, payerIsUser = false)
        val settleAllHundred = pairParam(NATIVE_COIN, BigInteger.valueOf(100))
        fun steps(settle: Byte, param: ByteArray, value: BigInteger) = assertNotNull(
            stepsOfV4(v4Input(byteArrayOf(0x06, 0x08, settle), listOf(sellUsdc, buyUsdc, param)), value = value),
        )
        listOf(0x0b.toByte() to settleZero, 0x0c.toByte() to settleAllHundred).forEach { (settle, param) ->
            val sure = steps(settle, param, value = BigInteger.valueOf(20))
            assertTrue(sure.leavesInRouter, sure.lines.toString())
            assertFalse(sure.mayStayInRouter, sure.lines.toString())
            assertTrue(steps(settle, param, value = ten).leavesInRouter)
        }
        val sellForFive = singlePool(key, zeroForOne = false, amount = ten, limit = BigInteger.valueOf(5))
        val takeWhole = takeParam(NATIVE_COIN, ADDRESS_THIS, BigInteger.ZERO)
        val half = abiAddressWord(NATIVE_COIN) + abiAddressWord(ADDRESS_THIS) + word(5_000)
        listOf(0x0e.toByte() to takeWhole, 0x10.toByte() to half).forEach { (take, param) ->
            val kept = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x06, take), listOf(sellForFive, param))))
            assertTrue(kept.leavesInRouter, kept.lines.toString())
            assertFalse(kept.mayStayInRouter, kept.lines.toString())
        }
    }

    @Test
    fun aHookSharedByPoolsOfAPathIsOneWarningAndEachDistinctHookHasItsOwn() {
        val shared = "0x00000000000000000000000000000000000000bb"
        val hops = listOf(hop(WETH, 500, OTHER), hop(USDC, 500, NO_HOOK), hop(WETH, 3000, OTHER), hop(USDT, 500, shared))
        val steps = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x07), listOf(pathSwap(USDC, hops, BigInteger.valueOf(1_000_000), BigInteger.ZERO)))))

        assertEquals(
            listOf(
                "Swap up to 1 USDC for ≥ 0 USDT via Uniswap v4: USDC → WETH (0.05%), WETH → USDC (0.05%), " +
                    "USDC → WETH (0.3%), WETH → USDT (0.05%)",
            ),
            steps.lines,
        )
        assertEquals(
            listOf(OTHER, shared).map { "A pool hook at ${fullAddress(it)} runs its own code during this swap, so the amounts can differ from those shown." },
            steps.warnings,
        )
        assertTrue(steps.described)
    }

    @Test
    fun twoHooksWhoseShortFormsAreEqualHaveWarningsThatTellThemApart() {
        // The two hooks differ only between their first two and last two groups of 4, so their short forms are one text.
        val first = "0x1111111100000000000000000000000022222222"
        val second = "0x11111111ffffffffffffffffffffffff22222222"
        assertEquals(shortAddress(first), shortAddress(second))
        val hops = listOf(hop(WETH, 500, first), hop(USDT, 500, second))
        val steps = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x07), listOf(pathSwap(USDC, hops, BigInteger.valueOf(1_000_000), BigInteger.ZERO)))))

        assertEquals(
            listOf(
                "A pool hook at 0x1111 1111 0000 0000 0000 0000 0000 0000 2222 2222 runs its own code during this swap, so the amounts can differ from those shown.",
                "A pool hook at 0x1111 1111 FFFf Ffff ffFf FffF FFff ffff 2222 2222 runs its own code during this swap, so the amounts can differ from those shown.",
            ),
            steps.warnings,
        )
        assertTrue(steps.described)
    }

    @Test
    fun aV4CommandByteWithTheIgnoredBitOrTheAllowRevertFlagIsReadAsTheV4Swap() {
        // The router reads the low six bits of a command, so 0x50 runs the v4 swap as 0x10 does; 0x90 also lets it fail without the batch.
        val take = v4Input(byteArrayOf(0x0e), listOf(takeParam(USDC, SIGNER, BigInteger.TEN)))
        listOf("10", "50", "90").forEach { command ->
            val steps = CallSteps.describe(
                STEP_REGISTRY,
                1,
                UR_V2,
                EXECUTE,
                EXECUTE_SIGNATURE,
                SIGNER,
                BigInteger.ZERO,
                listOf(
                    DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic(command)),
                    DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(listOf(AbiValue.Dynamic(take.toHex())))),
                    DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
                ),
            )
            assertEquals(listOf("Take 0.00001 USDC from Uniswap v4 to you"), steps.lines, command)
        }
    }

    @Test
    fun eachPeripheryReadsItsOwnSwapStructsAndNotTheOthers() {
        // 4d85e047 (Universal Router V2) has no minHopPriceX36; 3231810e (2.1.1) and 545a5d2a (2.1.2) add it to each swap struct.
        val key = poolKey(USDC, WETH, 500)
        val amount = BigInteger.TEN.pow(6)
        val old = listOf(
            0x06 to singlePool(key, true, amount, BigInteger.ZERO),
            0x07 to pathSwap(USDC, listOf(hop(WETH, 500)), amount, BigInteger.ZERO),
            0x08 to singlePool(key, true, amount, amount),
            0x09 to pathSwap(WETH, listOf(hop(USDC, 500)), amount, amount),
        )
        val new = listOf(
            0x06 to singlePoolWithPrice(key, true, amount, BigInteger.ZERO, BigInteger.ZERO),
            0x07 to pathSwapWithPrices(USDC, listOf(hop(WETH, 500)), emptyList(), amount, BigInteger.ZERO),
            0x08 to singlePoolWithPrice(key, true, amount, amount, BigInteger.ZERO),
            0x09 to pathSwapWithPrices(WETH, listOf(hop(USDC, 500)), emptyList(), amount, amount),
        )
        fun input(action: Int, param: ByteArray) = v4Input(byteArrayOf(action.toByte()), listOf(param))

        old.zip(new).forEach { (oldSwap, newSwap) ->
            val (action, oldParam) = oldSwap
            val before = onPeriphery(input(action, oldParam), V4SwapSteps.Periphery.AT_4D85E047).second
            assertTrue(before.described, "0x%02x on 4d85e047".format(action))
            assertNull(onPeriphery(input(action, newSwap.second), V4SwapSteps.Periphery.AT_4D85E047).first, "0x%02x".format(action))
            listOf(V4SwapSteps.Periphery.AT_3231810E, V4SwapSteps.Periphery.AT_545A5D2A).forEach { periphery ->
                assertNull(onPeriphery(input(action, oldParam), periphery).first, "0x%02x on $periphery".format(action))
                val after = onPeriphery(input(action, newSwap.second), periphery).second
                assertTrue(after.described, "0x%02x on $periphery".format(action))
                // No minimum price per hop is left unshown with no caution row, so the rows are those of the same swap on 4d85e047.
                assertEquals(before.unshown, after.unshown, "0x%02x on $periphery".format(action))
                if (action == 0x06 || action == 0x07) assertEquals(before.lines, after.lines, "0x%02x on $periphery".format(action))
            }
        }
    }

    @Test
    fun eachRouterHandsItsV4SwapToTheV4PeripheryItsSourcePins() {
        // #2302: 2.1.1 pins 3231810e and 2.1.2 pins 545a5d2a (lib/v4-periphery at 999d561c and 802fe4c1), V2 pins 4d85e047.
        val key = poolKey(USDC, WETH, 500)
        val withPrice = v4Input(byteArrayOf(0x08), listOf(singlePoolWithPrice(key, true, BigInteger.TEN.pow(18), BigInteger.TEN.pow(7), BigInteger.ZERO)))
        val withoutPrice = v4Input(byteArrayOf(0x08), listOf(singlePool(key, true, BigInteger.TEN.pow(18), BigInteger.TEN.pow(7))))

        assertEquals(listOf("Swap up to 10 USDC for 1 WETH (the pool may deliver more or less) via Uniswap v4 (0.05%)"), assertNotNull(stepsOfV4(withPrice, router = UR_2_1_1)).lines)
        assertEquals(listOf("Swap up to 10 USDC for at least 1 WETH via Uniswap v4 (0.05%)"), assertNotNull(stepsOfV4(withPrice, router = UR_2_1_2)).lines)
        assertEquals(listOf("Swap up to 10 USDC for 1 WETH (the pool may deliver more or less) via Uniswap v4 (0.05%)"), assertNotNull(stepsOfV4(withoutPrice)).lines)
        assertShownRaw(withPrice)
        assertShownRaw(withoutPrice, router = UR_2_1_1)
        assertShownRaw(withoutPrice, router = UR_2_1_2)
    }

    @Test
    fun aSwapSaysAtLeastOnlyWhereTheRouterRevertsWhenThePoolFillsLess() {
        // The pool stops at the router's widest price limit. Only 545a5d2a reverts, with V4ExactOutputUnfilled, when a pool delivers less
        // than an exact output asks; 4d85e047 and 3231810e take what it delivers, more or less (#2442), and an exact input checks only its minimum output.
        // 545a5d2a lets a hook pool deliver more than asked (V4Router.sol `_swapExactOutputSingle`), so the line never says "exactly".
        val key = poolKey(USDC, WETH, 500)
        val exactIn = v4Input(byteArrayOf(0x06), listOf(singlePoolWithPrice(key, true, BigInteger.TEN.pow(6), BigInteger.ZERO, BigInteger.ZERO)))
        val wholeDebt = v4Input(byteArrayOf(0x08), listOf(singlePoolWithPrice(key, true, BigInteger.ZERO, BigInteger.TEN.pow(7), BigInteger.ZERO)))
        listOf(V4SwapSteps.Periphery.AT_3231810E, V4SwapSteps.Periphery.AT_545A5D2A).forEach { periphery ->
            assertEquals(listOf("Swap up to 1 USDC for ≥ 0 WETH via Uniswap v4 (0.05%)"), onPeriphery(exactIn, periphery).second.lines, "$periphery")
        }
        assertEquals(
            listOf("Swap up to 10 USDC for all WETH the router owes (the pool may deliver more or less) via Uniswap v4 (0.05%)"),
            onPeriphery(wholeDebt, V4SwapSteps.Periphery.AT_3231810E).second.lines,
        )
        assertEquals(
            listOf("Swap up to 10 USDC for at least all WETH the router owes via Uniswap v4 (0.05%)"),
            onPeriphery(wholeDebt, V4SwapSteps.Periphery.AT_545A5D2A).second.lines,
        )
        val single = v4Input(byteArrayOf(0x08), listOf(singlePoolWithPrice(key, true, BigInteger.TEN.pow(18), BigInteger.TEN.pow(7), BigInteger.ZERO)))
        val path = v4Input(
            byteArrayOf(0x09),
            listOf(pathSwapWithPrices(WETH, listOf(hop(USDC, 500)), emptyList(), BigInteger.TEN.pow(18), BigInteger.TEN.pow(7))),
        )
        fun lines(input: ByteArray, periphery: V4SwapSteps.Periphery) = onPeriphery(input, periphery).second.lines

        assertEquals(listOf("Swap up to 10 USDC for 1 WETH (the pool may deliver more or less) via Uniswap v4 (0.05%)"), lines(single, V4SwapSteps.Periphery.AT_3231810E))
        assertEquals(listOf("Swap up to 10 USDC for at least 1 WETH via Uniswap v4 (0.05%)"), lines(single, V4SwapSteps.Periphery.AT_545A5D2A))
        assertEquals(
            listOf("Swap up to 10 USDC for 1 WETH (the pool may deliver more or less) via Uniswap v4: USDC → WETH (0.05%)"),
            lines(path, V4SwapSteps.Periphery.AT_3231810E),
        )
        assertEquals(
            listOf("Swap up to 10 USDC for at least 1 WETH via Uniswap v4: USDC → WETH (0.05%)"),
            lines(path, V4SwapSteps.Periphery.AT_545A5D2A),
        )
    }

    @Test
    fun aMinimumPricePerHopIsShownRawWithItsReasonAndOneThatIsNotOnePerPoolRevertsTheRouter() {
        val key = poolKey(USDC, WETH, 500)
        val amount = BigInteger.TEN.pow(6)
        val settleAll = pairParam(USDC, amount)
        fun step(actions: ByteArray, params: List<ByteArray>, periphery: V4SwapSteps.Periphery) = onPeriphery(v4Input(actions, params), periphery)
        fun path(prices: List<Long>) = pathSwapWithPrices(USDC, listOf(hop(WETH, 500)), prices, amount, BigInteger.ZERO)

        listOf(V4SwapSteps.Periphery.AT_3231810E, V4SwapSteps.Periphery.AT_545A5D2A).forEach { periphery ->
            val single = singlePoolWithPrice(key, true, amount, BigInteger.ZERO, BigInteger.ONE)
            val reasons = listOf(
                step(byteArrayOf(0x06), listOf(single), periphery),
                step(byteArrayOf(0x07), listOf(path(listOf(1))), periphery),
                // After an action Lensly reads, the price still makes the whole command unread.
                step(byteArrayOf(0x0c, 0x06), listOf(settleAll, single), periphery),
            )
            reasons.forEach { (read, shown) ->
                assertEquals(listOf(HOP_PRICE_UNREAD), assertIs<Step.Unread>(read).warnings, "$periphery")
                assertFalse(shown.described, "$periphery")
            }
            assertEquals(
                listOf(HOP_PRICE_COUNT_REVERTS),
                assertIs<Step.Unread>(step(byteArrayOf(0x07), listOf(path(listOf(1, 2))), periphery).first).warnings,
                "$periphery",
            )
            assertTrue(step(byteArrayOf(0x07), listOf(path(emptyList())), periphery).second.described, "$periphery")
        }
    }

    @Test
    fun theActionsThat545a5d2aAddsAreNotRead() {
        // UNWIND_WITH_FALLBACK (0x19), SUBSCRIBE (0x1a) and UNSUBSCRIBE (0x1b) revert in V4Router's _handleAction (UnsupportedAction).
        listOf(0x19, 0x1a, 0x1b).forEach { action ->
            assertNull(onPeriphery(v4Input(byteArrayOf(action.toByte()), listOf(pairParam(USDC, BigInteger.ONE))), V4SwapSteps.Periphery.AT_545A5D2A).first)
        }
    }

    /** #2305: the hook data of a pool is left unshown with no row only when it is empty and the pool has no hook; any other keeps its row. */
    @Test
    fun hookDataHasACautionRowUnlessItIsEmptyAndThePoolHasNoHook() {
        val amount = BigInteger.TEN.pow(6)
        val data = byteArrayOf(0xab.toByte())
        fun hookRows(hooks: String, hookData: ByteArray): List<List<String>> = listOf(
            v4Input(byteArrayOf(0x06), listOf(singlePool(poolKey(USDC, WETH, 500, hooks), true, amount, BigInteger.ZERO, hookData))),
            v4Input(byteArrayOf(0x07), listOf(pathSwap(USDC, listOf(hop(WETH, 500, hooks, hookData)), amount, BigInteger.ZERO))),
        ).map { input ->
            val steps = assertNotNull(stepsOfV4(input))
            assertTrue(steps.described, steps.unshown.toString())
            steps.unshown.filter { it.startsWith("Hook data") }
        }

        assertEquals(listOf(emptyList(), emptyList()), hookRows(NO_HOOK, ByteArray(0)))
        assertEquals(listOf(listOf(HOOK_DATA_ROW), listOf(HOOK_DATA_ROW)), hookRows(NO_HOOK, data))
        assertEquals(listOf(listOf(HOOK_DATA_ROW), listOf(HOOK_DATA_ROW)), hookRows(OTHER, ByteArray(0)))
        assertEquals(listOf(listOf(HOOK_DATA_ROW), listOf(HOOK_DATA_ROW)), hookRows(OTHER, data))
    }

    /** #2305: each hop of a path is judged by its own hook, and each pool's tick spacing has its row, which says what the review shows. */
    @Test
    fun aPathHasATickSpacingRowPerPoolAndAHookDataRowOnlyForItsHookedPool() {
        val hops = listOf(hop(WETH, 500, NO_HOOK), hop(USDT, 500, OTHER))
        val steps = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x07), listOf(pathSwap(USDC, hops, BigInteger.valueOf(1_000_000), BigInteger.ZERO)))))

        assertEquals(
            listOf("First pool tick spacing $TICK_SPACING_REASON", "Second pool tick spacing $TICK_SPACING_REASON", HOOK_DATA_ROW),
            steps.unshown.filter { "tick spacing" in it || it.startsWith("Hook data") },
        )
        val single = assertNotNull(stepsOfV4(v4Input(byteArrayOf(0x06), listOf(singlePool(poolKey(USDC, WETH, 500), true, BigInteger.TEN, BigInteger.ZERO)))))
        assertEquals(listOf("Pool tick spacing $TICK_SPACING_REASON"), single.unshown.filter { "tick spacing" in it || it.startsWith("Hook data") })
    }
}
