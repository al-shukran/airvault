package app.lumio.ui.kit

/** The characters of [this] as text, for a test's assertions only. */
fun TypedPassword.text(): String = read { it.concatToString() }
