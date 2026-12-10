package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.airvault.core.model.AccountId
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingCodec
import app.lensly.app.testVaultGate
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.net.NetworkId
import app.lumio.data.tx.txIdOf
import kotlin.test.assertNull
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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
import org.robolectric.annotation.Config

/**
 * Pending Send of an EVM send against a local RPC and a real open vault (#2764 T1): it reads the send's attempts from the vault, leads with Cancel This
 * Send while no cancel is out and with Close once one is (#2805 T6), and never shows an attempt as pending once a confirmed transaction uses the
 * send's nonce or the history holds an attempt in a block.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
class PendingSendRouteVaultTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val signerSeed = Mnemonic.toSeed(EvmFixtures.artMnemonic)
    private val from = PairFixtures.address(signerSeed, 0)
    private val sepolia = EvmChain(SEPOLIA_ID, "Sepolia", "ETH", 18, true, "https://sepolia.etherscan.io")
    private val network = NetworkId(Networks.evm(SEPOLIA_ID), true)
    private val sendTxid = "0x" + "11".repeat(32)
    private val cancelTxid = "0x" + "22".repeat(32)

    /** The account's confirmed transaction count the RPC answers: the send's nonce while it is pending. */
    @Volatile
    private var confirmedCount = 41L

    /** The receipt the RPC answers for each transaction hash; any other hash has none yet. */
    private val receipts = java.util.concurrent.ConcurrentHashMap<String, String>()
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

    @Before
    fun start() {
        server.dispatcher = rpc()
        server.start()
    }

    @After
    fun stop() {
        server.close()
        database.close()
    }

    @Test
    fun aPendingSendLeadsWithCancelThisSend() {
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Sending 0.25 ETH")
        awaitText("Cancel This Send")
        awaitText("Waiting for a block.")
    }

    @Test
    fun withItsCancelOutTheSendIsCancellingAndOffersNoSecondCancel() {
        val opened = openVaultWithPendingSend()
        val cancel = PreparedSend(
            chain = sepolia, index = 0, from = from, to = from, valueWei = BigInteger.ZERO, nonce = 41, gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(14_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
            sendId = send.sendId,
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(cancel, cancelTxid, AttemptKind.CANCEL) }
        showRoute(opened)

        awaitText("Cancelling Your Send")
        awaitText("Close")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
    }

    @Test
    fun aConfirmedTransactionInTheSendsNonceShowsTheSendIsNoLongerPending() {
        confirmedCount = 42L
        val opened = openVaultWithPendingSend()
        showRoute(opened)

        awaitText("Your Send Is No Longer Pending")
        awaitText("Nonce 41 is already used by a confirmed transaction.")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Pending").fetchSemanticsNodes().size)
    }

    @Test
    fun theEndedRowIsTheAttemptTheHistoryHoldsInABlock() = runBlocking {
        val opened = openVaultWithPendingSend()
        val attempts = opened.vault.attempts.attempts(send.sendId)
        opened.vault.txs.put(listOf(row(sendTxid, TxStatus.PENDING)))
        assertNull(endedRow(opened.vault, from, sepolia, attempts))
        opened.vault.txs.put(listOf(row(sendTxid, TxStatus.CONFIRMED)))
        assertEquals(sendTxid, endedRow(opened.vault, from, sepolia, attempts)?.hash)
        // Another transaction of the account in a block is not an attempt of the send.
        val other = openedRowOf("0x" + "33".repeat(32))
        opened.vault.txs.put(listOf(other))
        assertEquals(sendTxid, endedRow(opened.vault, from, sepolia, attempts)?.hash)
    }

    @Test
    fun aConfirmedCancelInTheHistoryShowsTheSendCancelledOnPendingSend() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.PENDING), row(cancelTxid, TxStatus.CONFIRMED))) }
        showRoute(opened)

        awaitText("Send Cancelled")
        awaitText("Replaced")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
    }

    @Test
    fun aSendThatConfirmedBeforeItsCancelShowsTheCancelCameTooLate() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        runBlocking { opened.vault.txs.put(listOf(row(sendTxid, TxStatus.CONFIRMED))) }
        showRoute(opened)

        awaitText("The Cancel Came Too Late")
        awaitText("Copy Transaction ID")
        awaitText("Dropped")
    }

    @Test
    fun anOpenPageShowsTheCancelledSendOnceTheWatchSeesTheCancelInABlock() {
        val opened = openVaultWithPendingSend()
        recordCancel(opened)
        var refreshed = 0
        showRoute(opened) { vault, _, _ ->
            refreshed++
            vault.txs.put(listOf(row(cancelTxid, TxStatus.CONFIRMED)))
        }
        awaitText("Cancelling Your Send")

        // The cancel is mined while the page stays open, with no lifecycle change: its watch reads the receipt, and the history then holds its row.
        receipts[cancelTxid] = "{\"status\":\"0x1\"}"
        confirmedCount = 42L
        awaitText("Send Cancelled")
        awaitText("Replaced")
        assertEquals(0, compose.onAllNodesWithText("Cancel This Send").fetchSemanticsNodes().size)
        assertEquals(1, refreshed)
    }

    @Test
    fun replaceSendStartsFromTheSendInItsNonceAndReviewsTheReplacement() {
        val opened = openVaultWithPendingSend()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    SendRoute(
                        navController = rememberNavController(),
                        gate = gate,
                        walletId = opened.walletId,
                        account = opened.accountId,
                        mode = NetworkMode.TESTNET,
                        chainId = SEPOLIA_ID,
                        initialContract = null,
                        scanFirst = false,
                        onLock = {},
                        replaceSendId = send.sendId,
                    )
                }
            }
        }

        awaitText("Replace Your 0.25 ETH Send")
        awaitText("Same as attempt 1")
        awaitText("Fixed: this is what makes it a replacement")
        awaitText("Nonce 41")
        awaitText("Fast · ", substring = true)
        awaitText("Review Replacement")
    }

    private fun recordCancel(opened: Opened) {
        val cancel = PreparedSend(
            chain = sepolia, index = 0, from = from, to = from, valueWei = BigInteger.ZERO, nonce = 41, gasLimit = BigInteger.valueOf(21_000),
            maxFeePerGas = BigInteger.valueOf(14_000_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
            sendId = send.sendId,
        )
        runBlocking { opened.vault.attempts.recordEvmBroadcast(cancel, cancelTxid, AttemptKind.CANCEL) }
    }

    @Test
    fun aSendOnANetworkThatIsOffSaysLumioCouldNotOpenItNotThatItsAttemptsAreUnreadable() {
        val opened = openVaultWithPendingSend()
        runBlocking { EvmSettingsStore.write(opened.vault.session, settings().copy(enabled = emptySet())) }
        showRoute(opened)

        awaitText("Lumio could not open this send.")
        assertEquals(0, compose.onAllNodesWithText("Lumio cannot show the attempts of this send.").fetchSemanticsNodes().size)
    }

    @Test
    fun theRecipientIsNamedByTheAddressBookOrAsAnOwnAccount() {
        val entry = AddressBookEntry(id = "bob", address = send.to, name = "Bob", label = null)
        assertEquals("Bob" to "Address book", recipientOf(AddressNotes(internal = null, entry = entry)))
        assertEquals("Art 1" to "Your account", recipientOf(AddressNotes(internal = InternalAccount(displayName = "Art 1", autoName = "Ethereum 1", label = null), entry = null)))
        assertEquals(null to null, recipientOf(null))
    }

    private fun openedRowOf(hash: String): LumioTx = row(hash, TxStatus.CONFIRMED)

    private fun row(hash: String, status: TxStatus): LumioTx = LumioTx(
        id = txIdOf(network, hash),
        network = network,
        account = from,
        hash = hash,
        timestampMs = 1_000L,
        asset = TxAsset(null, "ETH", "Sepolia", 18),
        amount = send.valueWei,
        direction = TxDirection.OUT,
        fee = null,
        counterparty = send.to.lowercase(),
        status = status,
        confirmations = if (status == TxStatus.PENDING) 0L else 1L,
        blockNumber = if (status == TxStatus.PENDING) null else 7L,
        inputData = null,
        memo = null,
    )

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

    private fun showRoute(opened: Opened, historyRefresh: (suspend (LumioVault, NetworkId, String) -> Unit)? = null) = compose.setContent {
        LumenTheme {
            ClearAirTheme {
                PendingSendRoute(
                    navController = rememberNavController(),
                    gate = gate,
                    walletId = opened.walletId,
                    account = opened.accountId,
                    mode = NetworkMode.TESTNET,
                    chainId = SEPOLIA_ID,
                    sendId = send.sendId,
                    onLock = {},
                    evmReads = reads,
                    historyRefresh = historyRefresh,
                )
            }
        }
    }

    private fun awaitText(text: String, substring: Boolean = text.endsWith(" ")) {
        runCatching { compose.waitUntil(timeoutMillis = WAIT_MS) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() } }.onFailure {
            throw AssertionError("No text \"$text\" on screen. The screen shows: ${compose.onRoot(useUnmergedTree = true).printToString()}", it)
        }
    }

    private fun settings() = EvmSettings(addressCount = 1, enabled = setOf(SEPOLIA_ID), rpc = mapOf(SEPOLIA_ID to rpcInUse(server.url("/").toString())))

    /** Answers as the RPC of Sepolia does: the account's confirmed transaction count and the fees. */
    private fun rpc(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body?.utf8().orEmpty()
            val result = when (Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1)) {
                "eth_chainId" -> "\"0x" + SEPOLIA_ID.toString(16) + "\""
                "eth_getTransactionCount" -> "\"0x" + confirmedCount.toString(16) + "\""
                "eth_feeHistory" -> "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
                "eth_maxPriorityFeePerGas" -> "\"0x3b9aca00\""
                "eth_getBalance" -> "\"0x8ac7230489e80000\""
                "eth_estimateGas" -> "\"0x5208\""
                "eth_getTransactionReceipt" -> receipts.entries.firstOrNull { body.contains(it.key) }?.value ?: "null"
                else -> return MockResponse.Builder().code(400).build()
            }
            return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
        }
    }

    private companion object {
        const val SEPOLIA_ID = 11_155_111L
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WAIT_MS = 15_000L
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
