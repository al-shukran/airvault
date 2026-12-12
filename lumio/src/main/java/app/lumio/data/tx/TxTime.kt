package app.lumio.data.tx

private const val MILLIS = 1_000L

/** The largest and smallest whole seconds whose milliseconds fit in a Long. */
private const val MAX_SECONDS = Long.MAX_VALUE / MILLIS
private const val MIN_SECONDS = Long.MIN_VALUE / MILLIS

/**
 * [seconds] as milliseconds. A time that the multiplication would wrap is not representable: it gives [observedMs], the time Lumio read the row at,
 * instead of a wrapped time in the past.
 */
internal fun millisOf(seconds: Long, observedMs: Long): Long = if (seconds in MIN_SECONDS..MAX_SECONDS) seconds * MILLIS else observedMs
