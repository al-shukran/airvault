package app.lensly.core.wallet

/**
 * A source-text scan for the calls that would copy recovery words or a passphrase into a String, which cannot be zeroed (#1916). It reads
 * the functions named by their declarations, with comments and the contents of string and character literals blanked, so a call named in
 * a comment or a message is not a call. Each function runs from its declaration line to the line that closes it at the same indent.
 */
object SecretStringScan {
    /** Calls that build a String, or that hand the words or the passphrase to the String forms of the Mnemonic API. */
    val stringCopies: Map<String, Regex> = linkedMapOf(
        "String(" to Regex("""\bString\("""),
        "String.valueOf(" to Regex("""\bString\.valueOf\("""),
        ".toString(" to Regex("""\.toString\("""),
        "joinToString" to Regex("""\bjoinToString\b"""),
        "concatToString" to Regex("""\bconcatToString\b"""),
        "StringBuilder" to Regex("""\b(StringBuilder|buildString)\b"""),
        "Mnemonic.of(" to Regex("""\bMnemonic\.of\("""),
        "Mnemonic.toSeed(" to Regex("""\bMnemonic\.toSeed\("""),
        "MnemonicUtils.generateMnemonic(" to Regex("""\bMnemonicUtils\.generateMnemonic\("""),
        // deriveSeed() takes the default "" passphrase, a String; a literal or orEmpty() is a String too.
        "deriveSeed( with a String" to Regex("""\bderiveSeed\(\s*(\)|"|[^)]*\.orEmpty\(\))"""),
    )

    /**
     * Inside Mnemonic, where its own calls need no "Mnemonic." prefix: a read of the word list itself, whose get decodes a word into a
     * String, and the String forms of [Mnemonic.of] and [Mnemonic.toSeed].
     */
    val insideMnemonic: Map<String, Regex> = linkedMapOf(
        "get(" to Regex("""(?<![.\w])get\(|\bthis\.get\(|\bthis\["""),
        "of(" to Regex("""(?<![.\w])of\("""),
        "toSeed(" to Regex("""(?<![.\w])toSeed\("""),
    )

    /**
     * Each match of [patterns] in the functions of [source] whose declaration lines contain [declarations], as "line N: label", in line
     * order. Throws [IllegalStateException] when a declaration is not found exactly once, so a renamed function fails the scan.
     */
    fun findings(source: String, declarations: List<String>, patterns: Map<String, Regex> = stringCopies): List<String> {
        val lines = codeOf(source).lines()
        val found = mutableListOf<Pair<Int, String>>()
        for (declaration in declarations) {
            val starts = lines.indices.filter { lines[it].contains(declaration) && lines[it].contains("fun ") }
            check(starts.size == 1) { "${starts.size} declarations contain \"$declaration\", not 1" }
            for (index in bodyOf(lines, starts.single())) {
                for ((label, pattern) in patterns) {
                    pattern.findAll(lines[index]).forEach { _ -> found += index + 1 to label }
                }
            }
        }
        return found.sortedBy { it.first }.map { (line, label) -> "line $line: $label" }
    }

    /** The line indices of the function declared at [start]: indented deeper than it, or its closing line at its own indent. */
    private fun bodyOf(lines: List<String>, start: Int): IntRange {
        val indent = indentOf(lines[start])
        var end = start + 1
        while (end < lines.size) {
            val line = lines[end]
            val text = line.trimStart()
            if (line.isBlank() || indentOf(line) > indent || text.startsWith(")")) {
                end++
                continue
            }
            if (text.startsWith("}")) end++
            break
        }
        return start until end
    }

    private fun indentOf(line: String): Int = line.length - line.trimStart().length

    /** [source] with comments blanked and the contents of string and character literals blanked; quotes and line breaks are kept. */
    private fun codeOf(source: String): String {
        val code = source.toCharArray()
        var i = 0
        while (i < source.length) {
            when {
                source.startsWith("//", i) -> i = blank(code, i, source.indexOf('\n', i).let { if (it < 0) source.length else it })
                source.startsWith("/*", i) -> i = blank(code, i, source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 })
                source[i] == '"' || source[i] == '\'' -> {
                    val end = literalEnd(source, i)
                    blank(code, i + 1, end - 1)
                    i = end
                }
                else -> i++
            }
        }
        return String(code)
    }

    /** Blanks [code] from [start] to [end], except line breaks, and returns [end]. */
    private fun blank(code: CharArray, start: Int, end: Int): Int {
        for (k in start until end) if (code[k] != '\n') code[k] = ' '
        return end
    }

    /** The index just past the string or character literal that starts at [start]. A backslash escapes the character after it. */
    private fun literalEnd(source: String, start: Int): Int {
        val quote = source[start]
        var i = start + 1
        while (i < source.length && source[i] != quote) i += if (source[i] == '\\') 2 else 1
        return minOf(i + 1, source.length)
    }
}
