package app.lensly.core.registry

/**
 * The steps of one call Lensly describes, as one tree (FS-660 property 1, one step per action). A call that is not a batch is one action,
 * so its describer returns one [Line], or one [Unread] when Lensly cannot read it. A batch (Universal Router commands, SwapRouter02
 * multicall calls, V4 actions, Bulker actions, Lido withdrawal requests) is one [Batch] built by [Batch.each] over the decoded list it
 * reads, so it has exactly one step per item, and each item's step is again a [Line], an [Unread] or a nested [Batch].
 *
 * The pattern a describer follows (ProtocolSteps' Lido `requestWithdrawals` is the worked example):
 * - one action: `return CallSteps(Step.Line(text, warnings))`, or `call.steps(text, ...)`, `call.paying(...)` and `call.payingAddress(...)`,
 *   which return a [Line] with the warnings and address rows of the accounts it pays;
 * - an action Lensly cannot read: `Step.Unread(listOf(warning))`;
 * - a batch: `Step.Batch.each(items) { index, item -> stepOf(item) }`, with a call-level warning carried by the line of item 0, and an
 *   empty list shown as its own [Line] (such as "No commands: the router does nothing") rather than as an empty batch.
 *
 * [CallSteps] flattens the tree in order into the lines, warnings, address rows and unread commands the review shows.
 */
internal sealed interface Step {
    /** One action Lensly reads: exactly one line. */
    class Line(val text: String, val warnings: List<String> = emptyList(), val addresses: List<String> = emptyList(),
               val unreadCommands: List<String> = emptyList()) : Step

    /** One action Lensly cannot read: its warnings (at least one, checked in init) and no line. */
    class Unread(val warnings: List<String>) : Step {
        init {
            require(warnings.isNotEmpty()) { "An unread action has at least one warning" }
        }
    }

    /** A batch: exactly one step per item of the decoded list it reads. Only [each] makes one. */
    class Batch private constructor(val items: List<Step>) : Step {
        /** This batch with [transform] applied to each item's step, so it still has exactly one step per item. */
        fun map(transform: (Step) -> Step): Batch = Batch(items.map(transform))

        companion object {
            fun each(values: List<StepValue>, describe: (Int, StepValue) -> Step): Batch = Batch(values.mapIndexed(describe))

            /** The steps of a describer not yet converted to [each], one per line, in order. T1f deletes it with the list constructor of [CallSteps]. */
            @Deprecated("Migration only (#660): describe a batch with each(values) { index, value -> step }.")
            internal fun unconverted(steps: List<Step>): Batch = Batch(steps)
        }
    }
}
