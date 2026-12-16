package app.lensly.core.registry

import app.airvault.abi.WhitelistParam
import app.airvault.chains.evm.signer.ContractCall
import java.math.BigInteger

/**
 * Steps for `execute(bytes,bytes[],uint256)` on the Uniswap Universal Router. The router runs each command in `commands` on the input at
 * the same index of `inputs`, in order. A command is its low six bits (seven on 2.1.x), and its top bit lets that command fail without
 * failing the batch. Each input is ABI-encoded for its command, and it is read with the same bounded decoder as a whitelisted call.
 *
 * Layouts and semantics follow Uniswap/universal-router at b122a8d2a5 for Universal Router V2 (`contracts/base/Dispatcher.sol`,
 * `contracts/UniversalRouter.sol`, `contracts/modules/Payments.sol`, `contracts/modules/Permit2Payments.sol`, the V2 and V3 swap routers,
 * `contracts/libraries/Commands.sol`), at 95f11c0865 for V1.2, and at 999d561c3a for 2.1.1 (2.1.2, 802fe4c18f, has the same contracts).
 * They agree on commands 0x00 to 0x0e, except that 2.1.x swaps (0x00, 0x01, 0x08, 0x09) take a sixth argument, a minimum price per hop,
 * and 2.1.x adds PAY_PORTION_FULL_PRECISION at 0x07. They differ from 0x10 on: V2 and 2.1.x run the v4 swap at 0x10, each with the
 * v4-periphery its source pins ([V4_PERIPHERIES]), and V1.2 runs marketplace commands there, which Lensly does not read.
 * Permit2 structs follow Uniswap/permit2 `IAllowanceTransfer.sol`.
 *
 * Each command that moves the router's tokens is one [RouterEffect], which [StepCall.apply] records and shows.
 *
 * Each line shows every value its command decodes (FS-660 property 2). `commands` is read one byte at a time ([StepValue.eachByte]), and
 * each command's line shows its command type by its first words, with any flags of the byte left unshown with their reason ([commandType]); each input is read from its own bytes ([StepValue.arguments]), and its line
 * shows each argument by a [Display]. A command Lensly does not read shows its input raw. Four values that hold the one value that changes
 * nothing are left unshown as a [Default], with no caution row: a minimum of 0, a recipient that pays the signer, a payer flag of false
 * (the router pays), and the spender of a batch permit that holds no details. The v4 swap (command 0x10) hands its byte, its input and
 * the deployment's v4-periphery to [V4SwapSteps].
 *
 * A command Lensly does not read is shown as "Unknown command", with its raw input, and the review warns. A command whose input does not
 * decode is shown the same way, and so is one the router always reverts on, with the same warning. None hides the rest of the batch.
 */
internal object UniversalRouterSteps {
    private const val EXECUTE_SELECTOR = "0x3593564c"
    private const val EXECUTE_SIGNATURE = "execute(bytes,bytes[],uint256)"
    private const val ALLOW_REVERT_FLAG = 0x80
    private const val ALLOW_REVERT_NOTE = " (if it fails, the rest of the batch still runs)"

    /** The largest Permit2 amount, type(uint160).max, which Permit2 never spends down: an unlimited allowance. */
    private val MAX_UINT160: BigInteger = BigInteger.ONE.shiftLeft(160).subtract(BigInteger.ONE)

    /**
     * The first amount a v3 swap cannot pass to the pool: the router casts it to int256 with `toInt256`, which reverts at 2^255 or more.
     * It is also the first output no v3 pool pays out, so an exact input whose minimum output is this or more always reverts (#2482).
     */
    private val INT256_LIMIT: BigInteger = BigInteger.ONE.shiftLeft(255)
    /*
     * Each value the steps leave unshown gets an [Exemption] of its own, made where it is exempted: each permit of a call has its own
     * signature and signature deadline, each detail of a batch permit its own nonce, and each flagged command its own flags (#2306).
     */
    private fun deadlineExemption() = Exemption("Router deadline", "The router checks it before it runs the commands.")
    private fun permitSignatureExemption() = Exemption("Permit signature", "Permit2 checks it against the permit.")
    private fun sigDeadlineExemption() = Exemption("Permit signature deadline", "Permit2 checks it when the permit is used.")
    private fun commandFlagsExemption() = Exemption(
        "Command flags",
        "The router reads only the allow-revert flag from them, and a line notes it where it lets the rest of the batch run after a failure.",
    )
    private fun nonceExemption() = Exemption("Permit nonce", "Permit2 checks it against its stored nonce.")

    /**
     * The router versions Lensly approves, each with the mask its router reads a command's type with (`COMMAND_TYPE_MASK`): six bits on V1.2
     * and V2, seven on 2.1.x (2.1.1 and 2.1.2, whose router contracts are the same).
     */
    private enum class Dialect(val mask: Int) { V1_2(0x3f), V2(0x3f), V2_1(0x7f) }

    private val DEPLOYMENTS: Map<Pair<Long, String>, Dialect> = mapOf(
        (1L to "0x3fc91a3afd70395cd496c647d5a6cc9d4b2b7fad") to Dialect.V1_2,
        (1L to "0x66a9893cc07d91d95644aedd05d03f95e1dba8af") to Dialect.V2,
        (1L to "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca") to Dialect.V2_1,
        (1L to "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85") to Dialect.V2_1,
    )

    /** The v4-periphery that each deployment with a v4 swap runs it with: the `lib/v4-periphery` its source pins. V1.2 has no v4 swap. */
    private val V4_PERIPHERIES: Map<Pair<Long, String>, V4SwapSteps.Periphery> = mapOf(
        (1L to "0x66a9893cc07d91d95644aedd05d03f95e1dba8af") to V4SwapSteps.Periphery.AT_4D85E047,
        (1L to "0x4c82d1fbfe28c977cbb58d8c7ff8fcf9f70a2cca") to V4SwapSteps.Periphery.AT_3231810E,
        (1L to "0x23617e59a5925b2a4bf75d73ff6711cd0b29de85") to V4SwapSteps.Periphery.AT_545A5D2A,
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
    private val TOKEN_RECIPIENT_MINIMUM = params("token" to "address", "recipient" to "address", "amountMin" to "uint160")
    private val RECIPIENT_AMOUNT = params("recipient" to "address", "amount" to "uint256")
    private val BALANCE_CHECK = params("owner" to "address", "token" to "address", "minBalance" to "uint256")

    /** The sixth argument of each v2 and v3 swap on 2.1.x: a minimum price for each hop of the route, or none when it is empty. */
    private val MIN_HOP_PRICES = params("minHopPriceX36" to "uint256[]")

    /**
     * The first words of each command's line, by its command type: the words of the branch the command byte chose. A command's step shows its
     * byte by these words ([commandVerb]).
     */
    private val COMMAND_VERBS: Map<Int, String> = mapOf(
        0x00 to "Swap ",
        0x01 to "Swap ",
        0x02 to "Transfer ",
        0x03 to "Approve ",
        0x04 to "Sweep ",
        0x05 to "Transfer ",
        0x06 to "Pay ",
        0x07 to "Pay up to ",
        0x08 to "Swap ",
        0x09 to "Swap ",
        0x0a to "Approve ",
        0x0b to "Wrap ",
        0x0c to "Unwrap ",
        0x0d to "Transfer ",
        0x0e to "Require ",
    )

    /** An empty `commands` value, shown by the words that say there is none. */
    private val NO_COMMANDS = Display.Empty("No commands")

    /** A PERMIT2_TRANSFER_FROM_BATCH input of an empty list, shown by the words that say it moves nothing. */
    private val NO_DETAILS = Display.Empty("nothing", Display.Empty.EMPTY_LIST)

    /** The steps of [call] when it is a Universal Router `execute` call on an approved deployment, and null for any other call. */
    fun describe(call: StepCall, selector: String, signature: String): Step? {
        val dialect = DEPLOYMENTS[call.chainId to call.contract] ?: return null
        if (selector != EXECUTE_SELECTOR || signature != EXECUTE_SIGNATURE) return null
        call.exempt(2, deadlineExemption())
        val commands = call.arg(0)
        val inputs = call.items(1)
        val count = commands.peekBytes().size
        if (count != inputs.size) return Step.Unread(listOf(UNREADABLE_CALL))
        // After the early return above, where the router reverts: the sent ETH enters the held set, also for a call of no commands,
        // which the router runs without reverting and so leaves the ETH in the router (#2310).
        call.keepSent()
        if (count == 0) {
            return line {
                shown(commands, NO_COMMANDS)
                text(": the router does nothing")
            }
        }
        // Each command is a part of its own, which the step of that command shows, so the steps show every byte of `commands`.
        val parts = commands.eachByte()
        return Step.Batch.each(inputs) { index, input ->
            val command = parts[index].peekWord().toInt()
            val type = commandType(parts[index], dialect.mask)
            val step = stepOf(dialect, command and dialect.mask, type, input, call)
            if (command and ALLOW_REVERT_FLAG != 0 && failsWithoutRevert(dialect, command and dialect.mask)) noted(step) else step
        }
    }

    /**
     * The part of the command byte [part] that its line shows: the byte itself when it holds only a command type, and otherwise its type,
     * split from its flags ([StepValue.split]), which are left unshown with their reason. The router reads the type from the bits of its
     * [mask] ([Dialect.mask]) and only the allow-revert flag from the rest, so a line that shows the type identifies the command the router runs.
     */
    private fun commandType(part: StepValue, mask: Int): StepValue {
        if (part.peekWord().toInt() and mask.inv() == 0) return part
        val (type, flags) = part.split(BigInteger.valueOf(mask.toLong()))
        flags.exempt(commandFlagsExemption())
        return type
    }

    /** The first words of the line of the command type [type] holds ([commandType]), as a choice keyed on that type. */
    internal fun commandVerb(type: StepValue): Display.Identifying =
        Display.Choice(mapOf(type.peekWord() to COMMAND_VERBS.getValue(type.peekWord().toInt())))

    /** The command type [type] holds ([commandType]) as its 0x hex, as the lines of a command Lensly cannot read name it. */
    private fun numbered(type: StepValue): Display.Identifying = Display.Choice(mapOf(type.peekWord() to hexOf(type.peekWord().toInt())))

    private fun hexOf(type: Int): String = "0x" + "%02x".format(type)

    /** [step] with [ALLOW_REVERT_NOTE] after the text of each of its lines. */
    private fun noted(step: Step): Step = when (step) {
        is Step.Line -> step.noted(ALLOW_REVERT_NOTE)
        is Step.Unread -> step
        is Step.Batch -> step.map(::noted)
    }

    /** The caution for a call Lensly does not read, named by its [command] phrase. The owner ticks its check before signing. */
    internal fun unreadCommandWarning(command: String): String =
        "Lensly cannot read $command. Its raw input is under Details."

    /**
     * Whether a failure of this command comes back as success=false, which the allow-revert flag lets the batch pass. Every other command
     * reverts the batch on failure, flag or not. The Permit2 permits are a `.call` in V2 and 2.1.x and a direct call in V1.2, which reverts.
     * A command Lensly does not read is not listed, so its step gets no note.
     */
    private fun failsWithoutRevert(dialect: Dialect, type: Int): Boolean = when (type) {
        0x0e -> true
        0x03, 0x0a -> dialect != Dialect.V1_2
        else -> false
    }

    /**
     * The step of the command [part] on its [input]. A command Lensly reads is read from the input's own bytes ([StepValue.arguments]), and
     * one it does not read, or whose input does not decode, shows [input] raw.
     */
    private fun stepOf(dialect: Dialect, type: Int, part: StepValue, input: StepValue, call: StepCall): Step {
        val command = hexOf(type)
        val known = type in 0x00..0x06 || type in 0x08..0x0e || (dialect != Dialect.V1_2 && type == 0x10) || (dialect == Dialect.V2_1 && type == 0x07)
        if (!known) {
            return line {
                text("Unknown command ")
                shown(part, numbered(part))
                text(": raw input ")
                shown(input, Display.Hex)
                unreadCommand("command $command in this router call")
            }
        }
        // A known command whose input does not decode is shown as raw input too, and it warns the same way, and so does one the router
        // always reverts on. A v4 swap Lensly does not show yet is a [Step.Unread] of its reason, which is then the warning. Either way the
        // command is read whole or not at all ([StepCall.nested]): it leaves no value in the ledger and no change in the held set (#2558).
        var reasons = listOf("Lensly cannot read the input of command $command. Its raw input is under Details.")
        val step = call.nested {
            when (val read = try { decode(dialect, type, part, input, call) } catch (e: RuntimeException) { null }) {
                is Step.Unread -> {
                    reasons = read.warnings
                    null
                }
                else -> read
            }
        }
        return step ?: line {
            text("Command ")
            shown(part, numbered(part))
            text(" could not be read: raw input ")
            shown(input, Display.Hex)
            reasons.forEach { warning(it) }
            unreadCommand("command $command in this router call")
        }
    }

    private fun decode(dialect: Dialect, type: Int, part: StepValue, input: StepValue, call: StepCall): Step? = when (type) {
        0x00 -> v3Swap(dialect, part, input, call, exactIn = true)
        0x01 -> v3Swap(dialect, part, input, call, exactIn = false)
        0x02 -> permit2Transfer(part, input, call)
        0x03 -> permitBatch(part, input, call)
        0x04 -> sweep(part, input, call)
        0x05 -> transfer(part, input, call)
        0x06 -> payPortion(dialect, part, input, call)
        0x07 -> payPortionFullPrecision(part, input, call)
        0x08 -> v2Swap(dialect, part, input, call, exactIn = true)
        0x09 -> v2Swap(dialect, part, input, call, exactIn = false)
        0x0a -> permitSingle(part, input, call)
        0x0b -> wrapEth(part, input, call)
        0x0c -> unwrapWeth(part, input, call)
        0x0d -> permit2TransferBatch(part, input, call)
        0x0e -> balanceCheck(part, input, call)
        0x10 -> V4SwapSteps.describe(part, input, call, V4_PERIPHERIES.getValue(call.chainId to call.contract))
        else -> null
    }

    private fun v3Swap(dialect: Dialect, part: StepValue, input: StepValue, call: StepCall, exactIn: Boolean): Step? {
        val values = input.arguments(swapLayout(dialect, if (exactIn) V3_EXACT_IN else V3_EXACT_OUT)) ?: return null
        val route = v3Route(values[3].peekBytes()) ?: return null
        // The pool reverts on an amount of 0, and the router's cast to int256 on 2^255 or more, but for an exact input of CONTRACT_BALANCE, which it swaps as its balance.
        // No pool holds the zero address, or one token twice, so the router's call to a pool of a path that names it or swaps a token for
        // itself reverts (#2469, #2478). An exact output reverts when the input pool asks for more than its maximum input, and a pool always
        // asks for more than 0. An exact input reverts when its minimum output is 2^255 or more, which no pool ever pays out (#2482).
        val reverts = values[1].peekWord().signum() == 0 ||
            (values[1].peekWord() >= INT256_LIMIT && !(exactIn && values[1].peekWord() == CONTRACT_BALANCE)) ||
            NATIVE_COIN in route.tokens ||
            route.tokens.zipWithNext().any { (a, b) -> a == b } ||
            (!exactIn && values[2].peekWord().signum() == 0) ||
            (exactIn && values[2].peekWord() >= INT256_LIMIT)
        if (reverts || setsHopPrices(dialect, values)) return null
        return call.apply(RouterEffect.UniversalRouterV3Swap(part, values[3], values[0], values[1], values[2], exactIn, values[4]))
    }

    private fun v2Swap(dialect: Dialect, part: StepValue, input: StepValue, call: StepCall, exactIn: Boolean): Step? {
        val values = input.arguments(swapLayout(dialect, if (exactIn) V2_EXACT_IN else V2_EXACT_OUT)) ?: return null
        val path = values[3].items()
        if (path.size < 2) return null
        // An exact input paid by the signer goes through Permit2, which moves at most a uint160: a larger amount, CONTRACT_BALANCE among them, reverts.
        val reverts = exactIn && values[4].peekBool() && values[1].peekWord() > MAX_UINT160
        if (reverts || setsHopPrices(dialect, values)) return null
        return call.apply(RouterEffect.UniversalRouterV2Swap(part, path, values[0], values[1], values[2], exactIn, values[4]))
    }

    /** The layout of a v2 or v3 swap on [dialect]: 2.1.x reads a sixth argument, [MIN_HOP_PRICES]. */
    private fun swapLayout(dialect: Dialect, layout: List<WhitelistParam>): List<WhitelistParam> =
        if (dialect == Dialect.V2_1) layout + MIN_HOP_PRICES else layout

    /**
     * Whether a swap on 2.1.x sets a minimum price per hop ([MIN_HOP_PRICES], at [values] index 5), which Lensly does not read. An empty
     * list sets no price and holds no value.
     */
    private fun setsHopPrices(dialect: Dialect, values: List<StepValue>): Boolean =
        dialect == Dialect.V2_1 && values[5].items().isNotEmpty()

    private fun permit2Transfer(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(PERMIT2_TRANSFER) ?: return null
        return call.apply(RouterEffect.UniversalRouterPermit2Transfer(part, values[0], values[1], values[2]))
    }

    private fun permitBatch(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(PERMIT2_BATCH) ?: return null
        // The batch is (details, spender, sigDeadline), and each detail is (token, amount, expiration, nonce).
        val batch = values[0].items()
        batch[2].exempt(sigDeadlineExemption())
        values[1].exempt(permitSignatureExemption())
        val details = batch[0].items()
        if (details.isEmpty()) {
            // A permit of no details approves nothing, so its spender changes nothing.
            values[0].unshownAsDefault(Default.PERMIT_NO_DETAILS, call)
            return line {
                shown(part, commandVerb(part))
                text("nothing: the permit holds no details")
            }
        }
        return Step.Batch.each(details) { _, detail -> permitLine(call, part, batch[1], detail.items(), inBatch = true) }
    }

    private fun permitSingle(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(PERMIT2_SINGLE) ?: return null
        // The single permit is (details, spender, sigDeadline), and the details are (token, amount, expiration, nonce).
        val single = values[0].items()
        single[2].exempt(sigDeadlineExemption())
        values[1].exempt(permitSignatureExemption())
        return permitLine(call, part, single[1], single[0].items(), inBatch = false)
    }

    /** How an approval names [spender]: the router itself by name, and any other spender by its full address. */
    internal fun spenderName(call: StepCall, spender: String): String =
        if (spender == call.contract) "the Universal Router" else fullAddress(spender)

    /**
     * The approval line of one permit [detail] to [spender], which the command [part] chose. An amount that [ContractCall.isUnlimited]
     * reads as unlimited warns. A detail of a batch permit ([inBatch]) ends with words that say so, which tell its line apart from the
     * single permit of the same detail.
     */
    private fun permitLine(call: StepCall, part: StepValue, spender: StepValue, detail: List<StepValue>, inBatch: Boolean): Step {
        detail[3].exempt(nonceExemption())
        val (token, amount, expiration) = detail
        // An amount of 0 leaves the spender nothing to move, so the line says that the permit removes the approval (#4083).
        val removes = amount.peekWord().signum() == 0
        return line {
            shown(part, if (removes) Display.Choice(mapOf(part.peekWord() to "Remove the approval of ")) else commandVerb(part))
            shown(spender, Display.Spender(call))
            text(" to spend ")
            shown(token, Display.Symbol(call))
            text(if (removes) " (amount " else " amount ")
            shown(amount, Display.Allowance(call, token.peekAddress(), unlimited = MAX_UINT160))
            text(if (removes) ", expiry " else " until ")
            shown(expiration, Display.Date)
            if (removes) text(")")
            if (inBatch) text(", in a batch permit")
            if (ContractCall.isUnlimited(amount.peekWord())) {
                val who = spenderName(call, spender.peekAddress())
                warning("${ContractCall.UNLIMITED_APPROVAL_PREFIX} $who can spend all of your ${call.symbolOf(token.peekAddress())} until ${untilText(expiration.peekWord())}")
            }
        }
    }

    private fun sweep(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(TOKEN_RECIPIENT_MINIMUM) ?: return null
        return call.apply(RouterEffect.UniversalRouterSweep(part, values[0], values[1], values[2]))
    }

    private fun transfer(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(TOKEN_RECIPIENT_AMOUNT) ?: return null
        // The router sends ETH as the value it is, CONTRACT_BALANCE among them, and it never holds 2^255 wei, so a larger value reverts.
        if (values[0].peekAddress() == NATIVE_COIN && values[2].peekWord() >= CONTRACT_BALANCE) return null
        return call.apply(RouterEffect.UniversalRouterTransfer(part, values[0], values[1], values[2]))
    }

    private fun payPortion(dialect: Dialect, part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(TOKEN_RECIPIENT_AMOUNT) ?: return null
        if (values[2].peekWord() > BPS_DENOMINATOR) return null
        // V1.2 also reverts on a portion of 0 bips; V2 pays 0 of the balance.
        if (dialect == Dialect.V1_2 && values[2].peekWord().signum() == 0) return null
        return call.apply(RouterEffect.UniversalRouterPayPortion(part, values[0], values[1], values[2]))
    }

    private fun payPortionFullPrecision(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(TOKEN_RECIPIENT_AMOUNT) ?: return null
        if (values[2].peekWord() > PORTION_WHOLE) return null
        return call.apply(RouterEffect.UniversalRouterPayPortionFullPrecision(part, values[0], values[1], values[2]))
    }

    private fun wrapEth(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(RECIPIENT_AMOUNT) ?: return null
        return call.apply(RouterEffect.UniversalRouterWrapEth(part, values[0], values[1]))
    }

    private fun unwrapWeth(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(RECIPIENT_AMOUNT) ?: return null
        return call.apply(RouterEffect.UniversalRouterUnwrapWeth(part, values[0], values[1]))
    }

    private fun permit2TransferBatch(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(PERMIT2_TRANSFER_BATCH) ?: return null
        // Each detail is (from, to, amount, token). Permit2 takes the recipient as it is, so it is not mapped as the router's flags are.
        val details = values[0].items()
        // An input of no details decodes to no value of its own, so the line shows the input itself, by the words that say it holds nothing.
        if (details.isEmpty()) {
            return line {
                shown(part, commandVerb(part))
                shown(input, NO_DETAILS)
                text(" via Permit2")
            }
        }
        return Step.Batch.each(details) { _, item ->
            val detail = item.items()
            // Permit2 takes the recipient as it is, so only the router's own address keeps the tokens there, and the flag 0x…02 does not.
            call.apply(RouterEffect.UniversalRouterPermit2TransferBatchItem(part, detail[0], detail[1], detail[2], detail[3]))
        }
    }

    private fun balanceCheck(part: StepValue, input: StepValue, call: StepCall): Step? {
        val values = input.arguments(BALANCE_CHECK) ?: return null
        val (owner, token, minimum) = values
        return line {
            shown(part, commandVerb(part))
            shown(owner, Display.Who(call))
            text(" to hold at least ")
            shown(minimum, Display.Amount(call, token))
        }
    }

    private fun params(vararg fields: Pair<String, String>): List<WhitelistParam> =
        fields.map { (name, type) -> WhitelistParam(name, type) }
}
