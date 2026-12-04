package app.lensly.core.registry

import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

/**
 * A payment that comes back to the router is not out of it (FS-660 M2, #660). WETH9 wraps the native coin it is paid and credits the
 * sender, and a fee can name the router itself. These tests check what Lensly shows. What the real routers do with calls of these shapes
 * is checked on mainnet bytecode by scripts/ci/router-oracle.py, with the amounts and tokens of router-oracle-cases.tsv.
 */
class RouterPaidBackTest {
    private val swapRouter = "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45"
    private val urV2 = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"
    private val flagRouter = "0x0000000000000000000000000000000000000002"
    private val multicall = "0xac9650d8"
    private val multicallParam = WhitelistParam("data", "bytes[]")
    private val executeParams = listOf(WhitelistParam("commands", "bytes"), WhitelistParam("inputs", "bytes[]"), WhitelistParam("deadline", "uint256"))

    private fun word(value: Long) = abiWord(BigInteger.valueOf(value))

    private fun item(selector: String, vararg args: ByteArray): ByteArray = Numeric.hexStringToByteArray(selector) + args.fold(ByteArray(0)) { a, b -> a + b }

    /** SwapRouter02 exactInputSingle of 93.6 USDT (or USDC) into [token], kept in the router, at least [minimum] out. */
    private fun swapInto(token: String, minimum: Long): ByteArray = item(
        "0x04e45aaf",
        abiAddressWord(if (token == USDT) USDC else USDT),
        abiAddressWord(token),
        word(100),
        abiAddressWord(flagRouter),
        word(93_600_000),
        word(minimum),
        word(0),
    )

    private fun multicallOf(vararg items: ByteArray): ShownSteps = assertNotNull(
        CallSteps.describe(
            STEP_REGISTRY, 1, swapRouter, multicall, "multicall(bytes[])", SIGNER, BigInteger.ZERO,
            listOf(DecodedParam(multicallParam, AbiValue.Items(items.map { AbiValue.Dynamic(it.toHex()) }))),
        ),
    )

    private fun execute(commands: ByteArray, inputs: List<ByteArray>, value: Long = 0): ShownSteps = assertNotNull(
        CallSteps.describe(
            STEP_REGISTRY, 1, urV2, "0x3593564c", "execute(bytes,bytes[],uint256)", SIGNER, BigInteger.valueOf(value),
            listOf(
                DecodedParam(executeParams[0], AbiValue.Dynamic(commands.toHex())),
                DecodedParam(executeParams[1], AbiValue.Items(inputs.map { AbiValue.Dynamic(it.toHex()) })),
                DecodedParam(executeParams[2], AbiValue.Word("00".repeat(ABI_WORD))),
            ),
            SIGNER,
        ),
    )

    private fun show(steps: ShownSteps) = "leaves=${steps.leavesInRouter} mayStay=${steps.mayStayInRouter} warnings=${steps.warnings} lines=${steps.lines}"

    private val other = "0x00000000000000000000000000000000000000aa"

    /** v3-periphery 80f26c86 PeripheryPaymentsWithFee.sol:50-52: the fee is transferred to the fee recipient, here the router itself. */
    @Test
    fun aSweepWithTheFeePaidToTheRouterKeepsTheFeeThere() {
        val sweepWithFee = item("0xe0e189a0", abiAddressWord(USDC), word(0), abiAddressWord(SIGNER), word(100), abiAddressWord(swapRouter))
        val steps = multicallOf(swapInto(USDC, 10_000), sweepWithFee)
        assertTrue(steps.leavesInRouter, show(steps))
    }

    @Test
    fun aSweepWithTheFeePaidToAnotherAccountLeavesNothing() {
        val sweepWithFee = item("0xe0e189a0", abiAddressWord(USDC), word(0), abiAddressWord(SIGNER), word(100), abiAddressWord(other))
        val steps = multicallOf(swapInto(USDC, 10_000), sweepWithFee)
        assertFalse(steps.leavesInRouter || steps.mayStayInRouter, show(steps))
    }

    /** PeripheryPaymentsWithFee.sol:29-32: the fee is paid in ETH; WETH9 wraps it for the router. */
    @Test
    fun anUnwrapWithTheFeePaidToWeth9GetsTheFeeBackAsWeth() {
        val unwrapWithFee = item("0x9b2c0a37", word(0), abiAddressWord(SIGNER), word(100), abiAddressWord(WETH))
        val steps = multicallOf(swapInto(WETH, 10_000), unwrapWithFee)
        assertTrue(steps.leavesInRouter, show(steps))
    }

    /** v3-periphery PeripheryPayments.sol:19-27: unwrapWETH9 with WETH9 as recipient returns all of it as WETH. */
    @Test
    fun anUnwrapPaidToWeth9GetsAllOfItBackAsWeth() {
        val steps = multicallOf(swapInto(WETH, 10_000), item("0x49404b7c", word(0), abiAddressWord(WETH)))
        assertTrue(steps.leavesInRouter, show(steps))
    }

    @Test
    fun anUnwrapPaidToTheSignerLeavesNothing() {
        val steps = multicallOf(swapInto(WETH, 10_000), item("0x49404b7c", word(0), abiAddressWord(SIGNER)))
        assertFalse(steps.leavesInRouter || steps.mayStayInRouter, show(steps))
    }

    /** universal-router b122a8d2 Payments.sol:90-101: UNWRAP_WETH sends the ETH to the recipient; WETH9 wraps it again for the router. */
    @Test
    fun aUniversalRouterUnwrapPaidToWeth9GetsAllOfItBackAsWeth() {
        val wrap = abiAddressWord(ADDRESS_THIS) + word(10)
        val steps = execute(byteArrayOf(0x0b, 0x0c), listOf(wrap, abiAddressWord(WETH) + word(0)), value = 10)
        assertTrue(steps.leavesInRouter, show(steps))
    }

    @Test
    fun aUniversalRouterUnwrapPaidToTheSignerLeavesNothing() {
        val wrap = abiAddressWord(ADDRESS_THIS) + word(10)
        val steps = execute(byteArrayOf(0x0b, 0x0c), listOf(wrap, abiAddressWord(SIGNER) + word(0)), value = 10)
        assertFalse(steps.leavesInRouter || steps.mayStayInRouter, show(steps))
    }

    /** Payments.sol:57-68: a SWEEP of the router's ETH to WETH9 leaves all of it in the router as WETH. */
    @Test
    fun aUniversalRouterSweepOfEthToWeth9LeavesItAsWeth() {
        val sweep = abiAddressWord(NATIVE_COIN) + abiAddressWord(WETH) + word(0)
        val steps = execute(byteArrayOf(0x04), listOf(sweep), value = 10)
        assertTrue(steps.leavesInRouter, show(steps))
    }

    /** The WETH that came back is taken out by a later sweep of WETH to the signer. */
    @Test
    fun aSweepOfTheWethThatCameBackLeavesNothing() {
        val toWeth9 = abiAddressWord(NATIVE_COIN) + abiAddressWord(WETH) + word(0)
        val wethOut = abiAddressWord(WETH) + abiAddressWord(SIGNER) + word(0)
        val steps = execute(byteArrayOf(0x04, 0x04), listOf(toWeth9, wethOut), value = 10)
        assertFalse(steps.leavesInRouter || steps.mayStayInRouter, show(steps))
    }

    /** Payments.sol:25-35: a TRANSFER of a stated amount of ETH to WETH9 comes back as WETH. */
    @Test
    fun aUniversalRouterTransferOfEthToWeth9LeavesItAsWeth() {
        val transfer = abiAddressWord(NATIVE_COIN) + abiAddressWord(WETH) + word(10)
        val steps = execute(byteArrayOf(0x05), listOf(transfer), value = 10)
        assertTrue(steps.leavesInRouter, show(steps))
    }

    /** Payments.sol:41-51: a PAY_PORTION of the router's ETH to WETH9 comes back as WETH, even after the rest is swept to the signer. */
    @Test
    fun aUniversalRouterPortionOfEthPaidToWeth9LeavesItAsWeth() {
        val portion = abiAddressWord(NATIVE_COIN) + abiAddressWord(WETH) + word(5_000)
        val sweepRest = abiAddressWord(NATIVE_COIN) + abiAddressWord(SIGNER) + word(0)
        val steps = execute(byteArrayOf(0x06, 0x04), listOf(portion, sweepRest), value = 10)
        assertTrue(steps.leavesInRouter, show(steps))
    }

    private fun bytesOf(data: ByteArray): ByteArray = word(data.size.toLong()) + data + ByteArray((ABI_WORD - data.size % ABI_WORD) % ABI_WORD)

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

    private fun v4Input(actions: ByteArray, params: List<ByteArray>): ByteArray {
        val actionBytes = bytesOf(actions)
        return word(2L * ABI_WORD) + word(2L * ABI_WORD + actionBytes.size) + actionBytes + dynamicArray(params.map { bytesOf(it) })
    }

    /**
     * Guard for the defect PR #2575 made (round 3, lane B, Critical 1): v4-periphery 4d85e047 V4Router.sol reverts an exact input below
     * its minimum, and a TAKE of the whole credit to the router keeps it there. A later transfer of less than the minimum leaves the rest.
     */
    @Test
    fun aTakeOfAnExactInputsCreditToTheRouterStaysAfterASmallerTransfer() {
        val key = abiAddressWord(NATIVE_COIN) + abiAddressWord(USDC) + word(500) + word(60) + abiAddressWord(NATIVE_COIN)
        val sellForFive = word(ABI_WORD.toLong()) + key + word(0) + word(10) + word(5) + word(9L * ABI_WORD) + bytesOf(ByteArray(0))
        val settleUsdc = abiAddressWord(USDC) + word(0) + word(1)
        val takeWhole = abiAddressWord(NATIVE_COIN) + abiAddressWord(ADDRESS_THIS) + word(0)
        val v4 = v4Input(byteArrayOf(0x06, 0x0b, 0x0e), listOf(sellForFive, settleUsdc, takeWhole))
        val transferThree = abiAddressWord(NATIVE_COIN) + abiAddressWord(SIGNER) + word(3)
        val steps = execute(byteArrayOf(0x10, 0x05), listOf(v4, transferThree))
        assertTrue(steps.leavesInRouter, show(steps))
    }
}
