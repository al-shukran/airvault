package app.lensly.core.registry

import app.airvault.abi.DecodedParam
import app.airvault.core.islands.RouterReport
import app.airvault.core.islands.StepsVerdict
import java.math.BigInteger

/** The line a call shows when Lensly recognises it but cannot read its arguments, so the raw arguments stay the only account of it. */
internal const val UNREADABLE_CALL = "Lensly cannot read this call. Its raw arguments are shown under Details."

/**
 * The human-readable steps of an approved call that Lensly describes, as one [step] tree (one step per action, see [Step]), and the warnings
 * its steps raise. The other properties flatten [step] in order.
 */
class CallSteps internal constructor(internal val step: Step) {
    private val leaves: List<Step> = leavesOf(step)

    /** The steps in the order the contract or router runs them, one plain sentence each: the text of every [Step.Line]. */
    val lines: List<String> = leaves.filterIsInstance<Step.Line>().map { it.text }

    /** The review's warnings, in step order, so a step Lensly cannot read is never shown without a warning. */
    val warnings: List<String> = leaves.flatMap {
        when (it) {
            is Step.Line -> it.warnings
            is Step.Unread -> it.warnings
            is Step.Batch -> emptyList()
        }
    }

    /** The other accounts the steps pay, each once, which the review shows as address rows. */
    val addresses: List<String> = leaves.filterIsInstance<Step.Line>().flatMap { it.addresses }.distinct()

    /**
     * The calls and actions that Lensly does not read, each as the phrase its check names. The review shows each one as its own caution
     * with a check the owner ticks, so that caution is not one of [warnings].
     */
    val unreadCommands: List<String> = leaves.filterIsInstance<Step.Line>().flatMap { it.unreadCommands }

    /** The decoded values the lines show, which the call's ledger counts as read (FS-660 property 2). */
    internal val shown: List<StepValue> = leaves.filterIsInstance<Step.Line>().flatMap { it.shown }

    companion object {
        /** The lines and unread actions of [step], in order: a batch is its items' leaves. */
        private fun leavesOf(step: Step): List<Step> = if (step is Step.Batch) step.items.flatMap(::leavesOf) else listOf(step)

        /**
         * The steps of a router call. When one of them is a command or call Lensly did not read, the call's router log keeps one entry
         * for it ([StepCall.keepUnread]), so the call shows the leftover DANGER (#2590).
         */
        private fun routerSteps(call: StepCall, step: Step): CallSteps =
            CallSteps(step).also { if (it.unreadCommands.isNotEmpty()) call.keepUnread() }

        /**
         * The steps of the approved call with [selector] and [signature] to [contract] on [chainId], whose decoded arguments are [params]
         * as the sandbox read them. [from] is the signing address, [caller] the address the contract sees as its message sender (the batch
         * contract inside a batch), and [value] the native amount the call sends. [ShownSteps.of] decides whether the steps are shown
         * (FS-660); when no network applies, the call is shown as [UNREADABLE_CALL] with its raw arguments.
         */
        fun describe(
            registry: Registry,
            chainId: Long,
            contract: String,
            selector: String,
            signature: String,
            from: String,
            value: BigInteger,
            params: List<DecodedParam>,
            caller: String = from,
        ): ShownSteps {
            val network = registry.network(chainId) ?: return ShownSteps.UNREADABLE
            // An approved call whose arguments do not have the shape its entry names is unreadable, not a crash in the sign flow.
            val call = try {
                StepCall(registry, network, contract.lowercase(), from.lowercase(), value, params, caller.lowercase())
            } catch (e: RuntimeException) {
                null
            } ?: return ShownSteps.UNREADABLE
            val steps = try {
                UniversalRouterSteps.describe(call, selector.lowercase(), signature)?.let { routerSteps(call, it) }
                    ?: SwapRouterSteps.describe(call, selector.lowercase(), signature)?.let { routerSteps(call, it) }
                    ?: ProtocolSteps.describe(call, selector.lowercase(), signature)
                    ?: BulkerSteps.describe(call, selector.lowercase(), signature)?.let(::CallSteps)
                    ?: CowSteps.describe(call, selector.lowercase(), signature)
            } catch (e: RuntimeException) {
                null
            }
            return ShownSteps.of(call, steps)
        }
    }
}

/**
 * The steps the review shows for one approved call (FS-660 INV-1, COMPILED). Only [of] makes one with a describer's steps, after the island
 * accepts them; every other one is [UNREADABLE], the unreadable line and no steps. The review holds only this type, so no steps reach it
 * that the island refused.
 */
class ShownSteps private constructor(
    steps: CallSteps,
    unshown: List<String>,
    described: Boolean,
    leavesInRouter: Boolean,
    mayStayInRouter: Boolean,
) {
    /** The lines of [CallSteps.lines]. */
    val lines: List<String> = steps.lines

    /** The warnings of [CallSteps.warnings]. */
    val warnings: List<String> = steps.warnings

    /** The other accounts the steps pay, as [CallSteps.addresses]. */
    val addresses: List<String> = steps.addresses

    /** Whether a router step can leave ETH or tokens in the router, in a known amount or not, that no later step takes out, read from the router log (see [of]). */
    val leavesInRouter: Boolean = leavesInRouter

    /**
     * Whether nothing is surely left in the router, but part of a swap the pool may fill in part may stay there, read from the router log
     * (see [of]). The island never reports it with [leavesInRouter].
     */
    val mayStayInRouter: Boolean = mayStayInRouter

    /** The commands Lensly does not read, as [CallSteps.unreadCommands]. */
    val unreadCommands: List<String> = steps.unreadCommands

    /** The caution rows of the values these steps leave unshown, in signed order (see [StepLedger.unshownRows]). */
    val unshown: List<String> = unshown

    /**
     * Whether a describer produced these steps, the island accepted them, and they have a line, so the call is shown as described. Steps
     * that are warnings only keep the review's "cannot read" caution and its tick.
     */
    val described: Boolean = described

    companion object {
        /** The unreadable line and no steps: what a call shows when Lensly cannot read it. */
        val UNREADABLE =
            ShownSteps(CallSteps(line { text(UNREADABLE_CALL) }), emptyList(), described = false, leavesInRouter = false, mayStayInRouter = false)

        /**
         * The steps a describer produced for [call], or [UNREADABLE] when no describer did ([steps] is null), the island's step check answers
         * other than 0, or the island refuses the call's router log (more tokens than it holds, a sum beyond 320 bits, or a malformed log).
         * Both checks read [call]'s own ledger and router log, which hold every value and router op of the call (FS-660 POST-1 to POST-6).
         */
        @JvmSynthetic // Hidden from Java, which sees Kotlin internal as public (#2329).
        internal fun of(call: StepCall, steps: CallSteps?): ShownSteps {
            val verdict = call.ledger.verdict(
                described = steps != null,
                lineCount = steps?.lines?.size ?: 0,
                // An unread command is one warning for the island, even though the review shows it apart from [CallSteps.warnings].
                warningCount = steps?.let { it.warnings.size + it.unreadCommands.size } ?: 0,
                shown = steps?.shown.orEmpty(),
            )
            val router = when (val report = call.routerReport()) {
                is RouterReport.Refused -> return UNREADABLE
                is RouterReport.Read -> report
            }
            when (verdict) {
                is StepsVerdict.Refused -> return UNREADABLE
                StepsVerdict.Shown -> {}
            }
            if (steps == null) return UNREADABLE
            return ShownSteps(
                steps,
                call.ledger.unshownRows(),
                described = steps.lines.isNotEmpty(),
                leavesInRouter = router.leftover,
                mayStayInRouter = router.mayStay,
            )
        }
    }
}
