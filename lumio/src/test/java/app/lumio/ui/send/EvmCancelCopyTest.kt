package app.lumio.ui.send

import app.lensly.ui.components.groupAddress
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.evm.EvmChain
import app.lumio.evm.PreparedSend
import app.lumio.evmCancelCopyOf
import java.math.BigInteger
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import org.junit.Test

/**
 * The words of the EVM cancel, word for word as the approved frames cancel-eth, cancel-usdc, cancel-qr and csent-eth write them, with the frames' sample
 * data: 4.85 ETH (25,000 USDC) to 0x9f8F … 79A2, nonce 41, the send's max fee 2.4 gwei and the cancel's 14 gwei, from PulsarNova #5.
 */
class EvmCancelCopyTest {
    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    private val me = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val friend = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"

    private fun send(asset: TxAsset, amount: BigInteger): SendAttempt = SendAttempt(
        index = 0,
        kind = AttemptKind.SEND,
        txid = "0x" + "9".repeat(64),
        plannedFee = BigInteger.valueOf(21_000L * 2_400_000_000L),
        sentAtMs = 0L,
        status = AttemptStatus.PENDING,
        chain = "EVM:1",
        slot = AttemptSlot.Evm(41),
        amount = amount,
        asset = asset,
        recipient = friend,
        feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(1_000_000_000L), BigInteger.valueOf(21_000), legacy = false),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        sendId = "send",
    )

    private fun cancel(cap: Long = 14_000_000_000L): PreparedSend = PreparedSend(
        ethereum, 4, me, me, BigInteger.ZERO, 41, BigInteger.valueOf(21_000), BigInteger.valueOf(cap), BigInteger.valueOf(1_000_000_000L), BigInteger.TEN.pow(18),
        sendId = "send",
    )

    private val eth = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18)
    private val usdc = TxAsset(contract = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", symbol = "USDC", name = "USD Coin", decimals = 6)

    private fun copyOf(asset: TxAsset = eth, amount: BigInteger = BigInteger("4850000000000000000"), cap: Long = 14_000_000_000L) =
        evmCancelCopyOf(cancel(cap), send(asset, amount), "PulsarNova", "PulsarNova #5", null)

    /** [text] without the Unicode isolates that keep a name's direction, which the frames do not draw. */
    private fun plain(text: String): String = text.filterNot { it == '\u2068' || it == '\u2069' }

    @Test
    fun theReviewSaysWhatTheFrameSays() {
        val copy = copyOf()
        assertEquals("Cancel Your 4.85 ETH Send?", copy.heading)
        assertEquals("Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.", copy.intro)
        assertEquals("YOUR SEND · ATTEMPT 1 · PENDING", copy.eyebrow.uppercase())
        assertEquals("Max fee 0.0000504 ETH · 2.4 gwei", copy.sendFee)
        assertEquals("To 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 · Not in address book", copy.sendTo)
        assertEquals("0 ETH", copy.cancelValue)
        assertEquals("To PulsarNova #5 (${groupAddress(me)}), your own address", plain(copy.cancelTo))
        assertEquals("Nonce 41", copy.nonceValue)
        assertEquals("0.000294 ETH", copy.cancelFee)
        assertEquals("At most · 14 gwei, above your send's 2.4 gwei", copy.feeDetail)
        assertEquals("Ethereum", copy.network)
        assertEquals("Your 4.85 ETH stays in PulsarNova (${groupAddress(me)}). You pay only the cancel's fee, at most 0.000294 ETH.", plain(copy.cancelWins))
        assertEquals("The cancel is refused and costs nothing. The 4.85 ETH reaches 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2.", copy.sendWins)
    }

    /** 14:02 today on this machine's clock, as the frames presign-cancel and presign-low write the time Lensly signed the cancel. */
    private val signedAt = ZonedDateTime.of(2026, 12, 7, 14, 2, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun presignedCopy(blocksTake: Long) =
        evmCancelCopyOf(cancel(), send(eth, BigInteger("4850000000000000000")), "PulsarNova", "PulsarNova #5", null, signedAt, BigInteger.valueOf(blocksTake))

    @Test
    fun theStoredCancelsReviewSaysWhatFramePresignCancelSays() {
        val copy = presignedCopy(blocksTake = 14_000_000_000L)
        assertEquals("Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the two can confirm.", copy.intro)
        assertEquals("0.000294 ETH", copy.cancelFee)
        assertEquals("Set at 14:02, when Lensly signed it", copy.feeDetail)
        assertEquals("Lensly signed this cancel with your send at 14:02. Lumio sends it the moment you tap.", copy.next)
        assertEquals("Cancel This Send", copy.primary)
        assertEquals(false, copy.low)
    }

    @Test
    fun aStoredCancelWhoseFeeIsLowSaysWhatFramePresignLowSays() {
        val copy = presignedCopy(blocksTake = 16_000_000_000L)
        assertEquals(true, copy.low)
        assertEquals("This Cancel's Fee Is Low Now", EvmCancelCopy.LOW_TITLE)
        assertEquals(
            "Fees rose since 14:02. Blocks take about 16 gwei now, above this cancel's 14 gwei, so it can wait too. A new cancel signed on Lensly can pay more.",
            copy.lowBody,
        )
        assertEquals("Set at 14:02, when Lensly signed it", copy.feeDetail)
        assertEquals("Lensly signs a new cancel at today's fee.", copy.next)
        assertEquals("Sign a New Cancel on Lensly", copy.primary)
        assertEquals("Send the Signed Cancel Now", EvmCancelCopy.SEND_SIGNED)
    }

    @Test
    fun aCancelLenslySignsNowKeepsItsWords() {
        val copy = copyOf()
        assertEquals("Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply.", copy.next)
        assertEquals("Cancel This Send", copy.primary)
        assertEquals(false, copy.low)
    }

    @Test
    fun aTokenSendsReviewSaysNoTokenMoves() {
        val copy = copyOf(asset = usdc, amount = BigInteger.valueOf(25_000_000_000L))
        assertEquals("Cancel Your 25,000 USDC Send?", copy.heading)
        assertEquals("To PulsarNova #5 (${groupAddress(me)}), your own address. No USDC moves.", plain(copy.cancelTo))
        assertEquals("Your 25,000 USDC stays in PulsarNova (${groupAddress(me)}). You pay only the cancel's fee, at most 0.000294 ETH.", plain(copy.cancelWins))
    }

    @Test
    fun theCodeAndTheSentPageSayWhatTheFramesSay() {
        val copy = copyOf()
        // The account is named PulsarNova on Lumio, and the line names it by no name: a rename on Lensly after the pairing makes the name stale (#3277).
        // It names it by its address, which Lensly's review shows in its To row and no rename changes: the first and last two groups, kept unbroken.
        assertEquals("Lensly shows: send 0 ETH back to this account (0x9858\u00A0EfFD\u00A0… EcaE\u00A0da94), nonce 41, max fee 0.000294 ETH.", plain(copy.lenslyShows))
        assertEquals("If it confirms first, your 4.85 ETH send to 0x9f8F 72aA 9304 c8B5 93d5 55F1 2eF6 589c C3A5 79A2 can no longer confirm.", copy.sentSummary)
        assertEquals("4.85 ETH Stays With You", copy.staysTitle)
    }

    /** A fee the sheet sets at or below the send's no longer reads as above it: the line keeps only what is true. */
    @Test
    fun aFeeThatIsNotAboveTheSendsDoesNotSayItIs() {
        assertEquals("At most · 2.4 gwei", copyOf(cap = 2_400_000_000L).feeDetail)
        assertEquals("At most · 1 gwei", copyOf(cap = 1_000_000_000L).feeDetail)
        val notHigher = "Lumio sends 0 ETH to your own address with your send's nonce, 41. Only one of the two can confirm."
        assertEquals(notHigher, copyOf(cap = 2_400_000_000L).intro)
        assertEquals(notHigher, copyOf(cap = 1_000_000_000L).intro)
    }
}
