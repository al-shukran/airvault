package app.lensly.ui.flow

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Every main-process decode of request bytes in the files below is a call inside a guardedDecode call, so a decoder that throws an Error refuses
 * the request and does not crash the app (#1910). The check reads the source text, so it sees the calls as they are written. The guard's own
 * behaviour is tested in GuardedDecodeTest. The decodes of the sign path are not listed: each signer decodes in its decode, which runs before the keys
 * open. The scans below cover the key scope of VaultSignPorts, each signer's sign body, BtcSigner and the Solana request check's sign path.
 */
class GuardedDecodeSitesTest {
    @Test
    fun everyDecodeSiteIsInsideTheGuard() {
        for ((path, decoders) in decodeSites) {
            val file = File(path)
            assertTrue(file.isFile, "$path is not found from ${File("").absolutePath}")
            val code = codeOf(file.readText())
            for (decoder in decoders) {
                assertTrue(code.contains(decoder), "$path does not call $decoder, so the list of decode sites is out of date")
            }
            assertEquals(emptyList<String>(), unguardedCalls(code, decoders), "$path calls a decoder outside guardedDecode, as line: decoder")
        }
    }

    @Test
    fun theScanFlagsACallOutsideTheGuardAndPassesACallInsideIt() {
        val decoder = "AlgoSignRequest.decode("
        assertEquals(listOf("1: $decoder"), unguardedCalls(codeOf("val r = $decoder body)"), listOf(decoder)))
        assertEquals(emptyList<String>(), unguardedCalls(codeOf("val r = guardedDecode(null) { $decoder body) }"), listOf(decoder)))
        assertEquals(emptyList<String>(), unguardedCalls(codeOf("val r = guardedDecode<Result?>(null) { $decoder body) } ?: x"), listOf(decoder)))
        assertEquals(listOf("2: $decoder"), unguardedCalls(codeOf("val r = guardedDecode(null) { 1 }\nval s = $decoder body)"), listOf(decoder)))
    }

    @Test
    fun aDecoderNamedInACommentOrAStringIsNotACall() {
        val decoder = "AlgoSignRequest.decode("
        val code = codeOf("// $decoder body)\n/* $decoder body) */\nval s = \"$decoder body)\"")

        assertTrue(!code.contains(decoder))
        assertEquals(emptyList<String>(), unguardedCalls(code, listOf(decoder)))
    }

    /** The key scope of VaultSignPorts runs under the keys, so nothing in it decodes a request: the request is decoded before the keys open (#1910). */
    @Test
    fun theKeyScopeOfVaultSignPortsDecodesNothing() {
        val path = "src/main/java/app/lensly/ui/flow/VaultSignPorts.kt"
        val code = codeOf(File(path).readText())
        val scopes = callRanges(code, "withKeys")
        assertTrue(scopes.isNotEmpty(), "$path has no withKeys call to scan")
        assertEquals(emptyList<String>(), callsWithin(code, keyScopeDecoders, scopes), "$path decodes inside withKeys, as line: decoder")
    }

    /** bitcoinReview parses the output scripts before seedOf opens the keys, and nothing under the keys parses a script (#1930). */
    @Test
    fun bitcoinReviewParsesTheScriptsBeforeTheKeysOpen() {
        val path = "src/main/java/app/lensly/app/WalletStore.kt"
        val file = File(path)
        assertTrue(file.isFile, "$path is not found from ${File("").absolutePath}")
        val code = codeOf(file.readText())
        val review = bodyOf(code, "fun bitcoinReview(")
        val open = code.indexOf("seedOf(id)", review.first)
        assertTrue(open > review.first, "$path has no seedOf call in bitcoinReview")
        val parsedBeforeKeys = callsWithin(code, listOf("BtcParsedScripts.of("), listOf(review.first until open))
        assertTrue(parsedBeforeKeys.isNotEmpty(), "$path does not parse the scripts before seedOf")
        val parsedUnderKeys = callsWithin(code, bitcoinKeyScopeDecoders, listOf(open..review.last))
        assertEquals(emptyList<String>(), parsedUnderKeys, "$path parses a script under the keys, as line: decoder")
    }

    /** A signer's sign body calls no decoder: each decode is in its decode, which runs before the keys open (#1910). */
    @Test
    fun noSignerDecodesInsideSign() {
        for (path in signerFiles) {
            val file = File(path)
            assertTrue(file.isFile, "$path is not found from ${File("").absolutePath}")
            val code = codeOf(file.readText())
            val sign = listOf(bodyOf(code, "fun sign("))
            assertEquals(emptyList<String>(), callsWithin(code, signDecoders, sign), "$path decodes inside sign, as line: decoder")
        }
    }

    /** BtcSigner reads no script on its sign path: sign takes the scripts that BtcParsedScripts read before the keys opened (#1910). */
    @Test
    fun btcSignerDecodesNothingOnItsSignPath() {
        val path = "../chains/bitcoin/signer/src/main/kotlin/app/lensly/core/btc/BtcSigner.kt"
        val file = File(path)
        assertTrue(file.isFile, "$path is not found from ${File("").absolutePath}")
        val code = codeOf(file.readText())
        // review(psbt) is the review path's own read of the scripts. Sign calls review(psbt, scripts), which reads none.
        val reviewPath = bodyOf(code, "fun review(psbt: Psbt): BtcReview {")
        val signPath = listOf(0 until reviewPath.first, reviewPath.last + 1 until code.length)
        assertEquals(emptyList<String>(), callsWithin(code, btcSignDecoders, signPath), "$path decodes on its sign path, as line: decoder")
    }

    /** The sign path of the Solana request check reads no instruction under the keys: SolanaSigner.decode reads them first (#1910). */
    @Test
    fun solanaRequestCheckSignPathDecodesNothing() {
        val path = "../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaRequestReview.kt"
        val file = File(path)
        assertTrue(file.isFile, "$path is not found from ${File("").absolutePath}")
        val code = codeOf(file.readText())
        val transaction = bodyOf(code, "private fun transaction(")
        val messageToSign = bodyOf(code, "private fun messageToSign(")
        assertEquals(emptyList<String>(), callsWithin(code, solanaSignDecoders, listOf(transaction, messageToSign)), "$path decodes on its sign path")
        // The checkSigner overload that the signer calls takes the decoded instructions as a parameter, and decodes none.
        val checkSigner = bodyOf(code, "signData: SignData,\n        instructions: List<SolanaInstruction>,")
        assertEquals(emptyList<String>(), callsWithin(code, solanaSignDecoders, listOf(checkSigner)), "$path decodes in its sign-time checkSigner")
    }

    /**
     * A Single Key secret is read only to sign or to reveal it (#2661). In every non-test source set of the app, `WalletStore.secret` is called only by
     * `withKeys` (signing), by `loadSecret` of the reveal path and by `mnemonicSecret`, which refuses a Single Key secret and serves the seed reads
     * of Mnemonic wallets. The secret record is read and decoded only inside `secret`; wallet creation only writes it.
     */
    @Test
    fun theSingleKeySecretIsReadOnlyToSignOrReveal() {
        val sources = listOf("src/main", "src/debug").map(::File).filter { it.isDirectory }
            .flatMap { root -> root.walk().filter { it.isFile && it.extension == "kt" }.toList() }
        assertTrue(sources.any { it.name == "WalletStore.kt" }, "WalletStore.kt is not found from ${File("").absolutePath}")
        val found = sources.flatMap { file ->
            val code = codeOf(file.readText())
            secretReads.flatMap { (call, _) ->
                callsOf(code, call).filter { at -> at == 0 || !code[at - 1].isLetterOrDigit() }
                    .filterNot { at -> code.startsWith("fun ", maxOf(0, at - 4)) }
                    .map { at -> "${file.name} ${enclosingFunction(code, at)}: $call" }
            }
        }.toSet()
        val allowed = secretReads.flatMap { (call, callers) -> callers.map { "$it: $call" } }.toSet()
        assertEquals(emptySet(), found - allowed, "a secret is read outside the sign and reveal paths, as file function: call")
        assertEquals(emptySet(), allowed - found, "the list of secret readers is out of date")
    }

    /** Each call that reads a wallet's secret record, and the functions allowed to make it, as "file function". */
    private val secretReads = mapOf(
        "secret(" to listOf("WalletStore.kt withKeys", "WalletStore.kt mnemonicSecret", "VaultRevealPorts.kt loadSecret"),
        "getRecord(id, WalletRecords.SECRET" to listOf("WalletStore.kt secret"),
        "decodeSecret(" to listOf("WalletStore.kt secret"),
    )

    /** The name of the last function declared in [code] before [at]. */
    private fun enclosingFunction(code: String, at: Int): String =
        Regex("""\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(""").findAll(code.substring(0, at)).lastOrNull()?.groupValues?.get(1) ?: "(top level)"

    /** The decoders that each file calls on request bytes before a signature, by path from the module directory. */
    private val decodeSites = mapOf(
        "src/main/java/app/lensly/ui/flow/VaultSignPorts.kt" to listOf(
            "AlgoSignRequest.decode(",
            "checkAlgorand(",
            "AlgorandRequestCheck.namedKey(",
            "SolSignRequest.decode(",
            "checkSolana(",
            "BtcPsbt.parse(",
            "BtcPsbt.requestPsbt(",
            "EvmRequestBody.decode(",
            "SignPipeline(",
            "TypedDataParser.parse(",
        ),
        "src/main/java/app/lensly/app/sign/AppReviewRecord.kt" to listOf(
            "AlgoSignRequest.decode(",
            "SolSignRequest.decode(",
            "BtcPsbt.requestPsbt(",
            "EvmRequestBody.decode(",
        ),
        "src/main/java/app/lensly/app/sign/ReviewRecord.kt" to listOf("BtcPsbt.requestPsbt("),
        "src/main/java/app/lensly/app/sign/WalletMatch.kt" to listOf("isForSingleKey(", "refusalBeforeRouting("),
        "src/main/java/app/lensly/app/WalletStore.kt" to listOf("BtcParsedScripts.of("),
    )

    /** The decoders a signer's sign must not call: the request is decoded before the keys open, and sign runs under them. */
    private val signDecoders = listOf("decode(", "parse(", "requestPsbt(", "requestUrType(")

    /** The decoders the sign path of BtcSigner must not call. The byte form of addressFromPublicKeyScript parses a script. */
    private val btcSignDecoders = signDecoders + listOf("addressFromPublicKeyScript(", "BtcParsedScripts.of(")

    /** The decoders the key scope of bitcoinReview must not call: the output scripts are parsed before the keys open (#1930). */
    private val bitcoinKeyScopeDecoders = listOf("Script.parse(", "addressFromPublicKeyScript(", "BtcParsedScripts.of(")

    /** The decoders the sign path of the Solana request check must not call. */
    private val solanaSignDecoders = signDecoders + listOf("decodeInstructions(", "instructionsOf(", "readSignData(")

    /** The decoders the key scope of VaultSignPorts must not call. */
    private val keyScopeDecoders = listOf("decode(", "parse(", "requestPsbt(", "requestUrType(", "checkSolana(", "SignPipeline(", "AlgorandRequestCheck.check(", "checkAlgorand(")

    /** The signers whose sign bodies are scanned, by path from the module directory. */
    private val signerFiles = listOf(
        "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmSigner.kt",
        "../chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandSigner.kt",
        "../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaSigner.kt",
        "../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinSigner.kt",
    )

    /** The index range of the body of the function whose header is [header], from its opening brace to its closing one. The header must occur once. */
    private fun bodyOf(code: String, header: String): IntRange {
        val start = code.indexOf(header)
        assertTrue(start >= 0, "no $header in the code")
        assertEquals(-1, code.indexOf(header, start + 1), "$header occurs more than once, so its body is ambiguous")
        val open = code.indexOf('{', start)
        return open..closeOf(code, open)
    }

    /** The calls to [decoders] in [code] that lie inside one of [ranges], each as "line: decoder". */
    private fun callsWithin(code: String, decoders: List<String>, ranges: List<IntRange>): List<String> =
        decoders.flatMap { decoder ->
            callsOf(code, decoder).filter { at -> ranges.any { at in it } }.map { at -> "${lineOf(code, at)}: $decoder" }
        }

    /** The calls to [decoders] in [code] that no guardedDecode call covers, each as "line: decoder". */
    private fun unguardedCalls(code: String, decoders: List<String>): List<String> {
        val guarded = guardedRanges(code)
        return decoders.flatMap { decoder ->
            callsOf(code, decoder).filter { at -> guarded.none { at in it } }.map { at -> "${lineOf(code, at)}: $decoder" }
        }
    }

    /** The index ranges of the guardedDecode calls in [code]. */
    private fun guardedRanges(code: String): List<IntRange> = callRanges(code, GUARD)

    /** The index ranges of the calls to [name] in [code]. Each covers its argument list and the lambda that follows the list on its line. */
    private fun callRanges(code: String, name: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var at = code.indexOf(name)
        while (at >= 0) {
            var next = at + name.length
            if (next < code.length && code[next] == '<') next = closeOf(code, next) + 1
            next = skipBlanks(code, next)
            if (next < code.length && code[next] == '(') {
                var end = closeOf(code, next) + 1
                val lambda = skipBlanks(code, end)
                if (lambda < code.length && code[lambda] == '{') end = closeOf(code, lambda) + 1
                ranges += at until end
            }
            at = code.indexOf(name, at + name.length)
        }
        return ranges
    }

    /** The index of the bracket that closes the one at [open], counting nested brackets of the same kind. Code with no close is read to its end. */
    private fun closeOf(code: String, open: Int): Int {
        val (opening, closing) = when (code[open]) {
            '(' -> '(' to ')'
            '{' -> '{' to '}'
            else -> '<' to '>'
        }
        var depth = 0
        for (i in open until code.length) {
            if (code[i] == opening) depth++
            if (code[i] == closing) {
                depth--
                if (depth == 0) return i
            }
        }
        return code.length - 1
    }

    private fun skipBlanks(code: String, from: Int): Int {
        var i = from
        while (i < code.length && (code[i] == ' ' || code[i] == '\t')) i++
        return i
    }

    private fun callsOf(code: String, decoder: String): List<Int> {
        val found = mutableListOf<Int>()
        var at = code.indexOf(decoder)
        while (at >= 0) {
            found += at
            at = code.indexOf(decoder, at + decoder.length)
        }
        return found
    }

    private fun lineOf(code: String, index: Int): Int = 1 + code.substring(0, index).count { it == '\n' }

    /** [source] with each comment and each string or character literal blanked to spaces, so that only code is scanned. Line breaks are kept. */
    private fun codeOf(source: String): String {
        val code = source.toCharArray()
        var i = 0
        while (i < source.length) {
            val end = when {
                source.startsWith("//", i) -> source.indexOf('\n', i).let { if (it < 0) source.length else it }
                source.startsWith("/*", i) -> source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                source[i] == '"' || source[i] == '\'' -> literalEnd(source, i)
                else -> -1
            }
            if (end < 0) {
                i++
            } else {
                for (k in i until end) if (code[k] != '\n') code[k] = ' '
                i = end
            }
        }
        return String(code)
    }

    /** The index just past the string or character literal that starts at [start]. A backslash escapes the character after it. */
    private fun literalEnd(source: String, start: Int): Int {
        val quote = source[start]
        var i = start + 1
        while (i < source.length && source[i] != quote) i += if (source[i] == '\\') 2 else 1
        return minOf(i + 1, source.length)
    }

    private companion object {
        const val GUARD = "guardedDecode"
    }
}
