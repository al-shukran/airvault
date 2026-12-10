package app.lumio.evm

import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.signedFields
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import app.lensly.core.wallet.toHex
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.GasQuote
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.PresignedCancel
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxStore
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.web3j.crypto.Hash

/**
 * The cancel Lensly signed with a send (#2806 T5): Lumio uses it only while the send has its one attempt, the stored bytes are that cancel signed by the
 * sending account, its fee meets the replacement minimum, the balance pays it, and its gas limit is at least the gas of a cancel built now (#3162). It
 * is sent as it is, only while the send's nonce is unused.
 */
class EvmCancelStoredTest {
    private val sepolia = EvmChain(11_155_111L, "Sepolia", "ETH", 18, true, null)
    private val network = TxStore.networkKey(NetworkId(Networks.evm(sepolia.chainId), testnet = true))
    private val from = AccountAddresses.addressAt(HdWallet(Mnemonic.toSeed(EvmFixtures.artMnemonic)).accountXpub(), 0)
    private val other = HdWallet(Mnemonic.toSeed(EvmFixtures.artMnemonic)).privateKey(1)
    private val balance = BigInteger.TEN.pow(18)
    private val transfer = BigInteger.valueOf(21_000)

    /** The cancel Lensly signs with the send: nonce 41, 14 gwei cap, 2 gwei tip, 21,000 gas. */
    private fun cancel(nonce: Long = 41, cap: Long = 14_000_000_000L, tip: Long = 2_000_000_000L, gas: BigInteger = transfer): PreparedSend =
        PreparedSend(sepolia, 0, from, from, BigInteger.ZERO, nonce, gas, BigInteger.valueOf(cap), BigInteger.valueOf(tip), balance, sendId = SEND)

    private fun rawOf(cancel: PreparedSend, key: ByteArray = EvmFixtures.artKey): ByteArray {
        val signature = TxSigner.signatureOf(cancel.payload, EvmSigned(cancel.tx.signedFields()), EvmFixtures.singleKeySigner(key))
        return checkNotNull(cancel.tx.encodeSigned(signature))
    }

    /** The send's attempt, at 2.4 gwei cap and 1 gwei tip in nonce 41, holding [kept] as stored with it. */
    private fun attempt(kept: PreparedSend? = cancel(), raw: ByteArray? = kept?.let { rawOf(it) }, index: Int = 0, kind: AttemptKind = AttemptKind.SEND) =
        SendAttempt(
            index = index,
            kind = kind,
            txid = "0x" + "9".repeat(64),
            plannedFee = BigInteger.valueOf(21_000L * 2_400_000_000L),
            sentAtMs = 0L,
            status = AttemptStatus.PENDING,
            chain = network,
            slot = AttemptSlot.Evm(41),
            amount = BigInteger("4850000000000000000"),
            asset = TxAsset(contract = null, symbol = "ETH", name = "Sepolia", decimals = 18),
            recipient = "0x9f8F72aA9304c8B593d555F12eF6589cC3A579A2",
            feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(1_000_000_000L), transfer, legacy = false),
            maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
            sendId = SEND,
            account = from,
            presignedCancel = kept?.let {
                PresignedCancel(checkNotNull(raw).toHex(), it.maxFeePerGas, AttemptFeeDetail.Evm(it.maxPriorityFeePerGas, it.gasLimit, legacy = false), SIGNED_AT)
            },
        )

    private fun storedOf(vararg attempts: SendAttempt, gas: BigInteger = transfer, funds: BigInteger = balance): StoredCancel? =
        EvmCancel.stored(sepolia, 0, from, attempts.toList(), emptyList(), gas, funds)

    @Test
    fun aStuckSendsStoredCancelIsUsedAsLenslySignedIt() {
        val stored = assertNotNull(storedOf(attempt()))
        assertContentEquals(rawOf(cancel()), stored.raw)
        assertEquals(41L, stored.cancel.nonce)
        assertEquals(from, stored.cancel.to)
        assertEquals(BigInteger.ZERO, stored.cancel.valueWei)
        assertEquals(SEND, stored.cancel.sendId)
        assertEquals(SIGNED_AT, stored.signedAtMs)
    }

    /**
     * #3398: another send of the account pending at the send's nonce at 20 gwei (3 gwei tip) is more than the stored 14 gwei cancel can replace, so
     * Cancel signs a new one. Such a send at another nonce or on another network changes nothing.
     */
    @Test
    fun anotherSendAtTheNonceThatPaysMoreStopsTheStoredCancel() {
        val otherSend = attempt(kept = null).copy(
            txid = "0x" + "7".repeat(64),
            sendId = "another-send",
            maxFeePerGas = BigInteger.valueOf(20_000_000_000L),
            feeDetail = AttemptFeeDetail.Evm(BigInteger.valueOf(3_000_000_000L), transfer, legacy = false),
        )
        fun storedWith(account: SendAttempt) = EvmCancel.stored(sepolia, 0, from, listOf(attempt()), listOf(account), transfer, balance)

        assertNull(storedWith(otherSend))
        assertNotNull(storedWith(otherSend.copy(slot = AttemptSlot.Evm(42))))
        assertNotNull(storedWith(otherSend.copy(chain = TxStore.networkKey(NetworkId(Networks.evm(1L), testnet = false)))))
    }

    /** Decision 2026-12-07: after a Replace the stored cancel no longer replaces the highest attempt, so Cancel signs a new one. */
    @Test
    fun afterAReplaceTheStoredCancelIsNotUsed() {
        assertNull(storedOf(attempt(), attempt(kept = null, index = 1, kind = AttemptKind.REPLACE)))
    }

    @Test
    fun aSendWithNoStoredCancelHasNone() {
        assertNull(storedOf(attempt(kept = null)))
    }

    @Test
    fun aStoredCancelBelowTheReplacementMinimumIsNotUsed() {
        // The minimum over the send's 2.4 gwei cap is 2.64 gwei, and over its 1 gwei tip 1.1 gwei.
        assertNull(storedOf(attempt(cancel(cap = 2_639_999_999L))))
        assertNull(storedOf(attempt(cancel(tip = 1_099_999_999L))))
        assertNotNull(storedOf(attempt(cancel(cap = 2_640_000_000L, tip = 1_100_000_000L))))
    }

    /**
     * #3162: a signed gas limit cannot change. On a network whose 0 self-transfer is estimated above 21,000 (Arbitrum One 21,531, zkSync Era 146,399)
     * the cancel built now takes more gas, and the stored one at 21,000 is not offered.
     */
    @Test
    fun aStoredCancelBelowTheGasTheNetworkChargesIsNotUsed() {
        assertNotNull(storedOf(attempt(), gas = EvmCancel.gasLimitOf(BigInteger.valueOf(21_000))))
        assertNull(storedOf(attempt(), gas = EvmCancel.gasLimitOf(BigInteger.valueOf(21_531))))
        assertNull(storedOf(attempt(), gas = EvmCancel.gasLimitOf(BigInteger.valueOf(146_399))))
    }

    @Test
    fun aStoredCancelTheBalanceCannotPayIsNotUsed() {
        // 21,000 gas at 14 gwei can cost 0.000294 ETH.
        assertNull(storedOf(attempt(), funds = BigInteger.valueOf(293_999_999_999_999L)))
        assertNotNull(storedOf(attempt(), funds = BigInteger.valueOf(294_000_000_000_000L)))
    }

    @Test
    fun storedBytesThatAreNotThisCancelSignedByTheAccountAreNotUsed() {
        // Signed by another key.
        assertNull(storedOf(attempt(raw = rawOf(cancel(), key = other))))
        // Another nonce's cancel stored under this send's terms.
        assertNull(storedOf(attempt(raw = rawOf(cancel(nonce = 42)))))
        // A changed byte.
        val altered = rawOf(cancel()).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertNull(storedOf(attempt(raw = altered)))
        // Not a signed transaction at all.
        assertNull(storedOf(attempt(raw = byteArrayOf(2, 0x0c0.toByte()))))
    }

    @Test
    fun theStoredCancelIsSentOnlyWhileTheSendsNonceIsUnused() {
        val stored = assertNotNull(storedOf(attempt()))
        val sent = mutableListOf<ByteArray>()
        val hash = "0x" + Hash.sha3(stored.raw).toHex()
        fun sendWith(confirmed: Long): String = runBlocking {
            EvmCancel.sendStored(stored, confirmedNonce = { confirmed }, broadcast = { raw -> sent += raw; hash })
        }

        val used = assertFailsWith<NonceUsed> { sendWith(confirmed = 42) }
        assertEquals("Nonce 41 is already used by a confirmed transaction.", used.message)
        assertTrue(sent.isEmpty())

        assertEquals(hash, sendWith(confirmed = 41))
        assertContentEquals(stored.raw, sent.single())
    }

    @Test
    fun anEndpointThatReportsAnotherHashIsAFailure() {
        val stored = assertNotNull(storedOf(attempt()))
        assertFailsWith<RpcFailure> { runBlocking { EvmCancel.sendStored(stored, { 0L }, { "0x" + "ab".repeat(32) }) } }
    }

    /** Decision 2026-12-07: the fee is low when the latest base fee plus the Normal priority fee is above the stored cap. */
    @Test
    fun theStoredFeeIsLowWhenBlocksTakeMoreThanItsCap() {
        val stored = cancel()
        assertEquals(BigInteger.valueOf(16_000_000_000L), EvmCancel.blocksTake(GasQuote(BigInteger.valueOf(15_000_000_000L), BigInteger.valueOf(1_000_000_000L))))
        assertTrue(EvmCancel.isLow(stored, BigInteger.valueOf(14_000_000_001L)))
        assertFalse(EvmCancel.isLow(stored, BigInteger.valueOf(14_000_000_000L)))
    }

    private companion object {
        const val SEND = "6f1c2c0e-2806-4c1a-9d1e-000000000005"
        const val SIGNED_AT = 1_765_000_000_000L
    }
}
