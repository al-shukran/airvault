package app.lumio.data.tx

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.data.ETH
import app.lumio.data.containsBytes
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.Aead
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSpendable
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSignedCancel
import app.lumio.evm.PreparedSend
import app.lumio.pair.PairFixtures
import app.lumio.recordBtcBroadcast
import app.lumio.recordEvmBroadcast
import app.lumio.recordedEvmBroadcast
import app.lumio.inPendingSlot
import app.lumio.pendingNonceAttempts
import app.lumio.evm.RpcFailure
import app.lumio.evm.EvmSentNonces
import app.lumio.data.provider.ProviderError
import app.lumio.transactions.evmNetwork
import kotlin.test.assertFailsWith
import app.lumio.send.algorand.AlgorandAssets
import app.lumio.send.algorand.AlgorandFunds
import app.lumio.send.algorand.AlgorandSend
import app.lumio.send.algorand.recordAlgorandBroadcast
import app.lumio.send.solana.SolanaAssets
import app.lumio.send.solana.SolanaSendAccount
import app.lumio.send.solana.SolanaSendAsset
import app.lumio.send.solana.SolanaSendPlan
import app.lumio.send.solana.SplSendToken
import app.lumio.send.solana.recordSolanaBroadcast
import app.lumio.tokens.Token
import java.io.File
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The broadcast attempts of a send on Robolectric, with a real Room database file and keys derived from a vault session. Each chain's slot is stored and
 * read back in broadcast order, a Solana setup stores no attempt, and the payload is sealed.
 */
@RunWith(RobolectricTestRunner::class)
class TxAttemptStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()
    private val dbFile get() = File(tmp.root, "tx.db")
    private lateinit var database: LumioDatabase
    private lateinit var store: TxAttemptStore
    private val fee = BigInteger.valueOf(21_000L) * BigInteger.valueOf(20_000_000_000L)
    private val bitcoin = NetworkId(Networks.BTC_MAINNET, testnet = false)
    private val algorand = NetworkId(Networks.ALGO_MAINNET, testnet = false)

    @Before
    fun open() {
        database = LumioDatabase.open(context, dbFile)
        store = TxAttemptStore(database.attempts(), keys())
    }

    @After
    fun close() {
        database.close()
    }

    private fun keys(seed: Int = 1): TxKeys =
        TxKeys.from(VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + seed).toByte() }))

    private fun hashOf(n: Int): String = "0x" + n.toString(16).padStart(64, '0')

    private fun solanaPlan(send: String = SEND, token: SplSendToken? = null, nonce: ByteArray = ByteArray(32) { 9 }): SolanaSendPlan = SolanaSendPlan(
        network = SOLANA_MAINNET,
        account = SolanaSendAccount(index = 0, key = ByteArray(32) { 3 }, sourceFingerprint = null),
        recipient = ByteArray(32) { 4 },
        lamports = if (token == null) 1_000_000L else 0L,
        feeLamports = 5_000L,
        priorityFeeLamports = 100_000L,
        blockhash = nonce,
        requestId = ByteArray(16) { 1 },
        message = ByteArray(0),
        token = token,
        sendId = send,
    )

    private val sepolia = EvmChain(chainId = 11_155_111L, name = "Sepolia", symbol = "ETH", decimals = 18, testnet = true, explorerUrl = null)

    private fun evmSend(token: Token? = null): PreparedSend = PreparedSend(
        chain = sepolia,
        index = 0,
        from = EVM_FROM,
        to = EVM_TO,
        valueWei = BigInteger.valueOf(4_850_000L),
        nonce = 41,
        gasLimit = BigInteger.valueOf(65_000L),
        maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
        token = token,
        tokenBalance = token?.let { BigInteger.TEN.pow(12) },
        sendId = SEND,
    )

    @Test
    fun countsByTxidGiveEachBroadcastTheAttemptsOfItsSend() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(7), 1_000L)
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee, AttemptSlot.Evm(7), 2_000L)
        store.record(OTHER, ACCOUNT, ETH, hashOf(3), fee, AttemptSlot.Evm(4), 3_000L)

        assertEquals(mapOf(hashOf(1) to 2, hashOf(2) to 2, hashOf(3) to 1), store.countsByTxid())
    }

    @Test
    fun attemptOfGivesTheAttemptOfATransactionWithTheAttemptsOfItsSendAndItsMaxFee() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(7), 1_000L, maxFeePerGas = BigInteger.valueOf(2_400_000_000L))
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee * BigInteger.valueOf(2), AttemptSlot.Evm(7), 2_000L, maxFeePerGas = BigInteger.valueOf(4_800_000_000L))
        store.record(OTHER, ACCOUNT, ETH, hashOf(3), fee, AttemptSlot.Evm(4), 3_000L)

        val second = assertNotNull(store.attemptOf(hashOf(2)))
        assertEquals(1, second.attempt.index)
        assertEquals(2, second.attempts)
        assertEquals(fee * BigInteger.valueOf(2), second.attempt.plannedFee)
        assertEquals(BigInteger.valueOf(4_800_000_000L), second.attempt.maxFeePerGas)
        assertEquals(1, assertNotNull(store.attemptOf(hashOf(3))).attempts)
        assertNull(store.attemptOf(hashOf(9)))
    }

    @Test
    fun evmBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheirNonce() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(7), 1_000L)
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee * BigInteger.valueOf(2), AttemptSlot.Evm(7), 2_000L)

        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(listOf(hashOf(1), hashOf(2)), attempts.map { it.txid })
        assertEquals(listOf(AttemptSlot.Evm(7), AttemptSlot.Evm(7)), attempts.map { it.slot })
        assertEquals(listOf(1_000L, 2_000L), attempts.map { it.sentAtMs })
    }

    @Test
    fun bitcoinBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheInputsTheySpend() = runBlocking {
        val inputs = listOf(hashOf(3) + ":0", hashOf(3) + ":2")
        store.record(SEND, ACCOUNT, bitcoin, hashOf(1), fee, AttemptSlot.Bitcoin(inputs), 1_000L)
        store.record(SEND, ACCOUNT, bitcoin, hashOf(2), fee, AttemptSlot.Bitcoin(inputs), 2_000L)

        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(listOf(AttemptSlot.Bitcoin(inputs), AttemptSlot.Bitcoin(inputs)), attempts.map { it.slot })
    }

    @Test
    fun solanaBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheDurableNonceValue() = runBlocking {
        val plan = solanaPlan()
        store.recordSolanaBroadcast(plan, setup = false, txid = hashOf(1), shown = SolanaAssets.native)
        store.recordSolanaBroadcast(plan, setup = false, txid = hashOf(2), shown = SolanaAssets.native)

        val nonce = AttemptSlot.Solana(ByteArray(32) { 9 }.toHex())
        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(listOf(nonce, nonce), attempts.map { it.slot })
    }

    @Test
    fun aSolanaSetupBroadcastIsNotASendAttempt() = runBlocking {
        store.recordSolanaBroadcast(solanaPlan(), setup = true, txid = hashOf(1), shown = SolanaAssets.native)

        assertEquals(0, store.countOf(SEND))
        assertEquals(emptyList<SendAttempt>(), store.attempts(SEND))
    }

    @Test
    fun aSolanaSendBroadcastIsAnAttempt() = runBlocking {
        store.recordSolanaBroadcast(solanaPlan(), setup = false, txid = hashOf(1), shown = SolanaAssets.native)

        assertEquals(1, store.countOf(SEND))
    }

    @Test
    fun algorandBroadcastsOfOneSendAreTwoAttemptsInOrderWithTheLeaseAndRounds() = runBlocking {
        val lease = "ab".repeat(32)
        store.record(SEND, ACCOUNT, algorand, hashOf(1), fee, AttemptSlot.Algorand(lease, 40_000L, 41_000L), 1_000L)
        store.record(SEND, ACCOUNT, algorand, hashOf(2), fee, AttemptSlot.Algorand(null, 40_500L, 41_500L), 2_000L)

        val attempts = store.attempts(SEND)
        assertEquals(listOf(0, 1), attempts.map { it.index })
        assertEquals(
            listOf(AttemptSlot.Algorand(lease, 40_000L, 41_000L), AttemptSlot.Algorand(null, 40_500L, 41_500L)),
            attempts.map { it.slot },
        )
    }

    @Test
    fun theAttemptIsSealedAndReadsBackWhole() = runBlocking {
        val marker = "TXID-MARKER-2804"
        val plannedFee = BigInteger("1234567890123")
        store.record(SEND, ACCOUNT, ETH, marker, plannedFee, AttemptSlot.Evm(9), 555L)

        for (file in listOf(dbFile, File(tmp.root, "tx.db-wal")).filter { it.exists() }) {
            assertFalse(file.readBytes().containsBytes(marker.toByteArray()), file.name + " holds the transaction id in the clear")
        }
        val attempt = store.attempts(SEND).single()
        assertEquals(marker, attempt.txid)
        assertEquals(plannedFee, attempt.plannedFee)
        assertEquals(555L, attempt.sentAtMs)
        assertEquals(AttemptKind.SEND, attempt.kind)
        assertEquals(AttemptStatus.PENDING, attempt.status)
        assertEquals(TxStore.networkKey(ETH), attempt.chain)
        assertEquals(AttemptSlot.Evm(9), attempt.slot)
    }

@Test
    fun aCancelAttemptReadsBackWithItsKindAndFields() = runBlocking {
        val evm = AttemptFeeDetail.Evm(BigInteger.valueOf(2_000_000_000L), BigInteger.valueOf(21_000L), legacy = false)
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(41), 1_000L)
        store.record(
            SEND, ACCOUNT, ETH, hashOf(2), fee, AttemptSlot.Evm(41), 2_000L,
            kind = AttemptKind.CANCEL, amount = BigInteger.ZERO, asset = ETH_ASSET, recipient = ACCOUNT, feeDetail = evm,
            maxFeePerGas = BigInteger.valueOf(14_000_000_000L),
        )

        val attempts = store.attempts(SEND)
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.CANCEL), attempts.map { it.kind })
        val cancel = attempts[1]
        assertEquals(BigInteger.ZERO, cancel.amount)
        assertEquals(ETH_ASSET, cancel.asset)
        assertEquals(ACCOUNT, cancel.recipient)
        assertEquals(evm, cancel.feeDetail)
        assertEquals(BigInteger.valueOf(14_000_000_000L), cancel.maxFeePerGas)
    }

    @Test
    fun eachChainsFeeDetailReadsBack() = runBlocking {
        val details = listOf(
            AttemptFeeDetail.Evm(BigInteger.valueOf(3), BigInteger.valueOf(21_000L), legacy = true),
            AttemptFeeDetail.Bitcoin(vsize = 209L),
            AttemptFeeDetail.Solana(priorityLamports = 100_000L),
            AttemptFeeDetail.Algorand,
        )
        for ((n, detail) in details.withIndex()) {
            store.record(SEND, ACCOUNT, ETH, hashOf(n), fee, AttemptSlot.Evm(1), n.toLong(), kind = AttemptKind.REPLACE, feeDetail = detail)
        }

        assertEquals(details, store.attempts(SEND).map { it.feeDetail })
        assertEquals(List(details.size) { AttemptKind.REPLACE }, store.attempts(SEND).map { it.kind })
    }

    @Test
    fun aPayloadStoredBeforeTheNewFieldsStillOpens() = runBlocking {
        val keys = keys()
        val sendKey = keys.name("send", SEND)
        val accountKey = keys.accountKey(ACCOUNT)
        // The payload as Lumio wrote it before the attempt kept its amount, asset, recipient and fee detail.
        val earlier = """{"kind":"SEND","txid":"${hashOf(1)}","plannedFee":"420","sentAtMs":5,"status":"PENDING",""" +
            """"chain":"${TxStore.networkKey(ETH)}","slot":{"type":"evm","nonce":3}}"""
        database.attempts().append(sendKey, accountKey) { index ->
            val aad = "lumio-tx-attempt-v1".toByteArray() + sendKey + accountKey + index.toString().toByteArray()
            keys.encKey.use { Aead.seal(it, aad, earlier.encodeToByteArray()) }
        }

        val attempt = store.attempts(SEND).single()
        assertEquals(AttemptKind.SEND, attempt.kind)
        assertEquals(BigInteger.valueOf(420L), attempt.plannedFee)
        assertEquals(AttemptSlot.Evm(3), attempt.slot)
        assertNull(attempt.amount)
        assertNull(attempt.asset)
        assertNull(attempt.recipient)
        assertNull(attempt.feeDetail)
    }

    @Test
    fun anEvmCoinBroadcastKeepsItsAmountAssetRecipientAndFeeTerms() = runBlocking {
        store.recordEvmBroadcast(evmSend(), hashOf(1))

        val attempt = store.attempts(SEND).single()
        assertEquals(AttemptKind.SEND, attempt.kind)
        assertEquals(AttemptSlot.Evm(41), attempt.slot)
        assertEquals(BigInteger.valueOf(4_850_000L), attempt.amount)
        assertEquals(TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18), attempt.asset)
        assertEquals(EVM_TO, attempt.recipient)
        val expected = AttemptFeeDetail.Evm(BigInteger.valueOf(1_000_000_000L), BigInteger.valueOf(65_000L), legacy = false)
        assertEquals(expected, attempt.feeDetail)
        assertEquals(BigInteger.valueOf(2_400_000_000L), attempt.maxFeePerGas)
    }

    /** The cancel Lensly signed with a send is kept in the send's sealed attempt, with its fee and the time Lumio read it (#2806); a send with none keeps none. */
    @Test
    fun anEvmSendKeepsTheCancelLenslySignedWithItInItsAttempt() = runBlocking {
        val send = evmSend()
        // A cancel as EvmCancel.presigned builds it. Its sender is EVM_TO here, since a transaction needs an EIP-55 address; the store does not read it.
        val cancel = PreparedSend(
            chain = sepolia, index = 0, from = EVM_TO, to = EVM_TO, valueWei = BigInteger.ZERO, nonce = 41, gasLimit = BigInteger.valueOf(21_000L),
            maxFeePerGas = BigInteger.valueOf(3_400_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
            sendId = SEND,
        )
        val raw = ByteArray(110) { (it + 7).toByte() }
        val signed = EvmSignedCancel(cancel, ByteArray(65) { 1 }, raw, signedAtMs = 1_700_000_000_000L)

        store.recordEvmBroadcast(send, hashOf(1), cancel = signed)
        store.recordEvmBroadcast(evmSend().let { it.withFees(42, it.gasLimit, it.maxFeePerGas, it.maxPriorityFeePerGas) }, hashOf(2))

        val kept = assertNotNull(store.attempts(SEND).first().presignedCancel)
        assertEquals(raw.toHex(), kept.raw)
        assertEquals(cancel.maxFeePerGas, kept.maxFeePerGas)
        assertEquals(AttemptFeeDetail.Evm(cancel.maxPriorityFeePerGas, BigInteger.valueOf(21_000L), legacy = false), kept.feeDetail)
        assertEquals(1_700_000_000_000L, kept.signedAtMs)
        assertEquals(kept, store.attemptOf(hashOf(1))?.attempt?.presignedCancel)
        assertNull(store.attemptOf(hashOf(2))?.attempt?.presignedCancel)    }

    /** #3294: an endpoint's refusal removes the cancel Lensly signed with a send, and its bytes stay with the attempt as refused. */
    @Test
    fun aRefusedCancelLeavesItsBytesWithTheAttemptAsRefused() = runBlocking {
        val cancel = PreparedSend(
            chain = sepolia, index = 0, from = EVM_TO, to = EVM_TO, valueWei = BigInteger.ZERO, nonce = 41, gasLimit = BigInteger.valueOf(21_000L),
            maxFeePerGas = BigInteger.valueOf(3_400_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(2_000_000_000L), balanceWei = BigInteger.TEN.pow(18),
            sendId = SEND,
        )
        val raw = ByteArray(110) { (it + 7).toByte() }
        store.recordEvmBroadcast(evmSend(), hashOf(1), cancel = EvmSignedCancel(cancel, ByteArray(65) { 1 }, raw, signedAtMs = 1_700_000_000_000L))
        assertEquals(emptyList(), store.attempts(SEND).single().refusedCancels)

        store.dropPresignedCancel(SEND)

        val attempt = store.attempts(SEND).single()
        assertNull(attempt.presignedCancel)
        assertEquals(listOf(raw.toHex()), attempt.refusedCancels)
        assertContentEquals(raw, refusedCancelsOf(store.attempts(SEND)).single())

        // PR #3301 review (lanes A and B, finding 1): every later refusal is kept too, once each, and a second drop changes nothing.
        val later = ByteArray(110) { (it + 9).toByte() }
        store.addRefusedCancel(SEND, later)
        store.addRefusedCancel(SEND, later)
        store.dropPresignedCancel(SEND)
        assertEquals(listOf(raw.toHex(), later.toHex()), store.attempts(SEND).single().refusedCancels)
    }

    @Test
    fun anEvmTokenBroadcastKeepsTheTokenWithItsContractInLowerCase() = runBlocking {
        val usdc = Token(chainId = sepolia.chainId, contract = USDC, symbol = "USDC", name = "USD Coin", decimals = 6)
        store.recordEvmBroadcast(evmSend(usdc), hashOf(1))

        val attempt = store.attempts(SEND).single()
        assertEquals(TxAsset(contract = USDC.lowercase(), symbol = "USDC", name = "USD Coin", decimals = 6), attempt.asset)
        assertEquals(EVM_TO, attempt.recipient)
    }

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() }) }

    /** A broadcast as the send route runs it, of the send [evmSend] with hash [hashOf] 1, the network's reply being [reply]. */
    private fun broadcastEvm(reply: suspend () -> String): String = runBlocking {
        recordedEvmBroadcast(session, WALLET, evmSend(), hashOf(1), store, broadcast = reply)
    }

    private fun unknownOutcome(): Nothing = throw RpcFailure(RpcFailure.Reason.MALFORMED, "mismatch", ProviderError.Unreadable("mismatch"))

    /**
     * A send handed to the node whose reply is lost is stored as an attempt with what Lumio sent (#3036): the network may hold it, so the fee sheet lists
     * its nonce as a pending send, as the review's own-pending warning already does.
     */
    @Test
    fun anEvmSendWhoseBroadcastOutcomeIsUnknownIsStoredAndListedAsANonceInUse() = runBlocking {
        assertFailsWith<RpcFailure> { broadcastEvm { unknownOutcome() } }

        val attempt = store.attempts(SEND).single()
        assertEquals(hashOf(1), attempt.txid)
        assertEquals(AttemptSlot.Evm(41), attempt.slot)
        assertEquals(BigInteger.valueOf(4_850_000L), attempt.amount)
        assertEquals(EVM_TO, attempt.recipient)
        assertEquals(BigInteger.valueOf(2_400_000_000L), attempt.maxFeePerGas)
        assertEquals(listOf(41L to attempt), pendingNonceAttempts(store.attemptsOf(EVM_FROM), evmNetwork(sepolia), confirmed = 41, pending = 42))
        assertEquals(true, EvmSentNonces.holds(session, sepolia.chainId, EVM_FROM, 41))
    }

    /** A retry of the same bytes that the network accepts after a lost reply is the same transaction: the send keeps one attempt. */
    @Test
    fun aRetryAcceptedAfterAnUnknownOutcomeKeepsOneAttempt() = runBlocking {
        assertFailsWith<RpcFailure> { broadcastEvm { unknownOutcome() } }
        assertEquals(hashOf(1), broadcastEvm { hashOf(1) })

        assertEquals(listOf(hashOf(1)), store.attempts(SEND).map { it.txid })
    }

    /** A broadcast the network refused holds no nonce: no attempt is stored. */
    @Test
    fun aRefusedEvmBroadcastStoresNoAttempt() = runBlocking {
        assertFailsWith<RpcFailure> { broadcastEvm { throw RpcFailure(RpcFailure.Reason.ERROR, "nonce too low", ProviderError.Fatal("nonce too low")) } }

        assertEquals(emptyList(), store.attempts(SEND))
        assertEquals(false, EvmSentNonces.holds(session, sepolia.chainId, EVM_FROM, 41))
    }

    @Test
    fun aBitcoinBroadcastKeepsItsAmountRecipientAndVsize() = runBlocking {
        val net = BtcNetwork.TESTNET4
        val account = BtcAccount.fromSeed(PairFixtures.seed, net, ScriptType.NATIVE_SEGWIT)
        val other = BtcAccount.fromSeed(PairFixtures.seed, net, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        val coin = BtcCoin(BtcFixtures.funding(account, 0, 0, 100_000L, 1), 0, 0, 0)
        val plan = BtcSend.plan(account.watchOnly(), BtcSpendable(listOf(coin), nextChangeIndex = 3), other, amountSats = 30_000, feeRateSatPerVb = 2.0)
        store.recordBtcBroadcast(plan, hashOf(1))

        val attempt = store.attempts(plan.sendId).single()
        assertEquals(AttemptSlot.Bitcoin(plan.coins.map { "${it.previous.txid}:${it.vout}" }), attempt.slot)
        assertEquals(BigInteger.valueOf(30_000L), attempt.amount)
        assertEquals(BTC_ASSET, attempt.asset)
        assertEquals(other, attempt.recipient)
        assertEquals(AttemptFeeDetail.Bitcoin(plan.vsize), attempt.feeDetail)
        assertEquals(BigInteger.valueOf(plan.feeSats), attempt.plannedFee)
    }

    /** A Bitcoin send that spends the coins of a pending send takes its place (#2811): it is stored as that send's next attempt, of the kind REPLACE. */
    @Test
    fun aBitcoinSendThatSpendsAPendingSendsCoinsIsStoredAsItsReplaceAttempt() = runBlocking {
        val net = BtcNetwork.TESTNET4
        val account = BtcAccount.fromSeed(PairFixtures.seed, net, ScriptType.NATIVE_SEGWIT)
        val other = BtcAccount.fromSeed(PairFixtures.seed, net, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
        val coin = BtcCoin(BtcFixtures.funding(account, 0, 0, 100_000L, 1), 0, 0, 0)
        val first = BtcSend.plan(account.watchOnly(), BtcSpendable(listOf(coin), nextChangeIndex = 3), other, amountSats = 30_000, feeRateSatPerVb = 2.0)
        store.recordBtcBroadcast(first, hashOf(1))
        val pending = store.attempts(first.sendId).single()

        val held = BtcSpendable(emptyList(), nextChangeIndex = 4, heldByPendingSend = true, pendingCoins = mapOf(hashOf(1) to listOf(coin)))
        val replacement = BtcSend.plan(account.watchOnly(), held, other, amountSats = 30_000, feeRateSatPerVb = 5.0, replacing = pending)
        store.recordBtcBroadcast(replacement, hashOf(2))

        val attempts = store.attempts(first.sendId)
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.REPLACE), attempts.map { it.kind })
        assertEquals(listOf(hashOf(1), hashOf(2)), attempts.map { it.txid })
        assertEquals(0, store.countOf(replacement.sendId))
    }

    /**
     * An EVM send given a pending send's nonce through the Nonce field takes that send's slot (#2764), as a Bitcoin send above does: the send route
     * stores it as that send's next attempt, of the kind REPLACE, so Pending Send of that send, which loads the attempts by its ID, lists it. A send at
     * another nonce, and a cancel, stay as they are.
     */
    @Test
    fun anEvmSendAtAPendingSendsNonceIsStoredAsItsReplaceAttempt() = runBlocking {
        store.recordEvmBroadcast(evmSend(), hashOf(1))
        fun next(nonce: Long) = PreparedSend(
            sepolia, 0, EVM_FROM, EVM_TO, BigInteger.ONE, nonce, BigInteger.valueOf(65_000L), BigInteger.valueOf(3_000_000_000L),
            BigInteger.valueOf(1_000_000_000L), BigInteger.TEN.pow(18),
        )
        val other = next(41)

        val (placed, kind) = inPendingSlot(store.attemptsOf(EVM_FROM), other, AttemptKind.SEND)
        store.recordEvmBroadcast(placed, hashOf(2), kind)

        assertEquals(listOf(AttemptKind.SEND, AttemptKind.REPLACE), store.attempts(SEND).map { it.kind })
        assertEquals(listOf(hashOf(1), hashOf(2)), store.attempts(SEND).map { it.txid })
        assertEquals(0, store.countOf(other.sendId))
        assertContentEquals(other.payload, placed.payload)
        val later = next(42)
        assertEquals(later to AttemptKind.SEND, inPendingSlot(store.attemptsOf(EVM_FROM), later, AttemptKind.SEND))
        assertEquals(AttemptKind.CANCEL, inPendingSlot(store.attemptsOf(EVM_FROM), other, AttemptKind.CANCEL).second)
    }

    @Test
    fun anAlgorandBroadcastKeepsItsAmountAssetAndRecipient() = runBlocking {
        val params = AlgorandSuggestedParams(
            genesisId = "testnet-v1.0",
            genesisHash = java.util.Base64.getDecoder().decode("SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="),
            lastRound = 61_000_000L,
            feePerByte = 0L,
            minFee = 1_000L,
        )
        val funds = AlgorandFunds(balance = BigInteger.valueOf(2_000_000L), params = params)
        val plan = AlgorandSend.plan(
            ALGORAND_TESTNET, funds, fingerprint = 0x1234_5678L, accountIndex = 3, signer = ByteArray(32) { 7 }, to = ByteArray(32) { 0x42 },
            amount = BigInteger.valueOf(1_000_000L),
        )
        store.recordAlgorandBroadcast(plan, AlgorandAssets.native, hashOf(1))

        val attempt = store.attempts(plan.sendId).single()
        assertEquals(BigInteger.valueOf(1_000_000L), attempt.amount)
        assertEquals(TxAsset(contract = null, symbol = "ALGO", name = "Algorand", decimals = 6), attempt.asset)
        assertEquals(plan.toAddress, attempt.recipient)
        assertEquals(AttemptFeeDetail.Algorand, attempt.feeDetail)
        assertEquals(plan.fromAddress, attempt.account)
    }

    @Test
    fun aSolanaBroadcastKeepsItsAmountAssetRecipientAndPriorityFee() = runBlocking {
        val plan = solanaPlan()
        store.recordSolanaBroadcast(plan, setup = false, txid = hashOf(1), shown = SolanaAssets.native)

        val attempt = store.attempts(SEND).single()
        assertEquals(BigInteger.valueOf(1_000_000L), attempt.amount)
        assertEquals(TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9), attempt.asset)
        assertEquals(plan.recipientAddress, attempt.recipient)
        assertEquals(AttemptFeeDetail.Solana(100_000L), attempt.feeDetail)
    }

    @Test
    fun aSolanaTokenBroadcastKeepsTheTokenByItsMint() = runBlocking {
        val token = SplSendToken(mint = MINT, decimals = 6, amount = 25_000_000_000uL)
        val shown = SolanaSendAsset(null, "USDC", 6)
        store.recordSolanaBroadcast(solanaPlan(token = token), setup = false, txid = hashOf(1), shown = shown)

        val attempt = store.attempts(SEND).single()
        assertEquals(BigInteger.valueOf(25_000_000_000L), attempt.amount)
        // The shown coin is not this token, so the asset is named by its mint.
        assertEquals(MINT, attempt.asset?.contract)
        assertEquals(6, attempt.asset?.decimals)
    }

    @Test
    fun attemptsOfGivesTheAttemptsOfThatAccountOnly() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(1), 1L)
        store.record(OTHER, ACCOUNT, ETH, hashOf(2), fee, AttemptSlot.Evm(2), 2L)
        store.record(SEND, EVM_TO, ETH, hashOf(3), fee, AttemptSlot.Evm(3), 3L)

        assertEquals(setOf(hashOf(1), hashOf(2)), store.attemptsOf(ACCOUNT).map { it.txid }.toSet())
        assertEquals(listOf(hashOf(3)), store.attemptsOf(EVM_TO).map { it.txid })
        assertEquals(emptyList<SendAttempt>(), store.attemptsOf("0x00000000000000000000000000000000000000bb"))
    }

    @Test
    fun anAttemptKeepsItsSendId() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(1), 1L)

        assertEquals(SEND, store.attempts(SEND).single().sendId)
        assertEquals(SEND, store.attemptsOf(ACCOUNT).single().sendId)
    }

    @Test
    fun aSolanaSendThatNamesAPendingSendsNonceIsThatSendsNextAttemptOfKindReplace() = runBlocking {
        store.recordSolanaBroadcast(solanaPlan(send = SEND), setup = false, txid = hashOf(1), shown = SolanaAssets.native)
        store.recordSolanaBroadcast(solanaPlan(send = OTHER), setup = false, txid = hashOf(2), shown = SolanaAssets.native)

        val attempts = store.attempts(SEND)
        assertEquals(listOf(hashOf(1), hashOf(2)), attempts.map { it.txid })
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.REPLACE), attempts.map { it.kind })
        assertEquals(0, store.countOf(OTHER))
    }

    @Test
    fun aSolanaSendWithAnotherNonceIsANewSend() = runBlocking {
        store.recordSolanaBroadcast(solanaPlan(send = SEND), setup = false, txid = hashOf(1), shown = SolanaAssets.native)
        store.recordSolanaBroadcast(solanaPlan(send = OTHER, nonce = ByteArray(32) { 8 }), setup = false, txid = hashOf(2), shown = SolanaAssets.native)

        assertEquals(listOf(AttemptKind.SEND), store.attempts(SEND).map { it.kind })
        assertEquals(listOf(AttemptKind.SEND), store.attempts(OTHER).map { it.kind })
    }

    @Test
    fun countOfCountsEachSendOnItsOwn() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(1), 1L)
        store.record(SEND, ACCOUNT, ETH, hashOf(2), fee, AttemptSlot.Evm(1), 2L)
        store.record(OTHER, ACCOUNT, ETH, hashOf(3), fee, AttemptSlot.Evm(4), 3L)

        assertEquals(2, store.countOf(SEND))
        assertEquals(1, store.countOf(OTHER))
        assertEquals(0, store.countOf("never-sent"))
    }

    @Test
    fun purgeRemovesOnlyTheAttemptsOfAnotherVault() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(1), 1L)

        store.purgeUnreadable()
        assertEquals(1, database.attempts().all().size)

        TxAttemptStore(database.attempts(), keys(seed = 2)).purgeUnreadable()
        assertEquals(0, database.attempts().all().size)
    }

    private companion object {
        const val SEND = "5b2e8f10-7c3a-4d9e-9a61-2f0c4e8b7d13"
        const val WALLET = "11111111-2222-4333-8444-555555555555"
        const val OTHER = "0a0b0c0d-0000-4000-8000-00000000beef"
        const val ACCOUNT = "0x00000000000000000000000000000000000000aa"
        const val EVM_FROM = "0x00000000000000000000000000000000000000Aa"
        const val EVM_TO = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2"
        const val USDC = "0x1c7D4B196Cb0C7B01d743Fbc6116a902379C7238"
        const val MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        val ETH_ASSET = TxAsset(contract = null, symbol = "ETH", name = "Ethereum", decimals = 18)
    }

    /** The database file and its log: what a copy of the database holds at this moment. */
    private fun databaseFiles(): List<File> = listOf(dbFile, File(tmp.root, "tx.db-wal")).filter { it.exists() }

    /** Truncates the log, so the writes so far are in the file, as they are after a checkpoint. */
    private fun checkpoint() {
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    /**
     * Issue #2938: a deleted attempt leaves none of its sealed payload in the database file or its log when the delete returns. The file is read while
     * the database is open, as a copy taken right after the delete would be.
     */
    @Test
    fun removeAccountsLeavesNoDeletedAttemptInTheDatabaseOrItsLog() = runBlocking {
        store.record(SEND, ACCOUNT, ETH, hashOf(1), fee, AttemptSlot.Evm(41), 1_000L)
        val payload = database.attempts().all().single().payload
        checkpoint()
        assertTrue(databaseFiles().any { it.readBytes().containsBytes(payload) }, "the fixture holds the attempt before the delete")

        store.removeAccounts(listOf(ACCOUNT))

        assertEquals(0, store.countOf(SEND))
        databaseFiles().forEach { assertFalse(it.readBytes().containsBytes(payload), "${it.name} holds a deleted attempt") }
    }

}
