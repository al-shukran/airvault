package app.lensly.core.registry

import app.airvault.abi.WhitelistParam
import app.airvault.abi.hexBytesOrNull
import app.airvault.chains.evm.signer.ContractCall
import java.math.BigInteger

/**
 * Steps for `invoke(bytes32[],bytes[])` on the Compound V3 bulker that Ethereum mainnet uses. The bulker runs each action in order for the
 * signer. An action is named by an ASCII word, and its data is the ABI encoding of that action's arguments, read with the same bounded
 * decoder as a whitelisted call. Lensly reads four actions: supply an asset, supply the native coin, withdraw an asset, and withdraw the native coin, each on a
 * market it knows. Any other action, or a market it does not know, is shown as raw data, and the review warns. The names and layouts are
 * those of contracts/bulkers/BaseBulker.sol in compound-finance/comet at f766f515. An action of the maximum amount of a collateral token
 * makes Comet revert, and so the whole call, which is then shown as refused.
 */
internal object BulkerSteps {
    private const val BULKER = "0xa397a8c2086c554b531c02e29f3291c9704b00c7"
    private const val INVOKE_SELECTOR = "0x555029a6"
    private const val INVOKE_SIGNATURE = "invoke(bytes32[],bytes[])"
    private const val MAINNET = 1L
    private const val ASCII_FROM = 0x20
    private const val ASCII_TO = 0x7e
    private const val WORD_BYTES = 32

    /** One action: the layout of its data, and the step it reads from the action word and the values decoded from its data, or null. */
    private class Action(val layout: List<WhitelistParam>, val describe: (StepCall, StepValue, List<StepValue>) -> Step?)

    private val MARKET_AND_TO_AND_ASSET_AND_AMOUNT = listOf(
        WhitelistParam("comet", "address"),
        WhitelistParam("to", "address"),
        WhitelistParam("asset", "address"),
        WhitelistParam("amount", "uint256"),
    )
    private val MARKET_AND_TO_AND_AMOUNT = listOf(
        WhitelistParam("comet", "address"),
        WhitelistParam("to", "address"),
        WhitelistParam("amount", "uint256"),
    )

    /** The action word of [name], and the first word of its line, which shows that word: one single-entry [Display.Choice] per action. */
    private fun verb(name: String, text: String) =
        Display.Choice(mapOf(BigInteger(1, name.toByteArray(Charsets.US_ASCII).copyOf(WORD_BYTES)) to text))

    private val SUPPLY_ASSET = verb("ACTION_SUPPLY_ASSET", "Supply ")
    private val SUPPLY_NATIVE = verb("ACTION_SUPPLY_NATIVE_TOKEN", "Supply ")
    private val WITHDRAW_ASSET = verb("ACTION_WITHDRAW_ASSET", "Withdraw ")
    private val WITHDRAW_NATIVE = verb("ACTION_WITHDRAW_NATIVE_TOKEN", "Withdraw ")

    /** The action a name stands for, or null when Lensly does not read that name. */
    private fun actionFor(name: String?): Action? = when (name) {
        "ACTION_SUPPLY_ASSET" -> Action(MARKET_AND_TO_AND_ASSET_AND_AMOUNT, ::supplyAsset)
        "ACTION_SUPPLY_NATIVE_TOKEN" -> Action(MARKET_AND_TO_AND_AMOUNT, ::supplyNative)
        "ACTION_WITHDRAW_ASSET" -> Action(MARKET_AND_TO_AND_ASSET_AND_AMOUNT, ::withdrawAsset)
        "ACTION_WITHDRAW_NATIVE_TOKEN" -> Action(MARKET_AND_TO_AND_AMOUNT, ::withdrawNative)
        else -> null
    }

    /** The step of [call] when it is an approved bulker invoke on mainnet (one step per action), and null for any other call. */
    fun describe(call: StepCall, selector: String, signature: String): Step? {
        if (call.chainId != MAINNET || call.contract != BULKER || selector != INVOKE_SELECTOR || signature != INVOKE_SIGNATURE) return null
        val names = call.items(0)
        val data = call.items(1)
        if (names.size != data.size) {
            return Step.Unread(listOf("The bulker call has ${names.size} actions and ${data.size} data items, so the bulker would revert"))
        }
        if (names.isEmpty()) return line { text("No actions: the bulker does nothing") }
        // One step per action: the names and data have the same count, so each data item pairs with the name at its index.
        val steps = Step.Batch.each(data) { index, item -> actionStep(call, names[index], item) }
        // An action Comet refuses reverts the whole call, so the call is shown as that refusal.
        return steps.items.firstOrNull { it is Step.Unread } ?: steps
    }

    /**
     * The step of the action named by [name] with data [item]: its line, which shows each value decoded from [item] and so [item] itself
     * ([StepValue.arguments]), the refusal of an action Comet reverts on, or its raw input with a warning when Lensly cannot read it.
     */
    private fun actionStep(call: StepCall, name: StepValue, item: StepValue): Step {
        val action = actionFor(actionName(name.peekHex()))
        val step = action?.let { call.ledger.nested { item.arguments(it.layout)?.let { values -> it.describe(call, name, values) } } }
        if (step != null) return step
        return line {
            text(if (action == null) "Unknown bulker action " else "Bulker action ")
            shown(name, Display.BulkerAction)
            text(if (action == null) ": raw input " else " could not be read: raw input ")
            shown(item, Display.Hex)
            warning("Lensly cannot read bulker action ${actionLabel(name.peekHex())}. Its raw input is under Details.")
            // The owner ticks its check before signing, as for a router command Lensly does not read (#2079).
            unreadCommand("bulker action ${actionLabel(name.peekHex())} in this call")
        }
    }

    /** How a review names the action word [word] (64 hex digits): its name, or 0x and the word when it is not a name. */
    internal fun actionLabel(word: String): String = actionName(word) ?: "0x$word"

    /** The name in an action word: ASCII text, then zero bytes. Null when the word is not a name. */
    private fun actionName(word: String): String? {
        val bytes = hexBytesOrNull(word) ?: return null
        val name = bytes.takeWhile { it != 0.toByte() }.toByteArray()
        if (name.isEmpty() || name.any { (it.toInt() and 0xff) !in ASCII_FROM..ASCII_TO }) return null
        if (bytes.drop(name.size).any { it != 0.toByte() }) return null
        return String(name, Charsets.US_ASCII)
    }

    /** Adds "Compound V3 (<market symbol>)" for the market word [comet]. */
    private fun Step.Line.Builder.market(call: StepCall, comet: StepValue) {
        text("Compound V3 (")
        shown(comet, Display.CompoundMarketSymbol(call))
        text(")")
    }

    /** A supply of any asset the market holds, from the caller to the account it names. The maximum of the base token repays its debt. */
    private fun supplyAsset(call: StepCall, name: StepValue, v: List<StepValue>): Step? {
        val market = ProtocolSteps.compoundMarket(MAINNET, v[0].peekAddress()) ?: return null
        val collateral = if (v[2].peekAddress() == market.base) "" else " as collateral"
        ProtocolSteps.refusedMaximum(market, v[2], v[3])?.let { return it }
        return call.steps("supplies to" to v[1].peekAddress()) {
            shown(name, SUPPLY_ASSET)
            if (v[3].peekWord() == ContractCall.MAX_UINT256) {
                text("enough ")
                shown(v[2], Display.Symbol(call))
                text(" to repay ")
                shown(v[3], ProtocolSteps.WHOLE_DEBT)
            } else {
                shown(v[3], Display.Amount(call, v[2]))
            }
            text("$collateral to ")
            market(call, v[0])
            text(" for ")
            shown(v[1], Display.Who(call))
        }
    }

    private fun supplyNative(call: StepCall, name: StepValue, v: List<StepValue>): Step? {
        val market = ProtocolSteps.compoundMarket(MAINNET, v[0].peekAddress()) ?: return null
        if (market.base != WETH_MAINNET) return null
        // The maximum amount makes the bulker supply the sender's borrow balance and refund the rest of the value. The balance is not read.
        val whole = v[2].peekWord() == ContractCall.MAX_UINT256
        return call.steps("supplies to" to v[1].peekAddress()) {
            shown(name, SUPPLY_NATIVE)
            if (whole) {
                text("${call.callerOwn} ")
                shown(v[2], BORROW_BALANCE)
                text(" on ")
            } else {
                shown(v[2], Display.Native(call))
                text(" to ")
            }
            market(call, v[0])
            text(" for ")
            shown(v[1], Display.Who(call))
            if (whole) text(", up to the value sent, and get the rest back (the exact amount is not read)")
        }
    }

    private fun withdrawNative(call: StepCall, name: StepValue, v: List<StepValue>): Step? {
        val market = ProtocolSteps.compoundMarket(MAINNET, v[0].peekAddress()) ?: return null
        if (market.base != WETH_MAINNET) return null
        return call.steps("withdraws to" to v[1].peekAddress()) {
            shown(name, WITHDRAW_NATIVE)
            shown(v[2], if (v[2].peekWord() == ContractCall.MAX_UINT256) all("all ${call.network.nativeSymbol}") else Display.Native(call))
            text(" from ")
            market(call, v[0])
            text(" to ")
            shown(v[1], Display.Who(call))
        }
    }

    /** A withdrawal of any asset the market holds, from the caller's balance to the account it names. A market it does not know is not described. */
    private fun withdrawAsset(call: StepCall, name: StepValue, v: List<StepValue>): Step? {
        val market = ProtocolSteps.compoundMarket(MAINNET, v[0].peekAddress()) ?: return null
        val collateral = if (v[2].peekAddress() == market.base) "" else " collateral"
        ProtocolSteps.refusedMaximum(market, v[2], v[3])?.let { return it }
        return call.steps("withdraws to" to v[1].peekAddress()) {
            shown(name, WITHDRAW_ASSET)
            if (v[3].peekWord() == ContractCall.MAX_UINT256) {
                shown(v[3], all("all "))
                shown(v[2], Display.Symbol(call))
            } else {
                shown(v[3], Display.Amount(call, v[2]))
            }
            text("$collateral from ")
            market(call, v[0])
            text(" to ")
            shown(v[1], Display.Who(call))
        }
    }

    /** The maximum amount of a native supply, which supplies the sender's borrow balance. */
    private val BORROW_BALANCE = Display.Choice(mapOf(ContractCall.MAX_UINT256 to "borrow balance"))

    /** The maximum amount of a withdrawal, which withdraws the whole balance, shown as [text]. */
    private fun all(text: String) = Display.Choice(mapOf(ContractCall.MAX_UINT256 to text))
}
