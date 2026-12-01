package app.lensly.ui.gate

import app.lensly.ui.components.KeyPress
import java.util.concurrent.atomic.AtomicReference

/**
 * An App Password that the owner typed on the in-app keyboard (FS-655 property 3b). The constructor is private, and [Entry.submit] is the
 * only call that makes one, from the [KeyPress]es that only the keyboard's taps make. So no value that code decodes, reads or builds can
 * become one. [use] reads it once: one typed password is checked at most once.
 */
class OwnerPassword private constructor(chars: CharArray) {
    private val held = AtomicReference<CharArray?>(chars)

    /**
     * The characters, the first time only, and the caller zeroes them. A second call throws [IllegalStateException], so a password that
     * was checked once cannot be checked again.
     */
    fun take(): CharArray = checkNotNull(held.getAndSet(null)) { "This password was already used." }

    /** Runs [block] on [take]'s characters, then zeroes them. */
    inline fun <T> use(block: (CharArray) -> T): T {
        val chars = take()
        try {
            return block(chars)
        } finally {
            chars.fill('\u0000')
        }
    }

    /** True when [other] holds the same characters; false when either was used or discarded. Neither is used up. */
    fun matches(other: OwnerPassword): Boolean {
        val mine = held.get() ?: return false
        val theirs = other.held.get() ?: return false
        return mine.contentEquals(theirs)
    }

    /** Zeroes the characters unread, for a password the owner left; a later [take] throws. Does nothing to a used password. */
    fun discard() {
        held.getAndSet(null)?.fill('\u0000')
    }

    /** What the owner types: characters come only from [KeyPress]es, and [submit] makes the [OwnerPassword]. */
    class Entry {
        private val buffer = PasswordBuffer()

        /** Number of characters typed. */
        val length: Int get() = buffer.length

        /** Types [key]'s character. Returns false, and changes nothing, for a press already taken or a full entry. */
        fun type(key: KeyPress): Boolean {
            val c = key.take() ?: return false
            return buffer.append(c)
        }

        fun backspace() = buffer.backspace()

        fun clear() = buffer.clear()

        fun isEmpty(): Boolean = buffer.isEmpty()

        /** The typed password, and the entry is cleared; null, and nothing changes, when nothing is typed. */
        fun submit(): OwnerPassword? {
            if (buffer.isEmpty()) return null
            val chars = buffer.toCharArray()
            buffer.clear()
            return OwnerPassword(chars)
        }
    }
}
