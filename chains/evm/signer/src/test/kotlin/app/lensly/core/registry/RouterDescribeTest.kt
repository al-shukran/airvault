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
 * A router call Lensly does not read whole, or shows as the unreadable line, shows the leftover DANGER (#2590, #2600).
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

    /**
     * One exact-input Uniswap v3 swap of WETH to each of [outputs], which each keep their output in the router, and [value] of native coin.
     * With [unread], one more command follows that Lensly does not read: 0x07 on Universal Router V2, with 32 bytes of 0x01 as its input.
     */
    private fun swapsKeptInTheRouter(outputs: List<String>, value: BigInteger = BigInteger.ZERO, unread: Boolean = false): ShownSteps {
        val commands = ByteArray(outputs.size) { V3_SWAP_EXACT_IN } + if (unread) byteArrayOf(UNKNOWN_COMMAND) else byteArrayOf()
        val inputs = outputs.map { output -> v3ExactIn(path(WETH, output), ADDRESS_THIS) } + if (unread) listOf(ByteArray(ABI_WORD) { 1 }) else emptyList()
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
    fun anUnreadCommandAfterEightKeptTokensShowsTheStepsAndTheLeftoverDanger() {
        // The unread command takes no slot of the island's eight, so the call is still read (#2600).
        val steps = swapsKeptInTheRouter(tokens(8), unread = true)

        assertTrue(steps.described)
        assertEquals(listOf("command 0x07 in this router call"), steps.unreadCommands)
        assertTrue(steps.leavesInRouter)
        assertFalse(steps.mayStayInRouter)
    }

    @Test
    fun anUnreadCommandShowsTheLeftoverDangerWhateverTheReadCommandsKeep() {
        for (kept in listOf(0, 1, 7)) {
            val steps = swapsKeptInTheRouter(tokens(kept), unread = true)

            assertTrue(steps.described, "$kept kept")
            assertTrue(steps.leavesInRouter, "$kept kept")
            assertFalse(steps.mayStayInRouter, "$kept kept")
        }
    }

    @Test
    fun aRouterCallShownAsUnreadableShowsTheLeftoverDanger() {
        // More tokens than the island holds, with and without an unread command, and more native coin than 256 bits.
        for (steps in listOf(
            swapsKeptInTheRouter(tokens(9)),
            swapsKeptInTheRouter(tokens(9), unread = true),
            swapsKeptInTheRouter(tokens(1), BigInteger.ONE.shiftLeft(256)),
        )) {
            assertFalse(steps.described)
            assertEquals(listOf(UNREADABLE_CALL), steps.lines)
            assertTrue(steps.leavesInRouter)
            assertFalse(steps.mayStayInRouter)
        }
    }

    @Test
    fun aCallToARouterThatNoDescriberAnswersShowsTheLeftoverDangerAndTheSameCallToAnotherContractDoesNot() {
        val other = "0x" + "cd".repeat(20)
        fun shown(contract: String) = CallSteps.describe(STEP_REGISTRY, 1, contract, "0x12345678", "unknown()", SIGNER, BigInteger.ZERO, emptyList())

        for (router in listOf(universalRouter, "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45")) {
            assertEquals(listOf(UNREADABLE_CALL), shown(router).lines)
            assertTrue(shown(router).leavesInRouter, router)
            // The address is compared as the describers compare it: in lower case.
            assertTrue(shown(router.uppercase().replace("0X", "0x")).leavesInRouter, router)
        }
        assertEquals(listOf(UNREADABLE_CALL), shown(other).lines)
        assertFalse(shown(other).leavesInRouter)
    }

    @Test
    fun aRouterCallOnANetworkTheRegistryDoesNotHoldShowsTheLeftoverDanger() {
        val noNetworks = Registry(networks = emptyList(), tokens = emptyList())
        fun shown(contract: String) =
            CallSteps.describe(noNetworks, 1, contract, executeSelector, executeSignature, SIGNER, BigInteger.ZERO, emptyList())

        assertEquals(listOf(UNREADABLE_CALL), shown(universalRouter).lines)
        assertFalse(shown(universalRouter).described)
        assertTrue(shown(universalRouter).leavesInRouter)
        assertFalse(shown("0x" + "cd".repeat(20)).leavesInRouter)
    }

    @Test
    fun aStepLenslyDidNotReadIsHeldAsUnreadWithOrWithoutItsOwnCheck() {
        val values = StepLedger().register(List(2) { DecodedParam(executeParams[2], AbiValue.Word("00".repeat(ABI_WORD))) })
        fun steps(second: Step) = CallSteps(Step.Batch.each(values) { index, _ -> if (index == 0) line { text("Read") } else second })

        assertFalse(steps(line { text("Read too") }).holdsUnread)
        assertTrue(steps(line { unreadCommand("command 0x07 in this router call") }).holdsUnread)
        assertTrue(steps(Step.Unread(listOf("Not read"))).holdsUnread)
        assertTrue(CallSteps(Step.Unread(listOf("Not read"))).holdsUnread)
    }

    @Test
    fun aRouterCallWithEveryCommandReadKeepsTheIslandsAnswer() {
        // One swap kept in the router is the island's LEFTOVER; no commands and no ETH sent is clean.
        assertTrue(swapsKeptInTheRouter(tokens(1)).leavesInRouter)
        val nothing = swapsKeptInTheRouter(emptyList())
        assertTrue(nothing.described)
        assertFalse(nothing.leavesInRouter)
        assertFalse(nothing.mayStayInRouter)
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

        /** A command byte Universal Router V2 has no command for, so Lensly shows its input raw. */
        const val UNKNOWN_COMMAND: Byte = 0x07
    }
}
