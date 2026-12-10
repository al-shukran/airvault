package app.lumio.send.algorand

import android.content.Context
import android.content.Intent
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
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.algorandMainnet
import app.airvault.chains.algorand.bytesToSign
import app.airvault.core.model.AccountId
import app.airvault.core.model.Curve
import app.lensly.DebugBtcFixture
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.app.export.accountSteps
import app.lensly.app.export.keyExport
import app.lensly.app.isolated
import app.lensly.app.testVaultGate
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.ur.AlgoSignatureEncoder
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.components.groupAddress
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.createFirstVault
import app.lumio.data.MonotonicClock
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.Http
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.provider.algorand.AlgorandAlgod
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.recordBroadcast
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.ui.send.EvmCancelCopy
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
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
 * The Algorand cancel route itself (#2797), against a local algod and a real open vault: it reads the send's attempts from the vault the gate holds,
 * builds the cancel on the network of the mode for the account of the route, stores the cancel it broadcasts in that vault as the send's CANCEL attempt,
 * refuses a send that reads as confirmed before its review, and reads the send again when the node refuses the cancel (#3193).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class AlgorandCancelRouteVaultTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val schedulerScope = CoroutineScope(SupervisorJob())
    private val posts = AtomicInteger()

    // What the local algod answers now. A test changes them between two reads.
    @Volatile private var sendConfirmed = false

    @Volatile private var refuseBroadcast = false

    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val signer: ByteArray = privateKey.generatePublicKey().encoded
    private val address = AlgoAddress.encode(signer)
    private val recipient = ByteArray(32) { 0x42 }
    private val requestId = ByteArray(16) { 7 }
    private val sendTxid = "S".repeat(52)
    private val replaceTxid = "R".repeat(52)
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = java.util.Base64.getDecoder().decode(GENESIS_HASH),
        lastRound = ROUND,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val funds = AlgorandFunds(BigInteger.valueOf(BALANCE), params)
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }
    private val gate: VaultGate by lazy {
        testVaultGate(Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF), attach = { LumioVault(it, database) })
    }

    @Before
    fun start() {
        server.dispatcher = algod()
        server.start()
        goOnline()
        DebugBtcFixture.take()
    }

    @After
    fun stop() {
        DebugBtcFixture.take()
        schedulerScope.cancel()
        server.close()
        database.close()
    }

    @Test
    fun theRouteStoresTheCancelItSendsInTheOpenVault() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Cancel Your 1 ALGO Send?")
        compose.onNodeWithText("Algorand Testnet").assertExists()
        compose.onAllNodesWithText(ALSO_STOPS).assertCountEquals(0)
        scanReply(replySigning(cancelOf(opened)))

        awaitText("Your Cancel Is on Its Way")
        assertEquals(1, posts.get())
        val stored = runBlocking { opened.vault.attempts.attempts(opened.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        assertEquals(stored.first().slot, stored.last().slot, "the cancel holds the send's lease and rounds")
    }

    @Test
    fun aSendThatReadsAsConfirmedIsRefusedBeforeItsReview() {
        val opened = openVaultWithPendingSend()
        sendConfirmed = true
        showRoute(opened)

        awaitText(AlgorandCancel.CONFIRMED)
        compose.onAllNodesWithText("Cancel This Send").assertCountEquals(0)
        assertEquals(0, posts.get())
    }

    /** The send confirms while the cancel is signed: the node refuses the cancel, the route reads the send again, and the page is final (#3193). */
    @Test
    fun aCancelRefusedAfterTheSendConfirmedIsFinal() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)
        awaitText("Cancel Your 1 ALGO Send?")
        val cancel = cancelOf(opened)

        sendConfirmed = true
        refuseBroadcast = true
        scanReply(replySigning(cancel))

        awaitText(EvmCancelCopy.USED_HEADING)
        compose.onNodeWithText(AlgorandCancel.CONFIRMED).assertExists()
        compose.onAllNodesWithText("Try Again").assertCountEquals(0)
        assertEquals(1, posts.get())
        assertEquals(listOf(AttemptKind.SEND), runBlocking { opened.vault.attempts.attempts(opened.sendId) }.map { it.kind })
    }

    /**
     * #3360: a send placed in the pending send's lease is stored as its REPLACE attempt. The route's review names that send, the newest attempt that is
     * not a cancel: its amount, and its recipient with the name the wallet gives that address, not the first send's.
     */
    @Test
    fun theReviewAfterALeaseSendNamesTheNewestAttempt() {
        val opened = openVaultWithPendingSend()
        val first = runBlocking { opened.vault.attempts.attempts(opened.sendId) }.single()
        runBlocking {
            opened.vault.attempts.recordBroadcast(
                opened.sendId, address, ALGORAND_TESTNET, replaceTxid, BigInteger.valueOf(2_000L), first.slot, AttemptKind.REPLACE,
                amount = BigInteger.valueOf(3_000_000L), asset = first.asset, recipient = address, feeDetail = AttemptFeeDetail.Algorand,
            )
        }
        showRoute(opened)

        awaitText("Cancel Your 3 ALGO Send?")
        awaitText("To ${groupAddress(address)} · ${isolated("Algo 0")}")
        compose.onAllNodesWithText("Cancel Your 1 ALGO Send?").assertCountEquals(0)
        // #3382: the cancel takes the lease of both attempts, so the review says it also stops the other one.
        compose.onNodeWithText(ALSO_STOPS).assertExists()
    }

    @Test
    fun aStoredAttemptThatLacksItsAssetGivesTheRoutesOwnWords() {
        val opened = openVaultWithPendingSend(keepAsset = false)
        showRoute(opened)

        awaitText("The send could not be prepared. Try again.")
        compose.onAllNodesWithText("The send does not hold its asset.").assertCountEquals(0)
    }

    /**
     * #3294 (Algorand, comment of PR #3303): after the node refused a cancel, opening Cancel again never shows its bytes. With the cancel the route plans
     * stored as refused, the review opens with the cancel 1 microAlgo above it: Lensly's reply signing that cancel is sent.
     */
    @Test
    fun theRouteNeverOpensWithACancelTheNodeRefused() {
        val opened = openVaultWithPendingSend()
        val planned = cancelOf(opened)
        val refused = AlgoSignedTxn.assemble(planned.txnBytes, sign(bytesToSign(planned.txnBytes)))
        runBlocking { opened.vault.attempts.addRefusedCancel(opened.sendId, refused) }
        showRoute(opened)

        awaitText("Cancel Your 1 ALGO Send?")
        val next = cancelOf(opened, least = planned.fee + BigInteger.ONE)
        assertEquals(planned.fee + BigInteger.ONE, next.fee)
        scanReply(replySigning(next))

        awaitText("Your Cancel Is on Its Way")
        assertEquals(1, posts.get())
        assertEquals(next.fee, runBlocking { opened.vault.attempts.attempts(opened.sendId) }.last().plannedFee)
    }

    private class Opened(val vault: LumioVault, val walletId: String, val accountId: AccountId, val fingerprint: Long, val sendId: String)

    /** A vault paired with one wallet whose Algorand account 0 is the test key, holding a pending 1 ALGO send of that account as its first attempt; without its asset when [keepAsset] is false, as a store that lost the part would hold it. */
    private fun openVaultWithPendingSend(keepAsset: Boolean = true): Opened = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray()))
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        val account = PairingAccount(
            keyExport(algorandMainnet, PairFixtures.fingerprint(PairFixtures.seed), accountSteps(44, 283, 0, 0, 0), Curve.ED25519_BIP32, signer),
            "Algo 0", null, null,
        )
        val payload = PairFixtures.payloadOf(listOf(account))
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))), nowMs = 100L)
        val wallet = assertNotNull(PairedWallets.list(vault.session).singleOrNull())
        val send = AlgorandSend.plan(ALGORAND_TESTNET, funds, wallet.fingerprint, 0, signer, recipient, BigInteger.valueOf(1_000_000L))
        if (keepAsset) {
            vault.attempts.recordAlgorandBroadcast(send, AlgorandAssets.native, sendTxid)
        } else {
            vault.attempts.recordBroadcast(
                send.sendId, send.fromAddress, send.network, sendTxid, send.fee, AlgorandSend.attemptSlot(send), AttemptKind.SEND,
                amount = send.amount, recipient = send.toAddress, feeDetail = AttemptFeeDetail.Algorand,
            )
        }
        Opened(vault, wallet.id, AccountId.of(Networks.ALGO_TESTNET, address), wallet.fingerprint, send.sendId)
    }

    /** The cancel the route builds: the same attempts, account and network answers give the same transaction; with [least], its fee is at least that. */
    private fun cancelOf(opened: Opened, least: BigInteger? = null): AlgorandPaymentPlan = runBlocking {
        val attempts = opened.vault.attempts.attempts(opened.sendId)
        val reads = scheduler()
        val funds = AlgorandSend.funds(reads, ALGORAND_TESTNET, address)
        val slotAccount = AlgorandSlot.Account(ALGORAND_TESTNET, address, signer, opened.fingerprint, 0)
        if (least != null) AlgorandCancel.planOf(attempts, slotAccount, funds, least)
        else AlgorandCancel.build(attempts, slotAccount, funds, AlgorandCancel.landingReads(reads, ALGORAND_TESTNET, attempts))
    }

    private fun sign(message: ByteArray): ByteArray {
        val engine = Ed25519Signer()
        engine.init(true, privateKey)
        engine.update(message, 0, message.size)
        return engine.generateSignature()
    }

    private fun replySigning(signed: AlgorandSendPlan): String =
        AlgoSignatureEncoder.encode(requestId, sign(bytesToSign(signed.txnBytes)), signer).first()

    private fun scanReply(reply: String) {
        compose.onNodeWithText("Cancel This Send").performClick()
        awaitText("Show This Cancel to Lensly")
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
    }

    private fun showRoute(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                AlgorandCancelRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    mode = NetworkMode.TESTNET,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    sendId = opened.sendId,
                    onLock = {},
                    readScheduler = scheduler(),
                    newRequestId = { requestId.copyOf() },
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
        providers = listOf(AlgorandAlgod(mapOf("testnet" to server.url("/").toString().trimEnd('/')))),
        configs = { ProviderCatalog.withDefaults(emptyMap()) },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(7),
        scope = schedulerScope,
    )

    /** Answers as algod does: the account's balance, the parameters, the pool's state of the send, and the broadcast, taken or refused. */
    private fun algod(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.target.startsWith("/v2/accounts/") -> MockResponse.Builder().body("""{"amount":$BALANCE,"assets":[]}""").build()
            request.target == "/v2/transactions/params" -> MockResponse.Builder().body(
                """{"genesis-id":"testnet-v1.0","genesis-hash":"$GENESIS_HASH","last-round":$ROUND,"fee":0,"min-fee":1000}""",
            ).build()
            request.target == "/v2/transactions/pending/$sendTxid" || request.target == "/v2/transactions/pending/$replaceTxid" -> MockResponse.Builder().body(
                if (sendConfirmed) """{"pool-error":"","confirmed-round":$ROUND}""" else """{"pool-error":""}""",
            ).build()
            request.method == "POST" && request.target == "/v2/transactions" -> {
                posts.incrementAndGet()
                if (refuseBroadcast) {
                    MockResponse.Builder().code(400).body("""{"message":"TransactionPool.Remember: transaction using an overlapping lease"}""").build()
                } else {
                    val raw = checkNotNull(request.body).toByteArray()
                    MockResponse.Builder().body("""{"txId":"${AlgoSignedTxn.signedTxid(raw)}"}""").build()
                }
            }
            else -> MockResponse.Builder().code(404).build()
        }
    }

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
        const val GENESIS_HASH = "SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="
        const val ROUND = 61_000_000L
        const val BALANCE = 100_000_000_000L
        const val WAIT_MS = 10_000L

        /** The decided line of #3382, written out so the test reads the words on screen, not the constant. */
        const val ALSO_STOPS = "This cancel also stops the other attempts of this send."
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
