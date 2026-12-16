package app.lumio.ui.screenshot

import androidx.compose.ui.unit.DpSize
import app.lumio.ui.send.alsoSignedRow
import app.lumio.btc.BtcCancel
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.export.PairingPayload
import app.lensly.app.isolated
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcMultiAddressSpend
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnly
import app.lensly.core.btc.ScriptType
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.screenshot.SCREENSHOT_DIR
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.settings.NoticeBlock
import app.lensly.ui.settings.ThirdPartyLicencesScreen
import app.lensly.ui.theme.LumenTheme
import app.lensly.ui.components.groupAddress
import app.lumio.btc.BtcSend
import app.lumio.btc.btcText
import app.lumio.btcNetworkName
import app.lumio.btcRows
import app.lumio.coinsConfirm
import app.lumio.COINS_TICK
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import app.lumio.useMaxNote
import app.lumio.btc.HeldCoins
import app.lumio.ui.settings.ResetLumioDialog
import app.lumio.btc.BtcSendPlan
import app.lumio.btc.BtcSpendable
import app.lumio.btc.OrdState
import app.lumio.evm.CustomChain
import app.lumio.evm.CustomChainInput
import app.lumio.evm.EvmChain
import app.lumio.evm.CustomNetworkField
import app.lumio.evm.EvmRefusal
import app.lumio.evm.EvmSettings
import app.lumio.evm.rpcInUse
import app.lumio.pair.ADDRESS_BOOK_ALICE
import app.lumio.pair.ADDRESS_BOOK_COLD
import app.lumio.pair.ADDRESS_BOOK_FAUCET
import app.lumio.pair.PairAccountDiff
import app.lumio.pair.PairBookDiff
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallet
import app.lumio.tokens.Token
import app.lumio.ui.pair.PairLabels
import app.lumio.ui.pair.PairReviewScreen
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.SendFeeRateSheet
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.send.SummaryRow
import app.lumio.ui.settings.AddCustomNetworkScreen
import app.lumio.ui.settings.DataProvidersScreen
import app.lumio.ui.settings.EvmSettingsSection
import app.lumio.ui.settings.NetworkPage
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.ProviderStatus
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of Lumio's screens that [LumioScreenshotTest] does not cover: the Ethereum settings and the custom chain dialogs, the provider
 * statuses, the licences, the network controls, the review and broadcast states of a Bitcoin and an Ethereum send, and the pairing scan and
 * import results. They use fake state and the same theme, size and recording as [LumioScreenshotTest], and they are recorded with
 * `:lumio:recordRoborazziDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LumioCoverageScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, false, "https://etherscan.io")
    private val sepolia = EvmChain(11155111L, "Sepolia", "ETH", 18, true, null)
    private val demo = EvmChain(424242L, "Demo Chain", "DEMO", 18, false, null)
    private val chains = listOf(ethereum, sepolia, demo)
    private val wallet = HdWallet(PairFixtures.seed)
    private val from = AccountAddresses.addressAt(wallet.accountXpub(), 0)

    // Settings

    @Test
    fun evmSettingsWithACustomChain() = compose.lumioSnapshot("evm_settings_custom_chain") {
        LenslyScreen(title = "SETTINGS", onBack = {}) {
            EvmSettingsSection(
                settings = EvmSettings(
                    addressCount = 3,
                    enabled = setOf(1L, 11155111L, 424242L),
                    rpc = mapOf(1L to rpcInUse("https://rpc.example.org")),
                    custom = listOf(CustomChain(424242L, "Demo Chain", "DEMO", testnet = false)),
                ),
                chains = chains,
                logos = emptyMap(),
                busy = false,
                notice = null,
                onAddressCount = {},
                onEnabled = { _, _ -> },
                onNetwork = {},
                onAddNetwork = {},
                onBitcoin = {},
            )
        }
    }

    @Test
    fun addCustomNetworkForm() = compose.lumioSnapshot("add_custom_network") {
        AddCustomNetworkScreen(
            input = CustomChainInput(chainId = "", name = "", symbol = "", rpc = "", testnet = false),
            refusal = null,
            busy = false,
            offline = null,
            backLabel = "Networks",
            onInput = {},
            onAdd = {},
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun addCustomNetworkRefused() = compose.lumioSnapshot("add_custom_network_refused") {
        AddCustomNetworkScreen(
            input = CustomChainInput(
                chainId = "999",
                name = "Example Chain",
                symbol = "EXM",
                rpc = "https://rpc.example.org",
                testnet = true,
                explorer = "https://explorer.example.org",
            ),
            refusal = EvmRefusal(CustomNetworkField.RPC, "The endpoint reports chain 1, not 999."),
            busy = false,
            offline = null,
            backLabel = "Networks",
            onInput = {},
            onAdd = {},
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun networkPageOfAChain() = compose.lumioSnapshot("network_page_chain") {
        NetworkPage(
            chainName = "Ethereum",
            chainLine = "Chain 1 · ETH",
            builtInUrl = "https://public.1rpc.io/eth",
            custom = listOf("https://rpc.example.org"),
            active = "https://rpc.example.org",
            inUseLine = "✓ Working · in use since 19 Nov",
            providers = emptyList(),
            busy = false,
            notice = null,
            offline = null,
            onUseBuiltIn = {},
            onUseCustom = {},
            onRemoveCustom = {},
            onAddCustom = {},
            onReorder = {},
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun resetLumioDialog() = dialogSnapshot(
        name = "reset_lumio_dialog",
        title = "Reset Lumio?",
        open = {},
    ) {
        ClearAirTheme { ResetLumioDialog(onDismiss = {}, onConfirm = {}) }
    }

    @Test
    fun resetLumioDialogTicked() = dialogSnapshot(
        name = "reset_lumio_dialog_ticked",
        title = "Reset Lumio?",
        open = { onNode(isToggleable()).performClick() },
    ) {
        ClearAirTheme { ResetLumioDialog(onDismiss = {}, onConfirm = {}) }
    }

    @Test
    fun dataProvidersWithEveryStatus() = compose.lumioSnapshot("data_providers_statuses") {
        DataProvidersScreen(
            data = listOf(
                providerRow("etherscan", acceptsKey = true, status = ProviderStatus.NeedsKey),
                providerRow("blockscout", acceptsKey = false, status = ProviderStatus.NotActive),
                providerRow("blockchair", acceptsKey = false, status = ProviderStatus.CircuitOpen(retryInMs = 90_000L)),
                providerRow("routescan", acceptsKey = false, status = ProviderStatus.CoolingDown(inMs = 30_000L)),
                providerRow("mempool", acceptsKey = false, status = ProviderStatus.Healthy(120.0)),
                providerRow("3xpl", acceptsKey = false, status = ProviderStatus.Ready, enabled = false),
            ),
            rpc = listOf(
                providerRow("1rpc", acceptsKey = true, status = ProviderStatus.Off, enabled = false, apiKey = "k-1"),
            ),
            offline = null,
            onBack = {},
            onLock = {},
            onOpen = {},
            onReorder = { _, _ -> },
        )
    }

    // Licences

    @Test
    fun licences() = compose.lumioSnapshot("licences") {
        ThirdPartyLicencesScreen(
            blocks = listOf(
                NoticeBlock("Third-Party Licences", heading = true),
                NoticeBlock("Kotlin, Jetpack Compose and Roborazzi are licensed under the Apache License, Version 2.0.", heading = false),
                NoticeBlock("The Bitcoin and Ethereum libraries are licensed under the MIT License.", heading = false),
            ),
            onBack = {},
        )
    }

    @Test
    fun licencesLoading() = compose.lumioSnapshot("licences_loading") {
        ThirdPartyLicencesScreen(blocks = null, onBack = {})
    }

    // Bitcoin send: review, sign request, and the broadcast states

    private val btcAccount = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)
    private val btcPlan: BtcSendPlan by lazy {
        val coin = BtcCoin(BtcFixtures.funding(btcAccount, 0, 0, 100_000L), 0, 0, 0)
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        BtcSend.plan(btcAccount.watchOnly(), BtcSpendable(listOf(coin), nextChangeIndex = 0), recipient, 30_000L, 2.0)
    }

    @Test
    fun bitcoinSendReview() = compose.lumioSnapshot("bitcoin_send_review") {
        SendReviewPage(
            heading = AnnotatedString("Send ${btcText(btcPlan.amountSats)} from Native SegWit to ${groupAddress(btcPlan.recipient)}?"),
            toTitle = groupAddress(btcPlan.recipient),
            toDetail = "",
            toAddress = btcPlan.recipient,
            validLine = "Address is valid on Bitcoin Mainnet",
            firstTime = "First time sending here. Compare every group with where you got it.",
            rows = listOf(
                SummaryRow("Amount", btcText(btcPlan.amountSats)),
                SummaryRow("Fee", btcText(btcPlan.feeSats)),
                SummaryRow("Spends", "${btcPlan.coins.size} ${if (btcPlan.coins.size == 1) "Input" else "Inputs"}"),
                SummaryRow("Network", "Bitcoin Mainnet"),
                SummaryRow("From", "Native SegWit, m/84'/0'/0'"),
            ),
            warnings = emptyList(),
            notice = null,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /**
     * The review of a send whose remainder is too small to pay out as change (issue #1925): 330 sats go to the fee, so the Effective Rate row and
     * its note show after Fee.
     */
    @Test
    fun bitcoinSendReviewEffectiveRate() {
        val coin = BtcCoin(BtcFixtures.funding(btcAccount, 0, 0, 100_000L), 0, 0, 0)
        val spendable = BtcSpendable(listOf(coin), nextChangeIndex = 0, states = mapOf((coin.previous.txid.toString() to coin.vout) to OrdState.PLAIN))
        val amount = BtcSend.maxAmountSats(btcAccount.watchOnly(), spendable, btcPlan.recipient, 12.0)!! - 330
        val plan = BtcSend.plan(btcAccount.watchOnly(), spendable, btcPlan.recipient, amount, 12.0)
        val rows = btcRows(plan, "Native SegWit", "m/84'/0'/0'")
        assertEquals("You chose 12.0 sat/vB. Change of 330 sats was too small to send back, so it was added to the fee.", rows.single { it.label == "Effective Rate" }.note)
        compose.lumioSnapshot("bitcoin_send_review_effective_rate") {
            SendReviewPage(
                heading = AnnotatedString("Send ${btcText(plan.amountSats)} from Native SegWit to ${groupAddress(plan.recipient)}?"),
                toTitle = groupAddress(plan.recipient),
                toDetail = "",
                toAddress = plan.recipient,
                validLine = "Address is valid on Bitcoin Mainnet",
                firstTime = null,
                rows = rows,
                warnings = emptyList(),
                notice = null,
                onShow = {},
                onEdit = {},
                backLabel = "Amount",
                offline = null,
                onBack = {},
                onLock = {},
            )
        }
    }

    /**
     * The review of a send that spends held coins (issue #1924): two marked and one unchecked are needed on top of the plain one, so the Coins row,
     * the warning and the unticked box show, and Show to Lensly is disabled with the hint under it.
     */
    @Test
    fun bitcoinSendReviewHeldCoins() {
        val coins = listOf(20_000L, 40_000L, 50_000L, 45_000L).mapIndexed { index, sats ->
            BtcCoin(BtcFixtures.funding(btcAccount, 0, index, sats, salt = index + 1), 0, 0, index, riskMarked = index >= 2)
        }
        val states = listOf(OrdState.PLAIN, OrdState.UNCHECKED, OrdState.MARKED, OrdState.MARKED)
        val spendable = BtcSpendable(coins, nextChangeIndex = 0, states = coins.zip(states).associate { (coin, state) -> (coin.previous.txid.toString() to coin.vout) to state })
        val plan = BtcSend.plan(btcAccount.watchOnly(), spendable, btcPlan.recipient, 140_000L, 2.0)
        val rows = btcRows(plan, "Native SegWit", "m/84'/0'/0'")
        assertEquals("2 Marked, 1 Unchecked", rows.single { it.label == "Coins" }.value)
        compose.lumioSnapshot("bitcoin_send_review_held_coins", beforeCapture = {
            // The tick row closes the page: scroll it into view, with the clock running so the scroll can run.
            mainClock.autoAdvance = true
            onNodeWithText(COINS_TICK).performScrollTo()
            waitForIdle()
        }) {
            SendReviewPage(
                heading = AnnotatedString("Send ${btcText(plan.amountSats)} from Native SegWit to ${groupAddress(plan.recipient)}?"),
                toTitle = groupAddress(plan.recipient),
                toDetail = "",
                toAddress = plan.recipient,
                validLine = "Address is valid on Bitcoin Mainnet",
                firstTime = null,
                rows = rows,
                warnings = emptyList(),
                notice = null,
                onShow = {},
                onEdit = {},
                backLabel = "Amount",
                offline = null,
                onBack = {},
                onLock = {},
                confirms = listOfNotNull(coinsConfirm(plan, tickedFor = null) {}),
            )
        }
    }

    /** The review of a send whose request also carries the cancel Lensly signs with it (#3810): the row closes the facts. */
    @Test
    fun bitcoinSendReviewCancel() = cancelReview("bitcoin_send_review_cancel")

    @Test
    fun bitcoinSendReviewCancelLargeFont() = cancelReview("bitcoin_send_review_cancel_360_font_1_3", DpSize(360.dp, 800.dp), fontScale = 1.3f)

    private fun cancelReview(name: String, frame: DpSize? = null, fontScale: Float = 1f) {
        val cancel = checkNotNull(BtcCancel.presigned(btcPlan, 0, btcPlan.feeRateSatPerVb, signsCancel = true))
        val rows = btcRows(btcPlan, "Native SegWit", "m/84'/0'/0'") + alsoSignedRow(btcText(cancel.feeSats))
        compose.lumioSnapshot(name, frame = frame, fontScale = fontScale, beforeCapture = {
            mainClock.autoAdvance = true
            onNodeWithText("Also signed: a cancel back to this wallet's own address").performScrollTo()
            waitForIdle()
        }) {
            SendReviewPage(
                heading = AnnotatedString("Send ${btcText(btcPlan.amountSats)} from Native SegWit to ${groupAddress(btcPlan.recipient)}?"),
                toTitle = groupAddress(btcPlan.recipient),
                toDetail = "",
                toAddress = btcPlan.recipient,
                validLine = "Address is valid on Bitcoin Mainnet",
                firstTime = null,
                rows = rows,
                warnings = emptyList(),
                notice = null,
                onShow = {},
                onEdit = {},
                backLabel = "Amount",
                offline = null,
                onBack = {},
                onLock = {},
            )
        }
    }

    /** The Amount page after Use Max left out held coins (issue #1924): the note names them and their total. */
    @Test
    fun bitcoinSendAmountUseMaxNote() = compose.lumioSnapshot("bitcoin_send_amount_use_max_note") {
        SendAmountPage(
            symbol = "BTC",
            toTitle = groupAddress(btcPlan.recipient),
            toDetail = "",
            toAddress = btcPlan.recipient,
            fromTitle = "Native SegWit",
            fromDetail = "0.0026 BTC available",
            asset = null,
            onAsset = null,
            amount = "0.00169718",
            onAmount = {},
            amountError = null,
            leaves = "Leaves 0.0009 BTC after the fee",
            onUseMax = {},
            networkName = "Bitcoin Mainnet",
            feeText = "0.00000282 BTC",
            onFee = {},
            spends = "3 Inputs",
            onSpends = {},
            note = useMaxNote(HeldCoins(marked = 1, unchecked = 1, sats = 90_000L)),
            canReview = true,
            onReview = {},
            onChangeRecipient = {},
            backLabel = "Recipient",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    /**
     * The review of a send that spends five coins at four addresses of one account, so it reads "Spends: 5 Inputs". The rows are the app's
     * own. The same unsigned payment is the one in Lensly's review screenshot, `bitcoin_review_multi_address` in :app, and the checks below
     * keep the two pictures on one payment: the same five coins, fee, change and transaction.
     */
    @Test
    fun bitcoinSendReviewFromSeveralAddresses() {
        val spend = BtcMultiAddressSpend.of()
        val plan = BtcSend.plan(
            spend.account.watchOnly(),
            // Plain coins, as an indexer's answers give them, so the review shows no Coins row (issue #1924).
            BtcSpendable(spend.coins, nextChangeIndex = spend.changeIndex, states = spend.coins.associate { (it.previous.txid.toString() to it.vout) to OrdState.PLAIN }),
            spend.recipient,
            spend.amountSats,
            spend.feeRateSatPerVb,
        )
        assertEquals(5, plan.coins.size)
        assertEquals(spend.feeSats, plan.feeSats)
        assertEquals(spend.changeSats, plan.changeSats)
        assertEquals(spend.tx, plan.tx)
        val fromName = PairLabels.scriptType(plan.account.scriptType)
        val rows = btcRows(plan, fromName, plan.account.path.asString('\''))
        assertEquals("5 Inputs", rows.single { it.label == "Spends" }.value)
        compose.lumioSnapshot("bitcoin_send_review_multi_address") {
            SendReviewPage(
                heading = AnnotatedString("Send ${btcText(plan.amountSats)} from ${isolated(fromName)} to ${groupAddress(plan.recipient)}?"),
                toTitle = groupAddress(plan.recipient),
                toDetail = "",
                toAddress = plan.recipient,
                validLine = "Address is valid on ${btcNetworkName(plan.network)}",
                firstTime = "First time sending here. Compare every group with where you got it.",
                rows = rows,
                warnings = emptyList(),
                notice = null,
                onShow = {},
                onEdit = {},
                backLabel = "Amount",
                offline = null,
                onBack = {},
                onLock = {},
            )
        }
    }

    @Test
    fun bitcoinSendReviewRequestFailed() = compose.lumioSnapshot("bitcoin_send_review_error") {
        SendReviewPage(
            heading = AnnotatedString("Send ${btcText(btcPlan.amountSats)} from Native SegWit to ${groupAddress(btcPlan.recipient)}?"),
            toTitle = groupAddress(btcPlan.recipient),
            toDetail = "",
            toAddress = btcPlan.recipient,
            validLine = "Address is valid on Bitcoin Mainnet",
            firstTime = null,
            rows = listOf(
                SummaryRow("Amount", btcText(btcPlan.amountSats)),
                SummaryRow("Fee", btcText(btcPlan.feeSats)),
                SummaryRow("Network", "Bitcoin Mainnet"),
                SummaryRow("From", "Native SegWit, m/84'/0'/0'"),
            ),
            warnings = emptyList(),
            notice = REQUEST_FAILED,
            onShow = {},
            onEdit = {},
            backLabel = "Amount",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun bitcoinAdvancedSheet() = compose.lumioSnapshot("bitcoin_advanced_sheet") {
        SendFeeRateSheet(
            visible = true,
            suggestedRate = 2.0,
            rate = 9.0,
            networkFee = btcText(btcPlan.feeSats),
            timing = "Usually 10–60 minutes for the first confirmation",
            onApply = {},
            onClose = {},
        )
    }

    @Test
    fun bitcoinSignRequest() = compose.lumioSnapshot("bitcoin_send_sign_request") {
        SendShowPage(
            parts = btcPlan.parts(),
            onNext = {},
            onCancel = {},
            backLabel = "Review",
            offline = null,
            onBack = {},
            onLock = {},
        )
    }

    @Test
    fun bitcoinBroadcastIdle() = compose.lumioSnapshot("bitcoin_broadcast_idle") {
        SignatureScanScreen(reading = null, notice = null, onText = {}, onBack = {}, onCancel = {}, backLabel = "Review", onLock = {})
    }

    @Test
    fun bitcoinBroadcastSending() = compose.lumioSnapshot("bitcoin_broadcast_sending") {
        SignatureScanScreen(reading = ReplyReading(9, 9), notice = SCAN_READ, onText = {}, onBack = {}, onCancel = {}, backLabel = "Review", onLock = {})
    }

    @Test
    fun bitcoinBroadcastSuccess() = compose.lumioSnapshot("bitcoin_broadcast_success") {
        SubmitFixture(
            machine = sentSubmit(TXID),
            headline = "Your BTC Is on Its Way",
            amount = btcText(btcPlan.amountSats),
            recipient = groupAddress(btcPlan.recipient),
            network = "Bitcoin Mainnet",
            timing = "Usually 10–60 minutes for the first confirmation",
            explorerUrl = { "https://mempool.space/tx/$it" },
        )
    }

    @Test
    fun bitcoinBroadcastError() = compose.lumioSnapshot("bitcoin_broadcast_error") {
        SubmitFixture(
            machine = refusedSubmit(BROADCAST_FAILED),
            headline = "Your BTC Is on Its Way",
            amount = btcText(btcPlan.amountSats),
            recipient = groupAddress(btcPlan.recipient),
            network = "Bitcoin Mainnet",
            timing = "Usually 10–60 minutes for the first confirmation",
        )
    }

    // Ethereum send: the broadcast states of the signature scan

    @Test
    fun ethereumBroadcastIdle() = compose.lumioSnapshot("ethereum_broadcast_idle") {
        SignatureScanScreen(reading = null, notice = null, onText = {}, onBack = {}, onCancel = {}, backLabel = "Review", onLock = {})
    }

    @Test
    fun ethereumBroadcastSending() = compose.lumioSnapshot("ethereum_broadcast_sending") {
        SignatureScanScreen(reading = ReplyReading(9, 9), notice = SCAN_READ, onText = {}, onBack = {}, onCancel = {}, backLabel = "Review", onLock = {})
    }

    // Pairing: the import result

    @Test
    fun pairReviewWhenAlreadyPaired() = compose.lumioSnapshot("pair_review_already_paired") {
        PairReviewScreen(pairing = pairing(withBitcoin = false), alreadyPaired = true, error = null, onSave = {}, onCancel = {}, onLock = {})
    }

    /** The Update page of a pairing that adds one Ethereum account and removes one Solana account of the paired wallet (issue #1901). */
    @Test
    fun pairReviewWhenAlreadyPairedWithAccountChanges() = compose.lumioSnapshot("pair_review_update_accounts") {
        val stored = PairedWallet(
            id = "stored",
            name = "Demo",
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
            createdAtMs = 1L,
            bitcoin = emptyList(),
            evmAccounts = PairFixtures.evmAccounts(1),
            solana = listOf(SolanaAccount.publicKey(PairFixtures.seed, 0)),
        )
        val pairing = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Demo 0"), PairFixtures.ethereumAccount(1, "Trading")))
        val diff = PairAccountDiff.diff(stored, pairing)
        PairReviewScreen(
            pairing = pairing,
            alreadyPaired = true,
            error = null,
            onSave = {},
            onCancel = {},
            onLock = {},
            added = diff.added,
            removed = diff.removed,
        )
    }

    /** The review of a first pairing that carries an Address Book: every entry is New, with its network and full address (issue #1900). */
    @Test
    fun pairReviewFirstPairingWithAddressBook() = compose.lumioSnapshot("pair_review_book_new") {
        val book = listOf(ADDRESS_BOOK_ALICE, ADDRESS_BOOK_COLD, ADDRESS_BOOK_FAUCET)
        PairReviewScreen(
            pairing = pairing(withBitcoin = false).copy(addressBook = book),
            alreadyPaired = false,
            error = null,
            onSave = {},
            onCancel = {},
            onLock = {},
            book = PairBookDiff.diff(emptyList(), book),
        )
    }

    /**
     * The Update page of a re-pairing that moves a kept name to another address, adds one entry, removes two and keeps one: Changed, New, Removed and
     * the unchanged line (issue #1900).
     */
    @Test
    fun pairReviewRepairingWithAddressBookChanges() = compose.lumioSnapshot("pair_review_book_changes") {
        val deposit = ADDRESS_BOOK_ALICE.copy(name = "Exchange deposit")
        val kept = AddressBookEntry("5f0c2a1e-0004", "0x52908400098527886E0F7030069857D2E4169EE7", "Payroll", null)
        val added = AddressBookEntry("5f0c2a1e-0005", "0x8617E340B3D01FA5F11F306F4090FD50E238070D", "Landlord", null)
        val scanned = listOf(deposit.copy(address = "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359"), added, kept)
        PairReviewScreen(
            pairing = pairing(withBitcoin = false).copy(addressBook = scanned),
            alreadyPaired = true,
            error = null,
            onSave = {},
            onCancel = {},
            onLock = {},
            book = PairBookDiff.diff(listOf(deposit, ADDRESS_BOOK_COLD, ADDRESS_BOOK_FAUCET, kept), scanned),
        )
    }

    @Test
    fun pairReviewWhenSaveFails() = compose.lumioSnapshot("pair_review_save_failed") {
        PairReviewScreen(
            pairing = pairing(withBitcoin = false),
            alreadyPaired = false,
            error = PAIR_SAVE_FAILED,
            onSave = {},
            onCancel = {},
            onLock = {},
        )
    }

    @Test
    fun pairReviewWithBitcoinAccounts() = compose.lumioSnapshot("pair_review_bitcoin") {
        PairReviewScreen(pairing = pairing(withBitcoin = true), alreadyPaired = false, error = null, onSave = {}, onCancel = {}, onLock = {})
    }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pairReviewWithBitcoinAccountsLight() = compose.lumioSnapshot("pair_review_bitcoin_light") {
        PairReviewScreen(pairing = pairing(withBitcoin = true), alreadyPaired = false, error = null, onSave = {}, onCancel = {}, onLock = {})
    }

    private fun pairing(withBitcoin: Boolean): PairingPayload {
        val accounts = mutableListOf(PairFixtures.ethereumAccount(0, "Demo 0"))
        if (withBitcoin) {
            val account = BtcWatchOnly.accounts(PairFixtures.seed, BtcNetwork.MAINNET).first { it.scriptType == ScriptType.NATIVE_SEGWIT }
            accounts += PairFixtures.bitcoinAccount(account, "Demo 0")
        }
        return PairingPayload(fingerprint = 0x1a2b3c4dL, name = "Demo", autoNameBase = "Demo", accounts = accounts)
    }

    /** The provider row of a fake provider. [enabled] is the owner's switch, and the other fields are as in [LumioScreenshotTest]. */
    private fun providerRow(
        id: String,
        acceptsKey: Boolean,
        status: ProviderStatus,
        enabled: Boolean = true,
        apiKey: String? = null,
    ) = ProviderRow(
        id = id,
        acceptsKey = acceptsKey,
        enabled = enabled,
        apiKey = apiKey,
        status = status,
    )

    /**
     * Renders [content] in the same frame as [snapshot], runs [open] to show a dialog, and records the dialog window as [name].png. A dialog is
     * its own window, so [snapshot] would leave it out of the frame. The change threshold is the one [snapshot] uses.
     */
    private fun dialogSnapshot(
        name: String,
        title: String,
        open: ComposeContentTestRule.() -> Unit,
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY)) {
                LumenTheme {
                    Box(
                        modifier = Modifier
                            .requiredSize(width = (PHONE_WIDTH_PX / PHONE_DENSITY).dp, height = (PHONE_HEIGHT_PX / PHONE_DENSITY).dp)
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.open()
        // A dialog attaches its window on a later frame, so the clock moves past it before the capture.
        compose.mainClock.advanceTimeBy(DIALOG_SETTLE_MS)
        compose.waitForIdle()
        // The dialog is a root of its own: the one whose descendants hold its title.
        compose.onAllNodes(isRoot()).filterToOne(hasAnyDescendant(hasText(title))).captureRoboImage(
            filePath = "$SCREENSHOT_DIR/$name.png",
            roborazziOptions = RoborazziOptions(
                compareOptions = RoborazziOptions.CompareOptions(changeThreshold = CHANGE_THRESHOLD),
            ),
        )
    }

    private companion object {
        /** The owner's phone, as [snapshot] sizes it: 720 x 1600 px at density 1.75. */
        const val PHONE_WIDTH_PX = 720f
        const val PHONE_HEIGHT_PX = 1600f
        const val PHONE_DENSITY = 1.75f

        /** The share of pixels allowed to differ from a golden, as in the screenshot harness. */
        const val CHANGE_THRESHOLD = 0.0005f

        /** How far the clock moves so that a dialog window has attached. */
        const val DIALOG_SETTLE_MS = 1_000L

        /** A checksummed address, which the unsigned transaction needs. */
        const val RECIPIENT = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
        const val TXID = "3f5e0c9a7b1d2e4f6a8b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f6a7b8c9d0e1f"

        /** The time of the cached Ethereum reads of the portfolio, fixed so the goldens do not change from day to day. */
        const val PORTFOLIO_READ = 1_800_000_000_000L
        // The words the send and pairing routes show. They are copied from SendRoutes, BtcSendRoutes and PairRoutes.
        const val SCAN_READ = "Signature read. Check the transaction, then submit it."
        const val REQUEST_FAILED = "The sign request could not be made. Try again."
        const val BROADCAST_FAILED = "The transaction could not be sent. Check the balance, then try again."
        const val NO_BROWSER = "No browser can open the explorer."
        const val PAIR_SAVE_FAILED = "The pairing could not be saved. Try again."
    }
}
