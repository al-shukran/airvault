package app.lumio.send.solana

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.performScrollTo
import app.lumio.pair.PairAddressBooks
import kotlin.test.assertFalse
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.solana.wallet.SolanaWallet
import app.airvault.core.model.AccountId
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.wallet.toHex
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.LumioVault
import app.lumio.PENDING_UNREADABLE
import app.lumio.data.config.ProviderConfig
import app.lumio.data.config.ProviderConfigStore
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.provider.solana.CustomSolanaRpc
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.recordBroadcast
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.SolanaPendingSend
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Pending Send and Replace Send of a Solana send (#2764 T5), against a local devnet RPC and a real open vault. Lumio keeps no Solana history, so Pending
 * Send reads the outcome from the chain: while the nonce account holds the send's nonce value the attempts are pending; once it has moved, the nonce
 * account's latest transactions show which one used it. It never shows an attempt as pending once the nonce has moved, and names no outcome for a
 * transaction that is not one of the send's (#3359). Replace Send plans a replacement only at the send's nonce value.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class SolanaPendingSendRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val database by lazy { LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "lumio.db")) }
    private val sendNonce = ByteArray(32) { 0x17 }

    /** The nonce value the account's nonce account holds on the network now. A test moves it to say a transaction used the send's nonce. */
    @Volatile private var heldNonce = sendNonce

    /** The key of the paired Solana account, which the nonce account names as its authority. */
    @Volatile private var authority = ByteArray(32)

    /** The latest transactions of the nonce account, newest first: each signature and the fee it paid. Each names the send's nonce value. */
    @Volatile private var nonceHistory: List<Pair<String, Long>> = emptyList()

    /** The transactions of [nonceHistory] that name [heldNonce], the value after the send's, in place of the send's nonce value. */
    @Volatile private var laterTxids: Set<String> = emptySet()

    /** True while the network holds no nonce account for the account: it was closed. */
    @Volatile private var nonceAccountGone = false

    /** True while no provider knows any signature: `getSignatureStatuses` answers null for each. Else each is processed and pending. */
    @Volatile private var unseen = false

    /** True while `getSignatureStatuses` fails (HTTP 500), so no read says whether a provider sees a signature. */
    @Volatile private var statusFails = false

    /** True while `getAccountInfo` fails (HTTP 500), so the nonce account cannot be read. */
    @Volatile private var accountReadFails = false

    /** The transactions `sendTransaction` was sent, as base64, and the signature it answers with. */
    private val sentAgain = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var sendAnswer = SEND_TXID

    /** The SOL send stored by [openVaultWithPendingSend] is a send of this token instead, when set. */
    private var sentToken: TxAsset? = null

    @Before
    fun start() {
        server.dispatcher = rpc()
        server.start()
        goOnline()
    }

    @After
    fun stop() {
        server.close()
        database.close()
    }

    @Test
    fun aSendWhoseNonceIsStillHeldIsPendingWithCancelAndReplace() {
        val opened = openVaultWithPendingSend()
        showPending(opened)

        awaitText("Sending 1 SOL")
        awaitText(SolanaPendingSend.UNTIL_USED)
        awaitText(SolanaPendingSend.NO_EXPIRY)
        awaitText("Cancel This Send")
        awaitText("Replace Send")
    }

    @Test
    fun theSendOfAnotherAccountIsNotShownUnderThisOne() {
        val opened = openVaultWithPendingSend()
        showPending(opened, account = opened.second)

        awaitText(PENDING_UNREADABLE)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }

    @Test
    fun aLandedCancelShowsTheSendCancelledAndWhatTheCancelCost() {
        val opened = openVaultWithPendingSend(cancelOut = true)
        heldNonce = ByteArray(32) { 0x18 }
        nonceHistory = listOf(CANCEL_TXID to 105_000L)
        showPending(opened)

        awaitText("Send Cancelled")
        awaitText("The cancel cost 0.000105 SOL.", substring = true)
        awaitText("The cancel used the nonce. It can no longer land.")
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onAllNodesWithText(EvmPendingSend.PENDING).assertCountEquals(0)
    }

    @Test
    fun aSendThatLandedBeforeItsCancelSaysTheCancelCameTooLate() {
        val opened = openVaultWithPendingSend(cancelOut = true)
        heldNonce = ByteArray(32) { 0x18 }
        nonceHistory = listOf(SEND_TXID to 5_000L)
        showPending(opened)

        awaitText("The Cancel Came Too Late")
        awaitText("Your send used the nonce first. The cancel can no longer land.")
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }

    /** #3359: another transaction used the send's nonce. No attempt is pending any more, and no outcome or fee is claimed for the send. */
    @Test
    fun aNonceUsedByAnotherTransactionEndsPendingSendWithNoOutcome() {
        val opened = openVaultWithPendingSend(cancelOut = true)
        heldNonce = ByteArray(32) { 0x18 }
        nonceHistory = listOf(OTHER_TXID to 5_000L)
        showPending(opened)

        awaitText("Your Send Is No Longer Pending")
        awaitText(SolanaPendingSend.NONCE_USED)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onAllNodesWithText(EvmPendingSend.PENDING).assertCountEquals(0)
        compose.onAllNodesWithText("Send Cancelled").assertCountEquals(0)
    }

    /**
     * The nonce account's newest transaction is a later one, at the value after the send's: the outcome comes from the transaction that names the
     * send's nonce value, the cancel, not from the newest.
     */
    @Test
    fun theOutcomeIsTheTransactionThatNamesTheSendsNonceNotTheNewest() {
        val opened = openVaultWithPendingSend(cancelOut = true)
        heldNonce = ByteArray(32) { 0x18 }
        nonceHistory = listOf(OTHER_TXID to 5_000L, CANCEL_TXID to 105_000L)
        laterTxids = setOf(OTHER_TXID)
        showPending(opened)

        awaitText("Send Cancelled")
        awaitText("The cancel cost 0.000105 SOL.", substring = true)
        compose.onAllNodesWithText(SolanaPendingSend.NONCE_USED).assertCountEquals(0)
    }

    /** The account's nonce account is gone: no attempt can land, so none is shown as pending and neither Cancel nor Replace is offered. */
    @Test
    fun aSendWhoseNonceAccountIsGoneIsNotShownAsPending() {
        val opened = openVaultWithPendingSend()
        nonceAccountGone = true
        showPending(opened)

        awaitText(NONCE_UNUSABLE)
        compose.onAllNodesWithText(SolanaPendingSend.UNTIL_USED).assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        compose.onAllNodesWithText("Replace Send").assertCountEquals(0)
    }

    /** Replace Send of a token send whose token the account's read does not offer says so, as the token send does, and never waits for ever. */
    @Test
    fun replaceOfATokenSendWhoseTokenIsNotOfferedSaysSo() {
        sentToken = TxAsset(contract = MINT, symbol = "USDC", name = "USD Coin", decimals = 6)
        val opened = openVaultWithPendingSend()
        showReplace(opened)

        awaitText("This token cannot be sent from here.")
        compose.onAllNodesWithText("Review Replacement").assertCountEquals(0)
    }

    @Test
    fun replaceSendStartsFromTheSendAtItsNonce() {
        val opened = openVaultWithPendingSend()
        showReplace(opened)

        awaitText("Replace Your 1 SOL Send")
        awaitText("Same Nonce")
        awaitText("Fixed: this is what makes it a replacement")
        awaitText(SolanaPendingSend.UNTIL_USED)
        compose.onNodeWithText("Review Replacement").performClick()

        awaitText("Show to Lensly")
        awaitText("Same as attempt 1")
        awaitText("Solana Devnet")
    }

    /** #3581, #3591: a replacement whose Address Book cannot be read warns on its review, and Show to Lensly stays off until the tick. */
    @Test
    fun aReplacementWhoseAddressBookCannotBeReadWarnsAndWaitsForTheTick() {
        // The words of #3581, written out so the test reads the screen, not the constants it checks.
        val unread = "Lumio could not read your Address Book, so it could not check this address for a lookalike."
        val tick = "I checked this address myself."
        val opened = openVaultWithPendingSend()
        // A books record that does not parse: its version byte is one no Lumio writes.
        checkNotNull(opened.gate.sessionAttachment() as? LumioVault).session.putVaultRecord(PairAddressBooks.NAME, byteArrayOf(9))
        showReplace(opened)
        awaitText("Review Replacement")
        compose.onNodeWithText("Review Replacement").performClick()
        awaitText("Show to Lensly")
        awaitText(unread)
        assertFalse(compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty(), "Show to Lensly is on before the tick.")
        compose.onNodeWithText(tick).performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodes(hasText("Show to Lensly") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun replaceSendOffersNoReplacementOnceTheNonceHasMoved() {
        val opened = openVaultWithPendingSend()
        heldNonce = ByteArray(32) { 0x18 }
        showReplace(opened)

        awaitText(EvmPendingSend.USED_BODY)
        compose.onAllNodesWithText("Review Replacement").assertCountEquals(0)
    }

    /** The nonce moves after Replace Send opened: the review refuses, so no plan at the new nonce, a send of its own, goes to Lensly as a replacement. */
    @Test
    fun aReplacementIsNeverPlannedAtANonceThatMovedAfterItOpened() {
        val opened = openVaultWithPendingSend()
        showReplace(opened)
        awaitText("Replace Your 1 SOL Send")
        heldNonce = ByteArray(32) { 0x18 }
        compose.onNodeWithText("Review Replacement").performClick()

        awaitText(EvmPendingSend.USED_BODY)
        compose.onAllNodesWithText("Show to Lensly").assertCountEquals(0)
    }

    /**
     * #3422: no provider sees the send and the nonce account still holds its nonce, so it can still land. The page says so, offers Send Again, which
     * sends the send's own stored bytes, unchanged, and keeps Cancel This Send.
     */
    @Test
    fun aSendNoProviderSeesOffersSendAgainOfItsOwnBytes() {
        unseen = true
        val opened = openVaultWithPendingSend(withBytes = true)
        showPending(opened)

        awaitText("None of your providers sees this send now, and its nonce is still unused. Send Again sends the same signed transaction again.")
        awaitText(EvmPendingSend.NOT_SEEN)
        compose.onNodeWithText("Cancel This Send").assertExists()
        compose.onNodeWithText(EvmPendingSend.SEND_AGAIN).performClick()

        compose.waitUntil(timeoutMillis = WAIT_MS) { sentAgain.isNotEmpty() }
        assertEquals(listOf(Base64.getEncoder().encodeToString(opened.raw)), sentAgain)
        compose.waitUntil(timeoutMillis = WAIT_MS) { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == app.lumio.SENT_AGAIN }
    }

    /** #3463: a provider counts as taking the transaction only when it reports its signature; another signature is no such report. */
    @Test
    fun aSendAgainAnsweredWithAnotherSignatureSaysNoProviderTookIt() {
        unseen = true
        val opened = openVaultWithPendingSend(withBytes = true)
        sendAnswer = Base58.encode(ByteArray(64) { 8 })
        showPending(opened)

        awaitText(EvmPendingSend.NOT_SEEN)
        compose.onNodeWithText(EvmPendingSend.SEND_AGAIN).performClick()

        compose.waitUntil(timeoutMillis = WAIT_MS) { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == app.lumio.SEND_AGAIN_FAILED }
        assertEquals(listOf(Base64.getEncoder().encodeToString(opened.raw)), sentAgain)
    }

    /** #3422: without the send's bytes the page still says no provider sees it, and offers no Send Again. */
    @Test
    fun aSendNoProviderSeesWithoutItsBytesOffersNoSendAgain() {
        unseen = true
        val opened = openVaultWithPendingSend()
        showPending(opened)

        awaitText("None of your providers sees this send now, and its nonce is still unused.")
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
    }

    /** #3422: a status read that fails is no answer that a provider does not see the send: the page shows it pending, with no Send Again. */
    @Test
    fun aFailedStatusReadOffersNoSendAgain() {
        statusFails = true
        val opened = openVaultWithPendingSend(withBytes = true)
        showPending(opened)

        awaitText(SolanaPendingSend.UNTIL_USED)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(EvmPendingSend.NOT_SEEN).assertCountEquals(0)
    }

    /** #3422: a nonce account that cannot be read gives no evidence that the nonce is unused, so no Send Again is offered. */
    @Test
    fun aNonceReadThatFailsOffersNoSendAgain() {
        unseen = true
        accountReadFails = true
        val opened = openVaultWithPendingSend(withBytes = true)
        showPending(opened)

        awaitText(SolanaPendingSend.UNTIL_USED)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
    }

    /** #3422: a send whose nonce has moved can no longer land, so no provider seeing it never offers Send Again. */
    @Test
    fun aSendWhoseNonceMovedIsNeverOfferedSendAgain() {
        unseen = true
        heldNonce = ByteArray(32) { 0x18 }
        val opened = openVaultWithPendingSend(withBytes = true)
        showPending(opened)

        awaitText(SolanaPendingSend.NONCE_USED)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
    }

    private class Opened(
        val gate: VaultGate,
        val walletId: String,
        val accountId: AccountId,
        val second: AccountId,
        val sendId: String,
        val raw: ByteArray? = null,
    )

    /**
     * A vault paired with one wallet whose Solana account 0 holds a pending 1 SOL send at [sendNonce], stored as its first attempt, and its cancel at the
     * same nonce when [cancelOut]. With [withBytes], the send is stored with its signed bytes, under their signature. The wallet's Solana account 1
     * holds no send.
     */
    private fun openVaultWithPendingSend(cancelOut: Boolean = false, withBytes: Boolean = false): Opened = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF)
        assertIs<CreateResult.Created>(vault.create(OPENER.toCharArray()))
        val gate = testVaultGate(vault, attach = { LumioVault(it, database) })
        val unlocked = vault.unlock(OPENER.toCharArray())
        assertIs<UnlockResult.Unlocked>(unlocked)
        gate.adopt(unlocked.session, gate.unlockEpoch())
        val payload = PairFixtures.payloadOf(listOf(PairFixtures.solanaAccount(0, "Sol 0"), PairFixtures.solanaAccount(1, "Sol 1")))
        PairedWallets.save(unlocked.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        ProviderConfigStore(unlocked.session).save(mapOf(CustomSolanaRpc.idFor("devnet") to ProviderConfig(baseUrl = server.url("/").toString())))
        val wallets = PairedWallets.list(unlocked.session)
        val wallet = wallets.single()
        val (first, second) = wallet.solana.map { AccountId.of(Networks.SOL_MAINNET, SolanaWallet.addresses.fromPublicKey(Networks.SOL_MAINNET, it)) }
        val account = checkNotNull(loadSolanaSend(wallets, wallet.id, first))
        authority = account.key
        val send = SolanaSend.plan(SOLANA_DEVNET, account, ByteArray(32) { 0x21 }, 1_000_000_000L, BigInteger.valueOf(BALANCE), sendNonce, ByteArray(16) { 1 }, true)
        val store = checkNotNull(gate.sessionAttachment() as? LumioVault).attempts
        val token = sentToken
        val raw = if (withBytes) app.lensly.core.solana.SolanaTransaction.signed(listOf(ByteArray(64) { 7 }), send.message) else null
        if (raw != null) {
            sendAnswer = Base58.encode(ByteArray(64) { 7 })
            store.recordSolanaBroadcast(send, setup = false, txid = sendAnswer, shown = SolanaAssets.native, raw = raw)
        } else if (token == null) {
            store.recordSolanaBroadcast(send, setup = false, txid = SEND_TXID, shown = SolanaAssets.native)
        } else {
            store.recordBroadcast(
                send.sendId, send.senderAddress, send.network, SEND_TXID, BigInteger.valueOf(SOLANA_FEE_LAMPORTS), AttemptSlot.Solana(sendNonce.toHex()),
                amount = BigInteger.valueOf(1_000_000L), asset = token, recipient = send.recipientAddress, feeDetail = AttemptFeeDetail.Solana(0L),
            )
        }
        if (cancelOut) {
            store.recordBroadcast(
                send.sendId, send.senderAddress, send.network, CANCEL_TXID, BigInteger.valueOf(SOLANA_FEE_LAMPORTS), AttemptSlot.Solana(sendNonce.toHex()),
                kind = AttemptKind.CANCEL, amount = BigInteger.ZERO, asset = null, recipient = send.senderAddress, feeDetail = AttemptFeeDetail.Solana(100_000L),
            )
        }
        Opened(gate, wallet.id, first, second, send.sendId, raw)
    }

    private fun showPending(opened: Opened, account: AccountId = opened.accountId) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                SolanaPendingSendRoute(
                    navController = rememberNavController(),
                    gate = opened.gate,
                    walletId = opened.walletId,
                    account = account,
                    mode = NetworkMode.TESTNET,
                    sendId = opened.sendId,
                    onLock = {},
                )
            }
        }
    }

    private fun showReplace(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                SolanaSendRoute(
                    navController = rememberNavController(),
                    gate = opened.gate,
                    walletId = opened.walletId,
                    accountId = opened.accountId,
                    mode = NetworkMode.TESTNET,
                    onLock = {},
                    replaceSendId = opened.sendId,
                )
            }
        }
    }

    private fun awaitText(text: String, substring: Boolean = false) {
        runCatching {
            compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    /**
     * Answers as a Solana RPC does: the account's balance; its nonce account, initialized with the account as authority and holding [heldNonce]; a
     * pending status for each signature, none while [unseen]; the signature [sendAnswer] for a sent transaction; and the nonce account's history from
     * [nonceHistory].
     */
    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            return when {
                body.contains("\"getBalance\"") -> answer("""{"context":{"slot":1},"value":$BALANCE}""")
                body.contains("\"getAccountInfo\"") && accountReadFails -> MockResponse.Builder().code(500).build()
                body.contains("\"getAccountInfo\"") -> answer("""{"context":{"slot":1},"value":${if (nonceAccountGone) "null" else nonceAccountValue()}}""")
                body.contains("\"getSignatureStatuses\"") && statusFails -> MockResponse.Builder().code(500).build()
                body.contains("\"getSignatureStatuses\"") && unseen -> answer("""{"context":{"slot":1},"value":[null]}""")
                body.contains("\"getSignatureStatuses\"") ->
                    answer("""{"context":{"slot":1},"value":[{"slot":1,"confirmations":0,"err":null,"confirmationStatus":"processed"}]}""")
                body.contains("\"sendTransaction\"") -> {
                    sentAgain += Regex("\"params\":\\[\"([A-Za-z0-9+/=]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                    answer("\"$sendAnswer\"")
                }
                body.contains("\"getSignaturesForAddress\"") -> answer(
                    nonceHistory.joinToString(",", "[", "]") { (signature, _) ->
                        """{"signature":"$signature","slot":$SLOT,"err":null,"blockTime":1700000000}"""
                    },
                )
                body.contains("\"getTransaction\"") -> {
                    val fee = nonceHistory.firstOrNull { body.contains(it.first) }?.second ?: 5_000L
                    val named = if (laterTxids.any { body.contains(it) }) heldNonce else sendNonce
                    answer(
                        """{"slot":$SLOT,"blockTime":1700000000,"meta":{"err":null,"fee":$fee,"preBalances":[],"postBalances":[]},""" +
                            """"transaction":{"message":{"accountKeys":[],"recentBlockhash":"${Base58.encode(named)}"},"signatures":[]}}""",
                    )
                }
                else -> MockResponse.Builder().code(500).build()
            }
        }
    }

    private fun nonceAccountValue(): String {
        val data = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(1).put(authority).put(heldNonce).putLong(5_000L).array()
        return """{"data":["${Base64.getEncoder().encodeToString(data)}","base64"],"owner":"11111111111111111111111111111111",""" +
            """"lamports":1447680,"executable":false,"rentEpoch":0,"space":80}"""
    }

    private fun answer(result: String) = MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()

    /** The pages need a connection, so the test reports one: Robolectric starts with no network. */
    private fun goOnline() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(true)
        val network = checkNotNull(manager.activeNetwork)
        val internet = NetworkCapabilities()
        NetworkCapabilities::class.java.getMethod("addCapability", Int::class.javaPrimitiveType)
            .invoke(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(network, internet)
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val BALANCE = 5_000_000_000L
        const val SLOT = 301_447_912L
        const val WAIT_MS = 10_000L
        val SEND_TXID = "S".repeat(87)
        val CANCEL_TXID = "C".repeat(87)
        val OTHER_TXID = "T".repeat(87)
        const val MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
