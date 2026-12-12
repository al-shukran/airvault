package app.lumio.ui.kit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.lensly.ui.gate.PasswordBuffer

/**
 * A password typed on Lumio's own keyboard into a [ClearAirKeyboardField], held in a zeroable [PasswordBuffer], never in a String, which the JVM
 * cannot zero (#3720). Each edit counts in snapshot state, so a page that reads the password shows the change. [read] lends the characters and
 * zeroes them after, [toCharArray] gives a copy that its caller zeroes, and [clear] zeroes the buffer. [initial] is taken and zeroed.
 */
class TypedPassword(initial: CharArray = CharArray(0)) {
    private val buffer = PasswordBuffer()
    private var edits by mutableIntStateOf(0)

    init {
        initial.forEach(buffer::append)
        initial.fill(Char(0))
    }

    /** Number of characters typed. */
    val length: Int get() = edits.let { buffer.length }

    fun isEmpty(): Boolean = length == 0

    fun isNotEmpty(): Boolean = !isEmpty()

    /** Types [c], unless the buffer is full. */
    fun type(c: Char) {
        if (buffer.append(c)) edits++
    }

    /** Removes the last character and zeroes its slot. */
    fun backspace() {
        if (buffer.isEmpty()) return
        buffer.backspace()
        edits++
    }

    /** Zeroes every character. */
    fun clear() {
        buffer.clear()
        edits++
    }

    /** A copy of the characters; the caller zeroes it. */
    fun toCharArray(): CharArray = edits.let { buffer.toCharArray() }

    /** Runs [block] on a copy of the characters, then zeroes the copy. */
    inline fun <R> read(block: (CharArray) -> R): R {
        val chars = toCharArray()
        try {
            return block(chars)
        } finally {
            chars.fill(Char(0))
        }
    }
}
