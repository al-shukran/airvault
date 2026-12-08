package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.CallDecode
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.airvault.abi.hexBytesOrNull
import app.airvault.chains.evm.signer.CheckedArguments
import app.airvault.core.islands.Islands
import app.airvault.core.islands.StepsVerdict
import app.lensly.core.wallet.toHex
import java.math.BigInteger

/** The [StepValue.id] of an array or tuple, which is not a ledger value. */
private const val NOT_A_VALUE = -1

/** The zero selector that [StepLedger.Value.arguments] puts before a bytes value, as the decoder reads calldata. */
private const val SELECTOR_BYTES = 4

/**
 * The values a call decodes into, and which of them its steps read (FS-660). Each word or bytes value is a ledger value, numbered in decode
 * order. A value counts as read when a line of the steps shows it ([Step.Line.shown]).
 * A value that no step reads is exempt only with a stated reason.
 * An array or tuple is not a value of its own: a step reads it through [StepValue.items], and the values in it count as they are read.
 * A bytes value that holds ABI arguments, such as one action's data in a batch, counts as read while the values decoded from its own bytes
 * ([StepValue.arguments]) are in the ledger: its bytes are exactly their encoding, so the steps show it by showing each of them. A bytes
 * value that holds a call, a selector and its arguments, counts the same way through its parts ([StepValue.call]), and so does a bytes value
 * read one byte at a time, such as the commands of a router batch ([StepValue.eachByte]). A value that holds the
 * one value that changes nothing, such as a price limit of 0, may be left unshown as a [Default], which adds no caution row.
 * [verdict] asks the island whether the steps of the call may be shown.
 *
 * One ledger belongs to one approved call and is shared by the calls inside it, as the held set of [StepCall] is.
 */
internal class StepLedger {
    private val leaves = ArrayList<StepValue>()

    /**
     * [params] as step values, each word or bytes value below them registered as a ledger value. [topLevel] marks the arguments of the call
     * itself, which the caution rows list after the values nested in them.
     */
    fun register(params: List<DecodedParam>, topLevel: Boolean = false): List<StepValue> = params.map { StepValue(this, it.value, topLevel) }

    /**
     * [describe], with the values it registers rolled back when it returns null. A step that cannot be read shows its own line, and its
     * values are then not counted, so the rest of the call is still checked.
     */
    fun <T : Any> nested(describe: () -> T?): T? {
        val mark = leaves.size
        return describe() ?: run {
            leaves.subList(mark, leaves.size).clear()
            null
        }
    }

    /**
     * The island's answer for the steps of a call: [StepsVerdict.Shown] when they may be shown. [described] says whether a describer produced them, and
     * [lineCount] and [warningCount] are the numbers of their lines and warnings, and [shown] the values their lines show. See
     * islands/src/steps.rs for the rule.
     */
    fun verdict(described: Boolean, lineCount: Int, warningCount: Int, shown: List<StepValue> = emptyList()): StepsVerdict = Islands.stepsVerdict(
        decoded = leaves.map { it.id }.toIntArray(),
        consumed = read(shown).map { it.id }.toIntArray(),
        exempt = leaves.filter { it.exemption != null || it.default != null }.map { it.id }.toIntArray(),
        lineCount = lineCount,
        warningCount = warningCount,
        described = described,
    )

    /**
     * The values the steps read: those a line of the steps shows ([shown]), and each bytes value whose decoded values are in the ledger
     * ([Value.arguments]). Those values are leaves of their own, which the island checks.
     */
    private fun read(shown: List<StepValue>): List<StepValue> {
        val inLines = shown.toHashSet()
        val decoded = leaves.mapNotNullTo(HashSet()) { it.decodedFrom }
        return leaves.filter { it in inLines || it in decoded }
    }

    /** How many caution rows the exempt values make: one for each [Exemption], however many values share it. */
    fun exemptCount(): Int = leaves.mapNotNull { it.exemption }.distinct().size

    /**
     * One line per [Exemption] the steps leave unshown, in signed order: "<Value> not shown. <reason>". The values nested in the call
     * come first, in decode order, and the call's own arguments last. A value whose name repeats in the call gets its ordinal, such as
     * "Second pool tick spacing not shown." Then the [Default.text] of each distinct [Default], once, in decode order of its first value.
     */
    fun unshownRows(): List<String> {
        val exemptions = leaves.sortedBy { it.topLevel }.mapNotNull { it.exemption }.distinct()
        val repeats = exemptions.groupingBy { it.name }.eachCount()
        val seen = HashMap<String, Int>()
        val exempt = exemptions.map { exemption ->
            val n = seen.merge(exemption.name, 1, Int::plus)!!
            if (repeats.getValue(exemption.name) == 1) {
                "${exemption.name} not shown. ${exemption.reason}"
            } else {
                "${ordinal(n)} ${exemption.name.replaceFirstChar { it.lowercase() }} not shown. ${exemption.reason}"
            }
        }
        return exempt + leaves.mapNotNull { it.default }.distinct().map { it.text }
    }

    /** Adds the word or bytes value [value] to the ledger and returns its id. Only [Value] calls it, when it is made. */
    private fun add(value: Value): Int = leaves.size.also { leaves += value }

    /**
     * One decoded value that a step reads, from a [StepLedger]. A word or bytes value is read through [peekWord], [peekAddress], [peekBool]
     * or [peekBytes], which mark nothing, and it counts as read when a line shows it ([Step.Line.Builder.shown]).
     * An array or tuple is read through [items], which marks nothing: each value in it is read on its own.
     *
     * A value registers itself in [ledger] when it is made, so no step value exists that a ledger does not hold (FS-660 property 2,
     * COMPILED): a word or bytes value takes the next id of [ledger], and an array or tuple makes a value of each of its items, in decode
     * order. [StepLedger.add] is private to the ledger, so only this constructor registers a value.
     *
     * A value decoded from the bytes of another ([arguments], [call], [eachByte], [split]) names that value in [decodedFrom]. Only those four
     * set it, through the private constructor, and only from the bytes of the value they are called on (FS-660 property 2, COMPILED).
     */
    class Value private constructor(
        private val ledger: StepLedger,
        private val value: AbiValue,
        /** Whether this value is an argument of the call itself rather than one nested in an array or tuple. */
        val topLevel: Boolean,
        /** The value whose bytes this value was decoded from by [arguments], [call], [eachByte] or [split], or null for a value of the call's own arguments. */
        internal val decodedFrom: Value?,
    ) {
        internal constructor(ledger: StepLedger, value: AbiValue, topLevel: Boolean) : this(ledger, value, topLevel, decodedFrom = null)

        private val items: List<Value> = when (value) {
            is AbiValue.Items -> value.items.map { Value(ledger, it, topLevel, decodedFrom) }
            is AbiValue.Word, is AbiValue.Dynamic -> emptyList()
        }

        /** The ledger id of a word or bytes value, its position in decode order, or -1 for an array or tuple. */
        val id: Int = when (value) {
            is AbiValue.Items -> NOT_A_VALUE
            is AbiValue.Word, is AbiValue.Dynamic -> ledger.add(this)
        }

        /** What the steps leave this value unshown for, or null when it is not exempt. */
        var exemption: Exemption? = null
            private set

        /** The no-effect value this value holds, which the steps leave unshown with no caution row, or null (see [unshownAsDefault]). */
        var default: Default? = null
            private set

        /** A word, for a decision or a [Display]. Reading it marks nothing: only a line that shows the value counts it as read. */
        fun peekWord(): BigInteger = BigInteger(peekHex(), 16)

        /** A word as an address, in lowercase 0x form, without marking it read (see [peekWord]). */
        fun peekAddress(): String = "0x" + peekHex().takeLast(ADDRESS_HEX)

        /** A word as a flag, true for 1, without marking it read (see [peekWord]). */
        fun peekBool(): Boolean = peekWord() == BigInteger.ONE

        /** The bytes of a bytes value, without marking it read (see [peekWord]). */
        fun peekBytes(): ByteArray = checkNotNull(hexBytesOrNull((value as AbiValue.Dynamic).hex)) { "not bytes" }

        /** A word as its 64 hex digits, without marking it read (see [peekWord]). */
        fun peekHex(): String = (value as AbiValue.Word).hex

        /**
         * The values this bytes value holds as the ABI arguments of [layout], such as one action's data in a batch, registered in the ledger
         * as values decoded from it; or null when its bytes are not exactly the canonical encoding of [layout]'s arguments.
         *
         * While those values are in the ledger, this value counts as read: they are checked one by one, and its bytes are exactly their
         * encoding ([CheckedArguments], which only compares the encoding with these bytes), so a step that shows each of them shows all its
         * bytes. Call it inside [StepLedger.nested] when the step can still fail: the rollback removes the values, and this value is again
         * unread.
         */
        fun arguments(layout: List<WhitelistParam>): List<Value>? {
            val calldata = ByteArray(SELECTOR_BYTES) + peekBytes()
            val decoded = AbiDecoder.decode(calldata, layout) as? CallDecode.Ok ?: return null
            val checked = CheckedArguments.of(decoded.params, calldata) ?: return null
            return checked.arguments.map { Value(ledger, it.value, topLevel = false, decodedFrom = this) }
        }

        /**
         * The call this bytes value holds, such as one call of a multicall: its 4-byte selector and its arguments read with [layout], each
         * registered in the ledger as a value decoded from this one; or null when the bytes are shorter than a selector, or the rest is not
         * exactly the canonical encoding of [layout]'s arguments.
         *
         * While those values are in the ledger, this value counts as read, as for [arguments]: the selector part is the first 4 bytes and
         * the arguments are exactly the rest ([CheckedArguments]), so a step that shows the selector and each argument shows all its bytes.
         * The selector part is always a value of its own, so a call with no arguments still counts only while its selector is shown.
         */
        fun call(layout: List<WhitelistParam>): InnerCall? {
            val calldata = peekBytes()
            if (calldata.size < SELECTOR_BYTES) return null
            val decoded = AbiDecoder.decode(calldata, layout) as? CallDecode.Ok ?: return null
            val checked = CheckedArguments.of(decoded.params, calldata) ?: return null
            val selector = AbiValue.Word(calldata.copyOf(SELECTOR_BYTES).toHex().padStart(WORD_HEX, '0'))
            return InnerCall(
                Value(ledger, selector, topLevel = false, decodedFrom = this),
                checked.arguments.map { Value(ledger, it.value, topLevel = false, decodedFrom = this) },
            )
        }

        /**
         * One part per byte of this bytes value, such as one command of a Universal Router batch: each a word that holds its byte, in
         * order, registered in the ledger as a value decoded from this one.
         *
         * While those parts are in the ledger, this value counts as read, as for [arguments]: the low byte of each part, in order, is
         * exactly its bytes, so a step that shows each part shows all its bytes. An empty value has no parts, so it never counts this way.
         */
        fun eachByte(): List<Value> =
            peekBytes().map { Value(ledger, AbiValue.Word("%064x".format(it.toInt() and BYTE_MASK)), topLevel = false, decodedFrom = this) }

        /**
         * This word as two parts: its bits in [mask], then the rest of its bits, each a word registered in the ledger as a value decoded from
         * this one, such as a router command byte as its command type and its flags. While the parts are in the ledger, this value counts as
         * read, as for [arguments]: the two parts hold disjoint bits whose union is exactly this word, so a step that shows or exempts each
         * part accounts for all of it.
         */
        fun split(mask: BigInteger): Pair<Value, Value> {
            val word = peekWord()
            fun part(bits: BigInteger) = Value(ledger, AbiValue.Word("%064x".format(bits)), topLevel = false, decodedFrom = this)
            return part(word.and(mask)) to part(word.andNot(mask))
        }

        /** The fields of a tuple, or the items of an array. Reading them marks nothing: each value they hold is read on its own. */
        fun items(): List<Value> {
            check(value is AbiValue.Items) { "not a list" }
            return items
        }

        /**
         * Leaves this value unshown, with [exemption] the step states for not reading it (for example, a field the router checks but does not
         * show). An array or tuple exempts every value in it.
         */
        fun exempt(exemption: Exemption) {
            if (id == NOT_A_VALUE) items.forEach { it.exempt(exemption) } else this.exemption = exemption
        }

        /**
         * Leaves this value unshown as [default], the one value that changes nothing, with no caution row. It throws when the value does not
         * hold that value in [call], so a value that changes the action is never left unshown this way: the step shows it instead. An array
         * or tuple leaves every value in it unshown, when [default] holds for the whole of it.
         */
        fun unshownAsDefault(default: Default, call: StepCall) {
            require(default.holds(call, this)) { "${default.name} does not hold for this value" }
            leaveAs(default)
        }

        private fun leaveAs(default: Default) {
            if (id == NOT_A_VALUE) items.forEach { it.leaveAs(default) } else this.default = default
        }

        private companion object {
            const val ADDRESS_HEX = 40
            const val WORD_HEX = 64
            const val BYTE_MASK = 0xff
        }
    }

    /** The parts of a call held in a bytes value ([Value.call]): its [selector] as a word, and its [arguments]. */
    class InnerCall internal constructor(val selector: StepValue, val arguments: List<StepValue>)
}

/** A value of a [StepLedger], as the describers name it. */
internal typealias StepValue = StepLedger.Value

private val ORDINAL_WORDS = listOf("First", "Second", "Third", "Fourth", "Fifth", "Sixth", "Seventh", "Eighth", "Ninth", "Tenth")

/** [n] as a word from First to Tenth, then as a numeral with its suffix, such as 11th or 21st. */
private fun ordinal(n: Int): String = ORDINAL_WORDS.getOrNull(n - 1) ?: when {
    n % 100 in 11..13 -> "${n}th"
    n % 10 == 1 -> "${n}st"
    n % 10 == 2 -> "${n}nd"
    n % 10 == 3 -> "${n}rd"
    else -> "${n}th"
}

/**
 * A reason a step leaves a value unshown. [name] is what the owner sees the value called, such as "Permit nonce", and [reason] says in one
 * plain sentence why the steps do not show it. The review shows each Exemption as one line under the call's details, "<name> not shown. <reason>".
 *
 * Exemptions compare by identity: the values that hold one instance share one row, such as a permit's v, r and s. A step makes a new
 * instance where it exempts a value and never holds one in a property, so the values of two permits or two commands in one call each get a
 * row of their own (#2306, StepLedgerTest.noExemptionIsSharedByTwoSignedValues).
 */
internal class Exemption(val name: String, val reason: String) {
    init {
        require(name.isNotBlank()) { "an exemption names its value" }
        require(reason.isNotBlank()) { "an exemption states its reason" }
    }
}

/**
 * A value a step leaves unshown because it holds the one value that changes nothing, such as a price limit of 0. Unlike an [Exemption] it
 * adds one line under the call's details, [text], the reason FS-660 lists for it. [holds] says whether a value holds that no-effect value, and
 * [StepValue.unshownAsDefault] refuses any value that does not, so any other value must be shown.
 */
internal enum class Default(val text: String) {
    /**
     * A SwapRouter02 single-pool swap's sqrtPriceLimitX96 of 0 lets the pool go to its widest price: an exact input may then swap less
     * than its full amount, and an exact output reverts unless it receives all of its amount.
     */
    PRICE_LIMIT_ZERO("Price limit not shown. It is 0, no limit.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },

    /**
     * An unwrap, sweep or take-all minimum of 0, of SwapRouter02's unwrapWETH9 and sweepToken, the Universal Router's SWEEP and UNWRAP_WETH,
     * or the v4 TAKE_ALL: the router sends whatever it holds or is owed, so no minimum is checked.
     */
    MINIMUM_ZERO("Minimum not shown. It is 0, no minimum.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },

    /**
     * A recipient that pays the signing account, which the line shows by saying nothing about where the tokens go: of a SwapRouter02 swap,
     * and of a Universal Router v2 or v3 swap or WRAP_ETH.
     */
    RECIPIENT_SIGNER("Recipient not shown. It is the signing account.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = call.paysSigner(value.peekAddress())
    },

    /**
     * A Universal Router v2 or v3 swap's payerIsUser of false: the router pays from the tokens it holds, which the line shows by saying
     * nothing about the payer. A payer of true is shown as ", paid by …".
     */
    PAYER_ROUTER("Payer not shown. It is the router, which pays from the tokens it holds.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },

    /**
     * A v4 pool's hooks address of zero, in a single-pool swap's pool key or a path's PathKey: the pool has no hook, so no code of its own
     * runs during the swap. Any other hook is shown in the warning "A pool hook at … runs its own code during this swap".
     */
    NO_HOOK("Hook not shown. The pool has no hook.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },

    /**
     * The empty hookData of a v4 pool with no hook, in a single-pool swap or a path's PathKey: the pool manager passes the data only to the
     * pool's hook (v4-core src/libraries/Hooks.sol), and a pool with no hook has none, so nothing reads it. [holds] checks that the data is
     * empty, and V4SwapSteps leaves it unshown this way only for a pool whose hooks address is the zero address. Any other hook data has
     * its caution row.
     */
    NO_HOOK_DATA("Hook data not shown. It is empty, and the pool has no hook.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekBytes().isEmpty()
    },

    /**
     * A v4 swap's minHopPriceX36 that sets no minimum price per pool, from v4-periphery 3231810e on: 0 for a single-pool swap, and an empty
     * list for a path, so the router checks no price per pool (V4Router.sol at 3231810e :93, :111-112, :145 and :166-167). Any other is shown
     * as raw input.
     */
    NO_HOP_PRICE("Minimum price per pool not shown. None is set.") {
        override fun holds(call: StepCall, value: StepValue): Boolean =
            if (value.id < 0) value.items().isEmpty() else value.peekWord().signum() == 0
    },

    /**
     * A Universal Router PERMIT2_PERMIT_BATCH whose permit holds no details: it approves nothing, so its spender and signature deadline
     * change nothing. It holds for the permit tuple (details, spender, sigDeadline) when its details list is empty.
     */
    PERMIT_NO_DETAILS("Permit spender not shown. The permit holds no details, so it approves nothing.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.items().first().items().isEmpty()
    },

    /**
     * An Aave referral code of 0, which is no referral and changes nothing in the action. A code other than 0 is shown as
     * " (referral code …)".
     */
    AAVE_REFERRAL_ZERO("Referral code not shown. It is 0, no referral, and it does not change the action.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekWord().signum() == 0
    },

    /**
     * A Compound V3 supplyTo or withdrawFrom account that is the caller, the account the contract sees as its sender: the line names no
     * account for it. Any other account is shown as " for …" or " of …".
     */
    COMPOUND_ACCOUNT_CALLER("Account not shown. It is the account that calls the market.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekAddress() == call.caller
    },

    /** A Lido submit referral of the zero address, which is no referral and does not change the stETH received. Any other is shown. */
    LIDO_REFERRAL_NONE("Referral not shown. It is the zero address, no referral, and it does not change the stETH you get.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekAddress() == ProtocolSteps.NO_ADDRESS
    },

    /** A Lido requestWithdrawals owner of a call with no amounts, which requests no withdrawal, so its owner changes nothing. */
    WITHDRAWAL_OWNER_NO_REQUEST("Withdrawal owner not shown. No withdrawal is requested.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = call.items(0).isEmpty()
    },

    /**
     * A Lido requestWithdrawals owner of the zero address, which the queue replaces with its caller (WithdrawalQueue.sol :130): the line
     * names the caller as the owner instead. Any other owner is shown.
     */
    WITHDRAWAL_OWNER_CALLER("Withdrawal owner not shown. It is the zero address, so the queue makes the account that calls it the owner.") {
        override fun holds(call: StepCall, value: StepValue): Boolean = value.peekAddress() == ProtocolSteps.NO_ADDRESS
    },
    ;

    /** Whether [value] holds this no-effect value in [call]. */
    abstract fun holds(call: StepCall, value: StepValue): Boolean
}
