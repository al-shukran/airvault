package app.lumio.btc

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
import app.airvault.core.model.AccountId
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.testVaultGate
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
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
import app.lumio.BtcPendingSendRoute
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.SENT_AGAIN
import app.lumio.data.MonotonicClock
import app.lumio.data.db.LumioDatabase
import app.lumio.data.esplora.MempoolProvider
import app.lumio.data.net.Networks
import app.lumio.data.provider.Http
import app.lumio.data.sched.Scheduler
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.recordBtcBroadcast
import app.lumio.transactions.EvmPendingSend
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Transaction
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * Send Again on Pending Send of a Bitcoin send (#3422), against a local Esplora and a real open vault. When no provider holds the send and its coins are
 * still the account's unspent coins, the page says so and Send Again sends the send's own stored bytes, unchanged. A read that fails, a provider that
 * holds the send, or coins that are spent or cannot be read is no such evidence, and offers no Send Again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class BtcPendingSendAgainTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val recipient = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, accountIndex = 2).receiveAddress(5)
    private val funding = BtcFixtures.funding(account, 0, 0, 100_000L)
    private val coin = BtcCoin(funding, 0, 0, 0)
    private val send: BtcSendPlan = BtcSend.plan(watch, BtcSpendable(listOf(coin), nextChangeIndex = 0), recipient, 30_000L, 2.0)

    /** The send's bytes: its transaction, which the server is sent as it is. Lumio does not check them again before it sends them. */
    private val raw = Transaction.write(send.tx)
    private val txid = send.tx.txid.toString()
    private val fake = FakeEsplora()
    private val previous = mutableMapOf<String, String>()
    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }

    /** What the server answers for the send's transaction: 404 (it does not know it) while null, else [PENDING] or [UNREADABLE]. */
    @Volatile private var sendRead: String? = null

    /** The bodies of every broadcast the server was sent. */
    private val posted = CopyOnWriteArrayList<String>()

    @Before
    fun start() {
        val address = watch.receiveAddress(0)
        fake.blocks[850_000L] = LISTED_BLOCK
        // The coin is confirmed at receive address 0, and no transaction of the account spends it: the server lets the send go.
        fake.stats[address] = addressJson(chain = side(fundedSum = 100_000L, fundedCount = 1, txCount = 1))
        fake.utxos[address] = """[{"txid":"${funding.txid}","vout":0,"value":100000,"status":{"confirmed":true,"block_height":850000,"block_hash":"$LISTED_BLOCK"}}]"""
        previous[funding.txid.toString()] = Transaction.write(funding).toHex()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val parts = request.target.split("/")
                return when {
                    request.method == "POST" && request.target == "/api/tx" -> {
                        posted += request.body?.utf8().orEmpty()
                        MockResponse.Builder().body(txid).build()
                    }
                    parts.size == 5 && parts[2] == "tx" && parts[4] == "hex" ->
                        previous[parts[3]]?.let { MockResponse.Builder().body(it).build() } ?: MockResponse.Builder().code(404).build()
                    parts.size == 4 && parts[2] == "tx" && parts[3] == txid -> when (sendRead) {
                        null -> MockResponse.Builder().code(404).build()
                        PENDING -> MockResponse.Builder().body("""{"txid":"$txid","status":{"confirmed":false}}""").build()
                        else -> MockResponse.Builder().body("not a transaction").build()
                    }
                    else -> fake.dispatch(request)
                }
            }
        }
        server.start()
        goOnline()
    }

    @After
    fun stop() {
        schedulerScope.cancel()
        server.close()
        database.close()
    }

    @Test
    fun aSendNoProviderSeesOffersSendAgainOfItsOwnBytes() {
        val opened = openVaultWithPendingSend(withBytes = true)
        showRoute(opened)

        awaitText("None of your providers sees this send now, and its coins are still unspent. Send Again sends the same signed transaction again.")
        awaitText(EvmPendingSend.NOT_SEEN)
        // The cancel spends the coins of a pending attempt, so none is offered while no provider holds one.
        compose.onAllNodesWithText(EvmPendingSend.CANCEL).assertCountEquals(0)
        compose.onNodeWithText(EvmPendingSend.SEND_AGAIN).performClick()

        compose.waitUntil(timeoutMillis = WAIT_MS) { posted.isNotEmpty() }
        assertEquals(listOf(raw.toHex()), posted)
        compose.waitUntil(timeoutMillis = WAIT_MS) { ShadowToast.getTextOfLatestToast() == SENT_AGAIN }
    }

    @Test
    fun aSendNoProviderSeesWithoutItsBytesOffersNoSendAgain() {
        val opened = openVaultWithPendingSend(withBytes = false)
        showRoute(opened)

        awaitText("None of your providers sees this send now, and its coins are still unspent.")
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
    }

    @Test
    fun aProviderThatHoldsTheSendOffersNoSendAgain() {
        sendRead = PENDING
        val opened = openVaultWithPendingSend(withBytes = true)
        showRoute(opened)

        awaitText(EvmPendingSend.WAITING)
        awaitText(EvmPendingSend.CANCEL)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
    }

    /** An answer that cannot be read is a failed read, never an answer that the server does not know the send, while the coins read fine. */
    @Test
    fun aFailedReadOfTheSendOffersNoSendAgain() {
        sendRead = UNREADABLE
        val opened = openVaultWithPendingSend(withBytes = true)
        showRoute(opened)

        awaitText(EvmPendingSend.WAITING)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(EvmPendingSend.NOT_SEEN).assertCountEquals(0)
    }

    @Test
    fun spentCoinsOfferNoSendAgain() {
        fake.utxos[watch.receiveAddress(0)] = "[]"
        val opened = openVaultWithPendingSend(withBytes = true)
        showRoute(opened)

        awaitText(EvmPendingSend.WAITING)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(EvmPendingSend.NOT_SEEN).assertCountEquals(0)
    }

    @Test
    fun coinsThatCannotBeReadOfferNoSendAgain() {
        fake.failingUtxos += watch.receiveAddress(0)
        val opened = openVaultWithPendingSend(withBytes = true)
        showRoute(opened)

        awaitText(EvmPendingSend.WAITING)
        compose.onAllNodesWithText("Send Again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(EvmPendingSend.NOT_SEEN).assertCountEquals(0)
    }

    private class Opened(val gate: VaultGate, val walletId: String)

    /** A vault paired with the testnet4 account, holding [send] as its first attempt, with its bytes when [withBytes]. */
    private fun openVaultWithPendingSend(withBytes: Boolean): Opened = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF)
        assertIs<CreateResult.Created>(vault.create(OPENER.toCharArray()))
        val gate = testVaultGate(vault, attach = { LumioVault(it, database) })
        val unlocked = vault.unlock(OPENER.toCharArray())
        assertIs<UnlockResult.Unlocked>(unlocked)
        gate.adopt(unlocked.session, gate.unlockEpoch())
        val payload = PairFixtures.payloadOf(listOf(PairFixtures.bitcoinAccount(watch, "Bitcoin")))
        PairedWallets.save(unlocked.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        val wallet = PairedWallets.list(unlocked.session).single()
        checkNotNull(gate.sessionAttachment() as? LumioVault).attempts.recordBtcBroadcast(send, txid, raw = raw.takeIf { withBytes })
        Opened(gate, wallet.id)
    }

    private fun showRoute(opened: Opened) {
        val reads = Scheduler(
            providers = listOf(MempoolProvider(bases = mapOf("testnet4" to server.url("/api").toString()))),
            configs = { emptyMap() },
            http = Http(OkHttpClient()),
            clock = MonotonicClock,
            random = Random(11),
            scope = schedulerScope,
        )
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BtcPendingSendRoute(
                        navController = rememberNavController(),
                        gate = opened.gate,
                        walletId = opened.walletId,
                        account = AccountId.of(Networks.BTC_TESTNET4, watch.receiveAddress(0)),
                        mode = NetworkMode.TESTNET,
                        sendId = send.sendId,
                        onLock = {},
                        readScheduler = reads,
                    )
                }
            }
        }
    }

    private fun awaitText(text: String) {
        runCatching { compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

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
        const val WAIT_MS = 15_000L
        const val PENDING = "pending"
        const val UNREADABLE = "unreadable"
        val LISTED_BLOCK = "d".repeat(64)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
