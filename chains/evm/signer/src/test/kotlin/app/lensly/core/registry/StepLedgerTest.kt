package app.lensly.core.registry

import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import app.airvault.core.islands.Islands
import app.airvault.core.islands.StepsVerdict
import java.io.File
import java.math.BigInteger
import java.util.jar.JarFile
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test

/** The steps of a call whose decoded values they do not all read or exempt are the one unreadable line (FS-660). */
class StepLedgerTest {
    private val aavePool = "0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2"
    private val aaveSupply = "0x617ba037"
    private val aaveSupplySignature = "supply(address,uint256,address,uint16)"

    /** The island's reasons, as islands/src/steps.rs numbers them. */
    private val notDescribed = 1
    private val unread = 4

    private fun param(name: String, type: String, value: AbiValue) = DecodedParam(WhitelistParam(name, type), value)

    private fun word(value: BigInteger) = AbiValue.Word(value.toString(16).padStart(64, '0'))

    private fun address(address: String) = AbiValue.Word(address.removePrefix("0x").padStart(64, '0'))

    /** The four arguments of Aave's supply, as the pool decodes them. */
    private fun supplyArguments(): List<DecodedParam> = listOf(
        param("asset", "address", address(USDC)),
        param("amount", "uint256", word(BigInteger.valueOf(1_000_000))),
        param("onBehalfOf", "address", address(SIGNER)),
        param("referralCode", "uint16", word(BigInteger.ZERO)),
    )

    private fun describe(params: List<DecodedParam>, signature: String = aaveSupplySignature): ShownSteps =
        CallSteps.describe(STEP_REGISTRY, 1, aavePool, aaveSupply, signature, SIGNER, BigInteger.ZERO, params)

    /**
     * #2306: an [Exemption] held in a property is the same instance at every value it is attached to, so the values of two permits, two
     * commands or two settles in one call would share one line. Every Exemption is made at the value it exempts, so nothing holds one.
     * The compiled classes of this module, in any package, have no field whose type names Exemption, however the property is written
     * (wrapped in a list, built by a factory, its initialiser on the next line), apart from each value's own slot in [StepLedger]. And no
     * `val` or `var` in the sources, local ones included, is typed as one or made from a call that makes one.
     */
    @Test
    fun noExemptionIsSharedByTwoSignedValues() {
        val exemption = Exemption::class.java
        val root = File(exemption.protectionDomain.codeSource.location.toURI())
        val files = if (root.isDirectory) {
            root.walkTopDown().map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        } else {
            JarFile(root).use { jar -> jar.entries().asSequence().map { it.name }.toList() }
        }
        val classes = files.filter { it.endsWith(".class") }
            .map { Class.forName(it.removeSuffix(".class").replace('/', '.'), false, exemption.classLoader) }
        assertTrue(UniversalRouterSteps::class.java in classes, "the classes scanned, from $root: ${classes.size}")

        val fields = classes.flatMap { it.declaredFields.asList() }
            .filter { exemption.name in it.genericType.typeName }
            .map { "${it.declaringClass.name}.${it.name}: ${it.genericType.typeName}" }

        assertEquals(listOf("app.lensly.core.registry.StepLedger\$Value.exemption: ${exemption.name}"), fields)

        val sources = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" && it.name != "StepLedger.kt" }.toList()
        assertTrue(sources.count { "Exemption(" in it.readText() } >= 5, "the sources scanned: ${sources.size}")
        val held = Regex("""\b(val|var)\s+\w+\s*(:[^=\n]*\bExemption\b|(=|\bby\b)\s*[^\n]*Exemption\()""")

        val locals = sources.flatMap { f ->
            val text = f.readText()
            held.findAll(text).map { "${f.name}:${text.take(it.range.first).count { c -> c == '\n' } + 1}: ${it.value.trim()}" }.toList()
        }

        assertEquals(emptyList(), locals)
    }

    @Test
    fun aWhitelistedCallWithNoMatchingDescriberIsShownAsUnreadable() {
        val steps = describe(supplyArguments(), signature = "supply(address,uint256)")

        assertEquals(listOf(UNREADABLE_CALL), steps.lines)
        assertTrue(steps.warnings.isEmpty())
    }

    @Test
    fun aDescriberThatThrowsIsShownAsUnreadable() {
        // The asset is a list, not an address, so the describer throws while it reads that argument.
        val params = supplyArguments().toMutableList()
        params[0] = param("asset", "address", AbiValue.Items(emptyList()))

        assertEquals(listOf(UNREADABLE_CALL), describe(params).lines)
    }

    @Test
    fun aDecodedValueThatTheStepsNeverReadIsShownAsUnreadable() {
        // The describer reads four arguments. The fifth is decoded and never read, so the steps cannot show every value.
        val withExtra = supplyArguments() + param("extra", "uint256", word(BigInteger.ONE))

        assertEquals(listOf(UNREADABLE_CALL), describe(withExtra).lines)
        assertTrue(describe(supplyArguments()).lines.single().startsWith("Supply "))
    }

    @Test
    fun aValueUsedOnlyToDecideIsNotShown() {
        // The flag decides the wording through peekWord, which marks nothing, so a line that does not show the flag leaves it unread.
        val call = StepCall(
            STEP_REGISTRY,
            assertNotNull(STEP_REGISTRY.network(1)),
            aavePool,
            SIGNER,
            BigInteger.ZERO,
            listOf(param("flag", "bool", word(BigInteger.ONE)), param("amount", "uint256", word(BigInteger.TEN))),
        )
        val flag = call.arg(0)
        val amount = call.arg(1)
        val decided = line {
            text(if (flag.peekBool()) "Use " else "Stop using ")
            shown(amount, Display.Raw)
        }
        assertEquals(listOf(UNREADABLE_CALL), ShownSteps.of(call, CallSteps(decided)).lines)

        // A line that shows the flag, but is not one of the steps, does not count it either.
        line { shown(flag, Display.Choice(mapOf(BigInteger.ONE to "Use", BigInteger.ZERO to "Stop using"))) }
        assertEquals(listOf(UNREADABLE_CALL), ShownSteps.of(call, CallSteps(decided)).lines)

        // Shown by its wording in a line of the steps, the flag is read, and the steps are shown.
        val shown = line {
            shown(flag, Display.Choice(mapOf(BigInteger.ONE to "Use", BigInteger.ZERO to "Stop using")))
            text(" ")
            shown(amount, Display.Raw)
        }
        assertEquals(listOf("Use 10"), ShownSteps.of(call, CallSteps(shown)).lines)
    }

    @Test
    fun theIslandGivesTheRuleOfTheLedgerForEveryInput() {
        val random = Random(660)
        repeat(20_000) {
            val decoded = IntArray(random.nextInt(0, 5)) { random.nextInt(0, 6) }
            val consumed = IntArray(random.nextInt(0, 5)) { random.nextInt(0, 6) }
            val exempt = IntArray(random.nextInt(0, 5)) { random.nextInt(0, 6) }
            val lines = random.nextInt(0, 3)
            val warnings = random.nextInt(0, 3)
            val described = random.nextBoolean()
            val expected = reference(decoded, consumed, exempt, lines, warnings, described)

            assertEquals(
                if (expected == 0) StepsVerdict.Shown else StepsVerdict.Refused(expected),
                Islands.stepsVerdict(decoded, consumed, exempt, lines, warnings, described),
                "decoded=${decoded.toList()} consumed=${consumed.toList()} exempt=${exempt.toList()} " +
                    "lines=$lines warnings=$warnings described=$described",
            )
        }
    }

    /** The rule of islands/src/steps.rs, written again here so that the island is checked against a second reading of it. */
    private fun reference(decoded: IntArray, consumed: IntArray, exempt: IntArray, lines: Int, warnings: Int, described: Boolean): Int {
        val warningsOnly = lines == 0 && warnings >= 1
        val unaccounted = !warningsOnly && decoded.any { it !in consumed && it !in exempt }
        val unknown = (consumed + exempt).any { it !in decoded }
        val noLines = lines == 0 && warnings == 0
        return (if (!described) notDescribed else 0) or (if (noLines) 2 else 0) or (if (unaccounted) unread else 0) or
            (if (unknown) 8 else 0)
    }

    @Test
    fun aValueRegisteredInANestedDecodeThatIsRolledBackIsNotCounted() {
        val ledger = StepLedger()
        val top = ledger.register(listOf(param("amount", "uint256", word(BigInteger.ONE))))
        val shownTop = line { shown(top[0], Display.Raw) }.let { CallSteps(it).shown }

        ledger.nested<CallSteps> {
            ledger.register(listOf(param("inner", "uint256", word(BigInteger.TWO))))
            null
        }

        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = shownTop))
    }

    @Test
    fun aValueOfANestedDecodeThatIsNotReadIsReported() {
        val ledger = StepLedger()
        val top = ledger.register(listOf(param("amount", "uint256", word(BigInteger.ONE))))
        val shownTop = line { shown(top[0], Display.Raw) }.let { CallSteps(it).shown }

        ledger.nested {
            ledger.register(listOf(param("inner", "uint256", word(BigInteger.TWO))))
            CallSteps(line { text("a step") })
        }

        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = shownTop))
    }

    @Test
    fun aListIsReadThroughItsValuesAndNotByItself() {
        val ledger = StepLedger()
        val list = ledger.register(listOf(param("amounts", "uint256[]", AbiValue.Items(listOf(word(BigInteger.ONE), word(BigInteger.TWO))))))

        list[0].items()
        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0))

        val shownItems = line { list[0].items().forEach { shown(it, Display.Raw) } }.let { CallSteps(it).shown }
        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = shownItems))
    }

    @Test
    fun exemptingAListExemptsEveryValueInIt() {
        val ledger = StepLedger()
        val list = ledger.register(listOf(param("hints", "uint256[]", AbiValue.Items(listOf(word(BigInteger.ONE))))))

        list[0].exempt(Exemption("Withdrawal hints", "The queue reads them as checkpoint indices, not amounts."))

        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0))
    }

    @Test
    fun anExemptionStatesItsReason() {
        val ledger = StepLedger()
        val values = ledger.register(listOf(param("nonce", "uint48", word(BigInteger.ONE))))

        assertFailsWith<IllegalArgumentException> { values[0].exempt(Exemption("Nonce", " ")) }
    }

    /** A ledger holding one bytes value with [hex] as its bytes. */
    private fun bytesValue(ledger: StepLedger, hex: String): StepValue =
        ledger.register(listOf(param("data", "bytes", AbiValue.Dynamic(hex)))).single()

    private val amountLayout = listOf(WhitelistParam("amount", "uint256"))

    @Test
    fun aBytesValueCountsAsShownWhenEachValueDecodedFromItIsShown() {
        val ledger = StepLedger()
        val data = bytesValue(ledger, "07".padStart(64, '0'))
        val amount = assertNotNull(data.arguments(amountLayout)).single()

        assertEquals(BigInteger.valueOf(7), amount.peekWord())
        val shown = line { shown(amount, Display.Raw) }.let { CallSteps(it).shown }
        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = shown))
    }

    @Test
    fun aBytesValueWhoseDecodedValueIsNotShownIsReported() {
        // The bytes value counts as read through its decoded value, which is a value of its own: unshown, it leaves the steps unreadable.
        val ledger = StepLedger()
        val data = bytesValue(ledger, "07".padStart(64, '0'))
        assertNotNull(data.arguments(amountLayout))

        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0))
    }

    @Test
    fun aBytesValueDecodedInAStepThatIsRolledBackIsNotCounted() {
        val ledger = StepLedger()
        val data = bytesValue(ledger, "07".padStart(64, '0'))

        ledger.nested<CallSteps> {
            assertNotNull(data.arguments(amountLayout))
            null
        }

        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0))
    }

    @Test
    fun aBytesValueThatIsNotExactlyTheEncodingOfItsArgumentsHasNone() {
        val ledger = StepLedger()
        val word = "07".padStart(64, '0')
        // A word after the arguments, and a bytes argument whose offset skips a word: each decodes to values that do not encode back to it.
        val trailing = bytesValue(ledger, word + word)
        val skipped = bytesValue(ledger, "60".padStart(64, '0') + word + word + "01".padStart(64, '0') + "aa".padEnd(64, '0'))

        assertEquals(null, trailing.arguments(amountLayout))
        assertEquals(null, skipped.arguments(listOf(WhitelistParam("data", "bytes"))))
        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0))
    }

    private val selector = "12345678"

    /** The values a line shows when it writes [call]'s selector part by its wording (or not, without [verb]) and then each of [arguments]. */
    private fun callLine(call: StepLedger.InnerCall, verb: Boolean, arguments: List<StepValue>): List<StepValue> = line {
        if (verb) shown(call.selector, Display.Choice(mapOf(call.selector.peekWord() to "Pay ")))
        arguments.forEach { shown(it, Display.Raw) }
    }.let { CallSteps(it).shown }

    @Test
    fun aCallInABatchCountsAsShownThroughItsSelectorAndArguments() {
        val ledger = StepLedger()
        val call = assertNotNull(bytesValue(ledger, selector + "07".padStart(64, '0')).call(amountLayout))

        assertEquals(BigInteger(selector, 16), call.selector.peekWord())
        assertEquals(BigInteger.valueOf(7), call.arguments.single().peekWord())
        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = callLine(call, verb = true, call.arguments)))
    }

    @Test
    fun aCallWhoseSelectorIsNotShownIsUnread() {
        val ledger = StepLedger()
        val call = assertNotNull(bytesValue(ledger, selector + "07".padStart(64, '0')).call(amountLayout))

        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = callLine(call, verb = false, call.arguments)))
        // A call with no arguments counts through its selector part alone, so it too is unread until the selector is shown.
        val bare = StepLedger()
        val refund = assertNotNull(bytesValue(bare, selector).call(emptyList()))
        assertEquals(StepsVerdict.Refused(unread), bare.verdict(described = true, lineCount = 1, warningCount = 0))
        assertEquals(StepsVerdict.Shown, bare.verdict(described = true, lineCount = 1, warningCount = 0, shown = callLine(refund, verb = true, emptyList())))
    }

    @Test
    fun aBytesValueThatIsNotExactlyACallHasNone() {
        val ledger = StepLedger()
        val word = "07".padStart(64, '0')

        assertEquals(null, bytesValue(ledger, "123456").call(emptyList()))
        assertEquals(null, bytesValue(ledger, selector + word + word).call(amountLayout))
        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0))
    }

    /** A call with a price limit or minimum of [limit] and a [recipient], as a SwapRouter02 call names them. */
    private fun defaultCall(limit: BigInteger, recipient: String): StepCall = StepCall(
        STEP_REGISTRY,
        assertNotNull(STEP_REGISTRY.network(1)),
        aavePool,
        SIGNER,
        BigInteger.ZERO,
        listOf(param("limit", "uint160", word(limit)), param("recipient", "address", address(recipient))),
    )

    @Test
    fun aDefaultThatDoesNotHoldItsValueThrows() {
        val call = defaultCall(BigInteger.ONE, "0x" + "cd".repeat(20))

        assertFailsWith<IllegalArgumentException> { call.arg(0).unshownAsDefault(Default.PRICE_LIMIT_ZERO, call) }
        assertFailsWith<IllegalArgumentException> { call.arg(0).unshownAsDefault(Default.MINIMUM_ZERO, call) }
        assertFailsWith<IllegalArgumentException> { call.arg(1).unshownAsDefault(Default.RECIPIENT_SIGNER, call) }
        // Neither value is left unshown, so a step that does not show them is unreadable.
        assertEquals(listOf(UNREADABLE_CALL), ShownSteps.of(call, CallSteps(line { text("a step") })).lines)
    }

    @Test
    fun aDefaultAddsItsLine() {
        // The flag 0x...01 is the message sender, which outside a batch is the signer.
        listOf(SIGNER, "0x0000000000000000000000000000000000000001").forEach { recipient ->
            val call = defaultCall(BigInteger.ZERO, recipient)

            call.arg(0).unshownAsDefault(Default.PRICE_LIMIT_ZERO, call)
            call.arg(1).unshownAsDefault(Default.RECIPIENT_SIGNER, call)

            val steps = ShownSteps.of(call, CallSteps(line { text("a step") }))
            assertEquals(listOf("a step"), steps.lines, recipient)
            val lines = listOf("Price limit not shown. It is 0, no limit.", "Recipient not shown. It is the signing account.")
            assertEquals(lines, steps.unshown, recipient)
            assertEquals(lines, call.ledger.unshownRows(), recipient)
            assertEquals(0, call.ledger.exemptCount(), recipient)
        }
    }

    @Test
    fun eachByteGivesOnePartPerByteAndTheBytesCountAsShownThroughThem() {
        val ledger = StepLedger()
        val commands = bytesValue(ledger, "0b80ff")
        val parts = commands.eachByte()

        assertEquals(listOf(0x0b, 0x80, 0xff).map { BigInteger.valueOf(it.toLong()) }, parts.map { it.peekWord() })
        val all = line { parts.forEach { shown(it, Display.Raw) } }.let { CallSteps(it).shown }
        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = all))
        // A part that no line shows leaves the steps unreadable, so every byte must be shown.
        val allButLast = line { parts.dropLast(1).forEach { shown(it, Display.Raw) } }.let { CallSteps(it).shown }
        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = allButLast))
    }

    @Test
    fun anEmptyBytesValueHasNoPartsAndIsShownOnlyByItsOwnWords() {
        val ledger = StepLedger()
        val commands = bytesValue(ledger, "")

        assertEquals(emptyList(), commands.eachByte())
        assertEquals(StepsVerdict.Refused(unread), ledger.verdict(described = true, lineCount = 1, warningCount = 0))
        val shown = line { shown(commands, Display.Empty("No commands")) }.let { CallSteps(it).shown }
        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = shown))
        assertFailsWith<IllegalArgumentException> { Display.Empty("No commands").text(bytesValue(ledger, "00")) }
    }

    @Test
    fun aRouterPayerDefaultHoldsOnlyForFalse() {
        val payer = { flag: BigInteger ->
            StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), aavePool, SIGNER, BigInteger.ZERO, listOf(param("payerIsUser", "bool", word(flag))))
        }
        val paidByYou = payer(BigInteger.ONE)
        val paidByRouter = payer(BigInteger.ZERO)

        assertFailsWith<IllegalArgumentException> { paidByYou.arg(0).unshownAsDefault(Default.PAYER_ROUTER, paidByYou) }
        paidByRouter.arg(0).unshownAsDefault(Default.PAYER_ROUTER, paidByRouter)
        assertEquals(listOf("a step"), ShownSteps.of(paidByRouter, CallSteps(line { text("a step") })).lines)
        assertEquals(listOf("Payer not shown. It is the router, which pays from the tokens it holds."), paidByRouter.ledger.unshownRows())
    }

    @Test
    fun aPermitDefaultHoldsOnlyForAPermitOfNoDetailsAndLeavesEachOfItsValuesUnshown() {
        // The permit tuple (details[], spender, sigDeadline), with [details] (token, amount, expiration, nonce) tuples.
        val permit = { details: List<AbiValue> ->
            StepCall(
                STEP_REGISTRY,
                assertNotNull(STEP_REGISTRY.network(1)),
                aavePool,
                SIGNER,
                BigInteger.ZERO,
                listOf(param("permitBatch", "((address,uint160,uint48,uint48)[],address,uint256)", AbiValue.Items(listOf(AbiValue.Items(details), address(aavePool), word(BigInteger.TEN))))),
            )
        }
        val detail = AbiValue.Items(listOf(address(aavePool), word(BigInteger.ONE), word(BigInteger.TEN), word(BigInteger.ZERO)))
        val some = permit(listOf(detail))
        val none = permit(emptyList())

        assertFailsWith<IllegalArgumentException> { some.arg(0).unshownAsDefault(Default.PERMIT_NO_DETAILS, some) }
        none.arg(0).unshownAsDefault(Default.PERMIT_NO_DETAILS, none)
        assertEquals(listOf("a step"), ShownSteps.of(none, CallSteps(line { text("a step") })).lines)
        assertEquals(listOf("Permit spender not shown. The permit holds no details, so it approves nothing."), none.ledger.unshownRows())
    }

    @Test
    fun aNoHookDefaultHoldsOnlyForThePoolWithNoHook() {
        val hook = { address: String ->
            StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), aavePool, SIGNER, BigInteger.ZERO, listOf(param("hooks", "address", address(address))))
        }
        val hooked = hook("0x" + "cd".repeat(20))
        val none = hook("0x" + "00".repeat(20))

        assertFailsWith<IllegalArgumentException> { hooked.arg(0).unshownAsDefault(Default.NO_HOOK, hooked) }
        none.arg(0).unshownAsDefault(Default.NO_HOOK, none)
        assertEquals(listOf("a step"), ShownSteps.of(none, CallSteps(line { text("a step") })).lines)
        assertEquals(listOf("Hook not shown. The pool has no hook."), none.ledger.unshownRows())
    }

    /** #2305: the no-hook-data default holds only for empty hook data, so data that holds anything keeps its caution row. */
    @Test
    fun aNoHookDataDefaultHoldsOnlyForEmptyData() {
        val hookData = { hex: String ->
            StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), aavePool, SIGNER, BigInteger.ZERO, listOf(param("hookData", "bytes", AbiValue.Dynamic(hex))))
        }
        val some = hookData("00")
        val none = hookData("")

        assertFailsWith<IllegalArgumentException> { some.arg(0).unshownAsDefault(Default.NO_HOOK_DATA, some) }
        none.arg(0).unshownAsDefault(Default.NO_HOOK_DATA, none)
        assertEquals(listOf("a step"), ShownSteps.of(none, CallSteps(line { text("a step") })).lines)
        assertEquals(listOf("Hook data not shown. It is empty, and the pool has no hook."), none.ledger.unshownRows())
    }

    @Test
    fun anAaveReferralDefaultHoldsOnlyForACodeOf0() {
        val referral = { code: BigInteger ->
            StepCall(
                STEP_REGISTRY,
                assertNotNull(STEP_REGISTRY.network(1)),
                aavePool,
                SIGNER,
                BigInteger.ZERO,
                listOf(param("referralCode", "uint16", word(code))),
            )
        }
        val coded = referral(BigInteger.valueOf(7))
        val none = referral(BigInteger.ZERO)

        assertFailsWith<IllegalArgumentException> { coded.arg(0).unshownAsDefault(Default.AAVE_REFERRAL_ZERO, coded) }
        none.arg(0).unshownAsDefault(Default.AAVE_REFERRAL_ZERO, none)
    }

    @Test
    fun aCompoundAccountDefaultHoldsOnlyForTheCaller() {
        val call = StepCall(
            STEP_REGISTRY,
            assertNotNull(STEP_REGISTRY.network(1)),
            aavePool,
            SIGNER,
            BigInteger.ZERO,
            listOf(param("other", "address", address(SIGNER)), param("account", "address", address(aavePool))),
            caller = aavePool,
        )

        assertFailsWith<IllegalArgumentException> { call.arg(0).unshownAsDefault(Default.COMPOUND_ACCOUNT_CALLER, call) }
        call.arg(1).unshownAsDefault(Default.COMPOUND_ACCOUNT_CALLER, call)
    }

    @Test
    fun aLidoReferralDefaultHoldsOnlyForTheZeroAddress() {
        val referral = { address: String ->
            StepCall(
                STEP_REGISTRY,
                assertNotNull(STEP_REGISTRY.network(1)),
                aavePool,
                SIGNER,
                BigInteger.ZERO,
                listOf(param("_referral", "address", address(address))),
            )
        }
        val coded = referral(aavePool)
        val none = referral("0x" + "00".repeat(20))

        assertFailsWith<IllegalArgumentException> { coded.arg(0).unshownAsDefault(Default.LIDO_REFERRAL_NONE, coded) }
        none.arg(0).unshownAsDefault(Default.LIDO_REFERRAL_NONE, none)
    }

    @Test
    fun aWithdrawalOwnerDefaultHoldsOnlyWhenNoAmountIsRequested() {
        val request = { amounts: List<AbiValue> ->
            StepCall(
                STEP_REGISTRY,
                assertNotNull(STEP_REGISTRY.network(1)),
                aavePool,
                SIGNER,
                BigInteger.ZERO,
                listOf(param("amounts", "uint256[]", AbiValue.Items(amounts)), param("owner", "address", address(SIGNER))),
            )
        }
        val requested = request(listOf(word(BigInteger.ONE)))
        val none = request(emptyList())

        assertFailsWith<IllegalArgumentException> { requested.arg(1).unshownAsDefault(Default.WITHDRAWAL_OWNER_NO_REQUEST, requested) }
        none.arg(1).unshownAsDefault(Default.WITHDRAWAL_OWNER_NO_REQUEST, none)
    }

    /** FS-660 P2.1: a single-pool swap's price per pool is one word, and a path's is a list. Neither is left unshown when it sets a price. */
    @Test
    fun aNoHopPriceDefaultHoldsOnlyForAPriceOf0AndForAnEmptyList() {
        val call = { type: String, price: AbiValue ->
            StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), aavePool, SIGNER, BigInteger.ZERO, listOf(param("minHopPriceX36", type, price)))
        }
        val priced = call("uint256", word(BigInteger.ONE))
        val unpriced = call("uint256", word(BigInteger.ZERO))
        val pricedPath = call("uint256[]", AbiValue.Items(listOf(word(BigInteger.ONE))))
        val unpricedPath = call("uint256[]", AbiValue.Items(emptyList()))

        assertFailsWith<IllegalArgumentException> { priced.arg(0).unshownAsDefault(Default.NO_HOP_PRICE, priced) }
        assertFailsWith<IllegalArgumentException> { pricedPath.arg(0).unshownAsDefault(Default.NO_HOP_PRICE, pricedPath) }
        unpriced.arg(0).unshownAsDefault(Default.NO_HOP_PRICE, unpriced)
        unpricedPath.arg(0).unshownAsDefault(Default.NO_HOP_PRICE, unpricedPath)
    }

    @Test
    fun aWithdrawalOwnerCallerDefaultHoldsOnlyForTheZeroAddress() {
        val request = { owner: String ->
            StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), aavePool, SIGNER, BigInteger.ZERO, listOf(param("_owner", "address", address(owner))))
        }
        val owned = request(aavePool)
        val none = request("0x" + "00".repeat(20))

        assertFailsWith<IllegalArgumentException> { owned.arg(0).unshownAsDefault(Default.WITHDRAWAL_OWNER_CALLER, owned) }
        none.arg(0).unshownAsDefault(Default.WITHDRAWAL_OWNER_CALLER, none)
    }

    // FS-660 P2.5b: the value a line counts as shown is the one whose text `shown` wrote into the line, and no other.
    @Test
    fun aValueALineShowsHasItsTextInTheLine() {
        val ledger = StepLedger()
        val pool = ledger.register(listOf(param("a", "address", address(aavePool)))).single()
        val shown = line {
            text("Pay ")
            shown(pool, Display.FullAddress)
        }

        assertEquals("Pay 0x8787 0Bca 3F3f D633 5C3F 4ce8 392D 6935 0B4f A4E2", shown.text)
        assertEquals(1, shown.shown.size)
        assertTrue(shown.shown.single() === pool)
        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 0, shown = CallSteps(shown).shown))
    }

    @Test
    fun aValueShownOnlyInAWarningCountsAsShown() {
        val ledger = StepLedger()
        val (first, second) = ledger.register(listOf(param("a", "address", address(aavePool)), param("b", "address", address(aavePool))))
        val warned = line {
            text("a step")
            warningShowing(listOf(first, second), Display.FullAddress) { "The hook at $it runs" }
        }

        assertEquals(listOf("The hook at 0x8787 0Bca 3F3f D633 5C3F 4ce8 392D 6935 0B4f A4E2 runs"), warned.warnings)
        assertEquals(StepsVerdict.Shown, ledger.verdict(described = true, lineCount = 1, warningCount = 1, shown = CallSteps(warned).shown))
        // A warning shows one text, so it holds values of that one text, and it must hold that text.
        val other = ledger.register(listOf(param("c", "address", address(SIGNER)))).single()
        assertFailsWith<IllegalArgumentException> { line { warningShowing(listOf(first, other), Display.FullAddress) { "The hook at $it runs" } } }
        assertFailsWith<IllegalArgumentException> { line { warningShowing(listOf(first), Display.FullAddress) { "A hook runs" } } }
        // Two addresses whose short forms are one text are two texts in full, so one warning never counts both as shown.
        val (hook, lookalike) = ledger.register(
            listOf(
                param("d", "address", address("0x1111111100000000000000000000000022222222")),
                param("e", "address", address("0x11111111ffffffffffffffffffffffff22222222")),
            ),
        )
        assertEquals(shortAddress(hook.peekAddress()), shortAddress(lookalike.peekAddress()))
        assertFailsWith<IllegalArgumentException> { line { warningShowing(listOf(hook, lookalike), Display.FullAddress) { "The hook at $it runs" } } }
    }
}
