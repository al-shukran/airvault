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
    }
}
