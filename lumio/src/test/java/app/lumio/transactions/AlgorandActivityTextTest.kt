package app.lumio.transactions

import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.tx.ALGO_ASSET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of an Algorand activity row (#2802): Opted In, Not Sent, Other Transaction and Contract Call, as the approved frames write them. */
class AlgorandActivityTextTest {
    private val zone = ZoneId.of("UTC")
    private val at = Instant.parse("2026-12-07T12:02:00Z").toEpochMilli()
    private val usdc = TxAsset(contract = "31566704", symbol = "USDC", name = "USDC", decimals = 6)

    private fun tx(
        direction: TxDirection,
        amount: String,
        asset: TxAsset = ALGO_ASSET,
        status: TxStatus = TxStatus.CONFIRMED,
        fee: Long? = 1000L,
        party: String? = "IJBEEQSC",
        txType: String? = null,
    ) = LumioTx(
        id = "algo-1", network = ALGORAND_MAINNET, account = "ME", hash = "H", timestampMs = at, asset = asset, amount = BigInteger(amount),
        direction = direction, fee = fee?.let { BigInteger.valueOf(it) }, counterparty = party, status = status, confirmations = 1L, inputData = null,
        memo = null, txType = txType,
    )

    private fun line(tx: LumioTx, party: String? = "Lena Park", usd: Double? = null) = ActivityText.line(tx, chain = "Algorand", usd = usd, party = party, zone = zone)

    @Test
    fun anOptInIsOptedInToItsAssetForItsFeeOnly() {
        val line = line(tx(TxDirection.SELF, "0", asset = usdc, party = null), party = null)
        assertEquals("Opted In", line.title)
        assertEquals("USDC · Algorand · 12:02", line.detail)
        assertEquals("Fee only", line.amount)
    }

    @Test
    fun aRowThatMovedNothingHasNoDollarValueEvenWhenItsAssetIsPriced() {
        // A priced asset's opt-in reads "Fee only" with no "$0.00" under it, as the approved a-rows frame draws it (#3348 review).
        assertNull(line(tx(TxDirection.SELF, "0", asset = usdc, party = null), party = null, usd = 0.0).usd)
        assertNull(line(tx(TxDirection.OUT, "0", asset = usdc), usd = 0.0).usd)
    }

    @Test
    fun anOptInThatWasNotSentPaidNoFeeSoItIsNotFeeOnly() {
        // Its page says it paid no fee: the row does not say "Fee only" (#3354 review).
        val line = line(tx(TxDirection.SELF, "0", asset = usdc, status = TxStatus.FAILED, fee = null, party = null), party = null)
        assertEquals("Not Sent", line.title)
        assertEquals("0 USDC", line.amount)
    }

    @Test
    fun aSendThatNeverConfirmedIsNotSentWithNoSignAndNoValue() {
        val line = line(tx(TxDirection.OUT, "250000000", status = TxStatus.FAILED, fee = null), usd = 46.25)
        assertEquals("Not Sent", line.title)
        assertEquals("To Lena Park · Algorand · 12:02", line.detail)
        assertEquals("250 ALGO", line.amount)
        assertNull(line.usd)
        assertTrue(line.notSent)
    }

    @Test
    fun anApplicationCallIsAContractCallAndAKeyRegistrationAnOtherTransaction() {
        assertEquals("Contract Call", line(tx(TxDirection.OUT, "0", party = null, txType = "appl"), party = null).title)
        val other = line(tx(TxDirection.OUT, "0", party = null, txType = "keyreg"), party = null)
        assertEquals("Other Transaction", other.title)
        assertEquals("Algorand · 12:02", other.detail)
    }

    @Test
    fun aReceivedUnnamedAssetIsInItsIdWithAPlus() {
        val line = line(tx(TxDirection.IN, "5000", asset = TxAsset("2200000001", "ASA 2200000001", "ASA 2200000001", 0), fee = null), party = null)
        assertEquals("Received", line.title)
        assertEquals("+5,000 ASA 2200000001", line.amount)
    }
}
