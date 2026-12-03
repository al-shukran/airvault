package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.CallDecode
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

private const val UR_V1_2 = "0x3fc91a3afd70395cd496c647d5a6cc9d4b2b7fad"
private const val UR_V2 = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"

/** Universal Router 2.1.1 and 2.1.2 (deploy-addresses/mainnet.json), which run the same router contracts: the 2.1.x dialect. */
private const val UR_2_1_1 = "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca"
private const val UR_2_1_2 = "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85"
private val UR_2_1 = listOf(UR_2_1_1, UR_2_1_2)
private const val EXECUTE = "0x3593564c"
private const val EXECUTE_SIGNATURE = "execute(bytes,bytes[],uint256)"

/** The arguments of `execute(bytes,bytes[],uint256)`, in the order the approved entry names them. */
private val EXECUTE_PARAMS = listOf(
    WhitelistParam("commands", "bytes"),
    WhitelistParam("inputs", "bytes[]"),
    WhitelistParam("deadline", "uint256"),
)

/** The steps of a real [calldata] sent to [contract] by [from], decoded as the sandbox decodes an approved call. */
private fun stepsOf(calldata: String, contract: String, from: String = SIGNER, value: BigInteger = BigInteger.ZERO): ShownSteps? {
    val decoded = (AbiDecoder.decode(Numeric.hexStringToByteArray(calldata), EXECUTE_PARAMS) as CallDecode.Ok).params
    return CallSteps.describe(STEP_REGISTRY, 1, contract, EXECUTE, EXECUTE_SIGNATURE, from, value, decoded)
}

/** Multicall3, and a lookalike of [SIGNER]: the same first and last four hex characters, so a shortened address reads as the signer. */
private const val MULTICALL3 = "0xca11bde05977b3631167028862be2a173976ca11"
private const val OTHER = "0x00000000000000000000000000000000000000aa"
private const val LOOKALIKE = "0x0bf9" + "00000000000000000000000000000000" + "777f"

/**
 * The steps of a call built from its [commands] and their [inputs], for the cases a real router call does not show. [caller] calls the
 * router, and [value] is the ETH sent with the call.
 */
private fun stepsOfParts(
    contract: String,
    commands: ByteArray,
    inputs: List<ByteArray>,
    caller: String = SIGNER,
    value: BigInteger = BigInteger.ZERO,
): ShownSteps? = CallSteps.describe(
    STEP_REGISTRY,
    1,
    contract,
    EXECUTE,
    EXECUTE_SIGNATURE,
    SIGNER,
    value,
    listOf(
        DecodedParam(EXECUTE_PARAMS[0], AbiValue.Dynamic(commands.toHex())),
        DecodedParam(EXECUTE_PARAMS[1], AbiValue.Items(inputs.map { AbiValue.Dynamic(it.toHex()) })),
        DecodedParam(EXECUTE_PARAMS[2], AbiValue.Word("00".repeat(ABI_WORD))),
    ),
    caller,
)

/** The ABI encoding of V3_SWAP_EXACT_IN with [path] to [recipient], which is the input a router command holds. */
private fun v3ExactInInput(
    path: ByteArray,
    recipient: String = NATIVE_COIN,
    payerIsUser: Boolean = true,
    amountIn: BigInteger = BigInteger.TEN.pow(18),
    limit: BigInteger = BigInteger.ZERO,
): ByteArray {
    val head = abiAddressWord(recipient) + abiWord(amountIn) + abiWord(limit) +
        abiWord(BigInteger.valueOf(5L * ABI_WORD)) + abiWord(if (payerIsUser) BigInteger.ONE else BigInteger.ZERO)
    val padded = path + ByteArray((ABI_WORD - path.size % ABI_WORD) % ABI_WORD)
    return head + abiWord(BigInteger.valueOf(path.size.toLong())) + padded
}

private const val FUZZ_ROUNDS = 3000

/** A WETH to USDC path through the 0.05% pool. */
private val WETH_TO_USDC = Numeric.hexStringToByteArray(WETH) + byteArrayOf(0, 1, 0xf4.toByte()) + Numeric.hexStringToByteArray(USDC)

private const val SWAP_WARNING = "This pays the swap output to "

/**
 * A least output of one base unit: a swap to the router with it keeps a positive amount there in every run, a sure leftover. With a least
 * output of 0 the output only may stay (#2571).
 */
private val SOME_OUT: BigInteger = BigInteger.ONE

/** ActionConstants.CONTRACT_BALANCE: an amount that means the whole balance the router holds. */
private val ALL_OF_BALANCE: BigInteger = BigInteger.ONE.shiftLeft(255)

/** A USDC to WETH path through the 0.05% pool. */
private val USDC_TO_WETH = Numeric.hexStringToByteArray(USDC) + byteArrayOf(0, 1, 0xf4.toByte()) + Numeric.hexStringToByteArray(WETH)

private const val DAI = "0x6b175474e89094c44da98b954eedeac495271d0f"

/** A WETH to USDC to DAI path through two 0.05% pools (#2405): USDC is the middle token, which the router keeps between the pools. */
private val WETH_TO_USDC_TO_DAI = WETH_TO_USDC + byteArrayOf(0, 1, 0xf4.toByte()) + Numeric.hexStringToByteArray(DAI)
private const val WRAP = 0x0b.toByte()
private const val V3_SWAP = 0x00.toByte()
private const val V3_SWAP_EXACT_OUT = 0x01.toByte()
private const val PERMIT2_TRANSFER_FROM = 0x02.toByte()
private const val SWEEP = 0x04.toByte()
private const val TRANSFER = 0x05.toByte()
private const val PAY_PORTION = 0x06.toByte()
private const val PAY_PORTION_FULL = 0x07.toByte()

/** The caution row of the payer flag of a v2 exact input of ALREADY_PAID, which makes no payment. */
private const val ALREADY_PAID_PAYER_ROW = "Payer flag of the Uniswap v2 swap not shown. No payment is made when the amount is already paid."
private const val UNWRAP = 0x0c.toByte()

/** One router command that pays a recipient, and the input that names [input]'s recipient. */
private data class RouterStep(val name: String, val command: Byte, val input: (String) -> ByteArray)

/** The input of WRAP_ETH to [recipient]. */
private fun wrapInput(recipient: String, amount: BigInteger = ONE_ETH): ByteArray = abiAddressWord(recipient) + abiWord(amount)

private val ONE_ETH: BigInteger = BigInteger.TEN.pow(18)
private const val PERMIT2_TRANSFER_FROM_BATCH = 0x0d.toByte()

/** The input of a command that takes (token, recipient, amount) of the native coin. */
private fun nativeInput(recipient: String, amount: BigInteger): ByteArray = abiAddressWord(NATIVE_COIN) + abiAddressWord(recipient) + abiWord(amount)

/** The input of PERMIT2_TRANSFER_FROM_BATCH for one detail: (from, to, amount, token). */
private fun permit2BatchInput(to: String, amount: BigInteger): ByteArray =
    abiWord(BigInteger.valueOf(ABI_WORD.toLong())) + abiWord(BigInteger.ONE) +
        abiAddressWord(SIGNER) + abiAddressWord(to) + abiWord(amount) + abiAddressWord(USDC)

/** The input of a command that takes (token, recipient, amount). */
private fun tokenInput(recipient: String, amount: BigInteger = BigInteger.TEN): ByteArray =
    abiAddressWord(USDC) + abiAddressWord(recipient) + abiWord(amount)

class UniversalRouterStepsTest {

    /**
     * #2571: a step that keeps an amount in the router that may be zero is a part that may stay, never a sure leftover: a V3 swap with no
     * minimum output, an UNWRAP_WETH of no minimum when the router holds no WETH, and a WRAP_ETH of all the router's ETH when it holds none.
     * With a positive minimum, or WETH or ETH the router surely holds, every run keeps a positive amount: it stays the must-tick danger.
     */
    @Test
    fun anAmountKeptInTheRouterThatMayBeZeroOnlyMayStay() {
        fun steps(commands: ByteArray, inputs: List<ByteArray>, value: BigInteger = BigInteger.ZERO) =
            assertNotNull(stepsOfParts(UR_V2, commands, inputs, value = value))
        fun assertMayStay(steps: ShownSteps) {
            assertFalse(steps.leavesInRouter, steps.lines.toString())
            assertTrue(steps.mayStayInRouter, steps.lines.toString())
        }
        val swapOut = { limit: BigInteger -> v3ExactInInput(USDC_TO_WETH, ADDRESS_THIS, limit = limit) }
        assertMayStay(steps(byteArrayOf(V3_SWAP), listOf(swapOut(BigInteger.ZERO))))
        assertTrue(steps(byteArrayOf(V3_SWAP), listOf(swapOut(BigInteger.ONE))).leavesInRouter)
        assertMayStay(steps(byteArrayOf(UNWRAP), listOf(wrapInput(ADDRESS_THIS, BigInteger.ZERO))))
        assertTrue(steps(byteArrayOf(UNWRAP), listOf(wrapInput(ADDRESS_THIS, BigInteger.ONE))).leavesInRouter)
        assertTrue(steps(byteArrayOf(V3_SWAP, UNWRAP), listOf(swapOut(BigInteger.ONE), wrapInput(ADDRESS_THIS, BigInteger.ZERO))).leavesInRouter)
        assertMayStay(steps(byteArrayOf(WRAP), listOf(wrapInput(ADDRESS_THIS, ALL_OF_BALANCE))))
        assertTrue(steps(byteArrayOf(WRAP), listOf(wrapInput(ADDRESS_THIS, ALL_OF_BALANCE)), value = ONE_ETH).leavesInRouter)
        // The ETH an unwrap of no minimum may keep is itself only a part that may stay, so a wrap of all of it keeps only such a part.
        assertMayStay(steps(byteArrayOf(UNWRAP, WRAP), listOf(wrapInput(ADDRESS_THIS, BigInteger.ZERO), wrapInput(ADDRESS_THIS, ALL_OF_BALANCE))))
        // 10 wei of WETH wrapped in the router, then unwrapped there with no minimum: the 10 wei surely stay, as ETH.
        val wrapTen = wrapInput(ADDRESS_THIS, BigInteger.TEN)
        assertTrue(steps(byteArrayOf(WRAP, UNWRAP), listOf(wrapTen, wrapInput(ADDRESS_THIS, BigInteger.ZERO)), value = BigInteger.TEN).leavesInRouter)
        // A v2 exact input to the router follows the same rule as a v3 one, and an exact output of a positive amount pays all of it.
        val v2Out = { limit: BigInteger -> v2Input(listOf(USDC, WETH), ADDRESS_THIS, BigInteger.TEN, limit = limit, payerIsUser = true) }
        assertMayStay(steps(byteArrayOf(0x08), listOf(v2Out(BigInteger.ZERO))))
        assertTrue(steps(byteArrayOf(0x08), listOf(v2Out(BigInteger.ONE))).leavesInRouter)
        assertTrue(steps(byteArrayOf(V3_SWAP_EXACT_OUT), listOf(v3ExactInInput(USDC_TO_WETH, ADDRESS_THIS, amountIn = BigInteger.TEN, limit = ONE_ETH))).leavesInRouter)
        // An output of no minimum into a token the router surely holds keeps that token surely held: 10 USDC moved in stay.
        assertTrue(steps(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP), listOf(tokenInput(ADDRESS_THIS), v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS))).leavesInRouter)
    }

    /**
     * #2571 (review): an output kept in the router is at least its amountOutMinimum, or the amount of an exact output, and an unwrap or a
     * wrap of all keeps at least what the router surely held, so a later spend of less leaves a sure leftover, the must-tick danger. A
     * spend of all of that least may take all of it, the caution.
     */
    @Test
    fun anOutputKeptInTheRouterKeepsAtLeastItsMinimumOrItsExactAmount() {
        fun steps(commands: ByteArray, inputs: List<ByteArray>, value: BigInteger = BigInteger.ZERO) =
            assertNotNull(stepsOfParts(UR_V2, commands, inputs, value = value))
        fun assertLeaves(steps: ShownSteps) = assertTrue(steps.leavesInRouter, steps.lines.toString())
        fun assertMayStay(steps: ShownSteps) {
            assertFalse(steps.leavesInRouter, steps.lines.toString())
            assertTrue(steps.mayStayInRouter, steps.lines.toString())
        }
        val five = BigInteger.valueOf(5)
        val ten = BigInteger.TEN
        val fifteen = BigInteger.valueOf(15)
        fun sendWeth(amount: BigInteger) = abiAddressWord(WETH) + abiAddressWord(SIGNER) + abiWord(amount)
        // A v3 exact output of 10 USDC to the router: a TRANSFER of 5 leaves 5, and one of 10 may leave none.
        val exactOut = v3ExactInInput(USDC_TO_WETH, ADDRESS_THIS, amountIn = ten, limit = ONE_ETH)
        assertLeaves(steps(byteArrayOf(V3_SWAP_EXACT_OUT, TRANSFER), listOf(exactOut, tokenInput(SIGNER, five))))
        assertMayStay(steps(byteArrayOf(V3_SWAP_EXACT_OUT, TRANSFER), listOf(exactOut, tokenInput(SIGNER, ten))))
        // A v2 exact input of minimum 15 WETH to the router: a TRANSFER of 10 leaves 5, and one of 15 may leave none.
        val exactIn = v2Input(listOf(USDC, WETH), ADDRESS_THIS, ten, limit = fifteen, payerIsUser = true)
        assertLeaves(steps(byteArrayOf(0x08, TRANSFER), listOf(exactIn, sendWeth(ten))))
        assertMayStay(steps(byteArrayOf(0x08, TRANSFER), listOf(exactIn, sendWeth(fifteen))))
        // 10 wei wrapped, then unwrapped in the router with no minimum: 10 wei of ETH, of which a TRANSFER of 5 leaves 5.
        val wrapTen = wrapInput(ADDRESS_THIS, ten)
        val unwrapAll = wrapInput(ADDRESS_THIS, BigInteger.ZERO)
        assertLeaves(steps(byteArrayOf(WRAP, UNWRAP, TRANSFER), listOf(wrapTen, unwrapAll, nativeInput(SIGNER, five)), value = ten))
        assertMayStay(steps(byteArrayOf(WRAP, UNWRAP, TRANSFER), listOf(wrapTen, unwrapAll, nativeInput(SIGNER, ten)), value = ten))
        // 10 wei sent and all of it wrapped in the router: 10 wei of WETH, of which a TRANSFER of 5 leaves 5.
        val wrapAll = wrapInput(ADDRESS_THIS, ALL_OF_BALANCE)
        assertLeaves(steps(byteArrayOf(WRAP, TRANSFER), listOf(wrapAll, sendWeth(five)), value = ten))
        assertMayStay(steps(byteArrayOf(WRAP, TRANSFER), listOf(wrapAll, sendWeth(ten)), value = ten))
    }

    /**
     * #2571: a WRAP_ETH or a TRANSFER of 0 ETH takes nothing, so ETH the router surely holds, here unwrapped from the output of a swap kept
     * there, surely stays: the must-tick danger, not the caution.
     */
    @Test
    fun aStepOfNoEthKeepsTheEthTheRouterSurelyHolds() {
        val held = listOf(v3ExactInInput(USDC_TO_WETH, ADDRESS_THIS, limit = BigInteger.ONE), wrapInput(ADDRESS_THIS, BigInteger.ZERO))
        listOf(WRAP to wrapInput(SIGNER, BigInteger.ZERO), TRANSFER to nativeInput(SIGNER, BigInteger.ZERO)).forEach { (command, input) ->
            val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP, UNWRAP, command), held + listOf(input)))
            assertTrue(steps.leavesInRouter, steps.lines.toString())
            assertFalse(steps.mayStayInRouter, steps.lines.toString())
        }
    }

    /**
     * #2571: a V3 or V2 exact output the router pays spends at most its amountInMaximum of the router's input token. Of 10 wei of WETH the
     * router holds, a maximum of 10 may spend all, a caution; a maximum of 4 surely leaves 6, the must-tick danger.
     */
    @Test
    fun anExactOutputTheRouterPaysSpendsUpToItsMaximum() {
        val ten = BigInteger.TEN
        val wrapTen = wrapInput(ADDRESS_THIS, ten)
        fun v3(maximum: Long) = v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false, amountIn = BigInteger.ONE, limit = BigInteger.valueOf(maximum))
        fun v2(maximum: Long) = v2Input(listOf(WETH, USDC), SIGNER, BigInteger.ONE, limit = BigInteger.valueOf(maximum), payerIsUser = false)
        listOf(V3_SWAP_EXACT_OUT to ::v3, 0x09.toByte() to ::v2).forEach { (command, input) ->
            val all = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(WRAP, command), listOf(wrapTen, input(10)), value = ten))
            assertFalse(all.leavesInRouter, all.lines.toString())
            assertTrue(all.mayStayInRouter, all.lines.toString())
            val part = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(WRAP, command), listOf(wrapTen, input(4)), value = ten))
            assertTrue(part.leavesInRouter, part.lines.toString())
            // A maximum above what the router holds may spend all of it.
            val above = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(WRAP, command), listOf(wrapTen, input(20)), value = ten))
            assertFalse(above.leavesInRouter, above.lines.toString())
            assertTrue(above.mayStayInRouter, above.lines.toString())
        }
        // The user pays this exact output, so the 10 wei of WETH the router holds surely stay.
        val userPays = v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = true, amountIn = BigInteger.ONE, limit = BigInteger.valueOf(4))
        assertTrue(assertNotNull(stepsOfParts(UR_V2, byteArrayOf(WRAP, V3_SWAP_EXACT_OUT), listOf(wrapTen, userPays), value = ten)).leavesInRouter)
        // WETH the router holds that is not known, an earlier output, may all be spent by an exact output the router pays.
        val wethOut = v3ExactInInput(USDC_TO_WETH, ADDRESS_THIS, limit = SOME_OUT)
        val routerPays = v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false, amountIn = BigInteger.ONE, limit = BigInteger.valueOf(4))
        val spent = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP, V3_SWAP_EXACT_OUT), listOf(wethOut, routerPays)))
        assertFalse(spent.leavesInRouter, spent.lines.toString())
        assertTrue(spent.mayStayInRouter, spent.lines.toString())
    }

    @Test
    fun aMultiStepSwapWithAPermitIsReadStepByStepAndAnUnlimitedApprovalWarns() {
        // Transaction 0x3bb82bad, on Universal Router V1.2: Permit2 permit of USDC, V3 swap of 10,000 USDC to WETH, unwrap.
        val steps = assertNotNull(stepsOf(StepVectors.UR_MULTI_STEP, UR_V1_2))

        assertEquals(
            listOf(
                "Approve the Universal Router to spend USDC amount unlimited until 2026-11-29 00:27:41 UTC",
                "Swap up to 10,000 USDC for ≥ 4.491011881166149117 WETH via Uniswap v3: USDC → WETH (0.05%), paid by you, kept in the router",
                "Unwrap all WETH the router holds → ETH for you (at least 4.491011881166149117 WETH)",
            ),
            steps.lines,
        )
        assertEquals(
            listOf("Unlimited approval: the Universal Router can spend all of your USDC until 2026-11-29 00:27:41 UTC"),
            steps.warnings,
        )
    }

    @Test
    fun aV2SwapOfAnUnregisteredTokenShowsItsRawAmountAndItsAddress() {
        // Transaction 0x0b4a73b4, on Universal Router V1.2: V2 swap of AGI to WETH, then unwrap. AGI is not registered.
        val steps = assertNotNull(stepsOf(StepVectors.UR_V2_SWAP, UR_V1_2, from = "0x7095688dbbe3dd2649cc4ddd77d5be84e97d4c54"))

        assertEquals(
            listOf(
                "Swap exactly 110000000000000000000000 base units of 0xBF01 c3eF 1Bc3 6828 8067 d4AC 49bA 9b14 7DE3 a461 for ≥ 0.007797477281397367 WETH via Uniswap v2, " +
                    "paid by you, kept in the router",
                "Unwrap all WETH the router holds → ETH for you (at least 0.007797477281397367 WETH)",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aWrapSwapAndSweepNameTheRouterAndTheSigner() {
        // Transaction 0xdc758387, on Universal Router V1.2: wrap ETH, V2 swap of WETH to EFUN paid by the router, sweep EFUN.
        val steps = assertNotNull(stepsOf(StepVectors.UR_WRAP_V2_SWEEP, UR_V1_2, from = "0x1753603034a750ec6c42565ce4c6ae88d8bcd706"))

        assertEquals(
            listOf(
                "Wrap 0.008456 ETH → WETH in the router",
                "Swap exactly 0.008456 WETH for ≥ 79728190054265695 base units of 0xbe7f 040C aeDE 88af 6d1A 418c 04aF 1EF4 d2a7 a938 via Uniswap v2, kept in the router",
                "Sweep all 0xbe7f 040C aeDE 88af 6d1A 418c 04aF 1EF4 d2a7 a938 held by the router to you (at least 79728190054265695 base units of 0xbe7f 040C aeDE 88af 6d1A 418c 04aF 1EF4 d2a7 a938)",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aV4SwapReadsEachActionAsAStep() {
        // Transaction 0x5ea7fc9a, on Universal Router V2 (block 26425582): Permit2 permit for the router, then the v4 swap at command 0x10,
        // which is one swap, one settle and one take.
        val steps = assertNotNull(stepsOf(StepVectors.UR_V2_V4, UR_V2))

        assertEquals(
            listOf(
                "Approve the Universal Router to spend 0xc8Fb 80fC c03f 699C 70ff 0CC0 8C09 1062 8888 8888 amount 7756377918158211619 base units until 2026-11-16 05:46:59 UTC",
                "Swap up to 7756377918158211619 base units of 0xc8Fb 80fC c03f 699C 70ff 0CC0 8C09 1062 8888 8888 for ≥ 0.000736805214329485 ETH via Uniswap v4 (0%)",
                "Pay all 0xc8Fb 80fC c03f 699C 70ff 0CC0 8C09 1062 8888 8888 the router owes from you to Uniswap v4 (at most 7756377918158211619 base units of 0xc8Fb 80fC c03f 699C 70ff 0CC0 8C09 1062 8888 8888)",
                "Take all ETH owed to the router from Uniswap v4 to you, the sender",
            ),
            steps.lines,
        )
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun commandTenIsAV4SwapOnV2ButMarketplaceOnV1_2AndWarnsThere() {
        // The same calldata, read as if it went to V1.2, where command 0x10 is a marketplace command Lensly does not read.
        val steps = assertNotNull(stepsOf(StepVectors.UR_V2_V4, UR_V1_2))

        assertEquals(
            "Approve 0x66a9 893c C07D 91D9 5644 AEDD 05D0 3f95 e1dB A8Af to spend 0xc8Fb 80fC c03f 699C 70ff 0CC0 8C09 1062 8888 8888 amount 7756377918158211619 base units until 2026-11-16 05:46:59 UTC",
            steps.lines[0],
        )
        assertTrue(steps.lines[1].startsWith("Unknown command 0x10: raw input 0x"), steps.lines[1])
        assertEquals(emptyList(), steps.warnings)
        assertEquals(listOf("command 0x10 in this router call"), steps.unreadCommands)
        assertEquals(
            "Lensly cannot read command 0x10 in this router call. Its raw input is under Details.",
            UniversalRouterSteps.unreadCommandWarning("command 0x10 in this router call"),
        )
    }

    @Test
    fun anUnknownCommandIsShownWithItsRawInputAndWarns() {
        val steps = assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(0x07), listOf(byteArrayOf(0x11, 0x22))))

        assertEquals(listOf("Unknown command 0x07: raw input 0x1122"), steps.lines)
        assertEquals(emptyList(), steps.warnings)
        assertEquals(listOf("command 0x07 in this router call"), steps.unreadCommands)
        assertEquals(
            "Lensly cannot read command 0x07 in this router call. Its raw input is under Details.",
            UniversalRouterSteps.unreadCommandWarning("command 0x07 in this router call"),
        )
    }

    @Test
    fun theAllowRevertFlagGetsNoNoteOnACommandThatRevertsTheBatchItself() {
        // 0x85 is TRANSFER (0x05) and 0x90 is V4_SWAP, each with the allow-revert flag. Both revert the batch on failure whatever the
        // flag, so neither gets a note. ETHG is unregistered, so its amount is raw.
        val transfer = abiAddressWord(ETHG) + abiAddressWord(SIGNER) + abiWord(BigInteger.valueOf(7L))

        val steps = assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(0x85.toByte()), listOf(transfer)))
        val v4 = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x90.toByte()), listOf(ByteArray(0))))

        assertEquals(listOf("Transfer 7 base units of 0x3fC2 9836 E84E 471a 053D 2D9E 8049 4A86 7D67 0EAD from the router to you"), steps.lines)
        // An empty v4 input does not decode, so the command is shown raw with a warning, and it gets no allow-revert note.
        assertEquals(listOf("Command 0x10 could not be read: raw input 0x"), v4.lines)
        assertEquals(listOf("Lensly cannot read the input of command 0x10. Its raw input is under Details."), v4.warnings)
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun theAllowRevertFlagIsSaidOnABalanceCheckOnBothDialects() {
        // 0x8e is BALANCE_CHECK_ERC20 with the allow-revert flag. A short balance returns success=false, so the batch goes on.
        val input = abiAddressWord(SIGNER) + abiAddressWord(ETHG) + abiWord(BigInteger.valueOf(7L))

        listOf(UR_V1_2, UR_V2).forEach { contract ->
            val steps = assertNotNull(stepsOfParts(contract, byteArrayOf(0x8e.toByte()), listOf(input)))

            assertEquals(
                listOf("Require you to hold at least 7 base units of 0x3fC2 9836 E84E 471a 053D 2D9E 8049 4A86 7D67 0EAD (if it fails, the rest of the batch still runs)"),
                steps.lines,
            )
        }
    }

    @Test
    fun theAllowRevertFlagIsSaidOnAPermitOnlyWhereItIsACallToPermit2() {
        // 0x8a is PERMIT2_PERMIT with the allow-revert flag. V2 calls Permit2 with `.call`, so a failed permit returns success=false.
        // V1.2 calls Permit2 directly, so the permit reverts the batch and gets no note.
        val input = abiAddressWord(USDC) + abiWord(BigInteger.TEN.pow(6)) + abiWord(BigInteger.valueOf(1_800_000_000L)) +
            abiWord(BigInteger.ZERO) + abiAddressWord(UR_V2) + abiWord(BigInteger.ZERO) +
            abiWord(BigInteger.valueOf(7L * ABI_WORD)) + abiWord(BigInteger.ZERO)

        val v2 = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x8a.toByte()), listOf(input))).lines.single()
        val v1 = assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(0x8a.toByte()), listOf(input))).lines.single()

        assertTrue(v2.endsWith("(if it fails, the rest of the batch still runs)"), v2)
        assertFalse(v1.contains("if it fails"), v1)
    }

    @Test
    fun theAllowRevertFlagIsSaidOnEveryApprovalOfABatchPermit() {
        // 0x83 is PERMIT2_PERMIT_BATCH with the allow-revert flag: ((details[], spender, sigDeadline), signature) with two details.
        val detail = { amount: Long, nonce: Long ->
            abiAddressWord(USDC) + abiWord(BigInteger.valueOf(amount)) + abiWord(BigInteger.valueOf(1_800_000_000L)) + abiWord(BigInteger.valueOf(nonce))
        }
        val input = abiWord(BigInteger.valueOf(2L * ABI_WORD)) + abiWord(BigInteger.valueOf(14L * ABI_WORD)) +
            abiWord(BigInteger.valueOf(3L * ABI_WORD)) + abiAddressWord(UR_V2) + abiWord(BigInteger.ZERO) +
            abiWord(BigInteger.TWO) + detail(1_000_000, 0) + detail(2_000_000, 1) + abiWord(BigInteger.ZERO)

        val noted = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x83.toByte()), listOf(input))).lines
        val plain = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x03), listOf(input))).lines

        assertEquals(2, plain.size, plain.toString())
        assertEquals(plain.map { "$it (if it fails, the rest of the batch still runs)" }, noted)
    }

    @Test
    fun aCommandLenslyDoesNotReadGetsNoNote() {
        // 0x91 is command 0x11, V3_POSITION_MANAGER_PERMIT, which Lensly does not read yet. Its step says nothing about the flag.
        val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x91.toByte()), listOf(byteArrayOf(0x11, 0x22))))

        assertEquals(listOf("Unknown command 0x11: raw input 0x1122"), steps.lines)
    }

    @Test
    fun aCountMismatchWarnsAndShowsNoSteps() {
        val steps = assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(0x00, 0x04), listOf(ByteArray(0))))

        assertEquals(emptyList(), steps.lines)
        assertEquals(listOf("The router call has 2 commands and 1 inputs, so the router would revert"), steps.warnings)
    }

    @Test
    fun anEmptyBatchSaysItDoesNothing() {
        val steps = assertNotNull(stepsOfParts(UR_V1_2, ByteArray(0), emptyList()))

        assertEquals(listOf("No commands: the router does nothing"), steps.lines)
        assertEquals(emptyList(), steps.warnings)
    }

    @Test
    fun aSwapInsideABatchPaysTheBatchContractWhenItsRecipientIsTheMessageSenderFlag() {
        // Multicall3 calls the router, so the router's message sender is Multicall3: WRAP_ETH to the router, then a swap of all of it
        // to the flag 0x...01 leaves the output with Multicall3.
        val commands = byteArrayOf(WRAP, V3_SWAP)
        val inputs = listOf(wrapInput(ADDRESS_THIS), v3ExactInInput(WETH_TO_USDC, MSG_SENDER, payerIsUser = false))

        val viaBatch = assertNotNull(stepsOfParts(UR_V2, commands, inputs, caller = MULTICALL3))
        val direct = assertNotNull(stepsOfParts(UR_V2, commands, inputs))

        assertEquals(
            listOf(
                "Wrap 1 ETH → WETH in the router",
                "Swap up to 1 WETH for ≥ 0 USDC via Uniswap v3: WETH → USDC (0.05%), sent to Multicall3",
            ),
            viaBatch.lines,
        )
        assertEquals(listOf("This pays the swap output to 0xcA11 bde0 … 3976 CA11, not you"), viaBatch.warnings)
        assertEquals(listOf(MULTICALL3), viaBatch.addresses)
        // The same call from the signer pays the signer: no note, no warning.
        assertEquals(listOf("Wrap 1 ETH → WETH in the router", "Swap up to 1 WETH for ≥ 0 USDC via Uniswap v3: WETH → USDC (0.05%)"), direct.lines)
        assertEquals(emptyList(), direct.warnings)
        assertEquals(emptyList(), direct.addresses)
    }

    @Test
    fun aBatchReadsEveryOtherMessageSenderWordingAsTheBatchContract() {
        val permit = assertNotNull(
            stepsOfParts(UR_V2, byteArrayOf(PERMIT2_TRANSFER_FROM), listOf(tokenInput(MSG_SENDER, BigInteger.valueOf(10_000_000_000))), MULTICALL3),
        )
        assertEquals(listOf("Transfer 10,000 USDC from Multicall3 to Multicall3 via Permit2"), permit.lines)
        assertEquals(listOf(MULTICALL3), permit.addresses)

        val wrap = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(WRAP), listOf(wrapInput(MSG_SENDER)), MULTICALL3))
        assertEquals(listOf("Wrap 1 ETH → WETH for Multicall3"), wrap.lines)
        assertEquals(listOf("This wraps ETH for 0xcA11 bde0 … 3976 CA11, not you"), wrap.warnings)

        val unwrap = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(UNWRAP), listOf(abiAddressWord(MSG_SENDER) + abiWord(BigInteger.ZERO)), MULTICALL3))
        assertEquals(listOf("Unwrap all WETH the router holds → ETH for Multicall3"), unwrap.lines)
        assertEquals(1, unwrap.warnings.size)

        val payerIsUser = assertNotNull(
            stepsOfParts(UR_V2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS)), MULTICALL3),
        )
        assertTrue(payerIsUser.lines.single().endsWith(", paid by Multicall3, kept in the router"), payerIsUser.lines.single())
        assertEquals(emptyList(), payerIsUser.warnings)
    }

    @Test
    fun aSwapToALookalikeOfTheSignerWarnsAndNamesTheFullAddress() {
        val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, LOOKALIKE))))

        assertEquals(listOf(SWAP_WARNING + shortAddress(LOOKALIKE) + ", not you"), steps.warnings)
        assertEquals(listOf(LOOKALIKE), steps.addresses)
        assertTrue(steps.lines.single().endsWith(", sent to ${fullAddress(LOOKALIKE)}"), steps.lines.single())
        assertAddressesInGroupsOfFour(steps)
    }

    @Test
    fun everyRouterStepThatPaysAnotherAddressWarnsAndEveryOneThatPaysTheSignerOrTheRouterDoesNot() {
        val steps = listOf(
            RouterStep("permit2 transfer", PERMIT2_TRANSFER_FROM) { tokenInput(it) },
            RouterStep("sweep", SWEEP) { tokenInput(it) },
            RouterStep("transfer", TRANSFER) { tokenInput(it) },
            RouterStep("pay portion", PAY_PORTION) { tokenInput(it, BigInteger.valueOf(50)) },
            RouterStep("v3 swap", V3_SWAP) { v3ExactInInput(WETH_TO_USDC, it) },
            RouterStep("wrap", WRAP) { wrapInput(it) },
            RouterStep("unwrap", UNWRAP) { abiAddressWord(it) + abiWord(BigInteger.ZERO) },
        )
        steps.forEach { (name, command, input) ->
            fun of(recipient: String) = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(command), listOf(input(recipient))), name)

            listOf(OTHER, LOOKALIKE).forEach { other ->
                val paid = of(other)
                assertEquals(1, paid.warnings.size, "$name to $other")
                assertTrue(paid.warnings.single().endsWith("${shortAddress(other)}, not you"), paid.warnings.single())
                assertEquals(listOf(other), paid.addresses, name)
            }
            listOf(SIGNER, MSG_SENDER, ADDRESS_THIS).forEach { own ->
                assertEquals(emptyList(), of(own).warnings, "$name to $own")
                assertEquals(emptyList(), of(own).addresses, "$name to $own")
            }
        }
    }

    @Test
    fun aV3PathThatIsNotWholePoolsIsNotReadAndWarns() {
        // A token, a fee, and a token of 19 bytes: 42 bytes, which is not a whole number of pools.
        val path = Numeric.hexStringToByteArray(USDC) + byteArrayOf(0, 0, 5) + Numeric.hexStringToByteArray(WETH).copyOf(19)
        val steps = assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(0x00), listOf(v3ExactInInput(path))))

        assertTrue(steps.lines.single().startsWith("Command 0x00 could not be read: raw input 0x"), steps.lines.single())
        assertEquals(listOf("Lensly cannot read the input of command 0x00. Its raw input is under Details."), steps.warnings)
    }

    @Test
    fun aV2PathWithOneTokenIsNotReadAndWarns() {
        // V2_SWAP_EXACT_IN whose path is a single address, which the router reverts on.
        val input = abiWord(BigInteger.ZERO) + abiWord(BigInteger.TEN) + abiWord(BigInteger.ZERO) +
            abiWord(BigInteger.valueOf(5L * ABI_WORD)) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.ONE) + abiWord(BigInteger.ONE)

        val steps = assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(0x08), listOf(input)))

        assertTrue(steps.lines.single().startsWith("Command 0x08 could not be read: raw input 0x"), steps.lines.single())
        assertEquals(1, steps.warnings.size)
    }

    @Test
    fun aCallThatIsNotAnApprovedRouterExecuteIsShownAsUnreadable() {
        val empty = emptyList<DecodedParam>()
        assertEquals(listOf(UNREADABLE_CALL), CallSteps.describe(STEP_REGISTRY, 1, "0x1111111111111111111111111111111111111111", EXECUTE, EXECUTE_SIGNATURE, SIGNER, BigInteger.ZERO, empty).lines)
        assertEquals(listOf(UNREADABLE_CALL), CallSteps.describe(STEP_REGISTRY, 1, UR_V1_2, "0x24856bc3", "execute(bytes,bytes[])", SIGNER, BigInteger.ZERO, empty).lines)
        assertEquals(listOf(UNREADABLE_CALL), CallSteps.describe(STEP_REGISTRY, 56, UR_V1_2, EXECUTE, EXECUTE_SIGNATURE, SIGNER, BigInteger.ZERO, empty).lines)
    }

    @Test
    fun randomCommandsAndInputsNeverThrowAndAnUnreadStepAlwaysWarns() {
        val random = Random(20261116)
        repeat(FUZZ_ROUNDS) {
            val count = random.nextInt(0, 12)
            val commands = ByteArray(count) { random.nextInt(0, 256).toByte() }
            val inputs = List(count) { ByteArray(random.nextInt(0, 400)) { random.nextInt(0, 256).toByte() } }
            val contract = (listOf(UR_V1_2, UR_V2) + UR_2_1).random(random)

            val steps = assertNotNull(stepsOfParts(contract, commands, inputs))

            val unread = steps.lines.any { it.startsWith("Unknown command") || it.contains("could not be read") }
            if (unread) assertTrue(steps.warnings.isNotEmpty() || steps.unreadCommands.isNotEmpty(), steps.lines.toString())
            assertTrue(steps.lines.isNotEmpty() || steps.warnings.isNotEmpty())
        }
    }

    @Test
    fun everyValueTheStepsLeaveUnshownHasOneCautionRow() {
        // The permit's nonce, signature deadline and signature, then the router deadline: four. The V4 swap adds its tick spacing; its pool
        // has no hook and its hook data is empty, so the hook data has no row (#2305).
        val fixtures = listOf(Triple(StepVectors.UR_MULTI_STEP, UR_V1_2, 4), Triple(StepVectors.UR_V2_V4, UR_V2, 5))
        fixtures.forEach { (calldata, contract, expected) ->
            val ledger = StepLedger()
            val decoded = (AbiDecoder.decode(Numeric.hexStringToByteArray(calldata), EXECUTE_PARAMS) as CallDecode.Ok).params
            val call = StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), contract, SIGNER, BigInteger.ZERO, decoded, ledger = ledger)

            assertNotNull(UniversalRouterSteps.describe(call, EXECUTE, EXECUTE_SIGNATURE))
            assertEquals(expected, ledger.exemptCount())
            assertEquals(ledger.exemptCount(), ledger.unshownRows().size)
        }
    }

    /** Whether the router still holds tokens after a call made of [commands] and their [inputs], as a swap of WETH to USDC leaves them. */
    private fun leaves(commands: ByteArray, inputs: List<ByteArray>): Boolean =
        assertNotNull(stepsOfParts(UR_V2, commands, inputs)).leavesInRouter

    /** Whether nothing is surely left in the router after [commands] on [inputs], called with [value] ETH, but part of a swap may stay. */
    private fun mayStay(commands: ByteArray, inputs: List<ByteArray>, value: BigInteger = BigInteger.ZERO): Boolean =
        assertNotNull(stepsOfParts(UR_V2, commands, inputs, value = value)).mayStayInRouter

    @Test
    fun aSwapToTheRouterWithNothingToTakeItOutLeavesItsOutputThere() {
        assertTrue(leaves(byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS, limit = SOME_OUT))))
        // A swap to the signer, or to the message sender flag, leaves nothing.
        assertFalse(leaves(byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, SIGNER))))
        assertFalse(leaves(byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, MSG_SENDER))))
    }

    @Test
    fun aSweepOrAnUnwrapToTheSignerTakesTheSwapOutputOutOfTheRouter() {
        val swap = v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS, limit = SOME_OUT)
        fun afterSweep(recipient: String, token: String = USDC) =
            leaves(byteArrayOf(V3_SWAP, SWEEP), listOf(swap, abiAddressWord(token) + abiAddressWord(recipient) + abiWord(BigInteger.ZERO)))

        assertFalse(afterSweep(SIGNER))
        assertFalse(afterSweep(MSG_SENDER))
        // A sweep to the router moves nothing, and a sweep of another token leaves this one.
        assertTrue(afterSweep(ADDRESS_THIS))
        assertTrue(afterSweep(SIGNER, token = WETH))
        val unwrapped = leaves(
            byteArrayOf(V3_SWAP, UNWRAP),
            listOf(v3ExactInInput(USDC_TO_WETH, ADDRESS_THIS, limit = SOME_OUT), abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO)),
        )
        assertFalse(unwrapped)
        // The unwrapped coin stays in the router when the unwrap pays the router.
        assertTrue(
            leaves(
                byteArrayOf(V3_SWAP, UNWRAP),
                listOf(v3ExactInInput(USDC_TO_WETH, ADDRESS_THIS, limit = SOME_OUT), abiAddressWord(ADDRESS_THIS) + abiWord(BigInteger.ZERO)),
            ),
        )
    }

    @Test
    fun aTransferOrPortionTakesTheOutputOutOnlyWhenItTakesAllOfIt() {
        val swap = v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS, limit = SOME_OUT)
        fun after(command: Byte, amount: BigInteger) = leaves(byteArrayOf(V3_SWAP, command), listOf(swap, tokenInput(SIGNER, amount)))

        assertFalse(after(TRANSFER, ALL_OF_BALANCE))
        // The swap's output is not known, so a transfer of an amount may take all of it: a part may stay, and none surely does (#2571).
        assertFalse(after(TRANSFER, BigInteger.TEN))
        assertTrue(mayStay(byteArrayOf(V3_SWAP, TRANSFER), listOf(swap, tokenInput(SIGNER, BigInteger.TEN))))
        assertFalse(after(PAY_PORTION, BigInteger.valueOf(10_000)))
        assertTrue(after(PAY_PORTION, BigInteger.valueOf(50)))
        // A portion, then a sweep of the rest, leaves nothing.
        assertFalse(
            leaves(
                byteArrayOf(V3_SWAP, PAY_PORTION, SWEEP),
                listOf(swap, tokenInput(OTHER, BigInteger.valueOf(50)), tokenInput(SIGNER, BigInteger.ZERO)),
            ),
        )
    }

    /** Payments.payPortion differs between the two deployments (V1.2 also reverts on 0 bips), and both pay all the router holds for 10,000 bips. */
    @Test
    fun aWholePortionTakesTheOutputOutOnBothDeployments() {
        val swap = v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS, limit = SOME_OUT)
        listOf(UR_V1_2, UR_V2).forEach { contract ->
            fun after(bips: Long) =
                assertNotNull(stepsOfParts(contract, byteArrayOf(V3_SWAP, PAY_PORTION), listOf(swap, tokenInput(SIGNER, BigInteger.valueOf(bips)))))

            val whole = after(10_000)
            assertEquals("Pay 100% of the router's USDC balance to you", whole.lines[1], contract)
            assertFalse(whole.leavesInRouter, contract)
            assertTrue(after(50).leavesInRouter, contract)
        }
    }

    /**
     * #2459: the router pays balance * portion / whole, rounded down, so a known balance paid out in parts keeps exactly the rest: 100 wei
     * wrapped, half paid out and 50 transferred leaves nothing, and 101 wei leaves the 1 wei that rounding keeps.
     */
    @Test
    fun aPortionOfAKnownBalanceKeepsExactlyWhatItDoesNotPay() {
        fun wethInput(amount: BigInteger) = abiAddressWord(WETH) + abiAddressWord(SIGNER) + abiWord(amount)
        fun after(contract: String, wrapped: Long, portion: Byte, value: BigInteger) =
            assertNotNull(
                stepsOfParts(
                    contract,
                    byteArrayOf(WRAP, portion, TRANSFER),
                    listOf(wrapInput(ADDRESS_THIS, BigInteger.valueOf(wrapped)), wethInput(value), wethInput(BigInteger.valueOf(50))),
                    value = BigInteger.valueOf(wrapped),
                ),
                contract,
            ).leavesInRouter

        listOf(UR_V1_2, UR_V2).forEach { contract ->
            assertFalse(after(contract, 100, PAY_PORTION, BigInteger.valueOf(5_000)), contract)
            assertTrue(after(contract, 101, PAY_PORTION, BigInteger.valueOf(5_000)), contract)
        }
        UR_2_1.forEach { contract ->
            val half = BigInteger.valueOf(5).multiply(BigInteger.TEN.pow(17))
            assertFalse(after(contract, 100, PAY_PORTION_FULL, half), contract)
            assertTrue(after(contract, 101, PAY_PORTION_FULL, half), contract)
            assertFalse(after(contract, 100, PAY_PORTION, BigInteger.valueOf(5_000)), contract)
        }
    }

    @Test
    fun aLaterSwapOfAllTheRouterHoldsSpendsWhatAnEarlierSwapLeftThere() {
        val first = v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS)
        val second = v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false, amountIn = ALL_OF_BALANCE)

        assertFalse(leaves(byteArrayOf(V3_SWAP, V3_SWAP), listOf(first, second)))
        // The pool may take less than all of it, so part may stay (#2368).
        assertTrue(mayStay(byteArrayOf(V3_SWAP, V3_SWAP), listOf(first, second)))
        // A swap of a fixed amount may also spend all of an output that is not known, so part may stay and none surely does (#2571).
        assertFalse(leaves(byteArrayOf(V3_SWAP, V3_SWAP), listOf(first, v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false))))
        assertTrue(mayStay(byteArrayOf(V3_SWAP, V3_SWAP), listOf(first, v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false))))
    }

    @Test
    fun theRealSwapsThatSweepOrUnwrapTheirOutputLeaveNothingInTheRouter() {
        assertFalse(assertNotNull(stepsOf(StepVectors.UR_MULTI_STEP, UR_V1_2)).leavesInRouter)
        assertFalse(assertNotNull(stepsOf(StepVectors.UR_V2_SWAP, UR_V1_2, from = "0x7095688dbbe3dd2649cc4ddd77d5be84e97d4c54")).leavesInRouter)
        assertFalse(assertNotNull(stepsOf(StepVectors.UR_WRAP_V2_SWEEP, UR_V1_2, from = "0x1753603034a750ec6c42565ce4c6ae88d8bcd706")).leavesInRouter)
    }

    @Test
    fun aStepThatPaysTheRoutersOwnAddressLeavesTheTokensThereLikeTheRouterFlag() {
        fun after(command: Byte, input: ByteArray) =
            assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP, command), listOf(v3ExactInInput(WETH_TO_USDC, UR_V2, limit = SOME_OUT), input)))

        val swap = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, UR_V2, limit = SOME_OUT))))
        assertTrue(swap.leavesInRouter)
        assertTrue(swap.lines.single().endsWith(", kept in the router"), swap.lines.single())
        assertEquals(emptyList(), swap.warnings)
        // A sweep, a transfer of all of it, or a payout of all of it to the router's own address moves nothing out.
        assertTrue(after(SWEEP, tokenInput(UR_V2, BigInteger.ZERO)).leavesInRouter)
        assertTrue(after(TRANSFER, tokenInput(UR_V2, ALL_OF_BALANCE)).leavesInRouter)
        assertTrue(after(PAY_PORTION, tokenInput(UR_V2, BigInteger.valueOf(10_000))).leavesInRouter)
        assertEquals("Sweep all USDC held by the router to the router", after(SWEEP, tokenInput(UR_V2, BigInteger.ZERO)).lines.last())
        // The same steps to the signer take it out, and a swap to any other address still pays it as a warned payee and leaves nothing.
        assertFalse(after(SWEEP, tokenInput(SIGNER, BigInteger.ZERO)).leavesInRouter)
        assertFalse(assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, OTHER)))).leavesInRouter)
        // The V1.2 router is its own address, and the V2 address is just another payee to it.
        assertTrue(assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, UR_V1_2, limit = SOME_OUT)))).leavesInRouter)
        assertFalse(assertNotNull(stepsOfParts(UR_V1_2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, UR_V2)))).leavesInRouter)
    }

    @Test
    fun aV3SwapAcrossTwoPoolsMayLeaveItsMiddleTokenInTheRouterThatThePoolMayNotTake() {
        // The first pool's output is the second pool's input, so the router keeps it, and the second pool may take less of it (#2405).
        val signerPays = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC_TO_DAI, SIGNER))))
        assertTrue(signerPays.mayStayInRouter)
        assertFalse(signerPays.leavesInRouter)
        // The router pays the first pool too, from its own balance, and the middle token is kept the same way.
        val routerPays = assertNotNull(
            stepsOfParts(UR_V2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC_TO_DAI, SIGNER, payerIsUser = false))),
        )
        assertTrue(routerPays.mayStayInRouter)
        assertFalse(routerPays.leavesInRouter)
        // One pool has no middle token, so it is unchanged: its output to the signer leaves nothing in the router.
        val onePool = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, SIGNER))))
        assertFalse(onePool.mayStayInRouter)
        assertFalse(onePool.leavesInRouter)
        // An exact output pays pool to pool, so no token of its path is kept in the router.
        val exactOut = assertNotNull(
            stepsOfParts(UR_V2, byteArrayOf(V3_SWAP_EXACT_OUT), listOf(v3ExactInInput(WETH_TO_USDC_TO_DAI, SIGNER, limit = BigInteger.TEN.pow(19)))),
        )
        assertTrue(exactOut.described)
        assertFalse(exactOut.mayStayInRouter)
        assertFalse(exactOut.leavesInRouter)
    }

    @Test
    fun aTokenKeptInTheRouterIsStillASureLeftoverAfterASwapThatPassesItBetweenTwoPools() {
        val transfer = tokenInput(ADDRESS_THIS, BigInteger.valueOf(1_000_000_000))
        val keptOutput = v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS, limit = SOME_OUT)
        val twoPools = v3ExactInInput(WETH_TO_USDC_TO_DAI, SIGNER)

        // The second pool takes at most what the first paid out, never the USDC kept before: 1000 USDC moved in, or an earlier swap's output.
        assertTrue(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP), listOf(transfer, twoPools)))
        assertFalse(mayStay(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP), listOf(transfer, twoPools)))
        assertTrue(leaves(byteArrayOf(V3_SWAP, V3_SWAP), listOf(keptOutput, twoPools)))
        // It stays in either order, and a later step that spends or takes it out still does.
        assertTrue(leaves(byteArrayOf(V3_SWAP, PERMIT2_TRANSFER_FROM), listOf(twoPools, transfer)))
        val spendKept = v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false, amountIn = BigInteger.valueOf(1_000_000_000))
        assertFalse(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP, V3_SWAP), listOf(transfer, twoPools, spendKept)))
        assertTrue(mayStay(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP, V3_SWAP), listOf(transfer, twoPools, spendKept)))
        val sweep = tokenInput(SIGNER, BigInteger.ZERO)
        assertFalse(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP, SWEEP), listOf(transfer, twoPools, sweep)))
        assertFalse(mayStay(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP, SWEEP), listOf(transfer, twoPools, sweep)))
    }

    @Test
    fun aWrapThatLeavesTheWrappedCoinInTheRouterIsLeftOverUntilAStepSpendsOrTakesItOut() {
        val wrap = wrapInput(ADDRESS_THIS)
        val spendsAll = v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false)
        fun wrapThen(command: Byte, input: ByteArray) = leaves(byteArrayOf(WRAP, command), listOf(wrap, input))

        assertTrue(leaves(byteArrayOf(WRAP), listOf(wrap)))
        assertTrue(leaves(byteArrayOf(WRAP), listOf(wrapInput(UR_V2))))
        // A wrap to the signer or the message sender leaves nothing in the router.
        assertFalse(leaves(byteArrayOf(WRAP), listOf(wrapInput(SIGNER))))
        assertFalse(leaves(byteArrayOf(WRAP), listOf(wrapInput(MSG_SENDER))))
        // The usual swap of ETH spends up to the wrapped amount, so none of it surely stays, and a sweep, an unwrap or a transfer takes it all.
        assertFalse(wrapThen(V3_SWAP, spendsAll))
        assertFalse(wrapThen(V3_SWAP, v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false, amountIn = ALL_OF_BALANCE)))
        assertFalse(wrapThen(SWEEP, abiAddressWord(WETH) + abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO)))
        assertFalse(wrapThen(UNWRAP, abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO)))
        assertFalse(wrapThen(TRANSFER, abiAddressWord(WETH) + abiAddressWord(SIGNER) + abiWord(BigInteger.TEN.pow(18))))
        // The pool may take less than the swap's amount, so part of it may stay (#2368); a sweep, an unwrap or a transfer moves it all.
        assertTrue(mayStay(byteArrayOf(WRAP, V3_SWAP), listOf(wrap, spendsAll)))
        assertTrue(mayStay(byteArrayOf(WRAP, V3_SWAP), listOf(wrap, v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false, amountIn = ALL_OF_BALANCE))))
        assertFalse(mayStay(byteArrayOf(WRAP, SWEEP), listOf(wrap, abiAddressWord(WETH) + abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO))))
        assertFalse(mayStay(byteArrayOf(WRAP, V3_SWAP, SWEEP), listOf(wrap, spendsAll, abiAddressWord(WETH) + abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO))))
        assertFalse(mayStay(byteArrayOf(WRAP), listOf(wrap)))
        // A swap of less, a swap paid by the signer, a sweep of another token or to the router, or a transfer of less leaves it.
        assertTrue(wrapThen(V3_SWAP, v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false, amountIn = BigInteger.TEN.pow(17))))
        assertTrue(wrapThen(V3_SWAP, v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = true)))
        assertTrue(wrapThen(SWEEP, tokenInput(SIGNER, BigInteger.ZERO)))
        assertTrue(wrapThen(SWEEP, abiAddressWord(WETH) + abiAddressWord(UR_V2) + abiWord(BigInteger.ZERO)))
        assertTrue(wrapThen(TRANSFER, abiAddressWord(WETH) + abiAddressWord(SIGNER) + abiWord(BigInteger.TEN.pow(17))))
        // Two swaps that between them spend the wrapped amount take it out, and a swap of less after one that spent too little does not.
        val half = v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false, amountIn = BigInteger.valueOf(5).multiply(BigInteger.TEN.pow(17)))
        assertFalse(leaves(byteArrayOf(WRAP, V3_SWAP, V3_SWAP), listOf(wrap, half, half)))
        assertTrue(mayStay(byteArrayOf(WRAP, V3_SWAP, V3_SWAP), listOf(wrap, half, half)))
        assertTrue(leaves(byteArrayOf(WRAP, V3_SWAP), listOf(wrap, half)))
    }

    /** Whether the router still holds anything after [commands] on [inputs], called with [value] ETH. */
    private fun leavesWith(value: BigInteger, commands: ByteArray, inputs: List<ByteArray>): Boolean =
        assertNotNull(stepsOfParts(UR_V2, commands, inputs, value = value)).leavesInRouter

    @Test
    fun aCallWithMismatchedCommandsShowsNoLeftoverAndOneWithNoCommandsLeavesTheEthSent() {
        // The router reverts on a count of commands that is not the count of inputs, so nothing stays.
        assertFalse(leavesWith(ONE_ETH, byteArrayOf(V3_SWAP), emptyList()))
        // #2310: with no commands the router runs nothing and does not revert (UniversalRouter.sol 999d561c :40-46, :70-88), so the ETH
        // sent stays in the router, where any later caller can sweep it.
        assertTrue(leavesWith(ONE_ETH, byteArrayOf(), emptyList()))
        assertFalse(leavesWith(BigInteger.ZERO, byteArrayOf(), emptyList()))
    }

    @Test
    fun ethSentWithTheCallAndNotSpentIsLeftInTheRouter() {
        val half = ONE_ETH.divide(BigInteger.TWO)
        val wrapHalf = wrapInput(ADDRESS_THIS, half)
        val spendHalf = v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false, amountIn = half)

        // A wrap of 0.5 ETH and a swap of it, with 1 ETH sent: 0.5 ETH stays.
        assertTrue(leavesWith(ONE_ETH, byteArrayOf(WRAP, V3_SWAP), listOf(wrapHalf, spendHalf)))
        // A swap paid by the signer that never uses the ETH sent: all of it stays.
        assertTrue(leavesWith(ONE_ETH, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(USDC_TO_WETH, SIGNER))))
        assertTrue(leavesWith(ONE_ETH, byteArrayOf(WRAP), listOf(wrapInput(SIGNER, half))))
        // The ETH sent equals the wrap, and the swap spends it: nothing surely stays, but the pool may take less (#2368).
        assertFalse(leavesWith(half, byteArrayOf(WRAP, V3_SWAP), listOf(wrapHalf, spendHalf)))
        assertTrue(mayStay(byteArrayOf(WRAP, V3_SWAP), listOf(wrapHalf, spendHalf), value = half))
        // A wrap of the whole balance takes all of it, and a call with no ETH leaves none.
        assertFalse(leavesWith(ONE_ETH, byteArrayOf(WRAP, V3_SWAP), listOf(wrapInput(ADDRESS_THIS, ALL_OF_BALANCE), spendAll())))
        assertFalse(leavesWith(BigInteger.ZERO, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(USDC_TO_WETH, SIGNER))))
    }

    private fun spendAll(): ByteArray = v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false, amountIn = ALL_OF_BALANCE)

    @Test
    fun ethSentWithTheCallLeavesTheRouterWhenASweepOrATransferTakesAllOfIt() {
        fun after(command: Byte, input: ByteArray) = leavesWith(ONE_ETH, byteArrayOf(command), listOf(input))

        assertFalse(after(SWEEP, nativeInput(SIGNER, BigInteger.ZERO)))
        assertFalse(after(PAY_PORTION, nativeInput(SIGNER, BigInteger.valueOf(10_000))))
        assertFalse(after(TRANSFER, nativeInput(SIGNER, ONE_ETH)))
        assertTrue(after(TRANSFER, nativeInput(SIGNER, ONE_ETH.divide(BigInteger.TWO))))
        // A sweep to the router moves nothing, and an unwrap does not take the ETH sent out.
        assertTrue(after(SWEEP, nativeInput(ADDRESS_THIS, BigInteger.ZERO)))
        assertTrue(leavesWith(ONE_ETH, byteArrayOf(UNWRAP), listOf(abiAddressWord(SIGNER) + abiWord(BigInteger.ZERO))))
    }

    @Test
    fun theRealWrapSwapAndSweepLeavesNothingWhenTheEthSentIsTheWrapAndSomethingWhenItIsMore() {
        val signer = "0x1753603034a750ec6c42565ce4c6ae88d8bcd706"
        val wrapped = BigInteger("8456000000000000")

        assertFalse(assertNotNull(stepsOf(StepVectors.UR_WRAP_V2_SWEEP, UR_V1_2, from = signer, value = wrapped)).leavesInRouter)
        assertTrue(assertNotNull(stepsOf(StepVectors.UR_WRAP_V2_SWEEP, UR_V1_2, from = signer, value = wrapped + BigInteger.ONE)).leavesInRouter)
    }

    @Test
    fun aPermit2TransferIntoTheRouterLeavesTheTokensThereUntilAStepSpendsOrTakesThemOut() {
        val thousand = BigInteger.valueOf(1_000_000_000)
        val transfer = tokenInput(ADDRESS_THIS, thousand)
        val spendAll = v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false, amountIn = thousand)
        val spendLess = v3ExactInInput(USDC_TO_WETH, SIGNER, payerIsUser = false, amountIn = thousand - BigInteger.ONE)

        assertTrue(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM), listOf(transfer)))
        assertTrue(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM), listOf(tokenInput(UR_V2, thousand))))
        assertFalse(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM), listOf(tokenInput(SIGNER, thousand))))
        // The usual swap of a token: the transfer, then a swap of exactly that amount paid by the router, which the pool may fill in part.
        assertFalse(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP), listOf(transfer, spendAll)))
        assertTrue(mayStay(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP), listOf(transfer, spendAll)))
        assertFalse(mayStay(byteArrayOf(PERMIT2_TRANSFER_FROM, SWEEP), listOf(transfer, tokenInput(SIGNER, BigInteger.ZERO))))
        assertTrue(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM, V3_SWAP), listOf(transfer, spendLess)))
        assertFalse(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM, SWEEP), listOf(transfer, tokenInput(SIGNER, BigInteger.ZERO))))
    }

    @Test
    fun aBatchedPermit2TransferLeavesTheTokensInTheRouterOnlyWhenItNamesTheRouterItself() {
        val amount = BigInteger.valueOf(1_000_000_000)

        assertTrue(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM_BATCH), listOf(permit2BatchInput(UR_V2, amount))))
        // Permit2 takes the flag 0x…02 as a plain address, so that transfer pays another payee and is not the router's.
        assertFalse(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM_BATCH), listOf(permit2BatchInput(ADDRESS_THIS, amount))))
        assertFalse(leaves(byteArrayOf(PERMIT2_TRANSFER_FROM_BATCH), listOf(permit2BatchInput(SIGNER, amount))))
        assertFalse(
            leaves(byteArrayOf(PERMIT2_TRANSFER_FROM_BATCH, SWEEP), listOf(permit2BatchInput(UR_V2, amount), tokenInput(SIGNER, BigInteger.ZERO))),
        )
    }

    @Test
    fun aCommandByteWithBit0x40SetReadsAsItsCommandAsTheRouterRunsIt() {
        // The router reads a command's low six bits and the allow-revert flag; bit 0x40 changes nothing, so 0x44 is SWEEP and 0x4b WRAP_ETH.
        val sweep = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x44), listOf(tokenInput(SIGNER, BigInteger.ZERO))))
        val wrap = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x4b), listOf(wrapInput(ADDRESS_THIS))))
        val unknown = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x47), listOf(byteArrayOf(0x11))))

        assertEquals(listOf("Sweep all USDC held by the router to you"), sweep.lines)
        assertEquals(listOf("Wrap 1 ETH → WETH in the router"), wrap.lines)
        assertEquals(listOf("Unknown command 0x07: raw input 0x11"), unknown.lines)
    }

    @Test
    fun commandFlagsTheRouterDoesNotReadAreLeftUnshownWithTheirReason() {
        // 0x44 is SWEEP with bit 0x40 set, which the router ignores: the line shows the command type, as for 0x04, and the flags get a caution row.
        val flagged = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x44), listOf(tokenInput(SIGNER, BigInteger.ZERO))))
        val plain = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x04), listOf(tokenInput(SIGNER, BigInteger.ZERO))))

        assertEquals(plain.lines, flagged.lines)
        assertTrue(flagged.unshown.any { it.startsWith("Command flags not shown. ") }, flagged.unshown.toString())
        assertFalse(plain.unshown.any { it.startsWith("Command flags") }, plain.unshown.toString())
    }

    @Test
    fun eachOfTwoCommandsThatCanDoTheSameThingTellsItsLineApart() {
        // PERMIT2_TRANSFER_FROM and a PERMIT2_TRANSFER_FROM_BATCH of one detail can move the same amount between the same accounts, and
        // PERMIT2_PERMIT and a PERMIT2_PERMIT_BATCH of one detail can approve the same spender: the command a line shows must tell which.
        val usdc = BigInteger.valueOf(2_000_000)
        fun lines(command: Int, input: ByteArray) = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(command.toByte()), listOf(input))).lines
        val detail = abiAddressWord(USDC) + abiWord(BigInteger.TEN.pow(6)) + abiWord(BigInteger.valueOf(1_800_000_000L)) + abiWord(BigInteger.ZERO)
        val permit = detail + abiAddressWord(UR_V2) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.valueOf(7L * ABI_WORD)) + abiWord(BigInteger.ZERO)
        val permitBatch = abiWord(BigInteger.valueOf(2L * ABI_WORD)) + abiWord(BigInteger.valueOf(10L * ABI_WORD)) +
            abiWord(BigInteger.valueOf(3L * ABI_WORD)) + abiAddressWord(UR_V2) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.ONE) + detail +
            abiWord(BigInteger.ZERO)

        assertNotEquals(lines(0x02, tokenInput(OTHER, usdc)), lines(0x0d, permit2BatchInput(OTHER, usdc)))
        assertEquals(1, lines(0x03, permitBatch).size)
        assertNotEquals(lines(0x0a, permit), lines(0x03, permitBatch))
    }

    @Test
    fun aPermit2AmountIsUnlimitedOnlyAtItsLargestValue() {
        // Permit2 never spends down an allowance of type(uint160).max; one less is spent down, so its line shows the amount itself.
        val largest = BigInteger.ONE.shiftLeft(160).subtract(BigInteger.ONE)
        fun line(amount: BigInteger): String {
            val input = abiAddressWord(USDC) + abiWord(amount) + abiWord(BigInteger.valueOf(1_800_000_000L)) + abiWord(BigInteger.ZERO) +
                abiAddressWord(UR_V2) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.valueOf(7L * ABI_WORD)) + abiWord(BigInteger.ZERO)
            return assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x0a), listOf(input))).lines.single()
        }

        assertEquals("Approve the Universal Router to spend USDC amount unlimited until 2027-01-15 08:00:00 UTC", line(largest))
        assertEquals(
            "Approve the Universal Router to spend USDC amount 1,461,501,637,330,902,918,203,684,832,716,283,019,655,932.542974 until 2027-01-15 08:00:00 UTC",
            line(largest.subtract(BigInteger.ONE)),
        )
    }

    @Test
    fun aBatchPermitOfNoDetailsApprovesNothingWithTheCautionRowsOfAnyPermit() {
        // ((details[], spender, sigDeadline), signature) with no details and an empty signature.
        val input = abiWord(BigInteger.valueOf(2L * ABI_WORD)) + abiWord(BigInteger.valueOf(6L * ABI_WORD)) +
            abiWord(BigInteger.valueOf(3L * ABI_WORD)) + abiAddressWord(OTHER) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.ZERO) +
            abiWord(BigInteger.ZERO)

        val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x03), listOf(input)))

        assertEquals(listOf("Approve nothing: the permit holds no details"), steps.lines)
        assertEquals(
            listOf(
                "Permit signature deadline not shown. Permit2 checks it when the permit is used.",
                "Permit signature not shown. Permit2 checks it against the permit.",
                "Router deadline not shown. The router checks it before it runs the commands.",
            ),
            steps.unshown,
        )
    }

    @Test
    fun aBatchedPermit2TransferOfNoDetailsMovesNothing() {
        val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(PERMIT2_TRANSFER_FROM_BATCH), listOf(abiWord(BigInteger.valueOf(ABI_WORD.toLong())) + abiWord(BigInteger.ZERO))))

        assertEquals(listOf("Transfer nothing via Permit2"), steps.lines)
        assertEquals(emptyList(), steps.warnings)
    }

    /** The input of a Uniswap v2 swap through [path] to [recipient]: (recipient, amount, limit, path, payerIsUser). */
    private fun v2Input(path: List<String>, recipient: String, amount: BigInteger, limit: BigInteger = BigInteger.ZERO, payerIsUser: Boolean = false): ByteArray =
        abiAddressWord(recipient) + abiWord(amount) + abiWord(limit) + abiWord(BigInteger.valueOf(5L * ABI_WORD)) +
            abiWord(if (payerIsUser) BigInteger.ONE else BigInteger.ZERO) + abiWord(BigInteger.valueOf(path.size.toLong())) +
            path.fold(ByteArray(0)) { words, token -> words + abiAddressWord(token) }

    /** #2324: both router versions read the SWEEP minimum as a uint160, so a wider word is not read, and the largest uint160 is. */
    @Test
    fun aSweepMinimumWiderThanAUint160IsNotRead() {
        val largest = BigInteger.ONE.shiftLeft(160).subtract(BigInteger.ONE)
        listOf(UR_V1_2, UR_V2).forEach { contract ->
            val wide = assertNotNull(stepsOfParts(contract, byteArrayOf(SWEEP), listOf(tokenInput(SIGNER, largest.add(BigInteger.TWO)))))
            assertTrue(wide.lines.single().startsWith("Command 0x04 could not be read: raw input 0x"), wide.lines.single())
            assertEquals(listOf("Lensly cannot read the input of command 0x04. Its raw input is under Details."), wide.warnings)

            val read = assertNotNull(stepsOfParts(contract, byteArrayOf(SWEEP), listOf(tokenInput(SIGNER, largest))))
            assertTrue(read.lines.single().startsWith("Sweep all USDC held by the router to you (at least "), read.lines.single())
        }
    }

    /** #2331: Permit2 moves at most a uint160, so a v2 exact input paid by the signer of more, all the router holds among them, reverts. */
    @Test
    fun aV2SwapPaidByTheSignerOfMoreThanPermit2CanMoveIsShownRawWithItsReason() {
        val largest = BigInteger.ONE.shiftLeft(160).subtract(BigInteger.ONE)
        listOf(UR_V1_2, UR_V2).forEach { contract ->
            fun swap(amount: BigInteger, payerIsUser: Boolean) =
                assertNotNull(stepsOfParts(contract, byteArrayOf(V3_SWAP, 0x08), listOf(v3ExactInInput(WETH_TO_USDC, SIGNER), v2Input(listOf(USDC, WETH), SIGNER, amount, payerIsUser = payerIsUser))))

            listOf(ALL_OF_BALANCE, largest.add(BigInteger.ONE)).forEach { amount ->
                val refused = swap(amount, payerIsUser = true)
                // The rest of the batch is still read.
                assertTrue(refused.lines[0].startsWith("Swap up to 1 WETH"), refused.lines[0])
                assertTrue(refused.lines[1].startsWith("Command 0x08 could not be read: raw input 0x"), refused.lines[1])
                assertEquals(
                    listOf("Command 0x08 takes more from you than Permit2 can move, so the router would revert. Its raw input is under Details."),
                    refused.warnings,
                )
                assertTrue(refused.described, contract)
            }
            assertTrue(swap(largest, payerIsUser = true).lines[1].startsWith("Swap exactly "), contract)
            // The router pays all it holds from its own balance.
            assertEquals("Swap all USDC the router holds for ≥ 0 WETH via Uniswap v2", swap(ALL_OF_BALANCE, payerIsUser = false).lines[1])
        }
    }

    /** #2331: a v2 exact input of ALREADY_PAID makes no payment, so the line names no payer, and the flag is left unshown with that reason. */
    @Test
    fun aV2SwapOfWhatWasAlreadySentNamesNoPayer() {
        listOf(true, false).forEach { payerIsUser ->
            val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x08), listOf(v2Input(listOf(USDC, WETH), SIGNER, BigInteger.ZERO, payerIsUser = payerIsUser))))

            assertEquals(listOf("Swap the USDC already sent to the Uniswap v2 pool for ≥ 0 WETH via Uniswap v2"), steps.lines, "payerIsUser $payerIsUser")
            assertTrue(ALREADY_PAID_PAYER_ROW in steps.unshown, steps.unshown.toString())
            assertTrue(steps.described)
        }
    }

    /** #2364: a v4 settle of the native coin and a v2 swap of what was already sent each leave a payer flag unshown, under a name of its own. */
    @Test
    fun thePayerFlagsOfANativeSettleAndAnAlreadyPaidV2SwapHaveNamesOfTheirOwn() {
        // V4_SWAP of one SETTLE (0x0b) of the native coin, its whole debt, with the payer flag true: the ABI of (bytes actions, bytes[] params).
        val settle = abiAddressWord(NATIVE_COIN) + abiWord(BigInteger.ZERO) + abiWord(BigInteger.ONE)
        val v4 = abiWord(BigInteger.valueOf(64)) + abiWord(BigInteger.valueOf(128)) + abiWord(BigInteger.ONE) + byteArrayOf(0x0b) + ByteArray(31) +
            abiWord(BigInteger.ONE) + abiWord(BigInteger.valueOf(32)) + abiWord(BigInteger.valueOf(settle.size.toLong())) + settle
        val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x10, 0x08), listOf(v4, v2Input(listOf(USDC, WETH), SIGNER, BigInteger.ZERO))))

        assertEquals(
            setOf("Payer flag not shown. A native coin always comes from the router.", ALREADY_PAID_PAYER_ROW),
            steps.unshown.filter { "payer flag" in it.lowercase() }.toSet(),
        )
    }

    /** #2364: V1.2 reverts on a PAY_PORTION of 0 bips, so it is shown raw with that reason; V2 pays 0% and reads it. */
    @Test
    fun aPortionOfNothingIsShownRawWithItsReasonOnlyOnTheRouterThatRefusesIt() {
        fun portion(contract: String, bips: Long) =
            assertNotNull(stepsOfParts(contract, byteArrayOf(PAY_PORTION), listOf(tokenInput(SIGNER, BigInteger.valueOf(bips)))))

        val refused = portion(UR_V1_2, 0)
        assertTrue(refused.lines.single().startsWith("Command 0x06 could not be read: raw input 0x"), refused.lines.single())
        assertEquals(
            listOf("Command 0x06 pays 0% of the router's balance, which this router version does not accept, so the router would revert. Its raw input is under Details."),
            refused.warnings,
        )
        assertEquals(listOf("Pay 0.01% of the router's USDC balance to you"), portion(UR_V1_2, 1).lines)
        assertEquals(listOf("Pay 0% of the router's USDC balance to you"), portion(UR_V2, 0).lines)
    }

    /** #2331: PAY_PORTION above 10,000 bips reverts on both deployments, so it is shown raw with that reason, not as a share over 100%. */
    @Test
    fun aPortionAboveTheWholeBalanceIsShownRawWithItsReason() {
        listOf(UR_V1_2, UR_V2).forEach { contract ->
            val steps = assertNotNull(stepsOfParts(contract, byteArrayOf(PAY_PORTION), listOf(tokenInput(SIGNER, BigInteger.valueOf(10_001)))))

            assertTrue(steps.lines.single().startsWith("Command 0x06 could not be read: raw input 0x"), steps.lines.single())
            assertEquals(
                listOf("Command 0x06 pays more than 100% of the router's balance, so the router would revert. Its raw input is under Details."),
                steps.warnings,
            )
        }
    }

    /**
     * #2367: a v3 pool reverts on a swap of 0, and the router's cast to int256 reverts on 2^255 or more, so such a swap is shown raw with
     * its reason on each deployment, 2.1.x among them (#2302). An exact input of all the router holds (2^255) swaps the router's balance
     * instead, so it is read.
     */
    @Test
    fun aV3SwapOfAnAmountTheRouterAlwaysRevertsOnIsShownRawWithItsReason() {
        val limit = BigInteger.ONE.shiftLeft(255)
        val largest = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
        (listOf(UR_V1_2, UR_V2) + UR_2_1).forEach { contract ->
            listOf(V3_SWAP, V3_SWAP_EXACT_OUT).forEach { command ->
                val name = "Command 0x%02x".format(command)
                // A limit of 1: an exact output whose maximum input is 0 always reverts too (#2451).
                fun swap(amount: BigInteger) = assertNotNull(
                    stepsOfParts(contract, byteArrayOf(command), listOf(swapInput(contract, v3ExactInInput(WETH_TO_USDC, SIGNER, amountIn = amount, limit = BigInteger.ONE)))),
                )
                fun assertRefused(amount: BigInteger, reason: String) {
                    val steps = swap(amount)
                    assertTrue(steps.lines.single().startsWith("$name could not be read: raw input 0x"), "$contract $amount: ${steps.lines}")
                    assertEquals(listOf("$name $reason, so the router would revert. Its raw input is under Details."), steps.warnings, "$contract $amount")
                }

                assertRefused(BigInteger.ZERO, "swaps an amount of 0")
                listOf(limit.add(BigInteger.ONE), largest).forEach { assertRefused(it, "swaps more than a Uniswap v3 pool can take") }
                listOf(BigInteger.ONE, limit.subtract(BigInteger.ONE)).forEach {
                    val read = swap(it).lines.single()
                    assertTrue(read.startsWith("Swap up to "), "$contract $it: $read")
                }
            }
            assertEquals("Swap up to all WETH the router holds for ≥ 0 USDC via Uniswap v3: WETH → USDC (0.05%), paid by you", swapOf(contract, V3_SWAP, limit))
            // An exact output has no whole-balance amount: 2^255 reverts in the cast.
            val exactOut =
                assertNotNull(stepsOfParts(contract, byteArrayOf(V3_SWAP_EXACT_OUT), listOf(swapInput(contract, v3ExactInInput(WETH_TO_USDC, SIGNER, amountIn = limit)))))
            assertEquals(
                listOf("Command 0x01 swaps more than a Uniswap v3 pool can take, so the router would revert. Its raw input is under Details."),
                exactOut.warnings,
            )
        }
    }

    /** The single line of a v3 swap [command] of [amount] of WETH to USDC, paid by the signer, on [contract]. */
    private fun swapOf(contract: String, command: Byte, amount: BigInteger): String =
        assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(swapInput(contract, v3ExactInInput(WETH_TO_USDC, SIGNER, amountIn = amount))))).lines.single()

    /** A v2 or v3 swap [input] as [contract] reads it: on 2.1.x with an empty sixth argument, the minimum prices per hop. */
    private fun swapInput(contract: String, input: ByteArray): ByteArray = if (contract in UR_2_1) withHopPrices(input) else input

    /**
     * #2368: the router swaps a v3 exact input with the widest price limit, where the pool stops, so the pool may take less than the
     * amount: its line says "up to", never "exactly", whoever pays. An exact output reverts unless it buys all of its amount, so its line
     * still says "exactly".
     */
    @Test
    fun aV3ExactInputSaysUpToItsAmountAndAnExactOutputSaysExactly() {
        listOf(UR_V1_2, UR_V2).forEach { contract ->
            listOf(true, false).forEach { payerIsUser ->
                val line = assertNotNull(
                    stepsOfParts(contract, byteArrayOf(V3_SWAP), listOf(v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = payerIsUser))),
                ).lines.single()
                assertTrue(line.startsWith("Swap up to 1 WETH for ≥ 0 USDC via Uniswap v3"), line)
                assertFalse("exactly" in line, line)
            }
            val exactOut = stepsOfParts(contract, byteArrayOf(V3_SWAP_EXACT_OUT), listOf(v3ExactInInput(WETH_TO_USDC, SIGNER, amountIn = ONE_ETH, limit = BigInteger.valueOf(2_000_000_000))))
            assertEquals(
                "Swap up to 2,000 USDC for exactly 1 WETH via Uniswap v3: USDC → WETH (0.05%), paid by you",
                assertNotNull(exactOut).lines.single(),
            )
        }
    }

    /**
     * #2469 (and #2450): no Uniswap v3 pool holds the zero address (v3-core UniswapV3Factory.sol :41-42), so the router's call to the
     * pool of a hop that names it reverts. A v3 swap whose path names it first, in the middle or last is shown raw with its reason, on
     * each deployment, for an exact input or output, of any amount, CONTRACT_BALANCE among them; the same paths through WETH are read.
     */
    @Test
    fun aV3SwapThroughTheZeroAddressAtAnyHopIsShownRawWithItsReason() {
        val fee = byteArrayOf(0, 1, 0xf4.toByte())
        fun path(vararg tokens: String): ByteArray = tokens.map { Numeric.hexStringToByteArray(it) }.reduce { a, b -> a + fee + b }
        val zeroPaths = listOf(path(NATIVE_COIN, USDC), path(NATIVE_COIN, WETH, USDC), path(WETH, NATIVE_COIN, USDC), path(WETH, USDC, NATIVE_COIN))
        (listOf(UR_V1_2, UR_V2) + UR_2_1).forEach { contract ->
            listOf(V3_SWAP to "0x00", V3_SWAP_EXACT_OUT to "0x01").forEach { (command, name) ->
                zeroPaths.forEach { zeroPath ->
                    // An exact output of CONTRACT_BALANCE is refused first for its amount, which `toInt256` refuses.
                    (if (command == V3_SWAP) listOf(ONE_ETH, ALL_OF_BALANCE) else listOf(ONE_ETH)).forEach { amount ->
                        val input = swapInput(contract, v3ExactInInput(zeroPath, SIGNER, amountIn = amount, limit = ONE_ETH))
                        val steps = assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(input)), contract)
                        assertTrue(steps.lines.single().startsWith("Command $name could not be read: raw input 0x"), "$contract: ${steps.lines}")
                        assertEquals(
                            listOf("Command $name swaps through a pool with the zero address, which cannot exist, so the router would revert. Its raw input is under Details."),
                            steps.warnings,
                            "$contract $name ${amount.bitLength()}",
                        )
                    }
                }
                // The same hops through WETH are read as before.
                val read = assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(swapInput(contract, v3ExactInInput(path(WETH, USDC, DAI), SIGNER, amountIn = ONE_ETH, limit = ONE_ETH)))))
                assertTrue(read.lines.single().startsWith("Swap up to "), read.lines.single())
            }
            assertEquals("Swap up to all WETH the router holds for ≥ 0 USDC via Uniswap v3: WETH → USDC (0.05%), paid by you", swapOf(contract, V3_SWAP, ALL_OF_BALANCE))
        }
    }

    /**
     * #2478: no Uniswap v3 pool holds one token twice (v3-core UniswapV3Factory.sol :40), so the router's call to the pool of a hop from a
     * token to itself reverts. A v3 swap whose path has one, first, in the middle or last, is shown raw with its reason, on each
     * deployment, for an exact input or output; a path that goes back to a token it left, with no such hop, is read.
     */
    @Test
    fun aV3SwapWithAHopFromATokenToItselfIsShownRawWithItsReason() {
        val fee = byteArrayOf(0, 1, 0xf4.toByte())
        fun path(vararg tokens: String): ByteArray = tokens.map { Numeric.hexStringToByteArray(it) }.reduce { a, b -> a + fee + b }
        val sameTokenPaths = listOf(path(WETH, WETH), path(WETH, WETH, USDC), path(USDC, WETH, WETH, DAI), path(WETH, USDC, USDC))
        (listOf(UR_V1_2, UR_V2) + UR_2_1).forEach { contract ->
            listOf(V3_SWAP to "0x00", V3_SWAP_EXACT_OUT to "0x01").forEach { (command, name) ->
                fun steps(path: ByteArray) =
                    assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(swapInput(contract, v3ExactInInput(path, SIGNER, amountIn = ONE_ETH, limit = ONE_ETH)))), contract)
                sameTokenPaths.forEach { sameTokenPath ->
                    val refused = steps(sameTokenPath)
                    assertTrue(refused.lines.single().startsWith("Command $name could not be read: raw input 0x"), "$contract: ${refused.lines}")
                    assertEquals(
                        listOf("Command $name swaps a token for itself, which no pool allows, so the router would revert. Its raw input is under Details."),
                        refused.warnings,
                        "$contract $name",
                    )
                }
                // A round trip back to WETH has no hop from a token to itself, so it is read.
                val read = steps(path(WETH, USDC, WETH)).lines.single()
                assertTrue(read.startsWith("Swap up to "), "$contract: $read")
            }
        }
    }

    /**
     * #2451: an exact output reverts when the input pool asks for more than its maximum input (V3SwapRouter.sol b122a8d2 :58, :125), and
     * a pool always asks for more than 0 (:36), so one whose maximum input is 0 is shown raw with its reason, on a path of one pool or
     * more; a maximum input of 1 is still read.
     */
    @Test
    fun aV3ExactOutputWhoseMaximumInputIsZeroIsShownRawWithItsReason() {
        (listOf(UR_V1_2, UR_V2) + UR_2_1).forEach { contract ->
            listOf(USDC_TO_WETH, WETH_TO_USDC_TO_DAI).forEach { path ->
                listOf(true, false).forEach { payerIsUser ->
                    fun steps(limit: BigInteger) = assertNotNull(
                        stepsOfParts(contract, byteArrayOf(V3_SWAP_EXACT_OUT), listOf(swapInput(contract, v3ExactInInput(path, OTHER, payerIsUser, ONE_ETH, limit)))),
                        contract,
                    )
                    val refused = steps(BigInteger.ZERO)
                    assertTrue(refused.lines.single().startsWith("Command 0x01 could not be read: raw input 0x"), "$contract: ${refused.lines}")
                    assertEquals(
                        listOf("Command 0x01 sets a maximum input of 0, so the router would revert. Its raw input is under Details."),
                        refused.warnings,
                        contract,
                    )
                    val read = steps(BigInteger.ONE).lines.single()
                    assertTrue(read.startsWith("Swap up to "), "$contract: $read")
                    assertTrue(" for exactly " in read, "$contract: $read")
                }
            }
        }
    }

    /**
     * #2482: the router reads a pool's output as the checked minus of an int256 (V3SwapRouter.sol b122a8d2 :97), so it never reads
     * 2^255 or more, and an exact input reverts when it receives less than its minimum (:109). One whose minimum output is 2^255 or
     * more is shown raw with its reason on each deployment, for a stated amount or CONTRACT_BALANCE, on a path of one pool or more; a
     * minimum of 2^255 - 1 is still read, and so is an exact output whose maximum input is 2^255, which has no minimum.
     */
    @Test
    fun aV3ExactInputWhoseMinimumNoPoolPaysOutIsShownRawWithItsReason() {
        val largest = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
        (listOf(UR_V1_2, UR_V2) + UR_2_1).forEach { contract ->
            listOf(WETH_TO_USDC, WETH_TO_USDC_TO_DAI).forEach { path ->
                listOf(ONE_ETH to true, ALL_OF_BALANCE to false).forEach { (amount, payerIsUser) ->
                    fun steps(minimum: BigInteger) = assertNotNull(
                        stepsOfParts(contract, byteArrayOf(V3_SWAP), listOf(swapInput(contract, v3ExactInInput(path, OTHER, payerIsUser, amount, minimum)))),
                        contract,
                    )
                    listOf(ALL_OF_BALANCE, largest).forEach { minimum ->
                        val refused = steps(minimum)
                        assertTrue(refused.lines.single().startsWith("Command 0x00 could not be read: raw input 0x"), "$contract: ${refused.lines}")
                        assertEquals(
                            listOf("Command 0x00 asks for more than a Uniswap v3 pool can ever pay out, so the router would revert. Its raw input is under Details."),
                            refused.warnings,
                            "$contract ${minimum.bitLength()}",
                        )
                    }
                    val read = steps(ALL_OF_BALANCE.subtract(BigInteger.ONE)).lines.single()
                    assertTrue(read.startsWith("Swap up to "), "$contract: $read")
                }
            }
            val exactOut = assertNotNull(
                stepsOfParts(contract, byteArrayOf(V3_SWAP_EXACT_OUT), listOf(swapInput(contract, v3ExactInInput(USDC_TO_WETH, OTHER, true, ONE_ETH, ALL_OF_BALANCE)))),
            ).lines.single()
            assertTrue(exactOut.startsWith("Swap up to "), "$contract: $exactOut")
        }
    }

    /**
     * A TRANSFER of ETH sends its value as it is (Payments.sol b122a8d2 :24-26), CONTRACT_BALANCE among them, and the router never
     * holds 2^255 wei, so a value of 2^255 or more always reverts, allow-revert flag or not: it is shown raw with its reason on each
     * deployment. A token's CONTRACT_BALANCE and a smaller amount of ETH are still read.
     */
    @Test
    fun aNativeTransferOfMoreThanTheRouterCanHoldIsShownRawWithItsReason() {
        val largest = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
        (listOf(UR_V1_2, UR_V2) + UR_2_1).forEach { contract ->
            listOf(ALL_OF_BALANCE, ALL_OF_BALANCE.add(BigInteger.ONE), largest).forEach { amount ->
                listOf(TRANSFER, (TRANSFER.toInt() or 0x80).toByte()).forEach { command ->
                    val steps = assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(nativeInput(SIGNER, amount)), value = ONE_ETH), contract)
                    assertTrue(steps.lines.single().startsWith("Command 0x05 could not be read: raw input 0x"), "$contract $amount: ${steps.lines}")
                    assertEquals(
                        listOf("Command 0x05 sends more ETH than the router can ever hold, so the router would revert. Its raw input is under Details."),
                        steps.warnings,
                        "$contract $amount",
                    )
                }
            }
            val below = assertNotNull(stepsOfParts(contract, byteArrayOf(TRANSFER), listOf(nativeInput(SIGNER, ALL_OF_BALANCE.subtract(BigInteger.ONE))))).lines.single()
            assertTrue(below.startsWith("Transfer "), below)
            assertEquals(
                listOf("Transfer all USDC held by the router to ${fullAddress(OTHER)}"),
                assertNotNull(stepsOfParts(contract, byteArrayOf(TRANSFER), listOf(tokenInput(OTHER, ALL_OF_BALANCE)))).lines,
            )
        }
    }

    @Test
    fun eachKindOfCommandLineReadsTheSameWordsForEachOfItsValues() {
        val usdc = BigInteger.valueOf(2_000_000)
        val cases = listOf(
            V3_SWAP to v3ExactInInput(WETH_TO_USDC, SIGNER, payerIsUser = false, amountIn = ALL_OF_BALANCE) to
                "Swap up to all WETH the router holds for ≥ 0 USDC via Uniswap v3: WETH → USDC (0.05%)",
            0x01.toByte() to v3ExactInInput(USDC_TO_WETH, OTHER, payerIsUser = true, amountIn = ONE_ETH, limit = ONE_ETH) to
                "Swap up to 1 WETH for exactly 1,000,000,000,000 USDC via Uniswap v3: WETH → USDC (0.05%), paid by you, sent to ${fullAddress(OTHER)}",
            0x08.toByte() to v2Input(listOf(USDC, WETH, ETHG), ADDRESS_THIS, usdc, payerIsUser = true) to
                "Swap exactly 2 USDC for ≥ 0 base units of ${fullAddress(ETHG)} via Uniswap v2: USDC → WETH → ${fullAddress(ETHG)}, paid by you, kept in the router",
            0x08.toByte() to v2Input(listOf(USDC, WETH), SIGNER, ALL_OF_BALANCE) to
                "Swap all USDC the router holds for ≥ 0 WETH via Uniswap v2",
            0x08.toByte() to v2Input(listOf(USDC, WETH, ETHG), SIGNER, BigInteger.ZERO) to
                "Swap the USDC already sent to the Uniswap v2 pool for ≥ 0 base units of ${fullAddress(ETHG)} via Uniswap v2: USDC → WETH → ${fullAddress(ETHG)}",
            // One pool names its input token only here: no amount of the line names it.
            0x08.toByte() to v2Input(listOf(USDC, WETH), SIGNER, BigInteger.ZERO) to
                "Swap the USDC already sent to the Uniswap v2 pool for ≥ 0 WETH via Uniswap v2",
            0x09.toByte() to v2Input(listOf(USDC, WETH), MSG_SENDER, ONE_ETH, limit = usdc) to
                "Swap up to 2 USDC for exactly 1 WETH via Uniswap v2",
            TRANSFER to tokenInput(OTHER, ALL_OF_BALANCE) to "Transfer all USDC held by the router to ${fullAddress(OTHER)}",
            TRANSFER to nativeInput(ADDRESS_THIS, ONE_ETH) to "Transfer 1 ETH from the router to the router",
            PAY_PORTION to tokenInput(MSG_SENDER, BigInteger.valueOf(25)) to "Pay 0.25% of the router's USDC balance to you",
            SWEEP to tokenInput(UR_V2, usdc) to "Sweep all USDC held by the router to the router (at least 2 USDC)",
            WRAP to wrapInput(SIGNER, ALL_OF_BALANCE) to "Wrap all ETH the router holds → WETH",
            WRAP to wrapInput(OTHER) to "Wrap 1 ETH → WETH for ${fullAddress(OTHER)}",
            UNWRAP to abiAddressWord(ADDRESS_THIS) + abiWord(ONE_ETH) to "Unwrap all WETH the router holds → ETH in the router (at least 1 WETH)",
            PERMIT2_TRANSFER_FROM to tokenInput(ADDRESS_THIS, usdc) to "Transfer 2 USDC from you to the router via Permit2",
            PERMIT2_TRANSFER_FROM_BATCH to permit2BatchInput(OTHER, usdc) to "Transfer 2 USDC from you to ${fullAddress(OTHER)} via a Permit2 batch",
            0x0e.toByte() to abiAddressWord(OTHER) + abiAddressWord(USDC) + abiWord(usdc) to "Require ${fullAddress(OTHER)} to hold at least 2 USDC",
        )
        cases.forEach { (command, expected) ->
            val steps = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(command.first), listOf(command.second)))
            assertEquals(listOf(expected), steps.lines)
        }
    }

    /**
     * The input of a 2.1.x v2 or v3 swap: the five arguments of [swap], an input as V1.2 and V2 read it, with the 2.1.x sixth argument,
     * [prices], the minimum price per hop, after them.
     */
    private fun withHopPrices(swap: ByteArray, prices: List<BigInteger> = emptyList()): ByteArray {
        val tail = swap.copyOfRange(5 * ABI_WORD, swap.size)
        return swap.copyOfRange(0, 3 * ABI_WORD) + abiWord(BigInteger.valueOf(6L * ABI_WORD)) + swap.copyOfRange(4 * ABI_WORD, 5 * ABI_WORD) +
            abiWord(BigInteger.valueOf(6L * ABI_WORD + tail.size)) + tail + abiWord(BigInteger.valueOf(prices.size.toLong())) +
            prices.fold(ByteArray(0)) { words, price -> words + abiWord(price) }
    }

    /** #2302: 2.1.1 and 2.1.2 are read as the 2.1.x dialect, which runs PAY_PORTION_FULL_PRECISION at 0x07; V1.2 and V2 revert on it. */
    @Test
    fun bothRouter2_1DeploymentsAreReadWithTheirOwnCommands() {
        UR_2_1.forEach { contract ->
            val steps = assertNotNull(stepsOfParts(contract, byteArrayOf(PAY_PORTION_FULL), listOf(tokenInput(SIGNER, BigInteger.valueOf(25) * BigInteger.TEN.pow(14)))), contract)

            assertEquals(listOf("Pay up to 0.25% of the router's USDC balance to you"), steps.lines, contract)
            assertEquals(emptyList(), steps.warnings, contract)
        }
        listOf(UR_V1_2, UR_V2).forEach { contract ->
            val steps = assertNotNull(stepsOfParts(contract, byteArrayOf(PAY_PORTION_FULL), listOf(tokenInput(SIGNER))), contract)
            assertTrue(steps.lines.single().startsWith("Unknown command 0x07: raw input 0x"), steps.lines.single())
        }
    }

    /** #2302: 2.1.x masks a command with 0x7f, so bit 0x40 names another command type, which the router does not run (InvalidCommandType). */
    @Test
    fun aCommandByteWithBit0x40SetIsACommandOfItsOwnOn2_1() {
        UR_2_1.forEach { contract ->
            listOf(0x44, 0xc4).forEach { byte ->
                val steps = assertNotNull(stepsOfParts(contract, byteArrayOf(byte.toByte()), listOf(tokenInput(SIGNER, BigInteger.ZERO))), contract)

                assertTrue(steps.lines.single().startsWith("Unknown command 0x44: raw input 0x"), steps.lines.single())
                assertEquals(listOf("command 0x44 in this router call"), steps.unreadCommands)
            }
        }
        // V2 masks it with 0x3f, so the same byte is SWEEP.
        assertEquals(
            listOf("Sweep all USDC held by the router to you"),
            assertNotNull(stepsOfParts(UR_V2, byteArrayOf(0x44), listOf(tokenInput(SIGNER, BigInteger.ZERO)))).lines,
        )
    }

    /** #2302: PAY_PORTION_FULL_PRECISION pays balance * portion / 1e18, refuses a portion above 1e18, and pays nothing for 0. */
    @Test
    fun aFullPrecisionPortionIsShownExactlyAndRefusedAboveTheWholeBalance() {
        val whole = BigInteger.TEN.pow(18)
        val swap = withHopPrices(v3ExactInInput(WETH_TO_USDC, ADDRESS_THIS, limit = SOME_OUT))
        UR_2_1.forEach { contract ->
            fun portion(value: BigInteger) =
                assertNotNull(stepsOfParts(contract, byteArrayOf(V3_SWAP, PAY_PORTION_FULL), listOf(swap, tokenInput(SIGNER, value))), contract)

            val all = portion(whole)
            assertEquals("Pay up to 100% of the router's USDC balance to you", all.lines[1])
            assertFalse(all.leavesInRouter, contract)
            assertTrue(portion(whole.subtract(BigInteger.ONE)).leavesInRouter, contract)
            assertEquals("Pay up to 99.9999999999999999% of the router's USDC balance to you", portion(whole.subtract(BigInteger.ONE)).lines[1])
            assertEquals("Pay up to 0.0000000000000001% of the router's USDC balance to you", portion(BigInteger.ONE).lines[1])
            assertEquals("Pay up to 0% of the router's USDC balance to you", portion(BigInteger.ZERO).lines[1])

            val refused = portion(whole.add(BigInteger.ONE))
            assertTrue(refused.lines[1].startsWith("Command 0x07 could not be read: raw input 0x"), refused.lines[1])
            assertEquals(
                listOf("Command 0x07 pays more than 100% of the router's balance, so the router would revert. Its raw input is under Details."),
                refused.warnings,
            )
        }
    }

    /** #2302: a 2.1.x swap takes a sixth argument; an empty list of minimum prices sets none, and the swap reads as on V2. */
    @Test
    fun aSwapOn2_1ReadsItsSixthArgumentAndOneWithoutItDoesNotDecode() {
        val swaps = listOf(
            V3_SWAP to v3ExactInInput(WETH_TO_USDC, SIGNER),
            0x01.toByte() to v3ExactInInput(USDC_TO_WETH, OTHER, amountIn = ONE_ETH, limit = ONE_ETH),
            0x08.toByte() to v2Input(listOf(USDC, WETH, ETHG), SIGNER, BigInteger.valueOf(2_000_000), payerIsUser = true),
            0x09.toByte() to v2Input(listOf(USDC, WETH), OTHER, ONE_ETH, limit = BigInteger.TEN),
        )
        swaps.forEach { (command, input) ->
            val onV2 = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(command), listOf(input)))
            UR_2_1.forEach { contract ->
                val read = assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(withHopPrices(input))))
                assertEquals(onV2.lines, read.lines, contract)
                assertEquals(onV2.warnings, read.warnings, contract)
                assertEquals(onV2.unshown, read.unshown, contract)

                val fiveArguments = assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(input)))
                assertTrue(fiveArguments.lines.single().startsWith("Command ${"0x%02x".format(command)} could not be read: raw input 0x"), fiveArguments.lines.single())
            }
            // V2 reads five arguments, so a sixth does not decode there.
            val sixOnV2 = assertNotNull(stepsOfParts(UR_V2, byteArrayOf(command), listOf(withHopPrices(input))))
            assertTrue(sixOnV2.lines.single().startsWith("Command ${"0x%02x".format(command)} could not be read: raw input 0x"), sixOnV2.lines.single())
        }
    }

    /**
     * #2302: a 2.1.x swap that sets minimum prices per hop is shown raw: the router reverts when there is not one price per hop
     * (V3SwapRouter.sol :109-112, V2SwapRouter.sol :76-78), and Lensly does not show the prices yet.
     */
    @Test
    fun aSwapOn2_1ThatSetsMinimumPricesPerHopIsShownRawWithItsReason() {
        val price = BigInteger.TEN.pow(36)
        val first = withHopPrices(v3ExactInInput(WETH_TO_USDC, SIGNER))
        val cases = listOf(
            // One pool: one price fits, two do not.
            Triple(V3_SWAP, v3ExactInInput(WETH_TO_USDC, SIGNER), 1),
            Triple(0x01.toByte(), v3ExactInInput(USDC_TO_WETH, SIGNER, limit = ONE_ETH), 1),
            // Three tokens, two hops.
            Triple(0x08.toByte(), v2Input(listOf(USDC, WETH, ETHG), SIGNER, BigInteger.TEN), 2),
            Triple(0x09.toByte(), v2Input(listOf(USDC, WETH, ETHG), SIGNER, BigInteger.TEN), 2),
        )
        UR_2_1.forEach { contract ->
            cases.forEach { (command, input, hops) ->
                fun steps(prices: Int) = assertNotNull(
                    stepsOfParts(contract, byteArrayOf(V3_SWAP, command), listOf(first, withHopPrices(input, List(prices) { price }))),
                    contract,
                )
                val name = "0x%02x".format(command)

                val set = steps(hops)
                assertTrue(set.lines[0].startsWith("Swap up to 1 WETH"), set.lines[0])
                assertTrue(set.lines[1].startsWith("Command $name could not be read: raw input 0x"), set.lines[1])
                assertEquals(
                    listOf("Command $name sets a minimum price for each hop, which Lensly does not show yet. Its raw input is under Details."),
                    set.warnings,
                )
                assertTrue(set.described, contract)

                val misfit = steps(hops + 1)
                assertEquals(
                    listOf("Command $name sets a minimum price for ${hops + 1} hops, which is not one for each hop of its route, so the router would revert. Its raw input is under Details."),
                    misfit.warnings,
                )
            }
        }
    }

    /**
     * #2416: the router checks the length of the minimum prices per hop before it swaps or pays (V3SwapRouter.sol :109-112,
     * V2SwapRouter.sol :76-86), so a swap that is wrong in both gets the reason for its prices, and one whose prices fit its route gets
     * the reason for its amount.
     */
    @Test
    fun aSwapOn2_1GetsTheReasonTheRouterChecksFirst() {
        val price = BigInteger.TEN.pow(36)
        val v2 = 0x08.toByte()
        // A 43-byte path of one pool and an amount of 0; and two tokens, paid by the signer, with more than Permit2 can move.
        val v3Input = v3ExactInInput(WETH_TO_USDC, SIGNER, amountIn = BigInteger.ZERO)
        val v2Swap = v2Input(listOf(USDC, WETH), SIGNER, BigInteger.ONE.shiftLeft(160), payerIsUser = true)
        fun warnings(contract: String, command: Byte, input: ByteArray, prices: Int) =
            assertNotNull(stepsOfParts(contract, byteArrayOf(command), listOf(withHopPrices(input, List(prices) { price }))), contract).warnings
        fun reason(command: Byte, why: String) =
            listOf("Command ${"0x%02x".format(command)} $why, so the router would revert. Its raw input is under Details.")
        val misfit = "sets a minimum price for 2 hops, which is not one for each hop of its route"
        UR_2_1.forEach { contract ->
            assertEquals(reason(V3_SWAP, misfit), warnings(contract, V3_SWAP, v3Input, 2), contract)
            assertEquals(reason(v2, misfit), warnings(contract, v2, v2Swap, 2), contract)
            assertEquals(reason(V3_SWAP, "swaps an amount of 0"), warnings(contract, V3_SWAP, v3Input, 1), contract)
            assertEquals(reason(v2, "takes more from you than Permit2 can move"), warnings(contract, v2, v2Swap, 1), contract)
        }
    }

    /**
     * #2302: 2.1.x runs the v4 swap at 0x10 with its own v4-periphery, whose swap structs add a minimum price per hop, so the V2 swap's
     * input does not read there: the command is shown raw, not as an unknown command and not with V2's fields.
     */
    @Test
    fun theV2V4SwapIsShownRawOn2_1WhoseV4PeripheryDecodesAnotherStruct() {
        UR_2_1.forEach { contract ->
            val steps = assertNotNull(stepsOf(StepVectors.UR_V2_V4, contract), contract)

            assertTrue(steps.lines[1].startsWith("Command 0x10 could not be read: raw input 0x"), steps.lines[1])
            assertEquals(listOf("Lensly cannot read the input of command 0x10. Its raw input is under Details."), steps.warnings)
        }
    }

    /** #2302: 2.1.x calls Permit2 with `.call` and checks balances as V2 does, so the allow-revert note is said on the same commands. */
    @Test
    fun theAllowRevertFlagIsSaidOn2_1WhereItIsOnV2() {
        val permit = abiAddressWord(USDC) + abiWord(BigInteger.TEN.pow(6)) + abiWord(BigInteger.valueOf(1_800_000_000L)) +
            abiWord(BigInteger.ZERO) + abiAddressWord(UR_V2) + abiWord(BigInteger.ZERO) +
            abiWord(BigInteger.valueOf(7L * ABI_WORD)) + abiWord(BigInteger.ZERO)
        val check = abiAddressWord(SIGNER) + abiAddressWord(ETHG) + abiWord(BigInteger.valueOf(7L))
        UR_2_1.forEach { contract ->
            listOf(0x8a to permit, 0x8e to check).forEach { (byte, input) ->
                val line = assertNotNull(stepsOfParts(contract, byteArrayOf(byte.toByte()), listOf(input))).lines.single()
                assertTrue(line.endsWith("(if it fails, the rest of the batch still runs)"), line)
            }
            val portion = assertNotNull(stepsOfParts(contract, byteArrayOf(0x87.toByte()), listOf(tokenInput(SIGNER, BigInteger.ONE)))).lines.single()
            assertFalse(portion.contains("if it fails"), portion)
        }
    }

    /** #2302: PAY_PORTION and PAY_PORTION_FULL_PRECISION can pay the same share: the command a line shows must tell which. */
    @Test
    fun aBipsPortionAndAFullPrecisionPortionOfTheSameShareTellTheirLinesApart() {
        val bips = assertNotNull(stepsOfParts(UR_2_1_1, byteArrayOf(PAY_PORTION), listOf(tokenInput(SIGNER, BigInteger.valueOf(25))))).lines
        val full = assertNotNull(stepsOfParts(UR_2_1_1, byteArrayOf(PAY_PORTION_FULL), listOf(tokenInput(SIGNER, BigInteger.valueOf(25) * BigInteger.TEN.pow(14))))).lines

        assertEquals(listOf("Pay 0.25% of the router's USDC balance to you"), bips)
        assertNotEquals(bips, full)
    }
}
