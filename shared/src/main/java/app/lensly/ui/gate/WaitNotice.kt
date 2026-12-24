package app.lensly.ui.gate

/** The words before the remaining wait of a Failure Delay, on the unlock page and on every App Password step of both apps. */
const val NEXT_TRY_IN = "Next try in "

/** The line for a Failure Delay with [waitMs] still to run: "Next try in 38 s". */
fun waitNotice(waitMs: Long): String = NEXT_TRY_IN + waitCountdown(waitMs)

/**
 * The wait as the owner reads it: "38 s", "4 min 10 s", or "4 min" on a whole minute. The seconds round up, so the count reads 1 s until the wait
 * is over.
 */
fun waitCountdown(ms: Long): String {
    val seconds = (ms + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND
    val minutes = seconds / SECONDS_PER_MINUTE
    val rest = seconds % SECONDS_PER_MINUTE
    return when {
        minutes == 0L -> "$seconds s"
        rest == 0L -> "$minutes min"
        else -> "$minutes min $rest s"
    }
}

private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
