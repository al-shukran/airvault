package app.lumio.send.algorand

import app.lumio.chains.ChainHoldings
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.AsaHolding
import app.lumio.data.provider.AsaInfo
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import java.math.BigInteger
import java.text.Bidi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An asset's creator chooses its unit name: the opt-in and send review headings show it as plain text, so it cannot reorder them (#3090). */
class AlgorandReviewHeadingTest {
    private val assetId = 123UL

    // A right-to-left override (RLO) after the unit name would show the rest of the heading backwards. It is 3 UTF-8 bytes, so it fits in 8.
    private val spoof = AsaInfo(decimals = 6, unitName = "USD\u202E", name = "")
    private val signer = ByteArray(32) { 9 }
    private val recipient = ByteArray(32) { 8 }
    private val funds = AlgorandFunds(
        balance = BigInteger.valueOf(10_000_000L),
        params = AlgorandSuggestedParams(
            genesisId = "testnet-v1.0",
            genesisHash = ByteArray(32) { 1 },
            lastRound = 50_000_000L,
            feePerByte = 0L,
            minFee = 1_000L,
        ),
    )

    @Test
    fun aUnitNameCannotReorderTheOptInHeading() {
        val asset = AlgorandAssets.asset(assetId, spoof)
        val plan = AlgorandAssets.plan(asset, ALGORAND_TESTNET, funds, 1L, 0, signer, signer, BigInteger.ZERO, recipientOptedIn = false)

        val heading = algorandReviewHeading(plan, asset, "Main", null).text

        assertEquals("Opt In to USD (ASA 123)?", heading)
        assertEquals(0, Bidi(heading, Bidi.DIRECTION_LEFT_TO_RIGHT).getLevelAt(heading.indexOf("ASA")))
    }

    @Test
    fun aUnitNameCannotReorderTheSendHeading() {
        val asset = AlgorandAssets.choices(listOf(AsaHolding(assetId, BigInteger("3000000"), frozen = false)), mapOf(assetId to spoof)).last()
        val plan = AlgorandAssets.plan(asset, ALGORAND_TESTNET, funds, 1L, 0, signer, recipient, BigInteger("2500000"), recipientOptedIn = true)

        val heading = algorandReviewHeading(plan, asset, "Main", null).text

        assertTrue(heading, heading.startsWith("Send 2.5 USD from \u2068Main\u2069 to "))
        assertEquals(0, Bidi(heading, Bidi.DIRECTION_LEFT_TO_RIGHT).getLevelAt(heading.indexOf("from")))
    }

    /** Without the name Lensly shows for the sending account, the heading Lensly is said to show names no account (#3159, #3155). */
    @Test
    fun aSendHeadingWithoutLenslysNameNamesNoAccount() {
        val asset = AlgorandAssets.native
        val plan = AlgorandAssets.plan(asset, ALGORAND_TESTNET, funds, 1L, 0, signer, recipient, BigInteger("2500000"), recipientOptedIn = true)

        val heading = algorandReviewHeading(plan, asset, null, null).text

        assertTrue(heading, heading.startsWith("Send 2.5 ALGO to "))
        assertTrue(heading, " from " !in heading && "Account" !in heading)
    }

    @Test
    fun aUnitNameWithNothingVisibleIsNamedByItsIdAndAHoldingIsPlainToo() {
        assertEquals("ASA 123", AlgorandAssets.asset(assetId, AsaInfo(decimals = 0, unitName = "\u202E\u200B", name = "")).symbol)

        val rows = ChainHoldings.algorandRows(listOf(AsaHolding(assetId, BigInteger.ONE, frozen = false)), mapOf(assetId to spoof), ALGORAND_TESTNET, "Algorand Testnet")
        assertEquals("USD", rows.single().symbol)
    }
}
