package app.lensly.core.registry

import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

/**
 * The router ledger as the steps read it (FS-660 P3-2). A call that needs more distinct tokens in the router than the island's slots, or
 * sends more than 256 bits of native coin, is shown as the unreadable line. A call within both limits is shown as its steps.
 */
class RouterDescribeTest {
    private val universalRouter = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"
    private val executeSelector = "0x3593564c"
    private val executeSignature = "execute(bytes,bytes[],uint256)"
    private val executeParams = listOf(
        WhitelistParam("commands", "bytes"),
        WhitelistParam("inputs", "bytes[]"),
        WhitelistParam("deadline", "uint256"),
    )

    /** One exact-input Uniswap v3 swap of WETH to each of [outputs], which each keep their output in the router, and [value] of native coin. */
    private fun swapsKeptInTheRouter(outputs: List<String>, value: BigInteger = BigInteger.ZERO): ShownSteps {
        val commands = ByteArray(outputs.size) { V3_SWAP_EXACT_IN }
        val inputs = outputs.map { output -> v3ExactIn(path(WETH, output), ADDRESS_THIS) }
        return CallSteps.describe(
            STEP_REGISTRY,
            1,
            universalRouter,
            executeSelector,
            executeSignature,
            SIGNER,
            value,
            listOf(
                DecodedParam(executeParams[0], AbiValue.Dynamic(commands.toHex())),
                DecodedParam(executeParams[1], AbiValue.Items(inputs.map { AbiValue.Dynamic(it.toHex()) })),
                DecodedParam(executeParams[2], AbiValue.Word("00".repeat(ABI_WORD))),
            ),
            SIGNER,
        )
    }

    /** [count] distinct token addresses that are not the native coin or a router flag. */
    private fun tokens(count: Int): List<String> = (1..count).map { "0x" + "ab".repeat(19) + "%02x".format(it) }

    @Test
    fun aCallThatNeedsNineDistinctTokensInTheRouterIsShownAsUnreadable() {
        assertEquals(listOf(UNREADABLE_CALL), swapsKeptInTheRouter(tokens(9)).lines)
    }

    @Test
    fun aCallThatNeedsEightDistinctTokensInTheRouterIsShownAsItsSteps() {
        val steps = swapsKeptInTheRouter(tokens(8))

        assertTrue(steps.described)
        assertFalse(UNREADABLE_CALL in steps.lines)
    }

    @Test
    fun aNativeValueOfMoreThan256BitsIsShownAsUnreadable() {
        assertEquals(listOf(UNREADABLE_CALL), swapsKeptInTheRouter(tokens(1), BigInteger.ONE.shiftLeft(256)).lines)
    }

    @Test
    fun aNativeValueOf256BitsIsShownAsItsSteps() {
        val steps = swapsKeptInTheRouter(tokens(1), BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE))

        assertTrue(steps.described)
        assertFalse(UNREADABLE_CALL in steps.lines)
    }

    /** The steps of an `execute` call to the Universal Router of the commands and inputs of [parts], in order, signed by the signer. */
    private fun execute(parts: List<Pair<Byte, ByteArray>>): ShownSteps = CallSteps.describe(
        STEP_REGISTRY,
        1,
        universalRouter,
        executeSelector,
        executeSignature,
        SIGNER,
        BigInteger.ZERO,
        listOf(
            DecodedParam(executeParams[0], AbiValue.Dynamic(parts.map { it.first }.toByteArray().toHex())),
            DecodedParam(executeParams[1], AbiValue.Items(parts.map { AbiValue.Dynamic(it.second.toHex()) })),
            DecodedParam(executeParams[2], AbiValue.Word("00".repeat(ABI_WORD))),
        ),
        SIGNER,
    )

    /** A V3_SWAP_EXACT_IN of WETH to [token] that keeps its output in the router. */
    private fun keep(token: String): Pair<Byte, ByteArray> = V3_SWAP_EXACT_IN to v3ExactIn(path(WETH, token), ADDRESS_THIS)

    /** A TRANSFER of one base unit of [token] from the router to the signer: a part of what the router holds, not all of it. */
    private fun transferOne(token: String): Pair<Byte, ByteArray> =
        TRANSFER to abiAddressWord(token) + abiAddressWord(SIGNER) + abiWord(BigInteger.ONE)

    /** A SWEEP of all [token] the router holds to the signer. */
    private fun sweep(token: String): Pair<Byte, ByteArray> = SWEEP to abiAddressWord(token) + abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO)

    @Test
    fun aNinthTokenKeptAfterPartialSpendsIsStillUnreadable() {
        // Each token is kept, then partly transferred out: a part of each may still be in the router, so 9 need 9 slots.
        fun keptAndPartlySpent(count: Int) = execute(tokens(count).flatMap { listOf(keep(it), transferOne(it)) })

        assertTrue(keptAndPartlySpent(8).described)
        assertEquals(listOf(UNREADABLE_CALL), keptAndPartlySpent(9).lines)
    }

    @Test
    fun nineSwapsEachSweptBeforeTheNextAreShownAsSteps() {
        val steps = execute(tokens(9).flatMap { listOf(keep(it), sweep(it)) })

        assertTrue(steps.described)
        assertFalse(UNREADABLE_CALL in steps.lines)
    }

    @Test
    fun aNinthTokenIsUnreadableInSwapRouter02AndV4Too() {
        // SwapRouter02: a multicall of exact-input swaps of USDC that each keep their output in the router.
        fun swapRouter02(count: Int): ShownSteps {
            val items = tokens(count).map { token ->
                Numeric.hexStringToByteArray("0x04e45aaf") + abiAddressWord(USDC) + abiAddressWord(token) + abiWord(BigInteger.valueOf(500)) +
                    abiAddressWord(ADDRESS_THIS) + abiWord(BigInteger.TEN) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.ZERO)
            }
            return CallSteps.describe(
                STEP_REGISTRY,
                1,
                SWAP_ROUTER_02,
                "0xac9650d8",
                "multicall(bytes[])",
                SIGNER,
                BigInteger.ZERO,
                listOf(DecodedParam(WhitelistParam("data", "bytes[]"), AbiValue.Items(items.map { AbiValue.Dynamic(it.toHex()) }))),
            )
        }
        // v4: one V4_SWAP command of TAKE actions that each take one base unit of a currency to the router.
        fun v4(count: Int): ShownSteps {
            val takes = tokens(count).map { abiAddressWord(it) + abiAddressWord(ADDRESS_THIS) + abiWord(BigInteger.ONE) }
            return execute(listOf(V4_SWAP to v4Input(ByteArray(count) { V4_TAKE }, takes)))
        }

        assertTrue(swapRouter02(8).described)
        assertEquals(listOf(UNREADABLE_CALL), swapRouter02(9).lines)
        assertTrue(v4(8).described)
        assertEquals(listOf(UNREADABLE_CALL), v4(9).lines)
    }

    /**
     * A command Lensly does not read leaves the tokens the router may hold as they were before it: the SETTLE of all the router's first
     * token, read before a swap Lensly does not read (a dynamic-fee pool), does not take that token out, so a ninth token still overflows.
     */
    @Test
    fun anUnreadCommandLeavesTheHeldSetAsItWas() {
        val tokens = tokens(9)
        val settleAll = abiAddressWord(tokens[0]) + abiWord(CONTRACT_BALANCE) + abiWord(BigInteger.ZERO)
        // 0x800000 is the dynamic-fee flag: Lensly does not read the pool of this swap.
        val dynamicSwap = abiWord(BigInteger.valueOf(ABI_WORD.toLong())) + abiAddressWord(NATIVE_COIN) + abiAddressWord(USDC) +
            abiWord(BigInteger.valueOf(0x800000)) + abiWord(BigInteger.valueOf(60)) + abiAddressWord(NATIVE_COIN) + abiWord(BigInteger.ZERO) +
            abiWord(BigInteger.ONE) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.valueOf(9L * ABI_WORD)) + abiWord(BigInteger.ZERO)
        fun withSettle(vararg actions: Pair<Byte, ByteArray>) = execute(
            tokens.take(8).map { keep(it) } +
                (V4_SWAP to v4Input(actions.map { it.first }.toByteArray(), actions.map { it.second })) +
                keep(tokens[8]),
        )

        // Read, the settle takes the first token out, so the ninth fits.
        assertTrue(withSettle(V4_SETTLE to settleAll).described)
        // Not read, the command leaves the first token held, so the ninth needs a ninth slot.
        assertEquals(listOf(UNREADABLE_CALL), withSettle(V4_SETTLE to settleAll, V4_SWAP_EXACT_IN_SINGLE to dynamicSwap).lines)
    }

    /** The ABI encoding of [data] as a bytes value: its length, then its bytes padded to whole words. */
    private fun bytesOf(data: ByteArray): ByteArray =
        abiWord(BigInteger.valueOf(data.size.toLong())) + data + ByteArray((ABI_WORD - data.size % ABI_WORD) % ABI_WORD)

    /** The input of V4_SWAP: the ABI encoding of (bytes actions, bytes[] params). */
    private fun v4Input(actions: ByteArray, params: List<ByteArray>): ByteArray {
        val actionBytes = bytesOf(actions)
        var offset = (params.size * ABI_WORD).toLong()
        var heads = ByteArray(0)
        var tails = ByteArray(0)
        for (param in params.map { bytesOf(it) }) {
            heads += abiWord(BigInteger.valueOf(offset))
            tails += param
            offset += param.size
        }
        val array = abiWord(BigInteger.valueOf(params.size.toLong())) + heads + tails
        return abiWord(BigInteger.valueOf(2L * ABI_WORD)) + abiWord(BigInteger.valueOf(2L * ABI_WORD + actionBytes.size)) + actionBytes + array
    }

    /** The path of a Uniswap v3 swap: [from], the 500 fee tier, then [to]. */
    private fun path(from: String, to: String): ByteArray =
        Numeric.hexStringToByteArray(from) + byteArrayOf(0, 1, 0xf4.toByte()) + Numeric.hexStringToByteArray(to)

    /** The ABI encoding of an exact-input Uniswap v3 swap of [path] to [recipient], paid by the user, as a router command holds it. */
    private fun v3ExactIn(path: ByteArray, recipient: String): ByteArray {
        val amountIn = BigInteger.TEN.pow(18)
        val head = abiAddressWord(recipient) + abiWord(amountIn) + abiWord(BigInteger.ZERO) +
            abiWord(BigInteger.valueOf(5L * ABI_WORD)) + abiWord(BigInteger.ONE)
        val padded = path + ByteArray((ABI_WORD - path.size % ABI_WORD) % ABI_WORD)
        return head + abiWord(BigInteger.valueOf(path.size.toLong())) + padded
    }

    private companion object {
        /** The Universal Router command that makes an exact-input Uniswap v3 swap. */
        const val V3_SWAP_EXACT_IN: Byte = 0x00

        /** The Universal Router commands that sweep all of a token, transfer an amount of it, and run v4 actions. */
        const val SWEEP: Byte = 0x04
        const val TRANSFER: Byte = 0x05
        const val V4_SWAP: Byte = 0x10

        /** The v4 actions that swap through one pool, settle a debt and take a currency. */
        const val V4_SWAP_EXACT_IN_SINGLE: Byte = 0x06
        const val V4_SETTLE: Byte = 0x0b
        const val V4_TAKE: Byte = 0x0e

        /** SwapRouter02 on Ethereum mainnet. */
        const val SWAP_ROUTER_02 = "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45"

        /** ActionConstants.CONTRACT_BALANCE: a settle of all the router holds. */
        val CONTRACT_BALANCE: BigInteger = BigInteger.ONE.shiftLeft(255)
    }
}
