package app.airvault.chains.bitcoin.signer

import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.checkLabels
import app.airvault.core.model.checked
import app.airvault.core.model.text
import app.airvault.core.model.unaccounted
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.Chain
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.TxHash
import java.util.Locale
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** The arithmetic and the words of the Bitcoin review: what is sent, what comes back, what leaves the wallet, and how amounts read. */
class BitcoinReviewTest {

    /** A request that sends 30000 sats to a receiver and returns 60000 sats to the account, with the given fee. */
    private fun request(feeSats: Long?) = BtcReview(
        inputPolicy = InputVerificationPolicy.STRICT,
        inputs = emptyList(),
        outputs = listOf(
            BtcReviewOutput(0, paid(RECEIVER), 30_000L, isOwnChange = false, changeIndex = null),
            BtcReviewOutput(1, paid(CHANGE), 60_000L, isOwnChange = true, changeIndex = 0),
        ),
        feeSats = feeSats,
        requiresConfirmation = false,
        estimatedVsize = 141L,
        lockTime = 0L,
    )

    private val testnet = NetworkLabel(name = "Bitcoin Testnet4", testnet = true, detail = null)

    /** A key of the account, so an input is owned and raises no external-input warning. */
    private val owned = KeyPath(listOf(0L))

    /**
     * The outputs that two inputs spend, so each input names its own output. The txids are not palindromes, so a change of byte order
     * changes the text below.
     */
    private val first = OutPoint(TxHash(ByteVector32(ByteArray(32) { it.toByte() })), 0L)
    private val second = OutPoint(TxHash(ByteVector32(ByteArray(32) { (it + 0x20).toByte() })), 1L)

    /** The text of [first] and [second]: the txid in Bitcoin's byte-reversed display order, then the output index. */
    private val firstText = "1f1e1d1c1b1a19181716151413121110" + "0f0e0d0c0b0a09080706050403020100" + ":0"
    private val secondText = "3f3e3d3c3b3a39383736353433323130" + "2f2e2d2c2b2a29282726252423222120" + ":1"

    /** The address of the account the requests spend from, which the summary names as the sender. */
    private val account = "tb1qaccount"

    private fun reviewOf(review: BtcReview): Review = review.toReview(
        chain = ChainId("bip122:00000000da84f2bafbbc53dee25a72ae"),
        network = testnet,
        scriptType = "Native Segwit P2WPKH",
        from = account,
    )

    @Test
    fun theSentAmountIsTheOutputsThatAreNotChange() {
        assertEquals(30_000L, request(feeSats = 10_000L).sentToOthersSats())
    }

    @Test
    fun theChangeBackIsTheOutputsThatAreChange() {
        assertEquals(60_000L, request(feeSats = 10_000L).changeBackSats())
    }

    @Test
    fun theTotalIsWhatIsSentPlusTheFee() {
        assertEquals(40_000L, request(feeSats = 10_000L).totalSats())
    }

    @Test
    fun theTotalIsUnknownWhileTheFeeIs() {
        assertNull(request(feeSats = null).totalSats())
    }

    @Test
    fun anAmountDropsOnlyTheZerosAtItsEnd() {
        assertEquals("0.0003 BTC", btcShort(30_000L))
        assertEquals("1 BTC", btcShort(100_000_000L))
        assertEquals("10 BTC", btcShort(1_000_000_000L))
        assertEquals("0 BTC", btcShort(0L))
    }

    @Test
    fun aLockTimeBelowTheThresholdIsABlockHeight() {
        assertEquals("None", lockTimeText(0L))
        assertEquals("Block 850000", lockTimeText(850_000L))
        assertEquals("The transaction cannot confirm before block 850000.", warningText(BtcWarning.LockTime(850_000L)))
    }

    @Test
    fun aLockTimeFromTheThresholdUpIsAUtcDateAndTimeToTheSecond() {
        assertEquals("15 Jan 2027 08:00:00 UTC", lockTimeText(1_800_000_000L))
        assertEquals("15 Jan 2027 08:00:30 UTC", lockTimeText(1_800_000_030L))
        assertEquals(
            "The transaction cannot confirm before 15 Jan 2027 08:00:30 UTC.",
            warningText(BtcWarning.LockTime(1_800_000_030L)),
        )
    }

    @Test
    fun aSequenceShowsItsHexAndItsReplaceByFeeState() {
        val rbf = BtcReviewInput(0, first, 100_000L, amountVerified = true, ownerPath = null, sequence = 0xFFFFFFFDL)
        val final = rbf.copy(sequence = 0xFFFFFFFFL)
        assertEquals("0xFFFFFFFD, replace-by-fee on", sequenceText(rbf.sequence, DEFAULT_VERSION))
        assertEquals("0xFFFFFFFF, replace-by-fee off", sequenceText(final.sequence, DEFAULT_VERSION))
    }

    /** The sequence text is the one `String.format("0x%08X")` wrote before it moved to hex32Upper, for sequences of every value. */
    @Test
    fun theSequenceHexIsTheOneTheOldFormatWrote() {
        val random = Random(656)
        repeat(20_000) {
            val sequence = random.nextLong(0, 1L shl 32)
            assertEquals(String.format(Locale.ROOT, "0x%08X", sequence), sequenceText(sequence, DEFAULT_VERSION).substringBefore(","), "$sequence")
        }
    }

    @Test
    fun aCleanRequestWarnsOnlyThatItsInputsWereNotChecked() {
        val review = reviewOf(request(feeSats = 10_000L).copy(inputs = listOf(BtcReviewInput(0, first, 40_000L, true, owned, 0xFFFFFFFDL))))
        assertEquals(
            listOf(Danger.CAUTION to "Inputs were not checked for inscriptions or runes."),
            review.warnings.map { it.level to it.message },
        )
        assertEquals(emptySet(), review.unaccounted())
        assertEquals("Send 0.0003 BTC from tb1qaccount to $RECEIVER?", review.summary.text())
        assertEquals(listOf("Network Fee", "Fee Rate", "Total", "Change Back"), review.facts.map { it.label })
    }

    @Test
    fun anUnverifiedAmountIsADangerWithTheCodeTheOwnerTicks() {
        val unverified = request(feeSats = null).copy(
            inputs = listOf(BtcReviewInput(0, first, 40_000L, amountVerified = false, ownerPath = owned, sequence = 0xFFFFFFFDL)),
            requiresConfirmation = true,
        )
        val warning = reviewOf(unverified).warnings.single { it.code == UNVERIFIED_AMOUNTS_CODE }
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("1 input amount(s) come from a witness UTXO only. They are not verified, so the fee is unknown until they are confirmed.", warning.message)
    }

    @Test
    fun anUnverifiedAmountUnderTheRelaxedPolicyIsACautionWithNoTickToOwe() {
        val relaxed = request(feeSats = null).copy(
            inputs = listOf(BtcReviewInput(0, first, 40_000L, amountVerified = false, ownerPath = owned, sequence = 0xFFFFFFFDL)),
            requiresConfirmation = false,
        )
        val review = reviewOf(relaxed)
        val warning = review.warnings.single { it.code == UNVERIFIED_AMOUNTS_CODE }
        assertEquals(Danger.CAUTION, warning.level)
        assertEquals(emptyList(), review.checkLabels())
        assertNotNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun aSingleOutsideOutputIsASendOfItsAmountFromTheAccountToItsAddress() {
        val send = reviewOf(request(feeSats = 10_000L)).summary.single()
        assertEquals(SummaryPart.Send(amount = "0.0003", asset = "BTC", from = account, to = RECEIVER), send)
    }

    @Test
    fun anOutsideOutputWithNoAddressIsNamedAsAScript() {
        val scriptOnly = request(feeSats = 10_000L).copy(
            outputs = listOf(
                BtcReviewOutput(0, BtcOutputScript.Raw(ByteVector.empty), 30_000L, isOwnChange = false, changeIndex = null),
                BtcReviewOutput(1, paid(CHANGE), 60_000L, isOwnChange = true, changeIndex = 0),
            ),
        )
        assertEquals(listOf(SummaryPart.Text("Send 0.0003 BTC to a script with no address")), reviewOf(scriptOnly).summary)
    }

    /** The script row of the one output with no address in a request, given that output's script in hex. */
    private fun scriptRowOf(scriptHex: String): String? {
        val script = ByteArray(scriptHex.length / 2) { scriptHex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        val review = reviewOf(
            request(feeSats = 10_000L).copy(
                outputs = listOf(
                    BtcReviewOutput(0, BtcOutputScript.Raw(ByteVector(script)), 0L, isOwnChange = false, changeIndex = null),
                    BtcReviewOutput(1, paid(CHANGE), 60_000L, isOwnChange = true, changeIndex = 0),
                ),
            ),
        )
        return review.sections.single { it.heading == "Outputs" }.rows.single { it.label == "Script" }.value?.text()
    }

    @Test
    fun anOutputWithNoAddressShowsItsScript() {
        // OP_RETURN pushing "hello": the payload as hex and as text.
        assertEquals("OP_RETURN 68656c6c6f (hello)", scriptRowOf("6a0568656c6c6f"))
        // OP_RETURN pushing bytes that are not printable ASCII: hex only.
        assertEquals("OP_RETURN 00ff0102", scriptRowOf("6a0400ff0102"))
        // OP_RETURN that pushes nothing: its own bytes.
        assertEquals("6a", scriptRowOf("6a"))
        // A non-standard script, OP_1 OP_2 OP_ADD: all of its bytes as hex, with no text.
        assertEquals("515293", scriptRowOf("515293"))
        // OP_RETURN whose push is cut short: the script's own bytes, and the review still builds.
        assertEquals("6a4c", scriptRowOf("6a4c"))
        assertEquals("6a05aa", scriptRowOf("6a05aa"))
    }

    @Test
    fun anOpReturnWithOtherOpcodesOrMorePushesShowsAllItsBytes() {
        // OP_RETURN OP_13 <push "hello">: a Runes tag before the data, so the data form would hide the tag.
        assertEquals("6a5d0568656c6c6f", scriptRowOf("6a5d0568656c6c6f"))
        // OP_RETURN with two pushes, "hello" and "world": the data form would merge them into one text.
        assertEquals("6a0568656c6c6f05776f726c64", scriptRowOf("6a0568656c6c6f05776f726c64"))
    }

    @Test
    fun aPushOfOneByteAndANonPushOpcodeShowDifferentScripts() {
        // OP_RETURN pushing the one byte 0xff: its data.
        assertEquals("OP_RETURN ff", scriptRowOf("6a01ff"))
        // OP_RETURN followed by 0xff, which is not a push: all of its bytes, so it does not read as the data above.
        assertEquals("6aff", scriptRowOf("6aff"))
    }

    @Test
    fun decodedDataNeverShowsTheSameTextAsAnotherScriptsBytes() {
        // OP_RETURN pushing the bytes 6a 00: its data, not the script OP_RETURN OP_0 that the same text would name.
        assertEquals("OP_RETURN 6a00", scriptRowOf("6a026a00"))
        assertEquals("6a00", scriptRowOf("6a00"))
        // OP_RETURN pushing the one byte 0xff, and the script of the one byte 0xff on its own.
        assertEquals("OP_RETURN ff", scriptRowOf("6a01ff"))
        assertEquals("ff", scriptRowOf("ff"))
    }

    @Test
    fun anOpReturnWithANonMinimalPushShowsAllItsBytes() {
        // OP_PUSHDATA1 for one byte, where a direct push of the byte is the canonical encoding.
        assertEquals("6a4c01ff", scriptRowOf("6a4c01ff"))
    }

    @Test
    fun aRequestThatPaysNothingOutsideTheWalletSaysSo() {
        // Two outputs of the account's own change: not the one-output shape of a cancel, so the review is the one it has always been.
        val allChange = request(feeSats = 10_000L).copy(
            outputs = listOf(
                BtcReviewOutput(0, paid(CHANGE), 60_000L, isOwnChange = true, changeIndex = 0),
                BtcReviewOutput(1, paid(CHANGE_1), 20_000L, isOwnChange = true, changeIndex = 1),
            ),
        )
        val review = reviewOf(allChange)
        assertEquals("Pay nothing outside this wallet", review.summary.text())
        assertNotACancel(review)
    }

    /**
     * A cancel (#2807): the request's one output is this account's own change. The review shows the sentence, the rows and the banner of the
     * approved frame lensly-btc, a CAUTION with no tick, in addition to the warnings the review gives today.
     */
    @Test
    fun aCancelOfTwoCoinsShowsTheDrawnSentenceRowsAndBanner() {
        val review = reviewOf(cancelOf(50_000_000L, 25_000_000L))
        assertEquals("Send 0.74996084 BTC from tb1qaccount to $CHANGE?", review.summary.text())
        assertEquals(
            listOf("Network Fee" to "0.00003916 BTC", "Fee Rate" to "22.0 sat/vB", "Inputs" to "2", "Outputs" to "1 · this wallet"),
            review.facts.map { it.label to it.value?.text() },
        )
        assertEquals(listOf("bitcoin.risk-unchecked", "bitcoin.cancel"), review.warnings.map { it.code })
        val cancel = review.warnings.last()
        assertEquals(Danger.CAUTION, cancel.level)
        assertEquals(
            "Every output goes back to this wallet. This spends 2 coins: it can stop a pending send that spends any of them, but only if this one " +
                "confirms first.",
            cancel.message,
        )
        assertNull(cancel.acknowledge)
        assertEquals(emptyList(), review.checkLabels())
        assertEquals(emptySet(), review.unaccounted())
    }

    /** A cancel that spends one coin reads the drawn sentence in the singular (#2807 plan, 2026-12-07). */
    @Test
    fun aCancelOfOneCoinReadsInTheSingular() {
        val review = reviewOf(cancelOf(75_000_000L))
        assertEquals("1", review.facts.single { it.label == "Inputs" }.value?.text())
        assertEquals(
            "Every output goes back to this wallet. This spends 1 coin: it can stop a pending send that spends it, but only if this one confirms first.",
            review.warnings.single { it.code == "bitcoin.cancel" }.message,
        )
    }

    /** One output to an address outside the wallet is a send, not a cancel. */
    @Test
    fun oneOutputToAnOutsideAddressIsNotACancel() {
        val outside = cancelOf(75_000_000L).let { it.copy(outputs = listOf(it.outputs.single().copy(output = paid(RECEIVER), isOwnChange = false, changeIndex = null))) }
        val review = reviewOf(outside)
        assertEquals("Send 0.74996084 BTC from tb1qaccount to $RECEIVER?", review.summary.text())
        assertNotACancel(review)
    }

    /**
     * One output whose derivation names a key of this wallet, but whose script that key does not produce, is not this account's change: the
     * signer did not prove it, so it is not a cancel.
     */
    @Test
    fun anOwnOutputWhoseDerivationIsNotProvedIsNotACancel() {
        val claimed = cancelOf(75_000_000L).let { it.copy(outputs = listOf(it.outputs.single().copy(isOwnChange = false, changeIndex = null, claimsOwnKey = true))) }
        assertNotACancel(reviewOf(claimed))
    }

    /** A request that spends [coins] of this account and returns them, less a fee of 3916 sats, to the account's change in one output. */
    private fun cancelOf(vararg coins: Long): BtcReview = BtcReview(
        inputPolicy = InputVerificationPolicy.STRICT,
        inputs = coins.mapIndexed { index, sats -> BtcReviewInput(index, if (index == 0) first else second, sats, true, owned, 0xFFFFFFFDL) },
        outputs = listOf(BtcReviewOutput(0, paid(CHANGE), coins.sum() - 3_916L, isOwnChange = true, changeIndex = 0)),
        feeSats = 3_916L,
        requiresConfirmation = false,
        estimatedVsize = 178L,
        lockTime = 0L,
    )

    /** The review is today's: no cancel banner, and the Total and Change Back facts. */
    private fun assertNotACancel(review: Review) {
        assertTrue(review.warnings.none { it.code == "bitcoin.cancel" || it.message.contains("pending") })
        assertEquals(listOf("Network Fee", "Fee Rate", "Total", "Change Back"), review.facts.map { it.label })
    }

    @Test
    fun aLockTimeThatFinalInputsIgnoreIsNotAWarning() {
        val final = request(feeSats = 10_000L).copy(
            inputs = listOf(BtcReviewInput(0, first, 40_000L, true, owned, 0xFFFFFFFFL)),
            lockTime = 850_000L,
        )
        val review = reviewOf(final)
        assertTrue(review.warnings.none { it.code == "bitcoin.lock-time" })
        assertFalse(review.sections.single { it.heading == "Transaction" }.rows.single { it.label == "Locktime" }.notes.isEmpty())
    }

    @Test
    fun aMarkedInputIsADangerOnItsAmountThatTheOwnerTicksBeforeSigning() {
        val marked = request(feeSats = 10_000L).copy(
            inputs = listOf(BtcReviewInput(0, first, 40_000L, true, owned, 0xFFFFFFFDL, riskMarked = true)),
        )
        val review = reviewOf(marked)
        val warning = review.warnings.single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("bitcoin.risk-marked", warning.code)
        assertEquals(FieldPath("bitcoin.input.0.amount"), warning.field)
        assertEquals(listOf(warning.acknowledge), review.checkLabels())
        assertNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, setOf(checkNotNull(warning.acknowledge)), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun aMixedRequestGivesADangerForEachMarkedInputAndOneCautionForTheRest() {
        val mixed = request(feeSats = 10_000L).copy(
            inputs = listOf(
                BtcReviewInput(0, first, 20_000L, true, owned, 0xFFFFFFFDL),
                BtcReviewInput(1, second, 20_000L, true, owned, 0xFFFFFFFDL, riskMarked = true),
            ),
        )
        val review = reviewOf(mixed)
        assertEquals(
            listOf(Danger.DANGER to "bitcoin.risk-marked", Danger.CAUTION to "bitcoin.risk-unchecked"),
            review.warnings.map { it.level to it.code },
        )
        assertEquals(FieldPath("bitcoin.input.1.amount"), review.warnings.first().field)
    }

    @Test
    fun everyMarkedInputIsListedWithItsOutPointAndOneTickNamesThemAll() {
        val two = request(feeSats = 10_000L).copy(
            inputs = listOf(
                BtcReviewInput(0, first, 20_000L, true, owned, 0xFFFFFFFDL, riskMarked = true),
                BtcReviewInput(1, second, 20_000L, true, owned, 0xFFFFFFFDL, riskMarked = true),
            ),
        )
        val review = reviewOf(two)
        val rows = review.warnings.filter { it.code == "bitcoin.risk-marked" }
        assertTrue(rows[0].message.contains(firstText))
        assertTrue(rows[1].message.contains(secondText))
        val check = "I understand spending 2 marked input(s) may burn any inscription or rune they carry: " +
            "${firstText}, ${secondText}."
        assertEquals(listOf(check, check), rows.map { it.acknowledge })
        assertEquals(listOf(check), review.checkLabels())
        assertNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)))
        assertNotNull(Approval.of(review, setOf(check), "wallet", 0, ByteArray(0)))
    }

    @Test
    fun aTickForOneMarkedSetDoesNotCoverAnotherSet() {
        val one = request(feeSats = 10_000L).copy(
            inputs = listOf(BtcReviewInput(0, first, 20_000L, true, owned, 0xFFFFFFFDL, riskMarked = true)),
        )
        val two = one.copy(inputs = one.inputs + BtcReviewInput(1, second, 20_000L, true, owned, 0xFFFFFFFDL, riskMarked = true))
        val ticked = reviewOf(one).checkLabels().toSet()
        assertNotNull(Approval.of(reviewOf(one), ticked, "wallet", 0, ByteArray(0)))
        assertNull(Approval.of(reviewOf(two), ticked, "wallet", 0, ByteArray(0)))
    }

    @Test
    fun theRiskWarningsSayWhatTheMarkMeansAndWhatIsNotChecked() {
        assertEquals(
            "Input 3 (${secondText}) is marked as carrying an inscription or rune. Spending it may burn it.",
            warningText(BtcWarning.RiskMarkedInput(3, second)),
        )
        assertEquals("Inputs were not checked for inscriptions or runes.", warningText(BtcWarning.RiskUnchecked))
    }

    /**
     * Each input's previous output and sighash type are in the signed bytes, so the review decodes them and the coverage check sees them. Each
     * one is excluded with its reason, so the review is not blocked for it. With the exclusions removed, the check blocks the review for exactly
     * those two fields. The spent script is shown (see [eachInputShowsTheAddressOfItsSpentScript]), and so is the version
     * (see [theVersionIsShownAsARow]).
     */
    @Test
    fun eachInputsPreviousOutputAndSighashAreDecodedAndExcluded() {
        val review = reviewOf(request(feeSats = 10_000L).copy(inputs = listOf(BtcReviewInput(0, first, 40_000L, true, owned, 0xFFFFFFFDL, spentScript = paid(RECEIVER)))))
        val fields = setOf(
            FieldPath("bitcoin.input.0.prevout"),
            FieldPath("bitcoin.input.0.sighash"),
        )
        assertTrue(review.coverage.decoded.containsAll(fields + FieldPath("bitcoin.input.0.address") + FieldPath("bitcoin.version")), review.coverage.decoded.toString())
        assertEquals(fields, review.coverage.excluded.keys)
        assertTrue(review.unaccounted().isEmpty())
        val unexcluded = review.copy(warnings = emptyList(), coverage = Coverage(review.coverage.decoded, emptyMap())).checked()
        assertEquals(fields, unexcluded.unaccounted())
        assertEquals(listOf(Danger.BLOCK), unexcluded.warnings.map { it.level })
    }

    /** Each input shows the address its spent script pays, as an address value, right after its amount in the Inputs section. */
    @Test
    fun eachInputShowsTheAddressOfItsSpentScript() {
        val review = reviewOf(
            request(feeSats = 10_000L).copy(
                inputs = listOf(
                    BtcReviewInput(0, first, 40_000L, true, owned, 0xFFFFFFFDL, spentScript = paid(RECEIVER)),
                    BtcReviewInput(1, second, 20_000L, true, owned, 0xFFFFFFFDL, spentScript = paid(CHANGE)),
                ),
            ),
        )
        val rows = review.sections.single { it.heading == "Inputs" }.rows
        assertEquals(
            listOf("Input 0", "Address", "Sequence", "Input 1", "Address", "Sequence"),
            rows.map { it.label },
        )
        val addresses = rows.filter { it.label == "Address" }
        assertEquals(listOf(RECEIVER, CHANGE), addresses.map { (it.value as DisplayValue.Address).address })
        assertEquals(listOf("bitcoin.input.0.address", "bitcoin.input.1.address"), addresses.map { it.field?.value })
    }

    /** An input whose spent script pays no address shows the script, by the rule an output's script follows. */
    @Test
    fun anInputWhoseScriptPaysNoAddressShowsTheScript() {
        val review = reviewOf(
            request(feeSats = 10_000L).copy(
                inputs = listOf(
                    BtcReviewInput(0, first, 40_000L, true, owned, 0xFFFFFFFDL, spentScript = BtcOutputScript.Raw(ByteVector.fromHex("6a0568656c6c6f"))),
                ),
            ),
        )
        val row = review.sections.single { it.heading == "Inputs" }.rows.single { it.field?.value == "bitcoin.input.0.script" }
        assertEquals("Script", row.label)
        assertEquals("OP_RETURN 68656c6c6f (hello)", row.value?.text())
    }

    /**
     * A review at [version] whose input 0 is final, then one input for each of [sequences], so the first of them is input 1, as the review's
     * input rows number it. Input 0 holds no relative lock.
     */
    private fun lockedReview(version: Long, vararg sequences: Long): Review = reviewOf(
        request(feeSats = 10_000L).copy(
            version = version,
            inputs = (listOf(FINAL_SEQUENCE) + sequences.toList()).mapIndexed { i, sequence ->
                BtcReviewInput(i, OutPoint(first.txid, i.toLong()), 10_000L, true, owned, sequence)
            },
        ),
    )

    private fun Review.relativeLocks() = warnings.filter { it.code == "bitcoin.relative-lock" }

    private fun Review.sequenceRow(input: Int): String? =
        sections.single { it.heading == "Inputs" }.rows.single { it.field?.value == "bitcoin.input.$input.sequence" }.value?.text()

    private fun lockText(until: String, input: Int) =
        "This transaction has a relative lock: it cannot confirm until $until after the coin of input $input confirmed."

    @Test
    fun aBlockRelativeLockIsACautionAndIsNamedOnItsSequenceRow() {
        val review = lockedReview(2L, 0x0000FFFFL)
        val warning = review.relativeLocks().single()
        assertEquals(Danger.CAUTION, warning.level)
        assertEquals(lockText("65535 blocks", 1), warning.message)
        assertNull(warning.acknowledge)
        assertEquals(emptyList(), review.checkLabels())
        assertNotNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)))
        assertEquals("0x0000FFFF, replace-by-fee on, relative lock 65535 blocks", review.sequenceRow(1))
        assertEquals("0xFFFFFFFF, replace-by-fee off", review.sequenceRow(0))
    }

    @Test
    fun aTimeRelativeLockIsACautionInDaysHoursAndMinutes() {
        // 3 x 512 s is 1536 s, 25 minutes and 36 seconds, cut down to whole minutes.
        val review = lockedReview(2L, 0x00400003L)
        val warning = review.relativeLocks().single()
        assertEquals(Danger.CAUTION, warning.level)
        assertEquals(lockText("25 minutes", 1), warning.message)
        assertNull(warning.acknowledge)
        assertEquals("0x00400003, replace-by-fee on, relative lock 25 minutes", review.sequenceRow(1))
    }

    @Test
    fun theLongestTimeLockReadsInDaysHoursAndMinutes() {
        // 65535 x 512 s is 33553920 s: 388 days, 8 hours, 32 minutes and 0 seconds.
        val review = lockedReview(2L, 0x0040FFFFL)
        assertEquals(lockText("388 days, 8 hours, 32 minutes", 1), review.relativeLocks().single().message)
        assertEquals("0x0040FFFF, replace-by-fee on, relative lock 388 days, 8 hours, 32 minutes", review.sequenceRow(1))
    }

    @Test
    fun aUnitOfOneIsSingularAndAUnitOfZeroIsLeftOut() {
        assertEquals("1 block", relativeLockText(RelativeLock.Blocks(1L)))
        assertEquals("1 day, 1 hour, 1 minute", relativeLockText(RelativeLock.Time(86_400L + 3_600L + 60L + 59L)))
        assertEquals("2 days, 5 minutes", relativeLockText(RelativeLock.Time(2 * 86_400L + 5 * 60L)))
        assertEquals("1 hour", relativeLockText(RelativeLock.Time(3_600L)))
        assertEquals(lockText("1 block", 1), lockedReview(2L, 0x00000001L).relativeLocks().single().message)
        // 0x00400070 is 112 x 512 s = 57344 s: 15 hours, 55 minutes and 44 seconds, with no day.
        assertEquals(lockText("15 hours, 55 minutes", 1), lockedReview(2L, 0x00400070L).relativeLocks().single().message)
    }

    @Test
    fun oneCautionPerKindNamesTheInputWithTheLongestLock() {
        val review = lockedReview(2L, 0x00000005L, 0x00000090L, 0x00400002L)
        assertEquals(
            listOf(Danger.CAUTION to lockText("144 blocks", 2), Danger.CAUTION to lockText("17 minutes", 3)),
            review.relativeLocks().map { it.level to it.message },
        )
        assertEquals("0x00000005, replace-by-fee on, relative lock 5 blocks", review.sequenceRow(1))
        assertEquals("0x00000090, replace-by-fee on, relative lock 144 blocks", review.sequenceRow(2))
        assertEquals("0x00400002, replace-by-fee on, relative lock 17 minutes", review.sequenceRow(3))
    }

    /** The longest time lock wins over an earlier, shorter one (#3333): the first time lock alone would read 17 minutes, input 1. */
    @Test
    fun twoDifferentTimeLocksNameTheLongest() {
        val review = lockedReview(2L, 0x00400002L, 0x0040FFFFL)
        assertEquals(listOf(Danger.CAUTION to lockText("388 days, 8 hours, 32 minutes", 2)), review.relativeLocks().map { it.level to it.message })
    }

    /** A relative lock on an input this wallet does not sign holds the transaction back too, so it is named (#3333). */
    @Test
    fun aRelativeLockOnAnInputTheWalletDoesNotSignIsACaution() {
        val review = reviewOf(
            request(feeSats = 10_000L).copy(
                version = 2L,
                inputs = listOf(
                    BtcReviewInput(0, OutPoint(first.txid, 0L), 10_000L, true, owned, FINAL_SEQUENCE),
                    BtcReviewInput(1, OutPoint(first.txid, 1L), 10_000L, true, owned, 0xFFFFFFFDL),
                    BtcReviewInput(2, OutPoint(first.txid, 2L), 10_000L, true, ownerPath = null, sequence = 0x0000FFFFL),
                ),
            ),
        )
        assertEquals(listOf(Danger.CAUTION to lockText("65535 blocks", 2)), review.relativeLocks().map { it.level to it.message })
    }

    @Test
    fun equalLocksNameTheFirstInput() {
        val review = lockedReview(2L, 0x0000000AL, 0x0000000AL, 0x00400004L, 0x00400004L)
        assertEquals(listOf(lockText("10 blocks", 1), lockText("34 minutes", 3)), review.relativeLocks().map { it.message })
    }

    @Test
    fun versionOneHasNoRelativeLock() {
        val review = lockedReview(1L, 0x0000FFFFL)
        assertEquals(emptyList(), review.relativeLocks())
        assertEquals("0x0000FFFF, replace-by-fee on", review.sequenceRow(1))
    }

    @Test
    fun theDisableBitMeansNoRelativeLock() {
        val review = lockedReview(2L, 0x8000FFFFL)
        assertEquals(emptyList(), review.relativeLocks())
        assertEquals("0x8000FFFF, replace-by-fee on", review.sequenceRow(1))
    }

    @Test
    fun aLockOfZeroIsNoLock() {
        val review = lockedReview(2L, 0x00400000L, 0x00000000L)
        assertEquals(emptyList(), review.relativeLocks())
        assertEquals("0x00400000, replace-by-fee on", review.sequenceRow(1))
        assertEquals("0x00000000, replace-by-fee on", review.sequenceRow(2))
    }

    @Test
    fun ordinarySequencesHaveNoRelativeLock() {
        val review = lockedReview(2L, 0xFFFFFFFEL, 0xFFFFFFFFL, 0xFFFFFFFDL)
        assertEquals(emptyList(), review.relativeLocks())
        assertEquals("0xFFFFFFFE, replace-by-fee off", review.sequenceRow(1))
        assertEquals("0xFFFFFFFF, replace-by-fee off", review.sequenceRow(2))
        assertEquals("0xFFFFFFFD, replace-by-fee on", review.sequenceRow(3))
    }

    @Test
    fun aVersionAboveTwoKeepsTheRelativeLock() {
        val review = lockedReview(3L, 0x00000005L)
        assertEquals(listOf(Danger.CAUTION to lockText("5 blocks", 1)), review.relativeLocks().map { it.level to it.message })
        assertEquals("0x00000005, replace-by-fee on, relative lock 5 blocks", review.sequenceRow(1))
    }

    /** The version is a row "Version" with its number, directly before the Locktime row, and it is shown, not excluded. */
    @Test
    fun theVersionIsShownAsARow() {
        for (version in listOf(1L, 2L)) {
            val review = lockedReview(version, 0xFFFFFFFDL)
            val rows = review.sections.single { it.heading == "Transaction" }.rows
            assertEquals(listOf("Script Type", "Fee", "Estimated Size", "Version", "Locktime"), rows.map { it.label })
            val row = rows.single { it.label == "Version" }
            assertEquals("$version", row.value?.text())
            assertEquals(FieldPath("bitcoin.version"), row.field)
            assertTrue(FieldPath("bitcoin.version") in review.coverage.decoded)
            assertFalse(FieldPath("bitcoin.version") in review.coverage.excluded)
            assertEquals(emptySet(), review.unaccounted())
        }
    }
}

/** A receiver's address and the account's change address on testnet4. */
private const val RECEIVER = "tb1qzyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3apj6d3"
private const val CHANGE = "tb1qyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zjuhu9x"

/** A second change address of the account on testnet4. */
private const val CHANGE_1 = "tb1qxvenxvenxvenxvenxvenxvenxvenxvenqzqps5"

/** The output script that pays [address] on testnet4, which the review shows as that address. */
private fun paid(address: String): BtcOutputScript = Chain.Testnet4.chainHash.let { chain ->
    BtcOutputScript.of(ByteVector(Script.write(Bitcoin.addressToPublicKeyScript(chain, address).right!!)), chain)
}
