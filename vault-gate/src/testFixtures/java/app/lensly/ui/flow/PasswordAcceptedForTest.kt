package app.lensly.ui.flow

/**
 * Test only: a [PasswordAccepted] that no password check gave, made through its private constructor. Reflection is the only way past the
 * private constructor, and it stays in test fixtures, which never ship (FS-655 property 3).
 */
fun passwordAcceptedForTest(): PasswordAccepted =
    PasswordAccepted::class.java.getDeclaredConstructor().run {
        isAccessible = true
        newInstance()
    }
