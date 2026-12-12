package app.lumio.btc

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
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
import app.lumio.BtcCancelRoute
import app.lumio.addressStatsOf
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.data.MonotonicClock
import app.lumio.data.db.LumioDatabase
import app.lumio.data.esplora.MempoolProvider
import app.lumio.data.net.Networks
import app.lumio.data.provider.Http
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.provider.FeeEstimates
import app.lumio.data.sched.Priority
import app.lumio.data.tx.recordBroadcast
import app.lumio.send.cancel.ReplacementFee
import app.lumio.ui.send.FeeStop
import app.lumio.ui.send.stopRate
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Transaction
import java.io.File
import java.math.BigInteger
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

/**
 * The Bitcoin cancel route itself (#3284), against a local Esplora and a real open vault. The route reads the pending send's attempt from the vault
 * its gate holds and the account's coins from the server, and shows the route's own words when the stored attempt lacks its amount, never the
 * message of the check that refused it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class BtcCancelRouteVaultTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val funding = BtcFixtures.funding(account, 0, 0, 100_000L)
    private val coin = BtcCoin(funding, 0, 0, 0)
    private val fake = FakeEsplora()
    private val raw = mutableMapOf<String, String>()
    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }

    @Before
    fun start() {
        val address = watch.receiveAddress(0)
        fake.blocks[850_000L] = LISTED_BLOCK
        // The coin is confirmed at receive address 0, and the pending send spends it without a block yet.
        fake.stats[address] = addressJson(chain = side(fundedSum = 100_000L, fundedCount = 1, txCount = 1))
        fake.utxos[address] = """[{"txid":"${funding.txid}","vout":0,"value":100000,"status":{"confirmed":true,"block_height":850000,"block_hash":"$LISTED_BLOCK"}}]"""
        fake.txs[address] = """[{"txid":"$PENDING_TXID","vin":[{"txid":"${funding.txid}","vout":0,"prevout":{"scriptpubkey_address":"$address","value":100000}}],""" +
            """"vout":[{"scriptpubkey_address":"${watch.receiveAddress(1)}","value":99000}],"status":{"confirmed":false}}]"""
        raw[funding.txid.toString()] = Transaction.write(funding).toHex()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val parts = request.target.split("/")
                return if (parts.size == 5 && parts[2] == "tx" && parts[4] == "hex") {
                    raw[parts[3]]?.let { MockResponse.Builder().body(it).build() } ?: MockResponse.Builder().code(404).build()
                } else {
                    fake.dispatch(request)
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
    fun aStoredAttemptThatLacksItsAmountGivesTheRoutesOwnWords() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText(PREPARE_FAILED)
        compose.onAllNodesWithText("The send does not hold its amount.").assertCountEquals(0)
    }

    /**
     * PR #3301 review (lane A, finding 2): the route hands the cancels the node refused to the flow. With the transaction the route plans stored as
     * refused, the review opens with the cancel that pays 1 sat more, never the refused one.
     */
    @Test
    fun theRouteNeverOpensWithACancelTheNodeRefused() {
        val opened = openVaultWithPendingSend(withAmount = true)
        val planned = plannedCancel(opened)
        val vault = checkNotNull(opened.gate.sessionAttachment() as? LumioVault)
        runBlocking { vault.attempts.addRefusedCancel(SEND_ID, Transaction.write(planned.tx)) }
        showRoute(opened)

        awaitText(btcText(planned.feeSats + 1))
        compose.onAllNodesWithText(btcText(planned.feeSats)).assertCountEquals(0)
    }

    /**
     * #3457: a send no provider holds any more (no unconfirmed transaction of the account spends its coin) can still confirm while its coin is unspent.
     * The route opens the cancel review, the cancel spending that coin as an unspent coin of the account, never the words that it could not be prepared.
     */
    @Test
    fun aSendThatLeftThePoolWithItsCoinUnspentOpensTheCancelReview() {
        fake.txs.remove(watch.receiveAddress(0))
        val opened = openVaultWithPendingSend(withAmount = true)
        val planned = plannedCancel(opened)
        assertEquals(listOf(outpointOf(coin)), planned.coins.map(::outpointOf))
        showRoute(opened)

        awaitText(btcText(planned.feeSats))
        compose.onAllNodesWithText(PREPARE_FAILED).assertCountEquals(0)
    }

    /** #3457: once the send's coin is spent (it confirmed, or another transaction took it), the route builds no cancel. */
    @Test
    fun aSendWhoseCoinIsSpentOpensNoCancel() {
        fake.txs.remove(watch.receiveAddress(0))
        fake.utxos[watch.receiveAddress(0)] = "[]"
        val opened = openVaultWithPendingSend(withAmount = true)
        showRoute(opened)

        awaitText(PREPARE_FAILED)
    }

    /** The cancel the route plans for [opened], read the way the route reads it: the account's coins, the Fast rate raised to replace the send. */
    private fun plannedCancel(opened: Opened): BtcSendPlan = runBlocking {
        val vault = checkNotNull(opened.gate.sessionAttachment() as? LumioVault)
        val net = BtcNetwork.TESTNET4.networkId()
        val reads = scheduler()
        val attempts = vault.attempts.attempts(SEND_ID)
        val spendable = BtcSend.spendable(watch, reads, vault.addressStatsOf(net))
        val suggested = BtcSend.feeSuggestion(runCatching { reads.run(FeeEstimates(net), Priority.FOREGROUND) }.getOrNull()).satPerVb
        val probe = BtcCancel.plan(watch, spendable, attempts, BtcSendInput.feeRate("1"))
        val start = checkNotNull(ReplacementFee.bitcoinCancelRate(stopRate(suggested, FeeStop.Fast), attempts, probe.vsize))
        BtcCancel.plan(watch, spendable, attempts, start)
    }

    private class Opened(val gate: VaultGate, val walletId: String)

    /** A vault paired with the testnet4 account, holding the pending send [SEND_ID] as its first attempt, stored with its amount when [withAmount]. */
    private fun openVaultWithPendingSend(withAmount: Boolean = false): Opened = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF)
        assertIs<CreateResult.Created>(vault.create(OPENER.toCharArray()))
        val gate = testVaultGate(vault, attach = { LumioVault(it, database) })
        val unlocked = vault.unlock(OPENER.toCharArray())
        assertIs<UnlockResult.Unlocked>(unlocked)
        gate.adopt(unlocked.session, gate.unlockEpoch())
        val payload = PairFixtures.payloadOf(listOf(PairFixtures.bitcoinAccount(watch, "Bitcoin")))
        PairedWallets.save(unlocked.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        val wallet = PairedWallets.list(unlocked.session).single()
        val store = checkNotNull(gate.sessionAttachment() as? LumioVault).attempts
        store.recordBroadcast(
            SEND_ID, watch.receiveAddress(0), BtcNetwork.TESTNET4.networkId(), PENDING_TXID, BigInteger.valueOf(282L),
            AttemptSlot.Bitcoin(listOf(outpointOf(coin))), AttemptKind.SEND, feeDetail = AttemptFeeDetail.Bitcoin(141L),
            amount = BigInteger.valueOf(99_000L).takeIf { withAmount }, recipient = watch.receiveAddress(1).takeIf { withAmount },
        )
        Opened(gate, wallet.id)
    }

    private fun showRoute(opened: Opened) {
        val reads = scheduler()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    BtcCancelRoute(
                        navController = rememberNavController(),
                        gate = opened.gate,
                        walletId = opened.walletId,
                        account = AccountId.of(Networks.BTC_TESTNET4, watch.receiveAddress(0)),
                        mode = NetworkMode.TESTNET,
                        sendId = SEND_ID,
                        onLock = {},
                        readScheduler = reads,
                    )
                }
            }
        }
    }

    private fun scheduler(): Scheduler = Scheduler(
        providers = listOf(MempoolProvider(bases = mapOf("testnet4" to server.url("/api").toString()))),
        configs = { emptyMap() },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(11),
        scope = schedulerScope,
    )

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
        const val SEND_ID = "btc-pending-send"
        const val PREPARE_FAILED = "The send could not be prepared. Try again."
        const val WAIT_MS = 10_000L
        val LISTED_BLOCK = "d".repeat(64)
        val PENDING_TXID = "b".repeat(64)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
