package app.lumio.ui.screenshot

import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.airvault.core.model.AccountId
import app.lensly.core.btc.BtcMultiAddressSpend
import app.lensly.ui.components.groupAddress
import app.lumio.btc.BtcSend
import app.lumio.btc.coinAddress
import app.lumio.btc.BtcSendInput
import app.lumio.btc.BtcSpendable
import app.lumio.btc.btcText
import app.lumio.btc.networkId
import app.lumio.btcNetworkName
import app.lumio.data.Clock
import app.lumio.home.NativeAsset
import app.lumio.spendsRowText
import app.lumio.ui.pair.PairLabels
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendCoin
import app.lumio.ui.send.SendCoinControlPage
import app.lumio.ui.wallets.AccountScreen
import app.lumio.ui.wallets.AssetRows
import app.lumio.wallets.AccountCoin
import app.lumio.wallets.WalletAccount
import app.lumio.wallets.WalletAccounts
import java.math.BigDecimal
import java.time.ZoneOffset
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The decimals of a bitcoin: the scale a satoshi total is written at as BTC, as the balance read writes it. */
private const val BTC_DECIMALS = 8

/** The time these goldens are drawn at, as the wallet goldens fix it, so nothing in the picture ages between runs. */
private const val FIXED_NOW = 1_731_800_000_000L

/** The clock of the goldens: [FIXED_NOW] at every read. */
private val fixedClock = Clock { FIXED_NOW }

/**
 * The two screens before the review of the payment that spends five coins at four addresses of one account: the Bitcoin account the send starts
 * from, holding the five coins, and the amount page of that send. The payment is [BtcMultiAddressSpend], the same unsigned request as
 * `bitcoin_send_review_multi_address` here and `bitcoin_review_multi_address` in :app, and the checks keep the pictures on the fixture's values.
 * Recorded with `:lumio:recordRoborazziDebug` and checked with `:lumio:verifyRoborazziDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LumioMultiAddressSpendScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    /** The payment: one account that holds five coins, which this send spends. */
    private val spend = BtcMultiAddressSpend.of()

    /** The account Lumio shows for the fixture's account, with the balance its five coins make. */
    private val account = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(spend.network.networkId().chain, spend.account.receiveAddress(0)),
        index = 0,
        networkName = "Bitcoin Testnet4",
        coin = AccountCoin("BTC", "Bitcoin Testnet4", spend.network.networkId()),
        balance = NativeAsset(
            id = NativeAsset.idOf(spend.network.networkId()),
            symbol = "BTC",
            name = "Bitcoin Testnet4",
            network = spend.network.networkId(),
            balance = BigDecimal.valueOf(spend.coins.sumOf { it.valueSats }).movePointLeft(BTC_DECIMALS),
        ),
        script = WalletAccounts.scriptLabel(spend.account.scriptType),
    )

    /**
     * The Bitcoin account the owner picks Bitcoin on: the fixture's account with the five coins the payment spends, so the total and the BTC row
     * read 0.0051 BTC, and Send is the compact capsule under it.
     */
    @Test
    fun accountBitcoinFromSeveralAddresses() {
        val held = spend.coins.sumOf { it.valueSats }
        assertEquals(510_000L, held, "the five coins the payment spends")
        val rows = AssetRows.of(account, emptyList(), emptyList(), emptyMap(), network = { null }, token = { _, _ -> null })
        val native = rows.single { it.isNative }
        assertEquals(BigDecimal.valueOf(held).movePointLeft(BTC_DECIMALS), account.balance?.balance)
        assertEquals("BTC", native.symbol)
        assertEquals("0.0051", native.amountText)
        compose.lumioSnapshot("account_bitcoin_multi_address") {
            AccountScreen(
                walletName = "Demo",
                account = account,
                showBalance = true,
                assets = rows,
                updatedAtMs = FIXED_NOW - 3 * 60_000L,
                onSend = {},
                onReceive = {},
                onRefresh = {},
                clock = fixedClock,
                zone = ZoneOffset.UTC,
            )
        }
    }

    /**
     * The amount page of the same payment: from the account's coins, paying the fixture's amount and fee, with the change it leaves as the line
     * under the fee. The account reads "Native SegWit (BIP84)", as Lumio names the account the send is from.
     */
    @Test
    fun bitcoinSendAmountFromSeveralAddresses() {
        val total = spend.coins.sumOf { it.valueSats }
        val plan = BtcSend.plan(
            spend.account.watchOnly(),
            BtcSpendable(spend.coins, nextChangeIndex = spend.changeIndex),
            spend.recipient,
            spend.amountSats,
            spend.feeRateSatPerVb,
        )
        assertEquals(spend.amountSats, plan.amountSats)
        assertEquals(spend.feeSats, plan.feeSats)
        assertEquals(spend.changeSats, plan.changeSats)
        assertEquals(spend.tx, plan.tx)
        val amount = BtcSend.formatAmount(plan.amountSats)
        val leaves = total - plan.amountSats - plan.feeSats
        assertEquals(spend.changeSats, leaves, "the leaves line is the fixture's change")
        assertEquals(null, BtcSendInput.amountError(amount, total))
        assertEquals("0.0044", amount)
        assertEquals("0.00000826 BTC", btcText(spend.feeSats))
        assertEquals("0.0051 BTC available", btcText(total) + " available")
        compose.lumioSnapshot("bitcoin_send_amount_multi_address") {
            SendAmountPage(
                symbol = "BTC",
                toTitle = groupAddress(plan.recipient),
                toDetail = "",
                toAddress = plan.recipient,
                fromTitle = PairLabels.scriptType(plan.account.scriptType),
                fromDetail = btcText(total) + " available",
                asset = null,
                onAsset = null,
                amount = amount,
                onAmount = {},
                amountError = BtcSendInput.amountError(amount, total),
                leaves = "Leaves ${btcText(leaves)} after the fee",
                onUseMax = {},
                networkName = btcNetworkName(plan.network),
                feeText = btcText(plan.feeSats),
                onFee = {},
                spends = spendsRowText(plan.coins.size),
                onSpends = {},
                note = null,
                canReview = true,
                onReview = {},
                onChangeRecipient = {},
                backLabel = "Recipient",
                offline = null,
                onBack = {},
                onLock = {},
            )
        }
    }

    /**
     * The Coin control page of the same payment: the five coins of the account, each with its address and amount, all ticked because the automatic
     * choice spends them, with the change and the fee that choice makes.
     */
    @Test
    fun bitcoinCoinControlFromSeveralAddresses() {
        val watch = spend.account.watchOnly()
        val plan = BtcSend.plan(watch, BtcSpendable(spend.coins, nextChangeIndex = spend.changeIndex), spend.recipient, spend.amountSats, spend.feeRateSatPerVb)
        assertEquals(5, plan.coins.size, "the payment spends all five coins")
        compose.lumioSnapshot("bitcoin_coin_control_multi_address") {
            SendCoinControlPage(
                amount = btcText(plan.amountSats),
                coins = spend.coins.map { coin ->
                    SendCoin(value = btcText(coin.valueSats), address = coinAddress(watch, coin), ticked = coin in plan.coins)
                },
                onToggle = {},
                change = btcText(plan.changeSats),
                fee = btcText(plan.feeSats),
                refusal = null,
                canReview = true,
                onReview = {},
                backLabel = "Amount",
                offline = null,
                onBack = {},
                onLock = {},
            )
        }
    }
}
