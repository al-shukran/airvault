package app.lumio.send.solana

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
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.core.solana.SolanaTransaction
import app.lensly.core.wallet.toHex
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.LumioVault
import app.lumio.data.MonotonicClock
import app.lumio.data.config.ProviderConfig
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.provider.Http
import app.lumio.data.provider.solana.CustomSolanaRpc
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.recordBroadcast
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.random.Random
import kotlin.test.assertIs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Solana cancel route itself (#2805 T3), against a local devnet RPC and a real open vault (DeepSeek review of #3279): it reads the nonce value the
 * account's nonce account holds now from the network, offers the cancel while that value is still the send's, and refuses it once it has moved, before any
 * review. A stored attempt that lacks a part the cancel needs gives the route's own words, never the message of the check that refused it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp-port-420dpi")
class SolanaCancelRouteVaultTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val database by lazy { LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "lumio.db")) }
    private val sendNonce = ByteArray(32) { 0x17 }

    /** The nonce value the account's nonce account holds on the network now. A test moves it to say the send, or another transaction, landed. */
    @Volatile private var heldNonce = sendNonce

    /** The key of the paired Solana account, which the nonce account names as its authority. */
    @Volatile private var authority = ByteArray(32)

    @Before
    fun start() {
        server.dispatcher = rpc()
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
    fun aSendWhoseNonceIsStillHeldOffersItsCancel() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Cancel Your 1 SOL Send?")
    }

    @Test
    fun aSendWhoseNonceHasMovedOnTheNetworkOffersNoCancel() {
        val opened = openVaultWithPendingSend()
        heldNonce = ByteArray(32) { 0x18 }
        showRoute(opened)

        awaitText(SolanaCancel.NONCE_USED)
        compose.onAllNodesWithText("Cancel Your 1 SOL Send?").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }

    /**
     * #3294: the node refused the cancel Lensly signed with the send, and Lumio dropped it. Opening Cancel again plans the new cancel 1 micro-lamport per
     * unit above the usual price, so its message is never the refused one, which Lensly's deterministic Ed25519 signature would make the refused
     * transaction again.
     */
    @Test
    fun cancelOpenedAgainAfterTheNodesRefusalIsNeverTheRefusedMessage() {
        val opened = openVaultWithPendingSend(refusedCancel = true)
        showRoute(opened)

        val usual = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT
        awaitText("Cancel Your 1 SOL Send?")
        // The cancel's fee at the raised price; at the usual price it would be the send's own 0.0000059 SOL, the refused cancel's fee.
        awaitText(feeText(usual + 1))
    }

    /** The cancel's fee, as the review writes it, with its Priority Fee at [price] micro-lamports per compute unit. */
    private fun feeText(price: Long): String = "${SolanaSendInput.format(BigInteger.valueOf(SOLANA_FEE_LAMPORTS + SolanaCancel.priorityFee(price)))} SOL"

    @Test
    fun aStoredAttemptThatLacksAPartGivesTheRoutesOwnWords() {
        val opened = openVaultWithPendingSend(keepAsset = false)
        showRoute(opened)

        awaitText(PREPARE_FAILED)
        compose.onAllNodesWithText("The send does not hold its asset.").assertCountEquals(0)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
    }

    private class Opened(val gate: VaultGate, val walletId: String, val accountId: AccountId, val sendId: String)

    /**
     * A vault paired with one wallet whose Solana account 0 holds a pending 1 SOL send at [sendNonce], stored as its first attempt; without its asset when
     * [keepAsset] is false, as a store that lost the part would hold it.
     */
    private fun openVaultWithPendingSend(keepAsset: Boolean = true, refusedCancel: Boolean = false): Opened = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF)
        assertIs<CreateResult.Created>(vault.create(OPENER.toCharArray()))
        val gate = testVaultGate(vault, attach = { LumioVault(it, database) })
        val unlocked = vault.unlock(OPENER.toCharArray())
        assertIs<UnlockResult.Unlocked>(unlocked)
        gate.adopt(unlocked.session, gate.unlockEpoch())
        val payload = PairFixtures.payloadOf(listOf(PairFixtures.solanaAccount(0, "Sol 0")))
        PairedWallets.save(unlocked.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        val wallets = PairedWallets.list(unlocked.session)
        val wallet = wallets.single()
        val accountId = AccountId.of(Networks.SOL_MAINNET, SolanaWallet.addresses.fromPublicKey(Networks.SOL_MAINNET, wallet.solana.single()))
        val account = checkNotNull(loadSolanaSend(wallets, wallet.id, accountId))
        authority = account.key
        val send = SolanaSend.plan(SOLANA_DEVNET, account, ByteArray(32) { 0x21 }, 1_000_000_000L, BigInteger.valueOf(BALANCE), sendNonce, ByteArray(16) { 1 }, true)
        val store = checkNotNull(gate.sessionAttachment() as? LumioVault).attempts
        if (refusedCancel) {
            // The cancel Lensly signed with the send, which the node then refused: Lumio drops it from the attempt (#3174).
            val cancel = checkNotNull(SolanaCancel.presigned(send, signsCancel = true, replacing = false))
            val signed = SolanaSignedCancel(SolanaSignedSend(cancel, SolanaTransaction.signed(listOf(ByteArray(64) { 3 }), cancel.message), "sig"), 0L)
            store.recordSolanaBroadcast(send, setup = false, txid = "S".repeat(87), shown = SolanaAssets.native, presigned = signed)
            store.dropPresignedCancel(send.sendId)
        } else if (keepAsset) {
            store.recordSolanaBroadcast(send, setup = false, txid = "S".repeat(87), shown = SolanaAssets.native)
        } else {
            store.recordBroadcast(
                send.sendId, send.senderAddress, send.network, "S".repeat(87), BigInteger.valueOf(send.feeLamports), AttemptSlot.Solana(sendNonce.toHex()),
                amount = BigInteger.valueOf(send.lamports), recipient = send.recipientAddress,
            )
        }
        Opened(gate, wallet.id, accountId, send.sendId)
    }

    private fun showRoute(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                SolanaCancelRoute(
                    navController = rememberNavController(),
                    gate = opened.gate,
                    mode = NetworkMode.TESTNET,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    sendId = opened.sendId,
                    onLock = {},
                    readScheduler = scheduler(),
                )
            }
        }
    }

    private fun awaitText(text: String) {
        runCatching { compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private fun scheduler(): Scheduler = Scheduler(
        providers = listOf(CustomSolanaRpc("devnet", allowLocalHttp = true)),
        configs = { mapOf(CustomSolanaRpc.idFor("devnet") to ProviderConfig(baseUrl = server.url("/").toString())) },
        http = Http(JsonRpc.newHttp(timeoutMs = 2_000L).client),
        clock = MonotonicClock,
        random = Random(7),
        scope = schedulerScope,
    )

    /** Answers as a Solana RPC does: the account's balance, and its nonce account, initialized with the account as authority and holding [heldNonce]. */
    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            return when {
                body.contains("\"getBalance\"") -> answer("""{"context":{"slot":1},"value":$BALANCE}""")
                body.contains("\"getAccountInfo\"") -> answer("""{"context":{"slot":1},"value":${nonceAccountValue()}}""")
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

    /** The cancel pages need a connection, so the test reports one: Robolectric starts with no network. */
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
        const val PREPARE_FAILED = "The send could not be prepared. Try again."
        const val BALANCE = 5_000_000_000L
        const val WAIT_MS = 10_000L
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
