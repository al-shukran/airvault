package app.airvault.core.model

import java.math.BigInteger

/** The text of a boolean: `true` or `false`. */
fun boolText(value: Boolean): String = if (value) "true" else "false"

/** The unsigned decimal text of a 64-bit value, by the JDK. */
fun unsignedText(value: ULong): String = java.lang.Long.toUnsignedString(value.toLong())

/** The unsigned decimal text of a 32-bit value, by the JDK. */
fun unsignedText(value: UInt): String = java.lang.Integer.toUnsignedString(value.toInt())

/** The unsigned value of a 64-bit value as a BigInteger, read back from [unsignedText]. */
fun unsignedBig(value: ULong): BigInteger = BigInteger(unsignedText(value))
