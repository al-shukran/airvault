package app.lensly.ui.gate

import app.lensly.ui.components.KeyPress

/**
 * Test only: a [KeyPress] for [c], made through its private constructor, as a tap on the keyboard makes one. Reflection is the only way
 * past the private constructor, and it stays in test fixtures, which never ship (FS-655 property 3b).
 */
fun keyPressForTest(c: Char): KeyPress =
    KeyPress::class.java.getDeclaredConstructor(Char::class.javaPrimitiveType).run {
        isAccessible = true
        newInstance(c)
    }

/** Test only: [text] as the owner would type it, one [keyPressForTest] per character. [text] must not be empty. */
fun ownerPassword(text: String): OwnerPassword {
    val entry = OwnerPassword.Entry()
    text.forEach { entry.type(keyPressForTest(it)) }
    return requireNotNull(entry.submit()) { "an empty password types nothing" }
}
