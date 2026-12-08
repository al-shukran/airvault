package app.lensly.app

import app.airvault.core.model.Danger
import app.airvault.core.model.RecordRow
import app.lensly.app.sign.BitcoinRecordFacts
import app.lensly.app.sign.BitcoinRecordNotice
import app.lensly.app.sign.BitcoinRecordOutput
import app.lensly.app.sign.NoticeLevel
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.wipeVault
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val ACCOUNT = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb"
private const val RECIPIENT = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
private const val CONTRACT_ADDR = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"

private fun reviewOf(atMs: Long, outcome: ReviewOutcome = ReviewOutcome.SIGNED) = ReviewRecord(
    atMs = atMs,
    outcome = outcome,
    kind = ReviewKind.TRANSACTION,
    networkName = "Monad Testnet",
    accountIndex = 2,
    address = ACCOUNT,
    function = "transfer",
    to = RECIPIENT,
    amount = "1.5 USDC",
    tokenContract = CONTRACT_ADDR,
    fee = listOf(RecordRow("Gas Limit", "21000", isAddress = false), RecordRow("Max Fee", "0.0021 MON", isAddress = false)),
    params = listOf(RecordRow("to", RECIPIENT, isAddress = true), RecordRow("value", "1500000 (1.5 USDC)", isAddress = false)),
    origin = "https://app.example",
    refusal = null,
    dataHash = "ab".repeat(32),
)

/** Review Records on real storage, as the sign flow writes them. The vault key is a test key, and no Keystore is involved. */
class ReviewHistoryTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val words = List(23) { "abandon" } + "art"
    private lateinit var layout: VaultLayout
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore
    private lateinit var history: ReviewHistory

    @Before
    fun openVault() {
        layout = VaultLayout(tmp.root)
        session = VaultSession(layout, keys, ByteArray(32) { (it + 5).toByte() })
        store = WalletStore(session)
        history = ReviewHistory(session)
    }

    @After
    fun closeVault() {
        session.close()
    }

    private fun newWallet(name: String): String = store.create(
        name = name,
        deviceGenerated = false,
        words = words,
        passphrase = null,
        nowMs = 1L,
    )

    /** The one pool file that holds a Review Record of [walletId], as it is on disk. */
    private fun reviewFileOf(walletId: String): File =
        session.reviewFileForTesting(walletId, session.reviewNames(walletId).single())!!

    @Test
    fun aRecordIsListedWithEveryFactUnchanged() {
        val wallet = newWallet("MAIN")

        history.append(wallet, reviewOf(atMs = 1_000L))

        assertEquals(listOf(reviewOf(atMs = 1_000L)), history.list(wallet))
    }

    /** Each row keeps its kind when written and read back: a text row that reads as an address stays text, and an address row stays one. */
    @Test
    fun eachRowKeepsItsKindWhenReadBack() {
        val wallet = newWallet("MAIN")
        val rows = listOf(RecordRow("note (string)", RECIPIENT, isAddress = false), RecordRow("owner (address)", RECIPIENT, isAddress = true))
        val record = reviewOf(atMs = 1_000L).copy(fee = rows.reversed(), params = rows)

        history.append(wallet, record)

        val read = history.list(wallet).single()
        assertEquals(rows, read.params)
        assertEquals(rows.reversed(), read.fee)
    }

    @Test
    fun aRecordKeepsTheChecksTickedAndTheWarningsShown() {
        val wallet = newWallet("MAIN")
        val record = reviewOf(atMs = 1_000L).copy(
            acknowledged = listOf("I checked the contract"),
            warnings = listOf(Danger.CAUTION to "Unknown contract"),
        )

        history.append(wallet, record)

        assertEquals(listOf(record), history.list(wallet))
    }

    @Test
    fun theNewestRecordIsListedFirst() {
        val wallet = newWallet("MAIN")
        history.append(wallet, reviewOf(atMs = 2_000L))
        history.append(wallet, reviewOf(atMs = 3_000L))
        history.append(wallet, reviewOf(atMs = 1_000L))

        assertEquals(listOf(3_000L, 2_000L, 1_000L), history.list(wallet).map { it.atMs })
    }

    @Test
    fun aRefusalWithNoReviewKeepsItsReasonAndNoAccount() {
        val wallet = newWallet("MAIN")
        val refusal = ReviewRecord(
            atMs = 5L,
            outcome = ReviewOutcome.REFUSED,
            kind = ReviewKind.MESSAGE,
            networkName = null,
            accountIndex = null,
            address = null,
            function = null,
            to = null,
            amount = null,
            tokenContract = null,
            fee = emptyList(),
            params = emptyList(),
            origin = null,
            refusal = "The request does not say which address to sign with",
            dataHash = "cd".repeat(32),
        )

        history.append(wallet, refusal)

        assertEquals(listOf(refusal), history.list(wallet))
    }

    @Test
    fun aLongMessageAndUnicodeTextAreKept() {
        val wallet = newWallet("MAIN")
        val message = "Sign in · 署名 " + "x".repeat(70_000)
        val record = reviewOf(atMs = 7L).copy(params = listOf(RecordRow("message", message, isAddress = false)), function = "Sign message 署名")

        history.append(wallet, record)

        assertEquals(listOf(record), history.list(wallet))
    }

    @Test
    fun aRecordIsEncryptedAtRest() {
        val wallet = newWallet("MAIN")
        history.append(wallet, reviewOf(atMs = 1_000L))

        val raw = reviewFileOf(wallet).readBytes()

        listOf(ACCOUNT, RECIPIENT, CONTRACT_ADDR, "transfer", "Monad Testnet", "https://app.example", "1.5 USDC").forEach { secret ->
            assertFalse(raw.containsBytes(secret.toByteArray()), "$secret can be read from the record file")
        }
    }

    @Test
    fun deletingAWalletShredsItsRecordsAndLeavesTheOthers() {
        val kept = newWallet("KEPT")
        val gone = newWallet("GONE")
        history.append(kept, reviewOf(atMs = 1L))
        history.append(gone, reviewOf(atMs = 2L))

        store.delete(gone)

        assertFalse(layout.walletDir(gone).exists())
        assertTrue(history.list(gone).isEmpty())
        assertEquals(listOf(reviewOf(atMs = 1L)), history.list(kept))
    }

    @Test
    fun aRecordSlotThatSurvivesADeleteIsUnreadable() {
        val gone = newWallet("GONE")
        history.append(gone, reviewOf(atMs = 1L))
        val name = session.reviewNames(gone).single()
        val file = reviewFileOf(gone)
        val sealed = file.readBytes()

        store.delete(gone)
        assertFalse(file.readBytes().contentEquals(sealed), "The deleted slot still holds the record")
        // A copy of the slot made before the delete is put back. Its Per-Wallet Key is gone with the wallet, so it cannot be opened.
        file.writeBytes(sealed)

        assertNull(session.getReview(gone, name))
        assertTrue(history.list(gone).isEmpty())
    }

    @Test
    fun aWipeRemovesEveryRecord() {
        val wallet = newWallet("MAIN")
        history.append(wallet, reviewOf(atMs = 1L))
        val file = reviewFileOf(wallet)
        session.close()

        wipeVault(layout) {}

        assertFalse(file.exists())
        assertFalse(layout.root.exists())
    }

    @Test
    fun aDecoyVaultSeesNoRealHistoryAndTheRealVaultNoDecoyHistory() {
        val real = newWallet("REAL")
        history.append(real, reviewOf(atMs = 1L))
        val decoy = VaultSession(layout, keys, ByteArray(32) { 99 }, side = 1)
        try {
            val decoyWallet = WalletStore(decoy).create(
                name = "Everyday",
                deviceGenerated = true,
                words = words,
                passphrase = null,
                nowMs = 2L,
            )
            ReviewHistory(decoy).append(decoyWallet, reviewOf(atMs = 2L))

            assertTrue(ReviewHistory(decoy).list(real).isEmpty())
            assertTrue(decoy.reviewNames(real).isEmpty())
            assertTrue(history.list(decoyWallet).isEmpty())
            assertEquals(listOf(reviewOf(atMs = 2L)), ReviewHistory(decoy).list(decoyWallet))
            assertEquals(listOf(reviewOf(atMs = 1L)), history.list(real))
        } finally {
            decoy.close()
        }
    }

    @Test
    fun listAllPairsEveryRecordWithItsWalletNewestFirst() {
        val first = newWallet("FIRST")
        val second = newWallet("SECOND")
        history.append(first, reviewOf(atMs = 4_000L))
        history.append(second, reviewOf(atMs = 3_000L))
        history.append(first, reviewOf(atMs = 2_000L))
        history.append(second, reviewOf(atMs = 1_000L))

        assertEquals(
            listOf(4_000L to first, 3_000L to second, 2_000L to first, 1_000L to second),
            history.listAll().map { it.record.atMs to it.walletId },
        )
    }

    @Test
    fun listAllInEitherSessionHoldsOnlyItsOwnWallets() {
        val real = newWallet("REAL")
        history.append(real, reviewOf(atMs = 1L))
        val decoy = VaultSession(layout, keys, ByteArray(32) { 99 }, side = 1)
        try {
            val decoyWallet = WalletStore(decoy).create(
                name = "Everyday",
                deviceGenerated = true,
                words = words,
                passphrase = null,
                nowMs = 2L,
            )
            ReviewHistory(decoy).append(decoyWallet, reviewOf(atMs = 2L))

            assertEquals(listOf(real), history.listAll().map { it.walletId })
            assertEquals(listOf(decoyWallet), ReviewHistory(decoy).listAll().map { it.walletId })
        } finally {
            decoy.close()
        }
    }

    @Test
    fun aDamagedRecordIsLeftOutAndTheOthersAreListed() {
        val wallet = newWallet("MAIN")
        history.append(wallet, reviewOf(atMs = 1L))
        session.putReview(wallet, "review-damaged", byteArrayOf(9, 9, 9))
        // Random bytes in its pool slot: the record no longer authenticates.
        val slot = requireNotNull(session.reviewFileForTesting(wallet, "review-damaged"))
        slot.writeBytes(ByteArray(slot.length().toInt()).also { java.security.SecureRandom().nextBytes(it) })

        assertEquals(listOf(reviewOf(atMs = 1L)), history.list(wallet))
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean =
        (0..size - needle.size).any { start -> needle.indices.all { this[start + it] == needle[it] } }

    private fun bitcoinReviewOf(atMs: Long) = ReviewRecord(
        atMs = atMs,
        outcome = ReviewOutcome.SIGNED,
        kind = ReviewKind.BITCOIN_TRANSACTION,
        networkName = "Bitcoin Testnet4",
        accountIndex = 0,
        address = null,
        function = null,
        to = null,
        amount = "0.00030000 BTC",
        tokenContract = null,
        fee = emptyList(),
        params = emptyList(),
        origin = null,
        refusal = null,
        dataHash = "cd".repeat(32),
        bitcoin = BitcoinRecordFacts(
            scriptType = "Native Segwit P2WPKH",
            accountAddress = "tb1qaccount",
            outputs = listOf(
                BitcoinRecordOutput(address = "tb1qpaid", script = null, amountSats = 30_000L, isOwnChange = false),
                BitcoinRecordOutput(address = null, script = "OP_RETURN 68656c6c6f (hello)", amountSats = 0L, isOwnChange = false),
                BitcoinRecordOutput(address = "tb1qchange", script = null, amountSats = 60_000L, isOwnChange = true),
            ),
            feeSats = 10_000L,
            feeRateTenths = 714L,
            notices = listOf(
                BitcoinRecordNotice(NoticeLevel.WARN, "The fee is 33.3% of the amount sent to others."),
                BitcoinRecordNotice(NoticeLevel.BLOCK, "Input 0 has no previous transaction."),
            ),
        ),
    )

    /** Every fact is read back as written, the fee rate's tenths too, up to the largest Long, far above 2^53. */
    @Test
    fun aBitcoinRecordIsListedWithEveryFactUnchanged() {
        val wallet = newWallet("MAIN")
        val large = listOf((1L shl 53) + 1, Long.MAX_VALUE).mapIndexed { i, tenths ->
            bitcoinReviewOf(atMs = 6_001L + i).let { it.copy(bitcoin = it.bitcoin?.copy(feeRateTenths = tenths)) }
        }

        history.append(wallet, bitcoinReviewOf(atMs = 6_000L))
        large.forEach { history.append(wallet, it) }

        assertEquals(large.reversed() + bitcoinReviewOf(atMs = 6_000L), history.list(wallet))
        // The output with no address keeps the script text the review showed.
        assertEquals(listOf(null, "OP_RETURN 68656c6c6f (hello)", null), history.list(wallet).last().bitcoin?.outputs?.map { it.script })
    }

/**
     * A record in the version-9 layout kept the fee rate as a Double. Read as tenths, its bits give a rate nobody saw
     * (71.4 sat/vB read as 463472474527115509.8 sat/vB), so the version gate leaves it out.
     */
    @Test
    fun aVersion9RecordWithADoubleFeeRateIsLeftOut() {
        val wallet = newWallet("MAIN")
        val marker = 0x0123456789ABCDEFL
        val record = bitcoinReviewOf(atMs = 8_000L).let { it.copy(bitcoin = it.bitcoin?.copy(feeRateTenths = marker)) }
        val bytes = ReviewRecordCodec.encode(record)
        val markerBytes = ByteBuffer.allocate(8).putLong(marker).array()
        val at = (0..bytes.size - 8).single { i -> (0 until 8).all { bytes[i + it] == markerBytes[it] } }
        ByteBuffer.wrap(bytes).put(0, 9.toByte()).putLong(at, java.lang.Double.doubleToLongBits(71.4))

        session.putReview(wallet, "review-version-9", bytes)

        assertEquals(emptyList(), history.list(wallet))
    }

    @Test
    fun aBitcoinRecordWithAnUnknownFeeKeepsItsNullsAndKindInTheWallet() {
        val wallet = newWallet("MAIN")
        val unknownFee = bitcoinReviewOf(atMs = 7_000L).copy(
            bitcoin = bitcoinReviewOf(atMs = 7_000L).bitcoin?.copy(feeSats = null, feeRateTenths = null, notices = emptyList()),
        )

        history.append(wallet, unknownFee)

        assertEquals(listOf(unknownFee), history.list(wallet))
    }

    private fun refusalOf(atMs: Long, requestHash: String) =
        reviewOf(atMs, outcome = ReviewOutcome.REFUSED).copy(requestHash = requestHash)

    @Test
    fun theSameRefusedRequestScannedTenTimesIsRecordedOnce() {
        val wallet = newWallet("MAIN")

        repeat(10) { history.append(wallet, refusalOf(atMs = 1_000L + it, requestHash = "cd".repeat(32))) }

        assertEquals(listOf(1_000L), history.list(wallet).map { it.atMs })
    }

    /** Two requests can sign the same data under other origins. Each is its own request, so each refusal is recorded. */
    @Test
    fun refusalsOfTheSameSignedDataButDifferentRequestsAreBothRecorded() {
        val wallet = newWallet("MAIN")
        val sameData = "ef".repeat(32)

        history.append(wallet, refusalOf(atMs = 1_000L, requestHash = "a".repeat(64)).copy(dataHash = sameData, origin = "https://one.example"))
        history.append(wallet, refusalOf(atMs = 2_000L, requestHash = "b".repeat(64)).copy(dataHash = sameData, origin = "https://two.example"))

        assertEquals(listOf(2_000L, 1_000L), history.list(wallet).map { it.atMs })
    }

    @Test
    fun sixtyDistinctRefusalsKeepTheNewestFiftyAndEverySignedRecord() {
        val wallet = newWallet("MAIN")
        val signed = List(3) { reviewOf(atMs = it + 1L) }
        signed.forEach { history.append(wallet, it) }

        (1..60).forEach { history.append(wallet, refusalOf(atMs = 100L + it, requestHash = "%064d".format(it))) }

        val records = history.list(wallet)
        assertEquals(signed, records.filter { it.outcome == ReviewOutcome.SIGNED }.reversed())
        assertEquals((11..60).map { 100L + it }, records.filter { it.outcome == ReviewOutcome.REFUSED }.map { it.atMs }.sorted())
    }
}
