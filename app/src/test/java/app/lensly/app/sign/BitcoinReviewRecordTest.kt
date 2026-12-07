package app.lensly.app.sign

import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.UNVERIFIED_CHECK
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.core.model.checkLabels
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.BitcoinAccountRecord
import app.lensly.app.BitcoinReviewed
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
import kotlin.test.assertNull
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
        val record = BitcoinAccountRecord(BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0, account.receiveAddress(0))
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
     * An output whose script pushes a P2WPKH program with OP_PUSHDATA1 is not the script of the address that program would name, so the
     * review shows its bytes in a Script row, names it as a script with no address, and the record keeps no address for it.
     */
    @Test
    fun aScriptThatItsAddressDoesNotEncodeBackToIsShownAndRecordedAsAScript() {
        val script = "004c14751e76e8199196d454941c45d1b3a323f1433bd6"
        val change = BtcFixtures.paying(account, paid = 30_000L, change = 60_000L)[1]
        val ready = reviewed(listOf(TxOut(Satoshi(30_000L), ByteVector.fromHex(script)), change))
        val rows = ready.review.sections.single { it.heading == "Outputs" }.rows

        assertEquals(listOf(script), rows.filter { it.label == "Script" }.map { it.value.text() })
        assertEquals(listOf("bitcoin.output.1.address"), rows.filter { it.label == "Address" }.map { it.field?.value })
        assertEquals("Send 0.0003 BTC to a script with no address", ready.review.summary.text())
        val entry = AppReviewEntry("wallet", ReviewOutcome.REFUSED, request, ready, acknowledged = emptyList(), refusal = "No")
        assertNull(bitcoinReviewRecordOf(entry, atMs = 1L).bitcoin?.outputs?.first()?.address)
    }
}
