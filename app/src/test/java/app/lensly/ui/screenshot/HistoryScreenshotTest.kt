package app.lensly.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.LenslyScrim
import app.lensly.ui.components.LenslySheetPanel
import app.lensly.ui.home.HistoryDetailContent
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.app.sign.BitcoinRecordFacts
import app.lensly.app.sign.BitcoinRecordOutput
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.app.sign.SEND_EVM_RECIPIENT
import app.lensly.app.sign.SEND_EVM_USDC
import app.lensly.app.sign.algorandPaymentRecord
import app.lensly.app.sign.bitcoinRecordAmountOf
import app.lensly.app.sign.evmSendRecord
import app.lensly.app.sign.solTransferRecord
import app.lensly.app.sign.transferCalldata
import app.lensly.ui.home.ActivityScreen
import app.lensly.ui.home.WalletHistoryScreen
import app.lensly.ui.home.sampleActivity
import app.lensly.ui.home.sampleActivityProfiles
import app.lensly.ui.home.sampleHistory
import app.lensly.ui.home.sampleNetworks
import app.lensly.ui.home.sampleWallets
import java.math.BigInteger
import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The History screen, empty and with records. The dates are shown in UTC and English while it is captured, so the goldens are the
 * same on every machine. Record with :app:recordRoborazziDebug.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HistoryScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private var zone: TimeZone? = null
    private var locale: Locale? = null

    @Before
    fun fixZoneAndLocale() {
        zone = TimeZone.getDefault()
        locale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    @After
    fun restoreZoneAndLocale() {
        TimeZone.setDefault(zone)
        Locale.setDefault(locale)
    }

    @Test
    fun theHistoryOfAWalletWithNoRecords() {
        compose.snapshot("wallet_history_empty") {
            WalletHistoryScreen(
                walletName = "Seed wallet",
                records = emptyList(),
                networks = sampleNetworks,
                onBack = {},
            )
        }
    }

    @Test
    fun theHistoryOfAWalletWithSignedRefusedAndCancelledRecords() {
        compose.snapshot("wallet_history_records") {
            WalletHistoryScreen(
                walletName = "Seed wallet",
                records = sampleHistory(),
                networks = sampleNetworks,
                onBack = {},
            )
        }
    }

    /** HOME-19: the record sheet of a signed transfer, over the wallet's History. */
    @Test
    fun theRecordSheetOfASignedTransfer() = compose.snapshot("wallet_history_record") { RecordSheetOverHistory(sampleHistory()[0]) }

    /** HOME-19: the record sheet of a refused request. */
    @Test
    fun theRecordSheetOfARefusedRequest() = compose.snapshot("wallet_history_record_refused") { RecordSheetOverHistory(sampleHistory()[1]) }

    /**
     * Signed sends of every chain app as History lists them (#3536): a Bitcoin record as the Bitcoin app writes it, then an Ether send, a USDC
     * transfer, a SOL transfer and an Algorand payment, each recorded from the review the real builder made. Each row shows its amount.
     */
    @Test
    fun theHistoryOfSignedSendsOnEachChain() {
        val noon = Instant.parse("2026-11-11T12:00:00Z").toEpochMilli()
        val minute = 60_000L
        compose.snapshot("wallet_history_sends") {
            WalletHistoryScreen(
                walletName = "Seed wallet",
                records = listOf(
                    bitcoinSend(noon),
                    evmSendRecord(to = SEND_EVM_RECIPIENT, value = BigInteger.TEN.pow(16), atMs = noon - minute),
                    evmSendRecord(to = SEND_EVM_USDC, value = BigInteger.ZERO, calldata = transferCalldata(1_500_000), atMs = noon - 2 * minute),
                    solTransferRecord(lamports = 1_500_000_000L, atMs = noon - 3 * minute),
                    algorandPaymentRecord(atMs = noon - 4 * minute),
                ),
                networks = EVM_NETWORKS,
                onBack = {},
            )
        }
    }

    /** A signed Bitcoin send of 30,000 sat, as the Bitcoin app records it. */
    private fun bitcoinSend(atMs: Long): ReviewRecord {
        val facts = BitcoinRecordFacts(
            scriptType = "Native Segwit P2WPKH",
            accountAddress = "tb1qaccount",
            outputs = listOf(BitcoinRecordOutput("tb1qrecipient", null, 30_000L, isOwnChange = false)),
            feeSats = 10_000L,
            feeRateTenths = 700L,
            notices = emptyList(),
        )
        return ReviewRecord(
            atMs = atMs,
            outcome = ReviewOutcome.SIGNED,
            kind = ReviewKind.BITCOIN_TRANSACTION,
            networkName = "Bitcoin Testnet4",
            accountIndex = 0,
            address = null,
            function = null,
            to = null,
            amount = bitcoinRecordAmountOf(facts),
            tokenContract = null,
            fee = emptyList(),
            params = emptyList(),
            origin = null,
            refusal = null,
            dataHash = "cd".repeat(32),
            bitcoin = facts,
        )
    }

    @Test
    fun theActivityOfTwoWallets() {
        compose.snapshot("activity_records") {
            ActivityScreen(
                records = sampleActivity(),
                wallets = sampleWallets(),
                profiles = sampleActivityProfiles(),
                networks = sampleNetworks,
                onBack = {},
            )
        }
    }
}

/** The History of a wallet under the veil, with the record sheet's content on a sheet panel at the bottom, as the sheet window draws it. */
@Composable
private fun RecordSheetOverHistory(record: ReviewRecord) {
    Box(modifier = Modifier.fillMaxSize()) {
        WalletHistoryScreen(walletName = "Seed wallet", records = sampleHistory(), networks = sampleNetworks, onBack = {})
        Box(modifier = Modifier.fillMaxSize().background(LenslyScrim))
        LenslyClearTheme {
            Box(modifier = Modifier.fillMaxSize().padding(top = 56.dp), contentAlignment = Alignment.BottomCenter) {
                LenslySheetPanel {
                    HistoryDetailContent(
                        record = record,
                        networks = sampleNetworks,
                        addressBook = emptyList(),
                        accounts = emptyMap(),
                        onDismiss = {},
                        onOpenAddress = null,
                    )
                }
            }
        }
    }
}
