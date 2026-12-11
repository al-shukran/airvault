package app.lumio

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.data.db.LumioDatabase
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxKeys
import app.lumio.data.tx.TxStore
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendPreparation
import app.lumio.evm.SendKind
import app.lumio.send.cancel.EvmFee
import app.lumio.tokens.Token
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.EvmReplace
import app.lumio.transactions.evmNetwork
import java.io.File
import java.math.BigInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A revoke at the nonce of a pending send Lumio stored is stored as that send's next attempt, kind REVOKE (#2764). A revoke at any other nonce stores no
 * attempt. No revoke nonce is recorded as a sent send's, so no send review calls a revoke "a send you made". The readers of the attempts skip a revoke where a send is meant: a replacement starts from the send,
 * and the fee sheet's nonces in use name the send.
 */
@RunWith(RobolectricTestRunner::class)
class RevokeAttemptTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val chain = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val usdc = Token(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)
    private val from = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val spender = "0x1111111111111111111111111111111111111111"
    private val raw = byteArrayOf(2, 3)
    private lateinit var database: LumioDatabase
    private lateinit var session: VaultSession
    private lateinit var store: TxAttemptStore

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "tx.db"))
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() })
        store = TxAttemptStore(database.attempts(), TxKeys.from(session))
    }

    @After
    fun close() {
        database.close()
    }

    private fun send(nonce: Long, kind: SendKind = SendKind.TRANSFER, token: Token? = null, value: BigInteger = BigInteger.ZERO) = PreparedSend(
        chain = chain,
        index = 0,
        from = from,
        to = spender,
        valueWei = value,
        nonce = nonce,
        gasLimit = BigInteger.valueOf(69_000),
        maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
        maxPriorityFeePerGas = BigInteger.valueOf(1_000_000_000L),
        balanceWei = BigInteger.TEN.pow(18),
        token = token,
        kind = kind,
    )

    private fun attempt(kind: AttemptKind, txid: String, sentAtMs: Long) = SendAttempt(
        index = 0,
        kind = kind,
        txid = txid,
        plannedFee = BigInteger.ONE,
        sentAtMs = sentAtMs,
        status = AttemptStatus.PENDING,
        chain = TxStore.networkKey(evmNetwork(chain)),
        slot = AttemptSlot.Evm(7),
        amount = BigInteger.ONE,
        asset = TxAsset(usdc.contract, "USDC", "USD Coin", 6),
        recipient = spender,
        sendId = "send-1",
        account = from,
    )

    @Test
    fun aRevokeAtAPendingSendsNonceIsStoredAsThatSendsNextAttempt() = runBlocking {
        val pending = send(7, token = usdc, value = BigInteger.TEN.pow(6))
        val sentTxid = "0x" + "a".repeat(64)
        val revokeTxid = "0x" + "b".repeat(64)
        store.recordEvmBroadcast(pending, sentTxid)

        assertEquals(revokeTxid, recordedRevoke(send(7, SendKind.REVOKE, usdc), revokeTxid, store, raw) { revokeTxid })

        val stored = store.attempts(pending.sendId)
        assertEquals(listOf(AttemptKind.SEND, AttemptKind.REVOKE), stored.map { it.kind })
        assertEquals(revokeTxid, stored.last().txid)
    }

    @Test
    fun aRevokeAtAnotherNonceStoresNoAttemptAndNoSentNonce() = runBlocking {
        val pending = send(7, token = usdc, value = BigInteger.TEN.pow(6))
        store.recordEvmBroadcast(pending, "0x" + "a".repeat(64))
        val revokeTxid = "0x" + "c".repeat(64)

        recordedRevoke(send(9, SendKind.REVOKE, usdc), revokeTxid, store, raw) { revokeTxid }

        assertEquals(listOf(AttemptKind.SEND), store.attempts(pending.sendId).map { it.kind })
        assertTrue(store.attemptsOf(from).none { it.kind == AttemptKind.REVOKE })
        // A send at nonce 9 must not be told it can replace "a send you made" when only a revoke used it (#2764 review).
        assertEquals(false, EvmSentNonces.holds(session, 1L, from, 9))
    }

    @Test
    fun aRevokeIsNamedTheRevokeInPendingSend() {
        val sent = attempt(AttemptKind.SEND, "0x" + "a".repeat(64), 1_000L)
        val revoke = attempt(AttemptKind.REVOKE, "0x" + "b".repeat(64), 2_000L)
        assertEquals("The revoke", EvmPendingSend.nameOf(listOf(sent, revoke), 1))
        assertEquals("Revoke", EvmPendingSend.kindOf(AttemptKind.REVOKE))
    }

    @Test
    fun aReplacementStartsFromTheSendNotFromARevoke() {
        val sent = attempt(AttemptKind.SEND, "0x" + "a".repeat(64), 1_000L)
        val revoke = attempt(AttemptKind.REVOKE, "0x" + "b".repeat(64), 2_000L)
        assertEquals(sent.txid, EvmReplace.baseOf(listOf(sent, revoke)).attempt.txid)
    }

    @Test
    fun theNoncesInUseNameTheSendNotARevoke() {
        val sent = attempt(AttemptKind.SEND, "0x" + "a".repeat(64), 1_000L)
        val revoke = attempt(AttemptKind.REVOKE, "0x" + "b".repeat(64), 2_000L)
        val listed = pendingNonceAttempts(listOf(sent, revoke), evmNetwork(chain), confirmed = 0L, pending = 8L).single()
        assertEquals(7L, listed.first)
        assertEquals(sent.txid, listed.second.txid)
    }

    @Test
    fun aRevokeStoredUnderASendKeepsItsPayload() {
        val revoke = send(7, SendKind.REVOKE, usdc)
        val stored = revoke.inSlot("send-1", revoke.nonce, EvmFee(revoke.maxFeePerGas, revoke.maxPriorityFeePerGas))
        assertTrue(revoke.payload.contentEquals(stored.payload))
        assertEquals("send-1", stored.sendId)
    }

    @Test
    fun theEditedRevokeCarriesTheChosenNonceAndAnUntouchedSheetKeepsThePayload() {
        val fee = EvmAmountFee()
        val suggested = send(7, SendKind.REVOKE, usdc)
        fee.onPrepared(SendPreparation.Ready(suggested))
        fee.apply(send(7, SendKind.REVOKE, usdc))
        assertTrue(fee.edited!!.payload.contentEquals(suggested.payload))
        fee.apply(send(9, SendKind.REVOKE, usdc))
        assertEquals(9L, fee.edited!!.nonce)
        assertEquals(9L, fee.edited!!.tx.nonce.toLong())
    }
}
