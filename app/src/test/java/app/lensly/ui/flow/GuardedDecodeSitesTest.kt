package app.lensly.ui.flow

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Every main-process decode of request bytes in the files below is a call inside a guardedDecode call, so a decoder that throws an Error refuses
 * the request and does not crash the app (#1910). The check reads the source text, so it sees the calls as they are written. The guard's own
 * behaviour is tested in GuardedDecodeTest. The decodes of the sign path are not listed: each signer decodes in its decode, which runs before the keys
 * open. The scans below cover the key scope of VaultSignPorts, each signer's sign body, BtcSigner, the Solana request check's sign path, and the
 * EVM sign path with the cancel check it calls. The signer-entry and raw-part scans read every Kotlin file under src/main of the app and of :shared.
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

    /**
     * EvmSigner reads no request bytes on its sign path: sign and the functions it calls to sign a transaction and its cancel call no decoder, and
     * CancelShape reads bytes only in its decode, which EvmSigner.decode and the app's prepare call before the keys open (#1910, #2806).
     */
    @Test
    fun evmSignPathDecodesNothing() {
        val signerPath = "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmSigner.kt"
        val signer = codeOf(File(signerPath).readText())
        val signPath = listOf("fun sign(", "private fun signingOf(", "private fun cancelSigningOf(").map { bodyOf(signer, it) }
        assertEquals(emptyList<String>(), callsWithin(signer, signDecoders, signPath), "$signerPath decodes on its sign path, as line: decoder")
        val shapePath = "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/CancelShape.kt"
        val shape = codeOf(File(shapePath).readText())
        val read = shape.indexOf("fun decode(")..bodyOf(shape, "fun decode(").last
        val elsewhere = listOf(0 until read.first, read.last + 1 until shape.length)
        assertEquals(emptyList<String>(), callsWithin(shape, signDecoders, elsewhere), "$shapePath decodes outside its decode, as line: decoder")
    }

    /**
     * BitcoinSigner reads no request bytes on its sign path: sign and the cancel check it calls call no decoder, and BtcCancelShape reads bytes only
     * in its read, which BitcoinSigner.decode and the app's review call before the keys open (#1910, #2806).
     */
    @Test
    fun bitcoinSignPathDecodesNothing() {
        val signerPath = "../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinSigner.kt"
        val signer = codeOf(File(signerPath).readText())
        val signPath = listOf("fun sign(", "private fun cancelOf(").map { bodyOf(signer, it) }
        assertEquals(emptyList<String>(), callsWithin(signer, btcCancelDecoders, signPath), "$signerPath decodes on its sign path, as line: decoder")
        val shapePath = "../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BtcCancelShape.kt"
        val shape = codeOf(File(shapePath).readText())
        val read = shape.indexOf("fun read(")..bodyOf(shape, "fun read(").last
        val elsewhere = listOf(0 until read.first, read.last + 1 until shape.length)
        assertEquals(emptyList<String>(), callsWithin(shape, btcCancelDecoders, elsewhere), "$shapePath decodes outside its read, as line: decoder")
    }

    /**
     * SolanaSigner reads no request bytes on its sign path: sign and the cancel check it calls call no decoder, and SolanaCancelShape reads bytes
     * only in its read, which SolanaSigner.decode calls before the keys open (#1910, #2806).
     */
    @Test
    fun solanaSignPathDecodesNothing() {
        val signerPath = "../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaSigner.kt"
        val signer = codeOf(File(signerPath).readText())
        val signPath = listOf("fun sign(", "private fun cancelOf(").map { bodyOf(signer, it) }
        assertEquals(emptyList<String>(), callsWithin(signer, solanaCancelDecoders, signPath), "$signerPath decodes on its sign path, as line: decoder")
        val shapePath = "../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaCancelShape.kt"
        val shape = codeOf(File(shapePath).readText())
        val read = shape.indexOf("fun read(")..bodyOf(shape, "fun read(").last
        val elsewhere = listOf(0 until read.first, read.last + 1 until shape.length)
        assertEquals(emptyList<String>(), callsWithin(shape, solanaCancelDecoders, elsewhere), "$shapePath decodes outside its read, as line: decoder")
    }

    /**
     * AlgorandSigner reads no request bytes on its sign path: sign and the cancel check it calls call no decoder, and AlgorandCancelShape reads bytes
     * only in its read, which AlgorandSigner.decode calls before the keys open (#1910, #2806).
     */
    @Test
    fun algorandSignPathDecodesNothing() {
        val signerPath = "../chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandSigner.kt"
        val signer = codeOf(File(signerPath).readText())
        val signPath = listOf("fun sign(", "private fun cancelOf(").map { bodyOf(signer, it) }
        assertEquals(emptyList<String>(), callsWithin(signer, algorandCancelDecoders, signPath), "$signerPath decodes on its sign path, as line: decoder")
        val shapePath = "../chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandCancelShape.kt"
        val shape = codeOf(File(shapePath).readText())
        val read = shape.indexOf("fun read(")..bodyOf(shape, "fun read(").last
        val elsewhere = listOf(0 until read.first, read.last + 1 until shape.length)
        assertEquals(emptyList<String>(), callsWithin(shape, algorandCancelDecoders, elsewhere), "$shapePath decodes outside its read, as line: decoder")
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

    /**
     * Every shipped call of a signer's sign is reached only after appSign accepted the approval for the same request bytes (#1949). The approval
     * covers the wallet, the account and the exact request bytes (#656), so a signer need not check it again. signDecodedRequest is the one caller of
     * SignerApp.sign, appSign is its one caller, and appSign calls it only after the approves check, which throws for any other request. Every other
     * sign call in a shipped source set, of any module, is one of [otherSignCalls], which sign no request of a SignerApp.
     */
    @Test
    fun aSignerSignsOnlyAfterTheApprovalCheckOfAppSign() {
        val shipped = shippedSources()
        val ports = shipped.getValue(PORTS)
        val appSign = bodyOf(ports, "override suspend fun appSign(")
        val check = ports.indexOf("if (!approval.approves(ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))", appSign.first)
        assertTrue(check in appSign, "$PORTS: appSign has no approves check of the request bytes")
        val refusal = ports.indexOf('{', check).let { it..closeOf(ports, it) }
        assertTrue(ports.substring(refusal.first, refusal.last).trim().removePrefix("{").trim().startsWith("throw "), "$PORTS: the approves check does not throw")

        val decodedCalls = shipped.flatMap { (path, code) ->
            val definitions = Regex("""fun\s+(<[^>]*>\s*)?signDecodedRequest\(""").findAll(code).map { it.range.last - "signDecodedRequest(".length + 1 }.toSet()
            callsOf(code, "signDecodedRequest(").filterNot { it in definitions }.map { path to it }
        }
        assertEquals(1, decodedCalls.size, "signDecodedRequest is called from more than appSign, as path to index: $decodedCalls")
        val (callPath, callAt) = decodedCalls.single()
        assertEquals(PORTS, callPath)
        assertTrue(callAt in appSign && callAt > refusal.last, "$PORTS: signDecodedRequest is called before the approves check or outside appSign")

        val signCalls = shipped.flatMap { (path, code) -> signCallsOf(code).map { (receiver, at) -> Triple(path, receiver, at) } }
        assertEquals(otherSignCalls.sorted(), signCalls.map { (path, receiver) -> "$path - $receiver" }.sorted(), "the shipped sign calls changed")
        val decodedRequest = bodyOf(ports, "signDecodedRequest(\n")
        val signerCall = signCalls.single { (path, receiver) -> path == PORTS && receiver == "signer" }
        assertTrue(signerCall.third in decodedRequest, "$PORTS: SignerApp.sign is called outside signDecodedRequest")
    }

    /** The sign calls of the shipped sources, as path from the repository root and receiver. The one of [PORTS] is the call of SignerApp.sign. */
    private val otherSignCalls = listOf(
        "$PORTS - signer",
        // Primitives that sign a digest or a message with a key the signer passes in, under its own sign.
        "shared/src/main/java/app/lensly/core/wallet/WalletKeyAccess.kt - Ed25519Signer",
        "shared/src/main/java/app/lensly/core/wallet/WalletKeyAccess.kt - Ed25519Signer",
        "shared/src/main/java/app/lensly/core/wallet/WalletKeyAccess.kt - Crypto",
        // BitcoinSigner.sign hands the PSBT to its BtcSigner, and the PSBT of the cancel the send carries (#2806).
        "chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinSigner.kt - signer",
        "chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinSigner.kt - signer",
        // The registry-pack command line signs Lumio's safe-version list file with the maintainer's seed. It runs on a computer, not in an
        // app, and takes no request of a SignerApp.
        "tools/registry-pack/src/main/kotlin/app/lensly/tools/registrypack/Main.kt - SafeVersionList",
    )

    /** Each sign call or reference in [code], as its receiver (empty when it has none) and its index. Package and import lines name no call. */
    private fun signCallsOf(code: String): List<Pair<String, Int>> {
        val names = code.lines().joinToString("\n") { line ->
            if (line.trimStart().startsWith("import ") || line.trimStart().startsWith("package ")) " ".repeat(line.length) else line
        }
        return Regex("""([A-Za-z_][A-Za-z0-9_]*)?\s*(\?\.|\.|::)\s*sign\b""").findAll(names).map { it.groupValues[1] to it.range.first }.toList()
    }

    /**
     * The code of every Kotlin and Java file of a shipped source set, by path from the repository root. A source set is shipped unless its name
     * names a test (test, androidTest, testFixtures).
     */
    private fun shippedSources(): Map<String, String> {
        val root = File("..").canonicalFile
        assertTrue(File(root, "settings.gradle.kts").isFile, "$root is not the repository root")
        return root.walkTopDown()
            .onEnter { it == root || !(it.name.startsWith(".") || it.name == "build" || it.name == "target" || it.name == "node_modules") }
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .map { it.relativeTo(root).invariantSeparatorsPath to it }
            .filter { (path, _) -> path.split('/').let { parts -> parts.indexOf("src").let { it >= 0 && it + 1 < parts.size && !parts[it + 1].contains("test", ignoreCase = true) } } }
            .associate { (path, file) -> path to codeOf(file.readText()) }
    }

    /**
     * Each call from app code of a signer entry that decodes a request body, refusalBeforeRouting, isForSingleKey or decode, sits inside a
     * guardedDecode call, so a decoder that throws an Error refuses the request (#1910). A decode call whose receiver is not listed in
     * notSignerDecoders is taken to be a signer's, so a new receiver fails here until it is guarded or listed.
     */
    @Test
    fun everyCallOfASignerEntryThatDecodesIsInsideTheGuard() {
        val found = mutableSetOf<String>()
        for (file in appSourceFiles()) {
            val code = codeOf(file.readText())
            val calls = signerEntryCalls(code, file.name)
            found += calls.map { it.substringAfter(": ") }
            val guarded = guardedRanges(code)
            val unguarded = calls.filter { call -> guarded.none { call.substringBefore(": ").toInt() in it } }
                .map { call -> "${lineOf(code, call.substringBefore(": ").toInt())}: ${call.substringAfter(": ")}" }
            assertEquals(emptyList<String>(), unguarded, "${file.path} calls a signer entry outside guardedDecode, as line: call")
        }
        // The scan sees the calls the sign flow makes today, so an empty result is not a pass.
        for (call in listOf("refusalBeforeRouting(", "isForSingleKey(", "signer.decode(")) {
            assertTrue(call in found, "no call of $call found under $appSourceRoots, so the scan is out of date")
        }
    }

    @Test
    fun theSignerEntryScanFlagsASignerDecodeAndSkipsAListedDecoder() {
        val code = codeOf("val d = signer.decode(request)\nval c = Cbor.decode(bytes)\nval r = app?.refusalBeforeRouting(request)\noverride fun isForSingleKey(")
        assertEquals(listOf("signer.decode(", "refusalBeforeRouting("), signerEntryCalls(code, "Any.kt").map { it.substringAfter(": ") })
    }

    /**
     * Raw scanned parts are parsed only in the Parser Sandbox: under src/main of the app and of :shared, the UR scanner and the chain apps'
     * parsers are reached only from ParserSandbox.kt, outside SandboxedParser (the app's side), and InProcessParser is used only there.
     * SandboxAnswers, which runs them, is built only by ParserSandboxService, which the manifest runs in an isolated process (#1910).
     */
    @Test
    fun rawScannedPartsAreParsedOnlyThroughTheSandbox() {
        val sandbox = "ParserSandbox.kt"
        val allowed = mapOf(
            "InProcessParser" to sandbox,
            "ScanSession(" to sandbox,
            "UrScanner(" to sandbox,
            ".parser.parse(" to sandbox,
            "URDecoder(" to "UrScanner.kt",
            "SandboxAnswers(" to "ParserSandboxService.kt",
        )
        val seen = mutableSetOf<String>()
        for (file in appSourceFiles()) {
            val code = codeOf(file.readText())
            val appSide = if (file.name == sandbox) listOf(bodyOf(code, "class SandboxedParser(")) else emptyList()
            for ((parser, home) in allowed) {
                val uses = callsOf(code, parser).filterNot { at -> code.substring(maxOf(0, at - 6), at).endsWith("class ") }
                if (uses.isEmpty()) continue
                seen += parser
                assertEquals(home, file.name, "${file.path} uses $parser, which runs only in the Parser Sandbox")
                val onAppSide = uses.filter { at -> appSide.any { at in it } }.map { "${lineOf(code, it)}: $parser" }
                assertEquals(emptyList<String>(), onAppSide, "${file.path} uses $parser in SandboxedParser, the app's side")
            }
        }
        assertEquals(allowed.keys, seen, "a parser of raw parts is no longer used, so the list is out of date")
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val service = Regex("<service[^>]*ParserSandboxService[^>]*/>").find(manifest)?.value
        assertTrue(service != null && "android:isolatedProcess=\"true\"" in service, "ParserSandboxService is not an isolated process in the manifest")
    }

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

    /** The decoders of a Bitcoin cancel's bytes (#2806), which no sign path calls: the transaction reader, and the read that calls it. */
    private val btcCancelDecoders = btcSignDecoders + listOf("Transaction.read(", "BtcCancelShape.read(")

    /** The decoders the key scope of bitcoinReview must not call: the output scripts and the cancel are read before the keys open (#1930, #2806). */
    private val bitcoinKeyScopeDecoders = listOf("Script.parse(", "addressFromPublicKeyScript(", "BtcParsedScripts.of(", "BtcCancelShape.read(")

    /** The decoders the sign path of the Solana request check must not call. */
    private val solanaSignDecoders = signDecoders + listOf("decodeInstructions(", "instructionsOf(", "readSignData(")

    /** The decoders of a Solana cancel's bytes (#2806), which no sign path calls: the request check's readers, and the read that calls them. */
    private val solanaCancelDecoders = solanaSignDecoders + listOf("SolanaCancelShape.read(")

    /** The decoders of an Algorand cancel's bytes (#2806), which no sign path calls: the transaction reader, and the read that calls it. */
    private val algorandCancelDecoders = signDecoders + listOf("AlgoTxnDecoder.decode(", "AlgorandCancelShape.read(")

    /** The decoders the key scope of VaultSignPorts must not call. */
    private val keyScopeDecoders = listOf("decode(", "parse(", "requestPsbt(", "requestUrType(", "checkSolana(", "SignPipeline(", "AlgorandRequestCheck.check(", "checkAlgorand(")

    /** The signers whose sign bodies are scanned, by path from the module directory. */
    private val signerFiles = listOf(
        "../chains/evm/signer/src/main/kotlin/app/airvault/chains/evm/signer/EvmSigner.kt",
        "../chains/algorand/signer/src/main/kotlin/app/airvault/chains/algorand/signer/AlgorandSigner.kt",
        "../chains/solana/signer/src/main/kotlin/app/airvault/chains/solana/signer/SolanaSigner.kt",
        "../chains/bitcoin/signer/src/main/kotlin/app/airvault/chains/bitcoin/signer/BitcoinSigner.kt",
    )

    /** The roots of the app code scanned for signer-entry calls and raw-part parsers, by path from the module directory. */
    private val appSourceRoots = listOf("src/main", "../shared/src/main")

    /** Every Kotlin file under [appSourceRoots]. */
    private fun appSourceFiles(): List<File> = appSourceRoots.flatMap { root ->
        val dir = File(root)
        assertTrue(dir.isDirectory, "$root is not found from ${File("").absolutePath}")
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    /** The signer entries that decode a request body and that no other type in app code names. */
    private val signerEntries = listOf("refusalBeforeRouting(", "isForSingleKey(", "::refusalBeforeRouting", "::isForSingleKey")

    /**
     * The receivers of a decode call in app code that are not a signer: decoders of other bytes, the body decoders that
     * everyDecodeSiteIsInsideTheGuard checks where they read a request (CancelShape reads the cancel in SignPipeline.prepare, which VaultSignPorts
     * runs inside guardedDecode), and the camera-frame decoders of the QR sandbox client, by file.
     */
    private val notSignerDecoders = setOf(
        "Cbor", "Base58", "X25519Field", "AbiDecoder", "AlgoTxnDecoder", "ReviewRecordCodec", "newDecoder()",
        "EthSignRequest", "SolSignRequest", "AlgoSignRequest", "EvmRequestBody", "CancelShape",
        "BinderQrDecodeTransport.kt target", "QrDecodeClient.kt transport", "QrDecodeService.kt decoder", "QrScanner.kt client",
    )

    /**
     * The calls in [code], the code of the file [fileName], of a signer entry that decodes a request body, each as "index: call". A decode call
     * (or a decode reference) counts when its receiver is not in [notSignerDecoders]; a declaration of an entry does not count.
     */
    private fun signerEntryCalls(code: String, fileName: String): List<String> {
        val named = signerEntries.flatMap { entry ->
            namesOf(code, entry).filterNot { at -> code.substring(maxOf(0, at - 4), at) == "fun " }.map { at -> "$at: $entry" }
        }
        val decodes = listOf(".decode(", "::decode").flatMap { call ->
            namesOf(code, call).mapNotNull { at ->
                val receiver = receiverBefore(code, at)
                // A bare ::decode names a function of the same class, which is no signer's.
                if (call == "::decode" && receiver.isEmpty()) return@mapNotNull null
                if (receiver in notSignerDecoders || "$fileName $receiver" in notSignerDecoders) null else "$at: $receiver$call"
            }
        }
        return (named + decodes).sortedBy { it.substringBefore(": ").toInt() }
    }

    /** The uses of [name] in [code]. A name that does not end in a bracket must end there: "::decode" does not match "::decodeCall". */
    private fun namesOf(code: String, name: String): List<Int> = callsOf(code, name).filter { at ->
        val next = at + name.length
        name.endsWith("(") || next >= code.length || !(code[next].isLetterOrDigit() || code[next] == '_')
    }

    /** The receiver written just before [at] in [code]: a name, or a call such as "newDecoder()", with a safe-call mark dropped. */
    private fun receiverBefore(code: String, at: Int): String {
        var end = at
        if (end > 0 && code[end - 1] == '?') end--
        var call = ""
        if (end > 0 && code[end - 1] == ')') {
            var depth = 0
            var i = end - 1
            while (i >= 0) {
                if (code[i] == ')') depth++
                if (code[i] == '(') depth--
                if (depth == 0) break
                i--
            }
            if (i < 0) return ""
            end = i
            call = "()"
        }
        var start = end
        while (start > 0 && (code[start - 1].isLetterOrDigit() || code[start - 1] == '_')) start--
        return if (start == end) "" else code.substring(start, end) + call
    }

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
        const val PORTS = "app/src/main/java/app/lensly/ui/flow/VaultSignPorts.kt"
    }
}
