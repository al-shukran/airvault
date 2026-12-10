package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AccountId
import app.lumio.data.Clock
import app.lumio.data.asset.AssetId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.tx.ALGO_ASSET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.txIdOf
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.wallets.AccountScreen
import app.lumio.ui.wallets.AssetRows
import app.lumio.wallets.AccountCoin
import app.lumio.home.NativeAsset
import app.lumio.wallets.WalletAccount
import java.math.BigDecimal
import java.math.BigInteger
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Activity tab of an Algorand account (#2802), as the approved frames a-rows, a-long, a-loading, a-empty, a-failed and a-stale
 * (design/approved/2026-12-10-2802-algo) draw it: at 411 dp at 100 % and 360 dp at 130 %, dark and light, with the end of each scrolling list at 360 dp.
 * The frames draw the status bar and the top bar above the page; the goldens draw the page alone. Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlgorandActivityScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val me = "VCMJKWOY" + "Q".repeat(44) + "UYBIJA"
    private val lena = "IJBEEQSC".repeat(6) + "IJBDK4WCG4"
    private val stranger = "IJBEEQSC" + "A".repeat(44) + "K4WCG4"
    private val account = WalletAccount(
        walletId = "wallet-family",
        id = AccountId.of(Networks.ALGO_MAINNET, me),
        index = 5,
        networkName = "Algorand",
        coin = AccountCoin("ALGO", "Algorand", ALGORAND_MAINNET),
        balance = NativeAsset("ALGO-mainnet", "ALGO", "Algorand", ALGORAND_MAINNET, BigDecimal("12.5")),
        name = "PulsarNova",
    )
    private val usdc = TxAsset(contract = "31566704", symbol = "USDC", name = "USDC", decimals = 6)
    private val unnamed = TxAsset(contract = "2200000001", symbol = "ASA 2200000001", name = "ASA 2200000001", decimals = 0)
    private val prices: Map<AssetId, Price> = mapOf(AssetId.Native(ALGORAND_MAINNET) to Price(usd = 0.1848, change24hPct = null, asOfMs = 0L, stale = false))
    private val names = mapOf(lena to "Lena Park")

    /** 7 Dec 2026, 00:00 UTC: each row's clock time is counted from it. */
    private val day = 1_796_601_600_000L

    private fun at(hours: Int, minutes: Int) = day + (hours * 60L + minutes) * 60_000L

    private fun row(
        n: Int,
        direction: TxDirection,
        amount: String,
        asset: TxAsset = ALGO_ASSET,
        party: String? = lena,
        timestampMs: Long = at(12, 0),
        status: TxStatus = TxStatus.CONFIRMED,
        usd: Double? = null,
        fee: Long? = if (direction == TxDirection.IN) null else 1000L,
    ) = TxFeedItem(
        tx = LumioTx(
            id = txIdOf(ALGORAND_MAINNET, "T$n".padEnd(52, 'A')),
            network = ALGORAND_MAINNET,
            account = me,
            hash = "T$n".padEnd(52, 'A'),
            timestampMs = timestampMs,
            asset = asset,
            amount = BigInteger(amount),
            direction = direction,
            fee = fee?.let { BigInteger.valueOf(it) },
            counterparty = party,
            status = status,
            confirmations = if (status == TxStatus.PENDING) 0L else 1L,
            inputData = null,
            memo = null,
        ),
        usd = usd,
        chain = "Algorand",
    )

    private val rows = listOf(
        row(1, TxDirection.OUT, "250000000", status = TxStatus.PENDING, usd = 46.25, fee = null),
        row(2, TxDirection.IN, "4567654321", party = stranger, timestampMs = at(17, 41), usd = 845.02),
        row(3, TxDirection.OUT, "18250750000", asset = usdc, timestampMs = at(16, 5), usd = 18_250.75),
        row(4, TxDirection.IN, "5000", asset = unnamed, party = stranger, timestampMs = at(14, 30)),
        row(5, TxDirection.SELF, "0", asset = usdc, party = null, timestampMs = at(12, 2)),
        row(6, TxDirection.OUT, "250000000", status = TxStatus.FAILED, timestampMs = at(9, 12), fee = null),
    )

    private val longRows = listOf(
        row(7, TxDirection.IN, "1234567654321", party = stranger, timestampMs = at(17, 41), usd = 228_395.02),
        row(8, TxDirection.IN, "5000000000", asset = unnamed, party = stranger, timestampMs = at(14, 30)),
        row(9, TxDirection.OUT, "18250000123456", asset = usdc, timestampMs = at(16, 5), usd = 18_250_000.12),
    )

    @Composable
    private fun screen(activity: List<TxFeedItem>, loading: Boolean = false, failed: Boolean = false) {
        AccountScreen(
            walletName = "Family Savings and Travel Wallet",
            account = account,
            showBalance = true,
            assets = AssetRows.of(account, emptyList(), emptyList(), prices, network = { null }, token = { _, _ -> null }),
            activity = activity,
            names = names,
            loadingActivity = loading,
            activityFailed = failed,
            updatedAtMs = FIXED_NOW - 3 * 60_000L,
            onSend = {},
            onReceive = {},
            onRefresh = {},
            clock = Clock { FIXED_NOW },
            zone = ZoneOffset.UTC,
        )
    }

    private fun shot(name: String, end: Boolean = false, narrow: Boolean = false, content: @Composable () -> Unit) = compose.lumioSnapshot(
        name = name,
        frame = if (narrow) NARROW else null,
        fontScale = if (narrow) 1.3f else 1f,
        beforeCapture = {
            onNodeWithText("Activity").performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeBy(SETTLE_MS)
            if (end) {
                repeat(4) { onRoot().performTouchInput { swipeUp() } }
                mainClock.advanceTimeBy(SETTLE_MS)
            }
        },
        content = content,
    )

    @Test fun rows() = shot("algorand_activity_rows") { screen(rows) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rowsLight() = shot("algorand_activity_rows_light") { screen(rows) }

    @Test fun rowsNarrow() = shot("algorand_activity_rows_360_font_1_3", narrow = true) { screen(rows) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rowsNarrowLight() = shot("algorand_activity_rows_360_font_1_3_light", narrow = true) { screen(rows) }

    @Test fun rowsNarrowEnd() = shot("algorand_activity_rows_360_font_1_3_end", end = true, narrow = true) { screen(rows) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun rowsNarrowEndLight() = shot("algorand_activity_rows_360_font_1_3_end_light", end = true, narrow = true) { screen(rows) }

    @Test fun long() = shot("algorand_activity_long") { screen(longRows) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun longLight() = shot("algorand_activity_long_light") { screen(longRows) }

    @Test fun longNarrow() = shot("algorand_activity_long_360_font_1_3", narrow = true) { screen(longRows) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun longNarrowLight() = shot("algorand_activity_long_360_font_1_3_light", narrow = true) { screen(longRows) }

    @Test fun longNarrowEnd() = shot("algorand_activity_long_360_font_1_3_end", end = true, narrow = true) { screen(longRows) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun longNarrowEndLight() = shot("algorand_activity_long_360_font_1_3_end_light", end = true, narrow = true) { screen(longRows) }

    @Test fun loading() = shot("algorand_activity_loading") { screen(emptyList(), loading = true) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun loadingLight() = shot("algorand_activity_loading_light") { screen(emptyList(), loading = true) }

    @Test fun loadingNarrow() = shot("algorand_activity_loading_360_font_1_3", narrow = true) { screen(emptyList(), loading = true) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun loadingNarrowLight() = shot("algorand_activity_loading_360_font_1_3_light", narrow = true) { screen(emptyList(), loading = true) }

    @Test fun empty() = shot("algorand_activity_empty") { screen(emptyList()) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun emptyLight() = shot("algorand_activity_empty_light") { screen(emptyList()) }

    @Test fun emptyNarrow() = shot("algorand_activity_empty_360_font_1_3", narrow = true) { screen(emptyList()) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun emptyNarrowLight() = shot("algorand_activity_empty_360_font_1_3_light", narrow = true) { screen(emptyList()) }

    @Test fun failed() = shot("algorand_activity_failed") { screen(emptyList(), failed = true) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun failedLight() = shot("algorand_activity_failed_light") { screen(emptyList(), failed = true) }

    @Test fun failedNarrow() = shot("algorand_activity_failed_360_font_1_3", narrow = true) { screen(emptyList(), failed = true) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun failedNarrowLight() = shot("algorand_activity_failed_360_font_1_3_light", narrow = true) { screen(emptyList(), failed = true) }

    @Test fun stale() = shot("algorand_activity_stale") { screen(rows, failed = true) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun staleLight() = shot("algorand_activity_stale_light") { screen(rows, failed = true) }

    @Test fun staleNarrow() = shot("algorand_activity_stale_360_font_1_3", narrow = true) { screen(rows, failed = true) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun staleNarrowLight() = shot("algorand_activity_stale_360_font_1_3_light", narrow = true) { screen(rows, failed = true) }

    @Test fun staleNarrowEnd() = shot("algorand_activity_stale_360_font_1_3_end", end = true, narrow = true) { screen(rows, failed = true) }

    @Test @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun staleNarrowEndLight() = shot("algorand_activity_stale_360_font_1_3_end_light", end = true, narrow = true) { screen(rows, failed = true) }

    private companion object {
        val NARROW = DpSize(360.dp, 800.dp)
        const val SETTLE_MS = 1_000L
        const val FIXED_NOW = 1_796_688_000_000L
    }
}
