package app.lumio

import androidx.activity.ComponentActivity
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
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.btc.BtcCancel
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSendPlan
import app.lumio.btc.BtcSpendable
import app.lumio.btc.EsploraTxStatus
import app.lumio.btc.networkId
import app.lumio.data.MonotonicClock
import app.lumio.data.config.Limits
import app.lumio.data.config.ProviderConfig
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.FeeEstimates
import app.lumio.data.provider.Http
import app.lumio.data.provider.Kind
import app.lumio.data.provider.OpKey
import app.lumio.data.provider.Ops
import app.lumio.data.provider.Provider
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Request
import app.lumio.data.provider.Trait
import app.lumio.data.provider.Tx
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.txIdOf
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pending Send of a Bitcoin send against a real open vault and a fake Bitcoin server (#2764 T4): it shows only the attempts of the account it opens
 * under, shows the outcome once the history holds an attempt in a block, and never shows an attempt as pending once the server shows one in a block
 * before the history holds it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class BtcPendingSendRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val testnet4 = BtcNetwork.TESTNET4
    private val net: NetworkId = testnet4.networkId()
    private val keys = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT)
    private val watch = keys.watchOnly()
    private val second = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).watchOnly()
    private val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 2).receiveAddress(5)
    private val coin = BtcCoin(BtcFixtures.funding(keys, 0, 0, 40_000_000, 1), 0, 0, 0)
    private val sendTxid = "b".repeat(64)
    private val cancelTxid = "c".repeat(64)

    /** The pending send: 0.3 BTC from the account's one coin at 3 sat/vB. */
    private val send: BtcSendPlan = BtcSend.plan(watch, BtcSpendable(listOf(coin), nextChangeIndex = 0), recipient, 30_000_000, 3.0)

    /** What the server answers for each transaction: in the block [BLOCK_HASH] at height 100 when it holds the txid, else not in a block. */
    private val inBlock: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }
    private val gate: VaultGate by lazy {
        testVaultGate(Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF), attach = { LumioVault(it, database) })
    }
    private val scheduler by lazy {
        Scheduler(
            providers = listOf(BitcoinServer()),
            configs = { emptyMap() },
            http = Http(OkHttpClient()),
            clock = MonotonicClock,
            random = Random(7),
            scope = scope,
        )
    }

    @After
    fun stop() {
        scope.cancel()
        database.close()
    }

    @Test
    fun aPendingSendShowsItsAttemptAndCancelThisSend() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Sending 0.3 BTC")
        awaitText("Cancel This Send")
        awaitText("Waiting for a block.")
    }

    @Test
    fun theSendOfAnotherAccountIsNotShownUnderThisOne() {
        val opened = openVaultWithPendingSend()
        showRoute(opened, account = AccountId.of(net.chain, second.receiveAddress(0)))

        awaitText(PENDING_UNREADABLE)
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size, "The send of account 1 shows under account 2.")
    }

    @Test
    fun aConfirmedCancelInTheHistoryShowsTheSendCancelled() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.PENDING), row(cancelTxid, TxStatus.CONFIRMED))) }
        showRoute(opened)

        awaitText("Send Cancelled")
        awaitText("Replaced")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
    }

    @Test
    fun anAttemptTheServerShowsInABlockBeforeTheHistoryEndsPendingSend() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        inBlock += cancelTxid
        showRoute(opened)

        awaitText("Your Send Is No Longer Pending")
        awaitText(BtcCancel.CONFIRMED)
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Pending").fetchSemanticsNodes().size, "An attempt in a block is shown as pending.")
    }

    /** A Bitcoin server that answers the status of each transaction from [inBlock], the block at height 100, and no fee estimate. */
    private inner class BitcoinServer : Provider {
        override val id = "blockstream"
        override val kind = Kind.DATA
        override val traits = setOf(Trait.KEYLESS)

        override fun supports(net: NetworkId, op: OpKey, cfg: ProviderConfig): Boolean =
            net == this@BtcPendingSendRouteTest.net && op in setOf(Ops.BTC_TX, Ops.BTC_FEE_ESTIMATES, OpKey.on(net, "block"))

        override fun defaultLimits(cfg: ProviderConfig): Limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 100)

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> execute(req: Request<T>, cfg: ProviderConfig, http: Http): T = when (req) {
            is Tx -> if (req.txid in inBlock) {
                EsploraTxStatus(req.txid, confirmed = true, blockHeight = 100L, blockHash = BLOCK_HASH, blockTimeSec = 1L)
            } else {
                EsploraTxStatus(req.txid, confirmed = false, blockHeight = null, blockHash = null, blockTimeSec = null)
            }
            is BlockHashAt -> BLOCK_HASH
            is FeeEstimates -> throw ProviderError.NotFound()
            else -> throw ProviderError.NotFound()
        } as T
    }

    private class Opened(val vault: LumioVault, val walletId: String, val accountId: AccountId)

    /** A vault paired with the test key's first two testnet4 Bitcoin accounts, holding [send] of the first as its first attempt. */
    private fun openVaultWithPendingSend(): Opened = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray()))
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        val payload = PairFixtures.payloadOf(listOf(PairFixtures.bitcoinAccount(watch, "Savings"), PairFixtures.bitcoinAccount(second, "Spending")))
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        val wallet = assertNotNull(PairedWallets.list(vault.session).singleOrNull())
        vault.attempts.recordBtcBroadcast(send, sendTxid)
        Opened(vault, wallet.id, AccountId.of(net.chain, watch.receiveAddress(0)))
    }

    /** The cancel of [send] at 22 sat/vB, stored as its second attempt. */
    private fun recordCancel(opened: Opened) = runBlocking {
        val attempts = opened.vault.attempts.attempts(send.sendId)
        val pool = BtcSpendable(emptyList(), nextChangeIndex = 1, heldByPendingSend = true, pendingCoins = mapOf(sendTxid to send.coins))
        opened.vault.attempts.recordBtcBroadcast(BtcCancel.plan(watch, pool, attempts, 22.0), cancelTxid, AttemptKind.CANCEL)
    }

    private fun row(hash: String, status: TxStatus): LumioTx = LumioTx(
        id = txIdOf(net, hash),
        network = net,
        account = watch.receiveAddress(0),
        hash = hash,
        timestampMs = 1_000L,
        asset = TxAsset(null, "BTC", "Bitcoin", 8),
        amount = BigInteger.valueOf(send.amountSats),
        direction = TxDirection.OUT,
        fee = null,
        counterparty = recipient,
        status = status,
        confirmations = if (status == TxStatus.PENDING) 0L else 1L,
        blockNumber = if (status == TxStatus.PENDING) null else 100L,
        inputData = null,
        memo = null,
    )

    private fun showRoute(opened: Opened, account: AccountId = opened.accountId) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                BtcPendingSendRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    walletId = opened.walletId,
                    account = account,
                    mode = NetworkMode.TESTNET,
                    sendId = send.sendId,
                    onLock = {},
                    readScheduler = scheduler,
                )
            }
        }
    }

    private fun awaitText(text: String) {
        runCatching { compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WAIT_MS = 15_000L
        val BLOCK_HASH = "f".repeat(64)
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
