package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import app.airvault.chains.evm.signer.ContractCall
import app.lensly.core.wallet.toHex
import java.math.BigInteger

/**
 * Steps for `execute(bytes,bytes[],uint256)` on the Uniswap Universal Router. The router runs each command in `commands` on the input at
 * the same index of `inputs`, in order. A command is its low six bits, and its top bit lets that command fail without failing the batch.
 * Each input is ABI-encoded for its command, and it is read with the same bounded decoder as a whitelisted call.
 *
 * Layouts and semantics follow Uniswap/universal-router at b122a8d2a5 for Universal Router V2 (`contracts/base/Dispatcher.sol`,
 * `contracts/UniversalRouter.sol`, `contracts/modules/Payments.sol`, `contracts/modules/Permit2Payments.sol`, the V2 and V3 swap routers,
 * `contracts/libraries/Commands.sol`), and at 95f11c0865 for V1.2. The two agree on commands 0x00 to 0x0e. They differ from 0x10 on: V2 runs
 * the v4 swap at 0x10, and V1.2 runs marketplace commands there, which Lensly does not read. Permit2 structs follow
 * Uniswap/permit2 `IAllowanceTransfer.sol`.
 *
 * Each command that moves the router's tokens is one [RouterEffect], which [StepCall.apply] records and shows.
 *
 * A command Lensly does not read is shown as "Unknown command", with its raw input, and the review warns. A command whose input does not
 * decode is shown the same way. Neither hides the rest of the batch.
 */
internal object UniversalRouterSteps {
    private const val EXECUTE_SELECTOR = "0x3593564c"
    private const val EXECUTE_SIGNATURE = "execute(bytes,bytes[],uint256)"
    private const val COMMAND_MASK = 0x3f
    private const val ALLOW_REVERT_FLAG = 0x80
    private const val ALLOW_REVERT_NOTE = " (if it fails, the rest of the batch still runs)"
    private const val SELECTOR_BYTES = 4
    private val DEADLINE_EXEMPTION = Exemption("Router deadline", "The router checks it before it runs the commands.")
    private val PERMIT_SIGNATURE_EXEMPTION = Exemption("Permit signature", "Permit2 checks it against the permit.")
    private val SIG_DEADLINE_EXEMPTION = Exemption("Permit signature deadline", "Permit2 checks it when the permit is used.")
    /** Each detail of a batch permit has its own nonce, so each gets its own [Exemption]. */
    private fun nonceExemption() = Exemption("Permit nonce", "Permit2 checks it against its stored nonce.")

    /** The two router deployments approved on Ethereum mainnet, by chain and address. */
    private enum class Dialect { V1_2, V2 }

    private val DEPLOYMENTS: Map<Pair<Long, String>, Dialect> = mapOf(
        (1L to "0x3fc91a3afd70395cd496c647d5a6cc9d4b2b7fad") to Dialect.V1_2,
        (1L to "0x66a9893cc07d91d95644aedd05d03f95e1dba8af") to Dialect.V2,
    )

    /** The input of each command, as the ABI of its layout reads it. Each is prefixed by a selector before it is decoded. */
    private val V3_EXACT_IN = params(
        "recipient" to "address", "amountIn" to "uint256", "amountOutMin" to "uint256", "path" to "bytes", "payerIsUser" to "bool",
    )
    private val V3_EXACT_OUT = params(
        "recipient" to "address", "amountOut" to "uint256", "amountInMax" to "uint256", "path" to "bytes", "payerIsUser" to "bool",
    )
    private val V2_EXACT_IN = params(
        "recipient" to "address", "amountIn" to "uint256", "amountOutMin" to "uint256", "path" to "address[]", "payerIsUser" to "bool",
    )
    private val V2_EXACT_OUT = params(
        "recipient" to "address", "amountOut" to "uint256", "amountInMax" to "uint256", "path" to "address[]", "payerIsUser" to "bool",
    )
    private val PERMIT2_TRANSFER = params("token" to "address", "recipient" to "address", "amount" to "uint160")
    private val PERMIT2_BATCH = params("permitBatch" to "((address,uint160,uint48,uint48)[],address,uint256)", "signature" to "bytes")
    private val PERMIT2_SINGLE = params("permitSingle" to "((address,uint160,uint48,uint48),address,uint256)", "signature" to "bytes")
    private val PERMIT2_TRANSFER_BATCH = params("batchDetails" to "(address,address,uint160,address)[]")
    private val TOKEN_RECIPIENT_AMOUNT = params("token" to "address", "recipient" to "address", "amount" to "uint256")
    private val RECIPIENT_AMOUNT = params("recipient" to "address", "amount" to "uint256")
    private val BALANCE_CHECK = params("owner" to "address", "token" to "address", "minBalance" to "uint256")

    /** The steps of [call] when it is a Universal Router `execute` call on an approved deployment, and null for any other call. */
    fun describe(call: StepCall, selector: String, signature: String): Step? {
        val dialect = DEPLOYMENTS[call.chainId to call.contract] ?: return null
        if (selector != EXECUTE_SELECTOR || signature != EXECUTE_SIGNATURE) return null
        call.exempt(2, DEADLINE_EXEMPTION)
        val commands = call.bytes(0)
        val inputs = call.items(1).onEach { it.bytes() }
        if (commands.size != inputs.size) {
            return Step.Unread(listOf("The router call has ${commands.size} commands and ${inputs.size} inputs, so the router would revert"))
        }
        if (commands.isEmpty()) return line { text("No commands: the router does nothing") }
        // After the early returns above, which never reported a leftover: the sent ETH enters the router log only for the steps that are shown.
        call.keepSent()
        return Step.Batch.each(inputs) { index, input ->
            val command = commands[index].toInt() and 0xff
            val type = command and COMMAND_MASK
            val step = stepOf(dialect, type, input.bytes(), call)
            if (command and ALLOW_REVERT_FLAG != 0 && failsWithoutRevert(dialect, type)) noted(step) else step
        }
    }

    /** [step] with [ALLOW_REVERT_NOTE] after the text of each of its lines. */
    private fun noted(step: Step): Step = when (step) {
        is Step.Line -> step.noted(ALLOW_REVERT_NOTE)
        is Step.Unread -> step
        is Step.Batch -> step.map(::noted)
    }

    /** The caution the review shows for a command Lensly does not read. The owner ticks its check before signing. */
    internal fun unreadCommandWarning(command: String): String =
        "Lensly cannot read command $command in this router call. Its raw input is under Details."

    /**
     * Whether a failure of this command comes back as success=false, which the allow-revert flag lets the batch pass. Every other command
     * reverts the batch on failure, flag or not. The Permit2 permits are a `.call` in V2 and a direct call in V1.2, which reverts. A command
     * Lensly does not read is not listed, so its step gets no note.
     */
    private fun failsWithoutRevert(dialect: Dialect, type: Int): Boolean = when (type) {
        0x0e -> true
        0x03, 0x0a -> dialect == Dialect.V2
        else -> false
    }

    private fun stepOf(dialect: Dialect, type: Int, input: ByteArray, call: StepCall): Step {
        val command = "0x" + "%02x".format(type)
        val known = type in 0x00..0x06 || type in 0x08..0x0e || (dialect == Dialect.V2 && type == 0x10)
        if (!known) {
            return line {
                text("Unknown command $command: raw input 0x${input.toHex()}")
                unreadCommand(command)
            }
        }
        // A known command whose input does not decode is shown as raw input too, and it warns the same way.
        val step = call.ledger.nested {
            try {
                decode(type, input, call)
            } catch (e: RuntimeException) {
                null
            }
        }
        return step ?: line {
            text("Command $command could not be read: raw input 0x${input.toHex()}")
            warning("Lensly cannot read the input of command $command. Its raw input is under Details.")
        }
    }

    private fun decode(type: Int, input: ByteArray, call: StepCall): Step? = when (type) {
        0x00 -> v3Swap(input, call, exactIn = true)
        0x01 -> v3Swap(input, call, exactIn = false)
        0x02 -> permit2Transfer(input, call)
        0x03 -> permitBatch(input, call)
        0x04 -> sweep(input, call)
        0x05 -> transfer(input, call)
        0x06 -> payPortion(input, call)
        0x08 -> v2Swap(input, call, exactIn = true)
        0x09 -> v2Swap(input, call, exactIn = false)
        0x0a -> permitSingle(input, call)
        0x0b -> wrapEth(input, call)
        0x0c -> unwrapWeth(input, call)
        0x0d -> permit2TransferBatch(input, call)
        0x0e -> balanceCheck(input, call)
        0x10 -> v4Swap(input, call)
        else -> null
    }

    private fun v3Swap(input: ByteArray, call: StepCall, exactIn: Boolean): Step? {
        val values = read(input, call, if (exactIn) V3_EXACT_IN else V3_EXACT_OUT) ?: return null
        val route = v3Route(values[3].bytes()) ?: return null
        // An exact-output path lists the token it pays out first, so the trade reads from its other end.
        val trade = if (exactIn) route else route.reversed()
        val payerIsUser = values[4].word() == BigInteger.ONE
        return call.apply(RouterEffect.UniversalRouterV3Swap(trade, values[0].address(), values[1].word(), values[2].word(), exactIn, payerIsUser))
    }

    private fun v2Swap(input: ByteArray, call: StepCall, exactIn: Boolean): Step? {
        val values = read(input, call, if (exactIn) V2_EXACT_IN else V2_EXACT_OUT) ?: return null
        val path = values[3].items().map { it.address() }
        if (path.size < 2) return null
        val payerIsUser = values[4].word() == BigInteger.ONE
        return call.apply(RouterEffect.UniversalRouterV2Swap(path, values[0].address(), values[1].word(), values[2].word(), exactIn, payerIsUser))
    }

    private fun permit2Transfer(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, PERMIT2_TRANSFER) ?: return null
        return call.apply(RouterEffect.UniversalRouterPermit2Transfer(values[0].address(), values[1].address(), values[2].word()))
    }

    private fun permitBatch(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, PERMIT2_BATCH) ?: return null
        // The batch is (details, spender, sigDeadline), and each detail is (token, amount, expiration, nonce).
        val batch = values[0].items()
        batch[2].exempt(SIG_DEADLINE_EXEMPTION)
        values[1].exempt(PERMIT_SIGNATURE_EXEMPTION)
        val who = spenderName(call, batch[1].address())
        val details = batch[0].items()
        if (details.isEmpty()) return line { text("Approve nothing: the permit holds no details") }
        return Step.Batch.each(details) { _, detail -> permitLine(call, who, detail.items()) }
    }

    private fun permitSingle(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, PERMIT2_SINGLE) ?: return null
        // The single permit is (details, spender, sigDeadline), and the details are (token, amount, expiration, nonce).
        val single = values[0].items()
        single[2].exempt(SIG_DEADLINE_EXEMPTION)
        values[1].exempt(PERMIT_SIGNATURE_EXEMPTION)
        return permitLine(call, spenderName(call, single[1].address()), single[0].items())
    }

    /** How an approval names [spender]: the router itself by name, and any other spender by its short address. */
    private fun spenderName(call: StepCall, spender: String): String =
        if (spender == call.contract) "the Universal Router" else shortAddress(spender)

    /** The approval line of one permit [detail] to [who]. An amount that [ContractCall.isUnlimited] reads as unlimited warns. */
    private fun permitLine(call: StepCall, who: String, detail: List<StepValue>): Step {
        detail[3].exempt(nonceExemption())
        val token = detail[0].address()
        val amount = detail[1].word()
        val until = untilText(detail[2].word())
        val unlimited = ContractCall.isUnlimited(amount)
        val quantity = if (unlimited) "unlimited" else call.quantity(amount, token)
        val warnings = if (unlimited) {
            listOf("${ContractCall.UNLIMITED_APPROVAL_PREFIX} $who can spend all of your ${call.symbolOf(token)} until $until")
        } else {
            emptyList()
        }
        return line {
            text("Approve $who to spend ${call.symbolOf(token)} amount $quantity until $until")
            warnings.forEach { warning(it) }
        }
    }

    private fun sweep(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, TOKEN_RECIPIENT_AMOUNT) ?: return null
        return call.apply(RouterEffect.UniversalRouterSweep(values[0].address(), values[1].address(), values[2].word()))
    }

    private fun transfer(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, TOKEN_RECIPIENT_AMOUNT) ?: return null
        return call.apply(RouterEffect.UniversalRouterTransfer(values[0].address(), values[1].address(), values[2].word()))
    }

    private fun payPortion(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, TOKEN_RECIPIENT_AMOUNT) ?: return null
        return call.apply(RouterEffect.UniversalRouterPayPortion(values[0].address(), values[1].address(), values[2].word()))
    }

    private fun wrapEth(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, RECIPIENT_AMOUNT) ?: return null
        return call.apply(RouterEffect.UniversalRouterWrapEth(values[0].address(), values[1].word()))
    }

    private fun unwrapWeth(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, RECIPIENT_AMOUNT) ?: return null
        return call.apply(RouterEffect.UniversalRouterUnwrapWeth(values[0].address(), values[1].word()))
    }

    private fun permit2TransferBatch(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, PERMIT2_TRANSFER_BATCH) ?: return null
        // Each detail is (from, to, amount, token). Permit2 takes the recipient as it is, so it is not mapped as the router's flags are.
        val details = values[0].items()
        if (details.isEmpty()) return line { text("Transfer nothing via Permit2") }
        return Step.Batch.each(details) { _, item ->
            val detail = item.items()
            // Permit2 takes the recipient as it is, so only the router's own address keeps the tokens there, and the flag 0x…02 does not.
            call.apply(RouterEffect.UniversalRouterPermit2TransferBatchItem(detail[0].address(), detail[1].address(), detail[2].word(), detail[3].address()))
        }
    }

    private fun balanceCheck(input: ByteArray, call: StepCall): Step? {
        val values = read(input, call, BALANCE_CHECK) ?: return null
        val owner = call.who(values[0].address())
        val token = values[1].address()
        val minimum = values[2].word()
        return line { text("Require $owner to hold at least ${call.amount(minimum, token)}") }
    }

    /** The steps of a v4 swap, one per action, or null when any of its actions cannot be read. */
    private fun v4Swap(input: ByteArray, call: StepCall): Step? = V4SwapSteps.describe(input, call)

    /**
     * The inputs of a command, read with [layout] and registered in the ledger of [call]. The selector the decoder expects is four zero
     * bytes. Null when they do not decode.
     */
    private fun read(input: ByteArray, call: StepCall, layout: List<WhitelistParam>): List<StepValue>? {
        val calldata = ByteArray(SELECTOR_BYTES) + input
        return (AbiDecoder.decode(calldata, layout) as? CallDecode.Ok)?.let { call.ledger.register(it.params) }
    }

    private fun params(vararg fields: Pair<String, String>): List<WhitelistParam> =
        fields.map { (name, type) -> WhitelistParam(name, type) }
}
