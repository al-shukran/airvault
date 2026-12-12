package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoTxn
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.algorandMainnet
import app.airvault.chains.algorand.algorandTestnet
import app.airvault.core.model.Approval
import app.airvault.core.model.Danger
import app.airvault.core.model.Review
import app.airvault.core.model.text
import app.airvault.core.model.unaccounted
import app.airvault.chains.algorand.AlgoAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlgorandReviewTest {
    private val sender = ByteArray(32) { 7 }
    private val receiver = ByteArray(32) { 9 }
    private val network = AlgorandNetwork.TESTNET

    private fun payment(
        lease: ByteArray? = null,
        group: ByteArray? = null,
        closeTo: ByteArray? = null,
        note: ByteArray = ByteArray(0),
        fee: ULong = 1_000UL,
        receiver: ByteArray = this.receiver,
        amount: ULong = 1_500_000UL,
        firstValid: ULong = 100UL,
        lastValid: ULong = 200UL,
    ) = Payment(
        sender = sender,
        fee = fee,
        firstValid = firstValid,
        lastValid = lastValid,
        genesisId = network.genesisId,
        genesisHash = network.genesisHash,
        note = note,
        lease = lease,
        group = group,
        rekeyTo = null,
        receiver = receiver,
        amount = amount,
        closeTo = closeTo,
    )

    private fun optIn(fee: ULong = 1_000UL) = assetTransfer(fee = fee, amount = 0UL, receiver = sender)

    private fun assetTransfer(
        fee: ULong = 1_000UL,
        amount: ULong = 25UL,
        receiver: ByteArray = this.receiver,
        lease: ByteArray? = null,
        firstValid: ULong = 100UL,
        lastValid: ULong = 200UL,
    ) = AssetTransfer(
        sender = sender,
        fee = fee,
        firstValid = firstValid,
        lastValid = lastValid,
        genesisId = network.genesisId,
        genesisHash = network.genesisHash,
        note = ByteArray(0),
        lease = lease,
        group = null,
        rekeyTo = null,
        assetId = 31_566_704UL,
        amount = amount,
        receiver = receiver,
        closeTo = null,
        assetSender = null,
    )

    private fun reviewOf(txn: AlgoTxn, origin: String? = null, signer: ByteArray = sender): Review = AlgorandRequestReview(
        accountIndex = 0,
        signer = signer,
        txn = txn,
        network = network,
        signData = ByteArray(0),
        requestId = null,
        origin = origin,
    ).toReview()

    private fun Review.labels(): List<String> = sections.flatMap { it.rows }.map { it.label }

    @Test
    fun aPaymentShowsEveryFieldItDecodes() {
        val review = reviewOf(payment())
        assertTrue(review.unaccounted().isEmpty(), "every decoded field is shown or excluded")
        assertTrue(review.warnings.none { it.level == Danger.BLOCK })
        assertEquals(listOf("Sender", "Receiver", "Amount", "Fee", "Valid from Round", "Valid until Round"), review.labels())
        assertEquals("Send 1.5 ALGO from ${AlgoAddress.encode(sender)} to ${AlgoAddress.encode(receiver)}?", review.summary.text())
    }

    @Test
    fun leaseAndGroupAreShownAsHex() {
        val review = reviewOf(payment(lease = ByteArray(32) { 1 }, group = ByteArray(32) { 2 }))
        val rows = review.sections.flatMap { it.rows }.associate { it.label to it.value.text() }
        assertEquals("0x" + "01".repeat(32), rows["Lease"])
        assertEquals("0x" + "02".repeat(32), rows["Group ID"])
        assertTrue(review.unaccounted().isEmpty())
    }

    /** U+E0002 is unassigned. It draws nothing, so the note reads "rent" while the signed bytes hold more: the note shows its bytes. */
    @Test
    fun aNoteWithAnUnassignedCharacterShowsItsBytes() {
        val note = "rent".toByteArray(Charsets.UTF_8) + String(Character.toChars(0xE0002)).toByteArray(Charsets.UTF_8)

        val row = reviewOf(payment(note = note)).sections.flatMap { it.rows }.single { it.label == "Note (Hex)" }

        assertEquals("0x72656e74f3a08082", row.value.text())
    }

    /** The text note "0x00" and the binary note of byte 0x00 both read "0x00": only the label tells the two rows apart. */
    @Test
    fun aTextNoteThatLooksLikeHexIsLabelledDifferentlyFromABinaryNote() {
        val text = noteRows(payment(note = "0x00".toByteArray(Charsets.UTF_8)))
        val binary = noteRows(payment(note = byteArrayOf(0)))

        assertEquals(listOf("Note (Text)" to "0x00"), text)
        assertEquals(listOf("Note (Hex)" to "0x00"), binary)
    }

    private fun noteRows(txn: AlgoTxn): List<Pair<String, String>> =
        reviewOf(txn).sections.flatMap { it.rows }.filter { it.label.startsWith("Note") }.map { it.label to it.value.text() }

    @Test
    fun anOptInIsTitledAsOneAndShowsNoReceiver() {
        val review = reviewOf(optIn())
        assertEquals("Opt In to Asset", review.title)
        assertTrue(review.warnings.none { it.level == Danger.BLOCK })
        assertTrue("Receiver" !in review.labels())
    }

    /** A close-to payment empties the account, so its DANGER names a check the owner ticks before the review can be signed. */
    @Test
    fun aCloseToPaymentIsADangerThatNeedsItsTick() {
        val warning = reviewOf(payment(closeTo = ByteArray(32) { 5 })).warnings.single { it.code == "algorand.close-to" }
        assertEquals(Danger.DANGER, warning.level)
        assertNotNull(warning.acknowledge)
    }

    /** The top line of a payment that closes the account says where the rest of the balance goes; a plain payment keeps its own line. */
    @Test
    fun aCloseToPaymentSummarySaysWhereTheRestGoes() {
        val closeTo = ByteArray(32) { 5 }

        val summary = reviewOf(payment(closeTo = closeTo)).summary.text()

        assertEquals(
            "Sends 1.5 ALGO to ${AlgoAddress.encode(receiver)}. The rest goes to ${AlgoAddress.encode(closeTo)}, and the account is removed.",
            summary,
        )
        assertEquals("Send 1.5 ALGO from ${AlgoAddress.encode(sender)} to ${AlgoAddress.encode(receiver)}?", reviewOf(payment()).summary.text())
    }

    /** The origin the wallet names is its claim: it shows under its label with the note that Lensly cannot verify it, and the review covers it. */
    @Test
    fun anOriginIsShownAsAClaimThatLenslyCannotVerify() {
        val review = reviewOf(payment(), origin = "Lumio")
        val row = review.sections.flatMap { it.rows }.single { it.label == "Claimed by Request (Not Verified)" }
        assertEquals("Lumio", row.value.text())
        assertEquals(listOf("Named by the wallet. Lensly cannot verify it."), row.notes)
        assertTrue(review.unaccounted().isEmpty(), "the origin row accounts for the origin field")
    }

    /** A claimed origin with a letter outside basic Latin can look like another origin: its row carries that note after the origin note (#2942). */
    @Test
    fun anOriginOutsideBasicLatinHasTheBasicLatinNote() {
        val row = reviewOf(payment(), origin = "\u0430pple.com").sections.flatMap { it.rows }.single { it.label == "Claimed by Request (Not Verified)" }

        assertEquals(listOf("Named by the wallet. Lensly cannot verify it.", "Has letters or marks outside basic Latin. Other text can look the same."), row.notes)
    }

    @Test
    fun aRequestWithNoOriginHasNoOriginRow() {
        assertTrue("Claimed by Request (Not Verified)" !in reviewOf(payment()).labels())
    }

    private fun feeWarnings(review: Review) = review.warnings.filter { it.code == "algorand.high-fee" }

    /** The minimum fee of 1,000 microAlgos is an ordinary fee: no fee warning. */
    @Test
    fun anOrdinaryFeeHasNoFeeWarning() {
        assertEquals(emptyList(), feeWarnings(reviewOf(payment(fee = 1_000UL))))
    }

    /** Lensly warns above 0.1 ALGO, so a fee of exactly 100,000 microAlgos has no fee warning. */
    @Test
    fun aFeeOfExactlyATenthOfAnAlgoHasNoFeeWarning() {
        assertEquals(emptyList(), feeWarnings(reviewOf(payment(fee = 100_000UL))))
    }

    /** One microAlgo above 0.1 ALGO is a DANGER on the fee, and the review is approved only with its tick. */
    @Test
    fun aFeeJustAboveATenthOfAnAlgoIsADangerThatNeedsItsTick() {
        val review = reviewOf(payment(fee = 100_001UL))
        val warning = feeWarnings(review).single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("High fee: this transaction pays 0.100001 ALGO to the network. Lensly warns above 0.1 ALGO.", warning.message)
        assertEquals("I understand the fee is 0.100001 ALGO.", warning.acknowledge)
        val feeRow = review.sections.flatMap { it.rows }.single { it.label == "Fee" }
        assertEquals("0.100001 ALGO", feeRow.value.text())
        assertEquals(feeRow.field, warning.field)

        assertNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)), "no approval without the fee tick")
        assertNotNull(Approval.of(review, setOf("I understand the fee is 0.100001 ALGO."), "wallet", 0, ByteArray(0)))
    }

    /** A fee of 5,000 ALGO names the fee as the Fee row prints it, in the warning and in its tick. */
    @Test
    fun aLargeFeeIsADangerThatNamesTheFee() {
        val warning = feeWarnings(reviewOf(payment(fee = 5_000_000_000UL))).single()
        assertEquals(Danger.DANGER, warning.level)
        assertEquals("High fee: this transaction pays 5000.000000 ALGO to the network. Lensly warns above 0.1 ALGO.", warning.message)
        assertEquals("I understand the fee is 5000.000000 ALGO.", warning.acknowledge)
    }

    /** The fee warning shows on an asset transfer, an opt-in and a close-to payment alike; the close-to DANGER keeps its own tick. */
    @Test
    fun theFeeWarningDoesNotDependOnTheTransactionType() {
        for (txn in listOf(assetTransfer(fee = 100_001UL), optIn(fee = 100_001UL), payment(closeTo = ByteArray(32) { 5 }, fee = 100_001UL))) {
            val warning = feeWarnings(reviewOf(txn)).single()
            assertEquals(Danger.DANGER, warning.level, txn.toString())
            assertEquals("I understand the fee is 0.100001 ALGO.", warning.acknowledge)
        }
        val closeTo = reviewOf(payment(closeTo = ByteArray(32) { 5 }, fee = 100_001UL))
        assertEquals(
            listOf("I understand this sends the remaining balance to the close-to address.", "I understand the fee is 0.100001 ALGO."),
            closeTo.warnings.mapNotNull { it.acknowledge },
        )
    }

    /** The chain ID is the first 32 characters of the URL-safe base64 genesis hash: `+` and `/` in standard base64 become `-` and `_`. */
    @Test
    fun theChainIdIsTheUrlSafeBase64OfTheGenesisHash() {
        assertEquals(algorandMainnet, algorandChainId(AlgorandNetwork.MAINNET.genesisHash))
        assertEquals(algorandTestnet, algorandChainId(AlgorandNetwork.TESTNET.genesisHash))
        val chain = algorandChainId(ByteArray(32) { 0xFB.toByte() })
        assertTrue(chain.caip2.startsWith("algorand:-_v7"), chain.caip2)
        assertTrue(Regex("algorand:[-_a-zA-Z0-9]{1,32}").matches(chain.caip2), chain.caip2)
    }

    /** A lease whose base64 starts "K7f2Qm9x", the start the approved frame lensly-algo draws. */
    private val lease = byteArrayOf(0x2b, 0xb7.toByte(), 0xf6.toByte(), 0x42, 0x6f, 0x71) + ByteArray(26) { 0x11 }

    /** The cancel Lumio builds (#2797): 0 ALGO from the account to itself, with the send's lease and rounds. */
    private fun cancel(fee: ULong = 10_000UL) =
        payment(lease = lease, receiver = sender, amount = 0UL, fee = fee, firstValid = 47_811_340UL, lastValid = 47_812_340UL)

    private fun Review.codes(): List<String> = warnings.map { it.code }

    /** A cancel shows the banner, the facts and the one warning the approved frame lensly-algo draws, and every field it decodes (#2798). */
    @Test
    fun aCancelShowsTheDrawnBannerFactsAndOneWarning() {
        val review = reviewOf(cancel())

        val warning = review.warnings.single()
        assertEquals(Danger.CAUTION, warning.level)
        assertEquals("algorand.cancel", warning.code)
        assertNull(warning.acknowledge, "a caution has no tick")
        assertEquals(
            "This uses a lease and sends 0 ALGO to this same account. A pending transaction from the same sender with the same lease can no longer " +
                "confirm if this one confirms first. Once this one confirms, no other transaction from the same sender with this lease can confirm until round " +
                "47,812,340.",
            warning.message,
        )
        assertEquals(
            listOf("Fee" to "0.010000 ALGO", "Valid Rounds" to "47,811,340 – 47,812,340", "Lease" to "K7f2 Qm9x …"),
            review.facts.map { it.label to it.value.text() },
        )
        assertEquals("Send 0 ALGO from ${AlgoAddress.encode(sender)} to ${AlgoAddress.encode(sender)}?", review.summary.text())
        assertEquals(listOf("Sender", "Receiver", "Amount", "Fee", "Valid from Round", "Valid until Round", "Lease"), review.labels())
        assertTrue(review.unaccounted().isEmpty(), "every decoded field is shown or excluded")
        assertNotNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)), "a cancel needs no tick")
    }

    /**
     * A shape near a cancel is reviewed as an ordinary leased transaction, with no cancel caution and no facts: an amount above 0, another recipient
     * (a replacement in the same lease), a close-to, a group, a note, and an asset transfer of 0 to the account itself. On a window longer than
     * 1,000 rounds each keeps the lease caution (#2798).
     */
    @Test
    fun aShapeNearACancelKeepsTheLeaseCaution() {
        val long = 1_101UL
        val near = mapOf(
            "1 microAlgo" to payment(lease = lease, receiver = sender, amount = 1UL, lastValid = long),
            "another recipient" to payment(lease = lease, amount = 0UL, lastValid = long),
            "a replacement" to payment(lease = lease, lastValid = long),
            "a close-to" to payment(lease = lease, receiver = sender, amount = 0UL, closeTo = ByteArray(32) { 5 }, lastValid = long),
            "a group" to payment(lease = lease, receiver = sender, amount = 0UL, group = ByteArray(32) { 2 }, lastValid = long),
            "a note" to payment(lease = lease, receiver = sender, amount = 0UL, note = byteArrayOf(1), lastValid = long),
            "an asset transfer" to assetTransfer(amount = 0UL, receiver = sender, lease = lease, lastValid = long),
        )
        for ((name, txn) in near) {
            val review = reviewOf(txn)
            assertTrue("algorand.lease" in review.codes(), name)
            assertTrue("algorand.cancel" !in review.codes(), name)
            assertEquals(emptyList(), review.facts, name)
        }
    }

    /**
     * Decision (2026-12-10, #2798): the lease caution shows only when the valid window, lastValid - firstValid, is longer than 1,000 rounds. Lumio
     * gives every send a window of exactly 1,000 rounds, so an ordinary leased send shows none; 1,001 rounds shows it, in the same words. The Lease
     * row is shown either way.
     */
    @Test
    fun theLeaseCautionShowsOnlyOnAWindowLongerThan1000Rounds() {
        val first = 47_811_340UL
        val windows = listOf(0UL to false, 999UL to false, 1_000UL to false, 1_001UL to true, 1_002UL to true, 100_000UL to true)
        for ((window, shown) in windows) {
            val txns = mapOf(
                "payment" to payment(lease = lease, firstValid = first, lastValid = first + window),
                "replacement" to payment(lease = lease, receiver = ByteArray(32) { 4 }, amount = 7UL, firstValid = first, lastValid = first + window),
                "asset transfer" to assetTransfer(lease = lease, firstValid = first, lastValid = first + window),
            )
            for ((name, txn) in txns) {
                val review = reviewOf(txn)
                assertEquals(shown, "algorand.lease" in review.codes(), "$name, window $window")
                assertTrue("Lease" in review.labels(), "$name, window $window")
            }
        }
        assertEquals(
            "This transaction carries a lease: once it confirms, another transaction from the same sender with the same lease cannot be confirmed " +
                "until round 47812341.",
            reviewOf(payment(lease = lease, firstValid = first, lastValid = first + 1_001UL)).warnings.single().message,
        )
    }

    /**
     * The protocol holds a lease for its sender only, so a transaction from another sender with the same lease can confirm (#3683). A lease is
     * held only once a transaction that carries it confirms, and the caution is shown before this one is signed or sent. Every sentence of the
     * lease and cancel cautions that says what a lease lets confirm names the same sender and holds only once a transaction confirms, so it is
     * true in every case it shows. The sentences are found by the words "lease" and "confirm", and their count is pinned, so a reworded one
     * cannot drop out of the check.
     */
    @Test
    fun everyLeaseSentenceNamesTheSameSenderAndHoldsOnlyOnceATransactionConfirms() {
        val cautions = mapOf(
            "lease" to (reviewOf(payment(lease = lease, firstValid = 47_811_340UL, lastValid = 47_812_341UL)).warnings.single { it.code == "algorand.lease" } to 1),
            "cancel" to (reviewOf(cancel()).warnings.single { it.code == "algorand.cancel" } to 2),
        )
        for ((name, expected) in cautions) {
            val (caution, count) = expected
            val blocking = caution.message.split(". ").filter { "lease" in it && "confirm" in it }
            assertEquals(count, blocking.size, "$name: $blocking")
            blocking.forEach {
                assertTrue("from the same sender" in it, "$name: $it")
                assertTrue("once it confirms" in it || "Once this one confirms" in it || "if this one confirms first" in it, "$name: $it")
            }
        }
    }

    /** A cancel on Lumio's window of 1,000 rounds keeps its cancel caution: the window rule hides only the lease caution (#2798). */
    @Test
    fun aCancelOnA1000RoundWindowKeepsItsCancelCaution() {
        assertEquals(listOf("algorand.cancel"), reviewOf(cancel()).codes())
    }

    /** A payment of 0 ALGO to the account itself without a lease takes no slot: it is no cancel, and it has no lease caution. */
    @Test
    fun aSelfPaymentWithoutALeaseIsNotACancel() {
        val review = reviewOf(payment(receiver = sender, amount = 0UL))

        assertEquals(emptyList(), review.codes())
        assertEquals(emptyList(), review.facts)
    }

    /**
     * The cancel shape needs the signing account as the sender and no rekey (#3289). The check refuses both shapes before a review is built, so these
     * reviews are built directly: neither shows the cancel caution or its facts, should a refusal before it ever be weakened.
     */
    @Test
    fun aCancelShapeFromAnotherSenderIsNotACancel() {
        val other = ByteArray(32) { 3 }
        val review = reviewOf(cancel().copy(receiver = other), signer = other)

        assertTrue("algorand.cancel" !in review.codes())
        assertEquals(emptyList(), review.facts)
    }

    @Test
    fun aCancelShapeThatRekeysIsNotACancel() {
        val review = reviewOf(cancel().copy(rekeyTo = ByteArray(32) { 6 }))

        assertTrue("algorand.cancel" !in review.codes())
        assertEquals(emptyList(), review.facts)
    }

    /** A cancel with a fee above 0.1 ALGO keeps the fee DANGER and its tick before the cancel caution. */
    @Test
    fun aCancelWithAHighFeeKeepsTheFeeDanger() {
        val review = reviewOf(cancel(fee = 100_001UL))

        assertEquals(listOf("algorand.high-fee", "algorand.cancel"), review.codes())
        assertNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)), "no approval without the fee tick")
    }
}
