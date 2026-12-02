package app.lensly.core.registry

/**
 * The steps of one call Lensly describes, as one tree (FS-660 property 1, one step per action). A call that is not a batch is one action,
 * so its describer returns one [Line], or one [Unread] when Lensly cannot read it. A batch (Universal Router commands, SwapRouter02
 * multicall calls, V4 actions, Bulker actions, Lido withdrawal requests) is one [Batch] built by [Batch.each] over the decoded list it
 * reads, so it has exactly one step per item, and each item's step is again a [Line], an [Unread] or a nested [Batch].
 *
 * The pattern a describer follows (ProtocolSteps' Lido `requestWithdrawals` is the worked example):
 * - a router or Bulker describer (`UniversalRouterSteps`, `SwapRouterSteps`, `BulkerSteps`) returns `Step?`, `null` when its selector does not
 *   match, and [CallSteps.describe] wraps it with `?.let(::CallSteps)`. `ProtocolSteps` and `CowSteps` return `CallSteps` built from one
 *   `Step`; they are not changed by this;
 * - one action: `return line { text("Wrap "); shown(amount, Display.Wrapped(call)) }`, or `call.steps(...) { ... }`, and `payees(c, ...)`
 *   inside a `line { ... }` for the accounts it pays, which add the warnings and address rows of those accounts.
 *   A decoded value that only decides the wording is read with a non-marking `peek` accessor of [StepValue], and a value the line shows
 *   is written by [Line.Builder.shown];
 * - an action Lensly cannot read: `Step.Unread(listOf(warning))`;
 * - a batch: `Step.Batch.each(items) { index, item -> stepOf(item) }`, with a call-level warning carried by the line of item 0, and an
 *   empty list shown as its own [Line] (such as "No commands: the router does nothing") rather than as an empty batch.
 *
 * [CallSteps] flattens the tree in order into the lines, warnings, address rows and unread commands the review shows.
 */
internal sealed interface Step {
    /**
     * One action Lensly reads: exactly one line. Only [line] makes one, through a [Builder], so the decoded values a line holds in [shown]
     * are exactly those [Builder.shown] wrote into its [text] and [Builder.warningShowing] wrote into one of its [warnings] (FS-660
     * property 2, read means shown).
     */
    class Line private constructor(
        val text: String,
        val warnings: List<String>,
        val addresses: List<String>,
        val unreadCommands: List<String>,
        /**
         * The decoded values whose text this line shows, in its text or in one of its warnings. The call's ledger counts a value as read when
         * a line of its steps holds it.
         */
        internal val shown: List<StepValue>,
    ) : Step {
        /** This line with [note] after its text, such as the allow-revert note of a router command. It shows the same values. */
        fun noted(note: String): Line = Line(text + note, warnings, addresses, unreadCommands, shown)

        /**
         * The line under construction in [line]. [text] adds words that show no decoded value, and [shown] adds the text of one value,
         * written by a named [Display.Identifying], and records that value in the line: with [warningShowing], the only way a value enters
         * [Line.shown]. Both take only a display whose text tells its value apart from every other, so a line never counts as shown a
         * value whose text it shares with another.
         */
        class Builder internal constructor() {
            private val text = StringBuilder()
            private val warnings = ArrayList<String>()
            private val addresses = ArrayList<String>()
            private val unreadCommands = ArrayList<String>()
            private val shown = ArrayList<StepValue>()

            /** Adds [words] to the line's text. */
            fun text(words: String) {
                text.append(words)
            }

            /** Adds the text [display] writes for [value] to the line's text, and records [value] and the values it also shows as shown. */
            fun shown(value: StepValue, display: Display.Identifying) {
                text.append(display.text(value))
                shown += value
                shown += display.alsoShown
            }

            fun warning(warning: String) {
                warnings += warning
            }

            /**
             * Adds the warning [write] makes of the one text [display] writes for each of [values], such as the hook that several pools of a
             * swap share, and records [values] and the values the display also shows as shown: a warning is a row of this step, which the
             * owner sees with its line. The values must all have that text, and the warning must hold it, so the warning shows each of them.
             * [display] is [Display.Identifying], so values of one text are one value, and the text tells it apart from every other value.
             */
            fun warningShowing(values: List<StepValue>, display: Display.Identifying, write: (String) -> String) {
                val text = display.text(values.first())
                require(values.all { display.text(it) == text }) { "one warning shows values of one text" }
                val warning = write(text)
                require(text in warning) { "the warning holds the text it shows" }
                warnings += warning
                shown += values
                shown += display.alsoShown
            }

            /** An account the action pays or credits, which the review shows as an address row. */
            fun addressRow(address: String) {
                addresses += address
            }

            /** A call Lensly does not read, as the phrase its check names (see [CallSteps.unreadCommands]). */
            fun unreadCommand(command: String) {
                unreadCommands += command
            }

            @JvmSynthetic // Hidden from Java, which sees Kotlin internal as public (#2329).
            internal fun toLine(): Line = Line(text.toString(), warnings.toList(), addresses.toList(), unreadCommands.toList(), shown.toList())
        }
    }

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
        }
    }
}

/** The one [Step.Line] that [write] writes: the only way to make a line. */
@JvmSynthetic // Hidden from Java, which sees Kotlin internal as public (#2329).
internal fun line(write: Step.Line.Builder.() -> Unit): Step.Line = Step.Line.Builder().apply(write).toLine()
