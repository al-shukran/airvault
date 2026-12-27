package app.lumio.send

import app.lensly.core.btc.BtcNetwork
import app.lensly.core.qr.QrDecodeLimits
import app.lumio.btc.BtcSendInput
import app.lumio.btc.DUST_SATS
import app.lumio.evm.EvmChain
import app.lumio.evm.SendInput
import java.math.BigDecimal
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.crypto.Keys

/**
 * [EvmPaymentCode] and [BtcPaymentCode] on seeded random codes. A code written from drawn values reads back as those values. Any other text,
 * up to the longest that the QR Decode Sandbox returns, is read or refused with an IllegalArgumentException that has words for the scan, never
 * another exception, and what is read is an address the send form takes and an amount within its limits. A failure names its seed.
 */
class PaymentCodePropertyTest {
    private val sepolia = EvmChain(11155111L, "Sepolia", "ETH", 18, testnet = true, explorerUrl = null)
    private val holesky = EvmChain(17000L, "Holesky", "ETH", 18, testnet = true, explorerUrl = null)

    @Test(timeout = TIMEOUT_MS)
    fun anEthereumRequestReadsBackAsItWasWritten() {
        repeat(CODES) { seed ->
            val random = Random(seed)
            val address = evmAddress(random)
            val chain = listOf(null, sepolia, holesky).random(random)
            // Up to 256 bits, the largest amount a transfer holds, and one time in ten no amount at all.
            val wei = if (random.nextInt(10) == 0) BigInteger.ZERO else BigInteger(1, random.nextBytes(1 + random.nextInt(32)))
            val code = "ethereum:$address" + (chain?.let { "@${it.chainId}" } ?: "") + "?gas=21000&value=" + spelled(random, wei)

            val read = EvmPaymentCode.read(code, sepolia, listOf(holesky))

            assertEquals(address, read.address, "seed $seed: $code")
            assertEquals(wei.takeIf { it.signum() > 0 }?.let { BigDecimal(it, 18).stripTrailingZeros().toPlainString() }, read.amount, "seed $seed: $code")
            assertEquals(chain?.chainId?.takeIf { it != sepolia.chainId }, read.chainId, "seed $seed: $code")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun anEthereumValueOverTheDigitLimitIsRefused() {
        val random = Random(SEED)
        val address = evmAddress(random)
        repeat(CODES) { index ->
            val exponent = listOf(78L, 79L, 1_000_000L, Int.MAX_VALUE.toLong(), 1L shl 40).random(random) + random.nextInt(3)
            val long = "1" + "0".repeat(78 + random.nextInt(200))
            for (value in listOf("1e$exponent", long)) {
                assertFailsWith<IllegalArgumentException>("seed $SEED, case $index: $value") { EvmPaymentCode.read("ethereum:$address?value=$value", sepolia) }
            }
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aBitcoinRequestReadsBackAsItWasWritten() {
        repeat(CODES) { seed ->
            val random = Random(seed)
            val network = BtcNetwork.entries.random(random)
            val sats = random.nextLong(DUST_SATS, ALL_SATS + 1)
            val amount = BigDecimal.valueOf(sats, 8).toPlainString()

            val read = BtcPaymentCode.read("bitcoin:${btcAddress(network)}?label=Shop&amount=$amount", network)

            assertEquals(btcAddress(network), read.address, "seed $seed")
            assertEquals(amount, read.amount, "seed $seed")
            assertNull(read.chainId, "seed $seed")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun anyTextIsReadWithinTheLimitsOrRefusedWithWords() {
        var read = 0
        repeat(TEXTS) { seed ->
            val random = Random(seed)
            val text = text(random)
            val network = BtcNetwork.entries.random(random)

            read += checked("seed $seed, Ethereum: $text", { EvmPaymentCode.read(text, sepolia, listOf(holesky)) }) {
                assertEquals(it.address, SendInput.recipient(it.address))
                assertTrue(it.chainId == null || it.chainId == holesky.chainId, "seed $seed: chain ${it.chainId}")
                it.amount?.let { amount ->
                    val wei = BigDecimal(amount).movePointRight(18).toBigIntegerExact()
                    assertTrue(wei.signum() > 0 && wei.toString().length <= 78, "seed $seed: amount $amount")
                }
            }
            read += checked("seed $seed, Bitcoin: $text", { BtcPaymentCode.read(text, network) }) {
                assertEquals(it.address, BtcSendInput.recipient(it.address, network))
                assertNull(it.chainId, "seed $seed")
                it.amount?.let { amount -> assertTrue(BtcSendInput.amountSats(amount) in DUST_SATS..ALL_SATS, "seed $seed: amount $amount") }
            }
        }
        assertTrue(read in TEXTS / 20..TEXTS, "read $read of ${2 * TEXTS}")
    }

    /** 1 when [read] gives a payment, which [check] then checks, and 0 when it refuses with words. Fails on any other exception. */
    private fun checked(inputs: String, read: () -> ScannedPayment, check: (ScannedPayment) -> Unit): Int {
        val result = runCatching(read)
        result.onSuccess(check).onFailure {
            assertIs<IllegalArgumentException>(it, "$inputs: $it")
            assertTrue(!it.message.isNullOrBlank(), "$inputs: no words")
        }
        return if (result.isSuccess) 1 else 0
    }

    /** A request or an address as it is, one with a piece put in or taken out, or pieces in any order, at times very long. */
    private fun text(random: Random): String {
        val pieces = PIECES + evmAddress(random) + BtcNetwork.entries.map(::btcAddress)
        if (random.nextInt(4) == 0) return List(random.nextInt(12)) { pieces.random(random) }.joinToString("")
        val network = BtcNetwork.entries.random(random)
        var text = listOf(
            evmAddress(random),
            "ethereum:${evmAddress(random)}@17000?value=2.5e17",
            "ethereum:${evmAddress(random)}?value=1000",
            btcAddress(network),
            "bitcoin:${btcAddress(network)}?amount=0.001",
        ).random(random)
        repeat(random.nextInt(3)) {
            val at = random.nextInt(text.length + 1)
            text = if (random.nextBoolean() && at < text.length) text.removeRange(at, at + 1) else text.substring(0, at) + pieces.random(random) + text.substring(at)
        }
        if (random.nextInt(50) == 0) text += pieces.random(random).repeat(QrDecodeLimits.MAX_TEXT_CHARS)
        return text.take(QrDecodeLimits.MAX_TEXT_CHARS)
    }

    /** [wei] as EIP-681 may write it: in digits, or with a point and an exponent. */
    private fun spelled(random: Random, wei: BigInteger): String {
        val digits = wei.toString()
        if (random.nextBoolean() || digits.length == 1) return digits
        val point = 1 + random.nextInt(digits.length - 1)
        return digits.substring(0, point) + "." + digits.substring(point) + "e" + (digits.length - point)
    }

    private fun evmAddress(random: Random): String = Keys.toChecksumAddress("0x" + List(40) { HEX.random(random) }.joinToString(""))

    private fun btcAddress(network: BtcNetwork): String =
        if (network == BtcNetwork.MAINNET) "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq" else "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"

    private companion object {
        const val SEED = 4399
        const val CODES = 500
        const val TEXTS = 5_000
        const val TIMEOUT_MS = 120_000L
        const val ALL_SATS = 2_100_000_000_000_000L
        const val HEX = "0123456789abcdef"
        val PIECES = listOf(
            "ethereum:", "ETHEREUM:", "bitcoin:", "0x", "@", "?", "&", "=", "value=", "amount=", "/", "e", "E", ".", "-", "+", " ", "%", "é",
            "0", "1", "9", "17000", "11155111", "999999999999999999999",
        )
    }
}
