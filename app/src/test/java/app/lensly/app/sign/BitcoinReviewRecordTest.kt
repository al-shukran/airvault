package app.lensly.app.sign

import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.UNVERIFIED_CHECK
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.checkLabels
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.BitcoinAccountRecord
import app.lensly.app.BitcoinReviewed
import app.lensly.app.accountKeyOf
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.sign.SAMPLE_SIGNER
import app.lensly.ui.home.feeRateText
import app.lensly.ui.sign.bitcoinReviewOf
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.TxOut
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/** A Bitcoin record keeps the check the owner ticked before a signature, and no ticks on a request that was not signed. */
class BitcoinReviewRecordTest {
    private val seed = Mnemonic.toSeed(List(23) { "abandon" } + "art")
    private val account = BtcAccount.fromSeed(seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val request = AppRequest(
        RequestHeader(bitcoinManifest.id, BITCOIN_FAMILY, RequestKind.TRANSACTION, signers = emptyList(), requestId = null),
        BtcPsbt.requestBody(BtcPsbt.UR_TYPE, ByteArray(0)),
    )

    /**
     * A segwit spend with only a witness UTXO, so its input amount is unverified. Under the warning policy the review asks the owner to tick
     * the check before it can be signed.
     */
    private fun reviewed(
        outputs: List<TxOut> = BtcFixtures.paying(account, paid = 30_000L, change = 60_000L),
        edit: (BtcReview) -> BtcReview = { it },
    ): AppPrepared.Ready {
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), outputs, withPreviousTransaction = false)
        val signer = BtcFixtures.signerOf(account, seed, InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING)
        val review = edit(signer.review(psbt))
        val record = BitcoinAccountRecord(BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0, accountKeyOf(account))
        val core = bitcoinReviewOf(review, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, SAMPLE_SIGNER.address)
        return AppPrepared.Ready(
            walletId = "wallet",
            request = request,
            review = core,
            accountIndex = 0,
            signer = SAMPLE_SIGNER,
            addressChain = BITCOIN_FAMILY,
            counterparties = review.outputs.mapNotNull { it.address },
            addressNotes = emptyMap(),
            acceptance = acceptedRequest(),
            bitcoin = bitcoinRecordFactsOf(BitcoinReviewed(record, review, SAMPLE_SIGNER, acceptedRequest()), core),
        )
    }

    @Test
    fun aSignedRecordKeepsTheUnverifiedAmountsCheckTheOwnerTicked() {
        val ready = reviewed()
        val entry = AppReviewEntry("wallet", ReviewOutcome.SIGNED, request, ready, acknowledged = ready.review.checkLabels(), refusal = null)

        assertEquals(listOf(UNVERIFIED_CHECK), bitcoinReviewRecordOf(entry, atMs = 1L).acknowledged)
    }

    @Test
    fun aRefusedRecordKeepsNoTicks() {
        val entry = AppReviewEntry(
            "wallet",
            ReviewOutcome.REFUSED,
            request,
            reviewed(),
            acknowledged = emptyList(),
            refusal = "Key does not match account",
        )

        assertEquals(emptyList(), bitcoinReviewRecordOf(entry, atMs = 1L).acknowledged)
    }

    @Test
    fun aRecordKeepsTheFirstReceiveAddressOfTheAccountSoActivityCanNameTheChange() {
        val entry = AppReviewEntry("wallet", ReviewOutcome.REFUSED, request, reviewed(), acknowledged = emptyList(), refusal = "No")

        assertEquals(account.receiveAddress(0), bitcoinReviewRecordOf(entry, atMs = 1L).bitcoin?.accountAddress)
    }

    /**
     * The record keeps the fee rate as the whole tenths the review computed, and the history prints the review's own Fee Rate text: for an
     * ordinary rate, for a rate above 2^53 tenths inside the money domain, and for the largest Long the island answers outside it.
     */
    @Test
    fun aLargeFeeRateIsRecordedAndShownToTheTenth() {
        val fees = listOf(
            { r: BtcReview -> r.copy(feeSats = 10_000L) },
            { r: BtcReview -> r.copy(feeSats = 2_099_999_999_999_999L, estimatedVsize = 2L) },
            { r: BtcReview -> r.copy(feeSats = Long.MAX_VALUE) },
        )
        val tenths = fees.map { fee ->
            val ready = reviewed(edit = fee)
            val shown = ready.review.facts.single { it.label == "Fee Rate" }.value.text()
            val facts = ready.bitcoin!!
            val entry = AppReviewEntry("wallet", ReviewOutcome.REFUSED, request, ready, acknowledged = emptyList(), refusal = "No")

            assertEquals(facts.feeRateTenths, bitcoinReviewRecordOf(entry, atMs = 1L).bitcoin?.feeRateTenths)
            assertEquals(shown, feeRateText(facts.feeRateTenths))
            facts.feeRateTenths!!
        }

        assertTrue(tenths[0] < 1_000L && tenths.drop(1).all { it > 1L shl 53 } && tenths[2] == Long.MAX_VALUE)
    }

    /**
     * An output with no address is recorded with the text of the review's Script row, the text the owner read: an output whose script pushes a
     * P2WPKH program with OP_PUSHDATA1, which is not the script of the address that program would name, and a data carrier. Neither keeps
     * an address.
     */
    @Test
    fun anOutputWithNoAddressIsRecordedWithTheScriptTextTheReviewShowed() {
        val script = "004c14751e76e8199196d454941c45d1b3a323f1433bd6"
        val dataCarrier = "6a0568656c6c6f"
        val change = BtcFixtures.paying(account, paid = 30_000L, change = 60_000L)[1]
        val ready = reviewed(
            listOf(TxOut(Satoshi(30_000L), ByteVector.fromHex(script)), TxOut(Satoshi(0L), ByteVector.fromHex(dataCarrier)), change),
        )
        val rows = ready.review.sections.single { it.heading == "Outputs" }.rows
        val shown = rows.filter { it.label == "Script" }.map { it.value.text() }
        assertEquals(listOf(script, "OP_RETURN 68656c6c6f (hello)"), shown)
        val entry = AppReviewEntry("wallet", ReviewOutcome.REFUSED, request, ready, acknowledged = emptyList(), refusal = "No")

        val outputs = bitcoinReviewRecordOf(entry, atMs = 1L).bitcoin?.outputs.orEmpty()

        assertEquals(shown, outputs.take(2).map { it.script })
        assertEquals(listOf(null, null), outputs.take(2).map { it.address })
    }

    /**
     * Each output with an address is recorded with the text of the review's Address row and no script. The row's text is what the record
     * keeps: a review whose Address row shows another address than the output's is recorded with the row's address. Since #2074 the review
     * derives that row from the signed script, so the record follows the signed bytes.
     */
    @Test
    fun aRecordOutputKeepsTheAddressTheReviewShowedForItsSignedScript() {
        val ready = reviewed()
        val rows = ready.review.sections.single { it.heading == "Outputs" }.rows
        val entry = AppReviewEntry("wallet", ReviewOutcome.REFUSED, request, ready, acknowledged = emptyList(), refusal = "No")
        val outputs = bitcoinReviewRecordOf(entry, atMs = 1L).bitcoin?.outputs.orEmpty()

        assertEquals(rows.filter { it.label == "Address" }.map { it.value.text() }, outputs.map { it.address })
        assertEquals(listOf(null, null), outputs.map { it.script })

        val other = account.receiveAddress(7)
        val shownOther = ready.review.copy(
            sections = ready.review.sections.map { section ->
                section.copy(
                    rows = section.rows.map { row ->
                        if (row.field?.value == "bitcoin.output.0.address") row.copy(value = DisplayValue.Address(BITCOIN_FAMILY, other)) else row
                    },
                )
            },
        )
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L), withPreviousTransaction = false)
        val review = BtcFixtures.signerOf(account, seed, InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING).review(psbt)
        val record = BitcoinAccountRecord(BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0, accountKeyOf(account))

        val facts = bitcoinRecordFactsOf(BitcoinReviewed(record, review, SAMPLE_SIGNER, acceptedRequest()), shownOther)

        assertEquals(other, facts.outputs[0].address)
    }

    /**
     * The Amount of a record that keeps every output is the sum of the outputs that are not change, as before. A record that leaves outputs out
     * shows no sum, since it would be short: it says how many outputs it does not show. That covers a first output whose script text is over
     * [MAX_RECORD_OUTPUT_TEXT_BYTES], which leaves every output out, so the Amount does not read 0.00000000 BTC.
     */
    @Test
    fun theAmountIsIncompleteWheneverAnOutputIsNotKept() {
        val (paid, change) = BtcFixtures.paying(account, paid = 30_000L, change = 60_000L)
        // OP_RETURN with an OP_PUSHDATA2 of 17,000 bytes: its Script row text is over the record's 32 KiB of output text.
        val large = TxOut(Satoshi(0L), ByteVector.fromHex("6a4d" + "6842" + "00".repeat(17_000)))
        fun recordOf(outputs: List<TxOut>): ReviewRecord =
            bitcoinReviewRecordOf(AppReviewEntry("wallet", ReviewOutcome.REFUSED, request, reviewed(outputs), emptyList(), refusal = "No"), 1L)

        val complete = recordOf(listOf(paid, change))
        val twoLeftOut = recordOf(listOf(paid, large, change))
        val noneKept = recordOf(listOf(large, paid, change))

        assertEquals("0.00030000 BTC", complete.amount)
        assertEquals(0, complete.bitcoin?.outputsNotKept)
        assertEquals(listOf(1, 2), listOf(twoLeftOut.bitcoin?.outputs?.size, twoLeftOut.bitcoin?.outputsNotKept))
        assertEquals("Incomplete: 2 outputs not kept", twoLeftOut.amount)
        assertEquals(listOf(0, 3), listOf(noneKept.bitcoin?.outputs?.size, noneKept.bitcoin?.outputsNotKept))
        assertEquals("Incomplete: 3 outputs not kept", noneKept.amount)
    }
}
