package app.lumio

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.signedFields
import app.airvault.core.model.AccountId
import app.lensly.DebugBtcFixture
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.partsOf
import app.lensly.app.testVaultGate
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.parse.DecodeClock
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.wallet.Mnemonic
import app.lensly.core.wallet.toHex
import app.lensly.ui.components.groupAddress
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptKind
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.evm.PreparedSend
import app.lumio.evm.rpcInUse
import app.lumio.evm.testReads
import app.lumio.network.NetworkMode
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import com.sparrowwallet.hummingbird.UR
import java.io.File
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.web3j.crypto.Hash

/**
 * The EVM cancel route itself (#3204), against a local RPC and a real open vault: the route reads the send's attempts from the vault its gate holds,
 * and the cancel that Lensly's reply signs is broadcast and stored in that vault as the send's CANCEL attempt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class CancelRouteVaultTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val posts = AtomicInteger()
    private val sent = CopyOnWriteArrayList<ByteArray>()
    private val signerSeed = Mnemonic.toSeed(EvmFixtures.artMnemonic)
    private val from = PairFixtures.address(signerSeed, 0)
    private val requestId = ByteArray(16) { 7 }
    private val sepolia = EvmChain(SEPOLIA_ID, "Sepolia", "ETH", 18, true, "https://sepolia.etherscan.io")
    private val sendTxid = "0x" + "11".repeat(32)
    private val send = PreparedSend(
        chain = sepolia,
        index = 0,
        from = from,
        to = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2",
        valueWei = BigInteger.valueOf(25).multiply(BigInteger.TEN.pow(16)),
        nonce = 41,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
    )
    private val database by lazy { LumioDatabase.open(ApplicationProvider.getApplicationContext(), File(tmp.root, "lumio.db")) }
    private val gate: VaultGate by lazy {
        testVaultGate(Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF), attach = { LumioVault(it, database) })
    }
    private val reads: EvmReads by lazy { testReads(settings()) }

    /** The account's confirmed transaction count the RPC answers: the send's nonce while it is pending. */
    @Volatile
    private var confirmedCount = 41L

    /** Whether the RPC takes a broadcast but reports a hash that is not its bytes', so its outcome is unknown. */
    @Volatile
    private var wrongHash = false

    @Before
    fun start() {
        server.dispatcher = rpc()
        server.start()
        goOnline()
        DebugBtcFixture.take()
    }

    @After
    fun stop() {
        DebugBtcFixture.take()
        server.close()
        database.close()
    }

    @Test
    fun theRouteStoresTheCancelItSendsInTheOpenVault() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Cancel This Send")
        scanReply(replySigning(cancelOf(opened)))

        awaitText("Your Cancel Is on Its Way")
        assertEquals(1, posts.get())
        val stored = runBlocking { opened.vault.attempts.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        assertEquals(listOf(stored[0].slot, BigInteger.ZERO), listOf(stored[1].slot, stored[1].amount))
    }

    /**
     * PR #3301 review (lane A, finding 3): the route hands the cancels the node refused to the flow. With the transaction the route plans stored as
     * refused, the review opens with the cancel 1 wei above it: Lensly's reply signing that cancel is sent, and the refused bytes never are.
     */
    @Test
    fun theRouteNeverOpensWithACancelTheNodeRefused() {
        val opened = openVaultWithPendingSend()
        val planned = cancelOf(opened)
        val refused = checkNotNull(planned.tx.encodeSigned(signatureOf(planned)))
        runBlocking { opened.vault.attempts.addRefusedCancel(send.sendId, refused) }
        showRoute(opened)

        awaitText("Cancel This Send")
        val next = EvmCancel.unlike(planned, listOf(refused))
        assertEquals(planned.maxFeePerGas + BigInteger.ONE, next.maxFeePerGas)
        scanReply(replySigning(next))

        awaitText("Your Cancel Is on Its Way")
        assertEquals(listOf(next.tx.encodeSigned(signatureOf(next))!!.toHex()), sent.map { it.toHex() })
    }

    /**
     * #3389 (Decision 2026-12-10, replacing the PR #3363 behaviour): with a cancel of the send out, Cancel This Send offers a new cancel at a fee above
     * it. The cancel out at 14 gwei (priority fee 2 gwei) sets the least, so the review opens at 15.4 gwei (2.2 gwei) and says that only one of the
     * attempts can confirm; the cancel Lensly signs is sent and stored as the send's second cancel.
     */
    @Test
    fun withACancelOutTheRouteOffersANewCancelAboveIt() {
        val opened = openVaultWithPendingSend()
        runBlocking { opened.vault.attempts.recordEvmBroadcast(cancelAt(14_000_000_000L, 2_000_000_000L), "0x" + "22".repeat(32), AttemptKind.CANCEL) }
        showRouteInGraph(opened)

        awaitText("At most · 15.4 gwei, above your send's 2.4 gwei")
        awaitText("Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the attempts can confirm.")
        assertEquals(0, compose.onAllNodesWithText("Cancelling Your Send").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText(ALSO_STOPS).fetchSemanticsNodes().size, "a cancel sent before is no attempt of the send")
        val next = cancelAt(15_400_000_000L, 2_200_000_000L)
        scanReply(replySigning(next))

        awaitText("Your Cancel Is on Its Way")
        awaitText("Only one of the attempts can confirm.")
        assertEquals(listOf(next.tx.encodeSigned(signatureOf(next))!!.toHex()), sent.map { it.toHex() })
        val stored = runBlocking { opened.vault.attempts.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL, AttemptKind.CANCEL), stored.map { it.kind })
    }

    /**
     * #3405: after Replace Send, the send has two attempts that are not cancels, both at nonce 41, so the cancel stops both. The review says so under its
     * first line, and that only one of the attempts can confirm.
     */
    @Test
    fun afterAReplacementTheReviewSaysTheCancelAlsoStopsTheOtherAttempts() {
        val opened = openVaultWithPendingSend()
        val replacement = PreparedSend(
            chain = sepolia,
            index = 0,
            from = from,
            to = send.to,
            valueWei = BigInteger.TEN.pow(17),
            nonce = 41,
            gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
            maxPriorityFeePerGas = BigInteger.valueOf(1_100_000_000L),
            balanceWei = BigInteger.TEN.pow(18),
            sendId = send.sendId,
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(replacement, "0x" + "44".repeat(32), AttemptKind.REPLACE) }
        showRoute(opened)

        awaitText(ALSO_STOPS)
        awaitText("Lumio sends 0 ETH to your own address with your send's nonce, 41, and a higher fee. Only one of the attempts can confirm.")
    }

    /**
     * #3773: Replace Send changed the amount and the recipient, so the review describes the replacement, attempt 2, which is what is pending: its
     * amount in the heading and in what happens if the send wins, and its number.
     */
    @Test
    fun afterAReplacementTheReviewDescribesTheReplacement() {
        val opened = openVaultWithPendingSend()
        val replacement = PreparedSend(
            chain = sepolia,
            index = 0,
            from = from,
            to = OTHER_RECIPIENT,
            valueWei = BigInteger.TEN.pow(17),
            nonce = 41,
            gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
            maxPriorityFeePerGas = BigInteger.valueOf(1_100_000_000L),
            balanceWei = BigInteger.TEN.pow(18),
            sendId = send.sendId,
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(replacement, "0x" + "44".repeat(32), AttemptKind.REPLACE) }
        showRoute(opened)

        awaitText("Cancel Your 0.1 ETH Send?")
        awaitText("YOUR SEND · ATTEMPT 2 · PENDING")
        awaitText("The cancel is refused and costs nothing. The 0.1 ETH reaches ${groupAddress(OTHER_RECIPIENT)}.")
        assertEquals(0, compose.onAllNodesWithText("Cancel Your 0.25 ETH Send?").fetchSemanticsNodes().size)
        // PR #3779 review (lane A, #3786): the send's fee and the comparison with it are the replacement's too (3 gwei x 21,000 gas), not the first
        // attempt's 2.4 gwei.
        awaitText("Max fee 0.000063 ETH · 3 gwei")
        awaitText("above your send's 3 gwei", substring = true)
        assertEquals(0, compose.onAllNodesWithText("2.4 gwei", substring = true).fetchSemanticsNodes().size)
    }

    /**
     * #3398: another send of the account pending at the send's nonce (placed there through the nonce field) sets the cancel's least fee too. With it at
     * 20 gwei (priority fee 3 gwei), the cancel opens at 22 gwei (3.3 gwei), not at the 4 gwei the send's own attempt allows, which the node would refuse
     * as underpriced.
     */
    @Test
    fun anotherSendAtTheNonceSetsTheCancelsLeastFee() {
        val opened = openVaultWithPendingSend()
        val other = PreparedSend(
            chain = sepolia,
            index = 0,
            from = from,
            to = send.to,
            valueWei = BigInteger.TEN.pow(16),
            nonce = 41,
            gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(20_000_000_000L),
            maxPriorityFeePerGas = BigInteger.valueOf(3_000_000_000L),
            balanceWei = BigInteger.TEN.pow(18),
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(other, "0x" + "33".repeat(32)) }
        showRoute(opened)

        awaitText("At most · 22 gwei, above your send's 2.4 gwei")
        val next = cancelAt(22_000_000_000L, 3_300_000_000L)
        scanReply(replySigning(next))

        awaitText("Your Cancel Is on Its Way")
        assertEquals(listOf(next.tx.encodeSigned(signatureOf(next))!!.toHex()), sent.map { it.toHex() })
    }

    /**
     * #3409: a cancel whose broadcast has an unknown outcome (the endpoint reports a hash that is not the cancel's) is stored as a CANCEL attempt of the
     * send, with its bytes, as an EVM send is: the next cancel then starts at the replacement minimum above it, which the node does not refuse.
     */
    @Test
    fun aCancelWithAnUnknownOutcomeIsStoredSoTheNextCancelPaysAboveIt() {
        wrongHash = true
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Cancel This Send")
        val first = cancelOf(opened)
        scanReply(replySigning(first))
        // The scan reply is decoded off the main thread and delivered on the main looper: the looper must run for the broadcast to start.
        compose.waitUntil(timeoutMillis = WAIT_MS) { compose.waitForIdle(); posts.get() == 1 }
        runCatching { compose.waitUntil(timeoutMillis = 5_000L) { compose.waitForIdle(); runBlocking { opened.vault.attempts.attempts(send.sendId) }.size == 2 } }

        val stored = runBlocking { opened.vault.attempts.attempts(send.sendId) }
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), stored.map { it.kind })
        val raw = checkNotNull(first.tx.encodeSigned(signatureOf(first)))
        assertEquals(listOf("0x" + Hash.sha3(raw).toHex(), raw.toHex()), listOf(stored[1].txid, stored[1].raw))
        val next = cancelOf(opened)
        assertTrue(next.maxFeePerGas.multiply(BigInteger.TEN) >= first.maxFeePerGas.multiply(BigInteger.valueOf(11)), "${next.maxFeePerGas} after ${first.maxFeePerGas}")
    }

    /**
     * A reply still being decoded when Back leaves the scan page is never applied: the page stays on Show This Cancel to Lensly, and no cancel is
     * broadcast. The reply is decoded off the main thread, so Back can come between the scan and the step it delivers.
     */
    @Test
    fun aReplyStillDecodingWhenBackLeavesTheScanPageIsNotApplied() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)
        awaitText("Cancel This Send")
        val reply = replySigning(cancelOf(opened))
        // The decoder's clock holds the scan's background thread inside the reply until the test lets it go.
        val main = Looper.getMainLooper().thread
        val inDecoder = CountDownLatch(1)
        val release = CountDownLatch(1)
        val wallClock = DecodeClock.nanoTime
        DecodeClock.nanoTime = {
            if (Thread.currentThread() !== main) {
                inDecoder.countDown()
                release.await(WAIT_MS, TimeUnit.MILLISECONDS)
            }
            System.nanoTime()
        }
        try {
            scanReply(reply)
            compose.waitUntil(timeoutMillis = WAIT_MS) { compose.waitForIdle(); inDecoder.count == 0L }
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            awaitText("Show This Cancel to Lensly")
            release.countDown()
            // Time for the decoded reply to reach the main thread and, were it applied, for the cancel to be broadcast.
            runCatching { compose.waitUntil(timeoutMillis = WAIT_MS) { compose.waitForIdle(); posts.get() > 0 } }
            assertEquals(0, posts.get())
            awaitText("Show This Cancel to Lensly")
        } finally {
            release.countDown()
            DecodeClock.nanoTime = wallClock
        }
    }

    /**
     * PR #3363 review (third run, lane B): once a confirmed transaction uses the send's nonce, the route builds no cancel that the node would refuse after
     * Lensly signed it: Pending Send opens in its place and says the send is no longer pending.
     */
    @Test
    fun aSendWhoseNonceIsUsedOpensPendingSendAndBuildsNoCancel() {
        confirmedCount = 42L
        val opened = openVaultWithPendingSend()
        showRouteInGraph(opened)

        awaitText("Your Send Is No Longer Pending")
        assertEquals(0, compose.onAllNodesWithText("Cancel Your 0.25 ETH Send?").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
        assertEquals(0, posts.get())
    }

    private class Opened(val vault: LumioVault, val walletId: String, val accountId: AccountId)

    /** A vault paired with the test key's Ethereum account 0, holding a pending 0.25 ETH send of that account as its first attempt. */
    private fun openVaultWithPendingSend(): Opened = runBlocking {
        assertEquals(GateOutcome.Opened, createFirstVault(gate, OPENER.toCharArray()))
        val vault = checkNotNull(gate.sessionAttachment() as? LumioVault)
        val account = PairFixtures.ethereumAccount(0, "Art 0", seed = signerSeed)
        PairedWallets.save(vault.session, PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(PairFixtures.payloadOf(listOf(account)), null))), nowMs = 100L)
        val wallet = assertNotNull(PairedWallets.list(vault.session).singleOrNull())
        EvmSettingsStore.write(vault.session, settings())
        vault.attempts.recordEvmBroadcast(send, sendTxid)
        Opened(vault, wallet.id, AccountId.of(Networks.evm(SEPOLIA_ID), from))
    }

    /** The cancel the route builds: the same attempts, settings and RPC answers give the same transaction. */
    private fun cancelOf(opened: Opened): PreparedSend = runBlocking {
        EvmCancel.load(reads, sepolia, from, 0, send.sendId, opened.vault.attempts.attempts(send.sendId), opened.vault.attempts.attemptsOf(from)).fresh
    }

    /** A cancel of the send at [cap] and [tip] wei per gas, with the gas of a plain transfer, as the route builds one. */
    private fun cancelAt(cap: Long, tip: Long): PreparedSend = PreparedSend(
        chain = sepolia,
        index = 0,
        from = from,
        to = from,
        valueWei = BigInteger.ZERO,
        nonce = 41,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = BigInteger.valueOf(cap),
        maxPriorityFeePerGas = BigInteger.valueOf(tip),
        balanceWei = BigInteger.TEN.pow(18),
        sendId = send.sendId,
    )

    private fun signatureOf(signed: PreparedSend): ByteArray =
        TxSigner.signatureOf(signed.payload, EvmSigned(signed.tx.signedFields()), EvmFixtures.singleKeySigner(EvmFixtures.artKey))

    private fun replySigning(signed: PreparedSend): String = partsOf(EthSignatureEncoder.encode(requestId, signatureOf(signed))).joinToString(" ")

    private fun scanReply(reply: String) {
        compose.onNodeWithText("Cancel This Send").performClick()
        awaitText("Show This Cancel to Lensly")
        DebugBtcFixture.offer(Intent().putExtra("debugPsbt", reply))
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
    }

    private fun showRoute(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                CancelRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    mode = NetworkMode.TESTNET,
                    chainId = SEPOLIA_ID,
                    sendId = send.sendId,
                    onLock = {},
                    evmReads = reads,
                    newRequestId = { requestId.copyOf() },
                )
            }
        }
    }

    /** The route in a graph that also holds Pending Send, which the route opens in its place once a cancel of the send is out. */
    private fun showRouteInGraph(opened: Opened) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                val navController = rememberNavController()
                NavHost(navController, startDestination = "cancel") {
                    composable("cancel") {
                        CancelRoute(
                            navController = navController,
                            gate = gate,
                            walletId = opened.walletId,
                            account = opened.accountId,
                            mode = NetworkMode.TESTNET,
                            chainId = SEPOLIA_ID,
                            sendId = send.sendId,
                            onLock = {},
                            evmReads = reads,
                            newRequestId = { requestId.copyOf() },
                        )
                    }
                    composable(
                        LumioRoute.PENDING_SEND,
                        arguments = listOf(
                            navArgument(LumioRoute.WALLET_ARG) { type = NavType.StringType },
                            navArgument(LumioRoute.ACCOUNT_ARG) { type = NavType.StringType },
                            navArgument(LumioRoute.CANCEL_SEND_ARG) { type = NavType.StringType },
                            navArgument(LumioRoute.SEND_CHAIN_ARG) { type = NavType.LongType; defaultValue = 0L },
                        ),
                    ) { entry ->
                        PendingSendRoute(
                            navController = navController,
                            gate = gate,
                            walletId = opened.walletId,
                            account = opened.accountId,
                            mode = NetworkMode.TESTNET,
                            chainId = entry.arguments?.getLong(LumioRoute.SEND_CHAIN_ARG) ?: 0L,
                            sendId = entry.arguments?.getString(LumioRoute.CANCEL_SEND_ARG).orEmpty(),
                            onLock = {},
                            evmReads = reads,
                        )
                    }
                }
            }
        }
    }

    private fun awaitText(text: String, substring: Boolean = false) {
        runCatching { compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private fun settings() = EvmSettings(addressCount = 1, enabled = setOf(SEPOLIA_ID), rpc = mapOf(SEPOLIA_ID to rpcInUse(server.url("/").toString())))

    /** Answers as the RPC of Sepolia does for a cancel: the account's state and fees, and the broadcast, taken with the hash of its bytes. */
    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            val result = when (Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)) {
                "eth_chainId" -> "\"0x" + SEPOLIA_ID.toString(16) + "\""
                "eth_getBalance" -> "\"0x" + BigInteger.TEN.pow(18).toString(16) + "\""
                "eth_getTransactionCount" -> "\"0x" + (if ("\"pending\"" in body) confirmedCount + 1 else confirmedCount).toString(16) + "\""
                "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                "eth_estimateGas" -> "\"0x5208\""
                "eth_sendRawTransaction" -> {
                    posts.incrementAndGet()
                    sent += rawOf(body)
                    if (wrongHash) "\"0x" + "99".repeat(32) + "\"" else "\"0x" + Hash.sha3(rawOf(body)).toHex() + "\""
                }
                else -> return MockResponse.Builder().code(400).build()
            }
            return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
        }
    }

    private fun rawOf(body: String): ByteArray =
        Regex("\"params\":\\[\"0x([0-9a-fA-F]+)\"]").find(body)!!.groupValues[1].chunked(2).map { it.toInt(16).toByte() }.toByteArray()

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
        const val SEPOLIA_ID = 11_155_111L
        const val OTHER_RECIPIENT = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WAIT_MS = 10_000L
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}

/** The line under the cancel review's first line when the send has other attempts (Decision 2026-12-10, #3382, #3405), word for word. */
private const val ALSO_STOPS = "This cancel also stops the other attempts of this send."
