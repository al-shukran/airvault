package app.lumio.send.algorand

import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStore
import app.lumio.send.Landing
import app.lumio.send.algorand.AlgorandSlot.AttemptLanding
import app.lumio.send.cancel.ReplacementFee
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * The cancel, the replacement and the landing of a pending Algorand send (#2797): a transaction placed in the send's slot carries the send's lease and
 * valid rounds byte for byte, and nothing is placed in a slot that is not the send's beyond doubt.
 */
class AlgorandSlotTest {
    private val signer = ByteArray(32) { 9 }
    private val recipient = ByteArray(32) { 8 }
    private val other = ByteArray(32) { 7 }
    private val usdc = 10458941UL
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = ByteArray(32) { 1 },
        lastRound = 50_000_000L,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val funds = AlgorandFunds(BigInteger.valueOf(10_000_000_000L), params)
    private val account = AlgorandSlot.Account(ALGORAND_TESTNET, AlgoAddress.encode(signer), signer, fingerprint = 1L, accountIndex = 0)
    private val fee = BigInteger.valueOf(10_000L)

    /** The pending send: 2 ALGO to [recipient] at the minimum fee, with its own new lease. */
    private val send: AlgorandPaymentPlan =
        AlgorandSend.plan(ALGORAND_TESTNET, funds, 1L, 0, signer, recipient, BigInteger.valueOf(2_000_000L))

    private fun attempt(
        index: Int = 0,
        slot: AttemptSlot = AlgorandSend.attemptSlot(send),
        sendId: String? = send.sendId,
        chain: String = TxStore.networkKey(ALGORAND_TESTNET),
        plannedFee: BigInteger = send.fee,
        txid: String = "TX$index",
        account: String? = AlgoAddress.encode(signer),
    ) = SendAttempt(
        index = index,
        kind = if (index == 0) AttemptKind.SEND else AttemptKind.CANCEL,
        txid = txid,
        plannedFee = plannedFee,
        sentAtMs = 1_000L + index,
        status = AttemptStatus.PENDING,
        chain = chain,
        slot = slot,
        sendId = sendId,
        account = account,
    )

    private fun leaseHex(): String = (AlgorandSend.attemptSlot(send).lease)!!

    @Test
    fun theCancelReusesTheLeaseAndRoundsOfTheSendByteForByte() {
        val cancel = AlgorandSlot.cancelOf(listOf(attempt()), account, funds.at(lastRound = 50_000_500L), fee)
        val txn = assertIs<Payment>(AlgoTxnDecoder.decode(cancel.txnBytes))

        assertContentEquals(send.txn.lease, txn.lease, "the cancel holds the send's lease")
        assertEquals(send.txn.firstValid, txn.firstValid, "the cancel's first valid round is the send's, not the current round")
        assertEquals(send.txn.lastValid, txn.lastValid)
        assertContentEquals(send.txn.genesisHash, txn.genesisHash)
        assertEquals(send.sendId, cancel.sendId, "the cancel is stored under the send's ID")
    }

    @Test
    fun theCancelPaysZeroToTheSenderWithNoCloseToAndNoRekeyAtTheGivenFee() {
        val cancel = AlgorandSlot.cancelOf(listOf(attempt()), account, funds, fee)
        val txn = assertIs<Payment>(AlgoTxnDecoder.decode(cancel.txnBytes))

        assertContentEquals(signer, txn.sender)
        assertContentEquals(signer, txn.receiver, "the cancel pays the sender")
        assertEquals(0UL, txn.amount)
        assertNull(txn.closeTo)
        assertNull(txn.rekeyTo)
        assertNull(txn.group)
        assertEquals(10_000UL, txn.fee)
        assertEquals(account.address, cancel.toAddress)
        assertEquals(BigInteger.ZERO, cancel.amount)
    }

    @Test
    fun aReplacementPaysTheNewRecipientInTheSendsSlot() {
        val plan = AlgorandSlot.replaceOf(listOf(attempt()), account, funds.at(lastRound = 50_000_900L), other, BigInteger.valueOf(1_500_000L), null, fee)
        val txn = assertIs<Payment>(AlgoTxnDecoder.decode(plan.txnBytes))

        assertContentEquals(send.txn.lease, txn.lease)
        assertEquals(send.txn.firstValid, txn.firstValid)
        assertEquals(send.txn.lastValid, txn.lastValid)
        assertContentEquals(other, txn.receiver)
        assertEquals(1_500_000UL, txn.amount)
        assertEquals(10_000UL, txn.fee)
        assertNull(txn.closeTo)
        assertEquals(send.sendId, plan.sendId)
    }

    @Test
    fun anAssetReplacementTransfersTheAssetInTheSendsSlot() {
        val plan = AlgorandSlot.replaceOf(
            listOf(attempt()), account, funds, other, BigInteger.valueOf(2_500_000L), AlgorandSlot.Asset(usdc, BigInteger.valueOf(3_000_000L), true), fee,
        )
        val txn = assertIs<AssetTransfer>(AlgoTxnDecoder.decode(plan.txnBytes))

        assertContentEquals(send.txn.lease, txn.lease)
        assertEquals(send.txn.firstValid, txn.firstValid)
        assertEquals(send.txn.lastValid, txn.lastValid)
        assertEquals(usdc, txn.assetId)
        assertEquals(2_500_000UL, txn.amount)
        assertContentEquals(other, txn.receiver)
        assertNull(txn.closeTo)
        assertNull(txn.assetSender)
        assertEquals(send.sendId, plan.sendId)
    }

    /** #3465: an opt-in placed in the send's slot is a transfer of zero units of the asset to the account itself, with the send's lease and rounds. */
    @Test
    fun anOptInInTheSendsSlotTransfersZeroOfTheAssetToItselfWithTheSendsLeaseAndRounds() {
        val plan = AlgorandSlot.optInOf(listOf(attempt()), account, funds.at(lastRound = 50_000_900L), usdc, fee)
        val txn = assertIs<AssetTransfer>(AlgoTxnDecoder.decode(plan.txnBytes))

        assertContentEquals(send.txn.lease, txn.lease, "the opt-in holds the send's lease")
        assertEquals(send.txn.firstValid, txn.firstValid, "the opt-in's first valid round is the send's, not the current round")
        assertEquals(send.txn.lastValid, txn.lastValid)
        assertContentEquals(send.txn.genesisHash, txn.genesisHash)
        assertEquals(usdc, txn.assetId)
        assertEquals(0UL, txn.amount)
        assertContentEquals(signer, txn.sender)
        assertContentEquals(signer, txn.receiver, "an opt-in is to the account itself")
        assertNull(txn.closeTo)
        assertNull(txn.assetSender)
        assertNull(txn.rekeyTo)
        assertEquals(10_000UL, txn.fee)
        assertTrue(plan.isOptIn)
        assertEquals(account.address, plan.toAddress)
        assertEquals(send.sendId, plan.sendId, "the opt-in is stored under the send's ID")
    }

    /** #3465: an opt-in in the send's slot is refused as a cancel is, and as a new opt-in is when the balance cannot hold one more asset. */
    @Test
    fun anOptInInTheSendsSlotIsRefusedAsACancelAndANewOptInAre() {
        val noLease = attempt(slot = AttemptSlot.Algorand(null, send.firstValid.toLong(), send.lastValid.toLong()))
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.optInOf(listOf(noLease), account, funds, usdc, fee) }
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.optInOf(listOf(attempt()), account, funds, usdc, send.fee) }
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.optInOf(listOf(attempt()), account, funds.at(lastRound = send.lastValid.toLong()), usdc, fee) }
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.optInOf(listOf(attempt()), account, funds, 0UL, fee) }
        // The balance covers the fee and today's minimum, but not the 0.1 ALGO the new asset adds to it.
        val short = AlgorandFunds(fee + AlgorandFunds(BigInteger.ZERO, params).minimum + BigInteger.valueOf(ASSET_MIN_BALANCE - 1), params)
        val refused = assertFailsWith<IllegalArgumentException> { AlgorandSlot.optInOf(listOf(attempt()), account, short, usdc, fee) }
        assertEquals(AsaSend.NOT_ENOUGH_ALGO, refused.message)
        AlgorandSlot.optInOf(listOf(attempt()), account, AlgorandFunds(short.balance + BigInteger.ONE, params), usdc, fee)
    }

    @Test
    fun anAttemptWithoutALeaseGetsNoCancelAndNoReplacement() {
        val noLease = attempt(slot = AttemptSlot.Algorand(null, send.firstValid.toLong(), send.lastValid.toLong()))
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(listOf(noLease), account, funds, fee) }
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.replaceOf(listOf(noLease), account, funds, other, BigInteger.ONE, null, fee) }
        val shortLease = attempt(slot = AttemptSlot.Algorand("ab".repeat(31), send.firstValid.toLong(), send.lastValid.toLong()))
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(listOf(shortLease), account, funds, fee) }
    }

    @Test
    fun attemptsThatDoNotShareOneLeaseAndOnePairOfRoundsAreRefused() {
        val first = attempt()
        val otherLease = attempt(index = 1, slot = AttemptSlot.Algorand("cd".repeat(32), send.firstValid.toLong(), send.lastValid.toLong()))
        val otherRounds = attempt(index = 1, slot = AttemptSlot.Algorand(leaseHex(), send.firstValid.toLong(), send.lastValid.toLong() + 1))
        val evm = attempt(index = 1, slot = AttemptSlot.Evm(4))
        for (second in listOf(otherLease, otherRounds, evm)) {
            assertFailsWith<IllegalArgumentException>("$second") { AlgorandSlot.cancelOf(listOf(first, second), account, funds, fee) }
            assertFailsWith<IllegalArgumentException>("$second") {
                AlgorandSlot.replaceOf(listOf(first, second), account, funds, other, BigInteger.ONE, null, fee)
            }
        }
        // Two attempts of the same slot are one send's.
        AlgorandSlot.cancelOf(listOf(first, attempt(index = 1, plannedFee = BigInteger.valueOf(5_000L))), account, funds, fee)
    }

    @Test
    fun aKeyThatIsNotTheSendersIsRefused() {
        val wrongKey = AlgorandSlot.Account(ALGORAND_TESTNET, AlgoAddress.encode(signer), other, 1L, 0)
        val wrongAddress = AlgorandSlot.Account(ALGORAND_TESTNET, AlgoAddress.encode(other), signer, 1L, 0)
        // A key that matches its own address, of an account that did not broadcast the send.
        val anotherAccount = AlgorandSlot.Account(ALGORAND_TESTNET, AlgoAddress.encode(other), other, 1L, 0)
        for (wrong in listOf(wrongKey, wrongAddress, anotherAccount)) {
            assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(listOf(attempt()), wrong, funds, fee) }
            assertFailsWith<IllegalArgumentException> { AlgorandSlot.replaceOf(listOf(attempt()), wrong, funds, other, BigInteger.ONE, null, fee) }
        }
        // An attempt that does not name the account that broadcast it, among attempts that do.
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(listOf(attempt(), attempt(index = 1, account = null)), account, funds, fee) }
    }

    @Test
    fun attemptsOfAnotherSendOrNetworkOrNoneAreRefused() {
        val cases = listOf(
            listOf(attempt(sendId = null)),
            listOf(attempt(), attempt(index = 1, sendId = "another")),
            listOf(attempt(chain = TxStore.networkKey(ALGORAND_MAINNET))),
            emptyList(),
        )
        for (attempts in cases) {
            assertFailsWith<IllegalArgumentException>("$attempts") { AlgorandSlot.cancelOf(attempts, account, funds, fee) }
        }
    }

    @Test
    fun nothingTakesTheSlotOnceTheNetworkHasPassedItsLastValidRound() {
        val last = send.lastValid.toLong()
        AlgorandSlot.cancelOf(listOf(attempt()), account, funds.at(lastRound = last - 1), fee)
        for (round in listOf(last, last + 1)) {
            assertFailsWith<IllegalArgumentException>("round $round") { AlgorandSlot.cancelOf(listOf(attempt()), account, funds.at(lastRound = round), fee) }
            assertFailsWith<IllegalArgumentException>("round $round") {
                AlgorandSlot.replaceOf(listOf(attempt()), account, funds.at(lastRound = round), other, BigInteger.ONE, null, fee)
            }
        }
    }

    @Test
    fun theFeeMustBeAboveEveryAttemptsFeeAndTheNetworksFee() {
        val attempts = listOf(attempt(), attempt(index = 1, plannedFee = BigInteger.valueOf(5_000L)))
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(attempts, account, funds, BigInteger.valueOf(5_000L)) }
        AlgorandSlot.cancelOf(attempts, account, funds, BigInteger.valueOf(5_001L))
        // A fee per byte that asks more than the given fee refuses it.
        val busy = AlgorandFunds(funds.balance, params.copy(feePerByte = 100L))
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(listOf(attempt()), account, busy, BigInteger.valueOf(5_000L)) }
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(listOf(attempt()), account, funds, BigInteger.ONE.shiftLeft(64)) }
    }

    @Test
    fun aBalanceThatCannotPayIsRefused() {
        val poor = AlgorandFunds(BigInteger.valueOf(AlgorandSend.MIN_BALANCE + 9_999L), params)
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.cancelOf(listOf(attempt()), account, poor, fee) }
        AlgorandSlot.cancelOf(listOf(attempt()), account, AlgorandFunds(BigInteger.valueOf(AlgorandSend.MIN_BALANCE + 10_000L), params), fee)
        assertFailsWith<IllegalArgumentException> {
            AlgorandSlot.replaceOf(listOf(attempt()), account, AlgorandFunds(BigInteger.valueOf(AlgorandSend.MIN_BALANCE + 10_000L), params), other, BigInteger.ONE, null, fee)
        }
        assertFailsWith<IllegalArgumentException> {
            AlgorandSlot.replaceOf(listOf(attempt()), account, funds, other, BigInteger.TEN, AlgorandSlot.Asset(usdc, BigInteger.ONE, true), fee)
        }
        assertFailsWith<IllegalArgumentException> {
            AlgorandSlot.replaceOf(listOf(attempt()), account, funds, other, BigInteger.ONE, AlgorandSlot.Asset(usdc, BigInteger.TEN, false), fee)
        }
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.replaceOf(listOf(attempt()), account, funds, other, BigInteger.ZERO, null, fee) }
    }

    private fun landing(attempts: List<SendAttempt>, round: Long, reads: Map<String, Landing>, everyBroadcastStored: Boolean = true) =
        runBlocking { AlgorandSlot.landingOf(attempts, round, everyBroadcastStored, reads::getValue) }

    @Test
    fun landingMarksTheConfirmedAttemptAndTheOthersReplacedOrDropped() {
        val attempts = listOf(attempt(), attempt(index = 1), attempt(index = 2))
        val round = params.lastRound
        assertEquals(
            mapOf(0 to AttemptLanding.REPLACED, 1 to AttemptLanding.CONFIRMED, 2 to AttemptLanding.DROPPED),
            landing(attempts, round, mapOf("TX0" to Landing.REFUSED, "TX1" to Landing.LANDED, "TX2" to Landing.PENDING)),
        )
        assertEquals(
            mapOf(0 to AttemptLanding.CONFIRMED, 1 to AttemptLanding.DROPPED, 2 to AttemptLanding.DROPPED),
            landing(attempts, round, mapOf("TX0" to Landing.LANDED, "TX1" to Landing.REFUSED, "TX2" to Landing.PENDING)),
        )
    }

    @Test
    fun landingBeforeTheLastValidRoundKeepsUnreadAttemptsPending() {
        val attempts = listOf(attempt(), attempt(index = 1))
        assertEquals(
            mapOf(0 to AttemptLanding.PENDING, 1 to AttemptLanding.DROPPED),
            landing(attempts, send.lastValid.toLong() - 1, mapOf("TX0" to Landing.PENDING, "TX1" to Landing.REFUSED)),
        )
        // Refused everywhere, but the network has not reached the last valid round: not expired.
        assertEquals(
            mapOf(0 to AttemptLanding.DROPPED, 1 to AttemptLanding.DROPPED),
            landing(attempts, send.lastValid.toLong() - 1, mapOf("TX0" to Landing.REFUSED, "TX1" to Landing.REFUSED)),
        )
        // A dropped read (#3321) is a failed attempt too, before the last valid round as after it.
        assertEquals(
            mapOf(0 to AttemptLanding.PENDING, 1 to AttemptLanding.DROPPED),
            landing(attempts, send.lastValid.toLong() - 1, mapOf("TX0" to Landing.PENDING, "TX1" to Landing.DROPPED)),
        )
    }

    @Test
    fun landingMarksAllExpiredAfterTheLastValidRoundWithNoneConfirmed() {
        val attempts = listOf(attempt(), attempt(index = 1))
        val last = send.lastValid.toLong()
        assertEquals(
            mapOf(0 to AttemptLanding.EXPIRED, 1 to AttemptLanding.EXPIRED),
            landing(attempts, last, mapOf("TX0" to Landing.DROPPED, "TX1" to Landing.DROPPED)),
        )
        // One still unread past the last round (the indexer lags): nothing is called expired yet.
        assertEquals(
            mapOf(0 to AttemptLanding.PENDING, 1 to AttemptLanding.DROPPED),
            landing(attempts, last + 5, mapOf("TX0" to Landing.PENDING, "TX1" to Landing.REFUSED)),
        )
        // A confirmed attempt is never expired.
        assertEquals(
            mapOf(0 to AttemptLanding.CONFIRMED, 1 to AttemptLanding.DROPPED),
            landing(attempts, last + 5, mapOf("TX0" to Landing.LANDED, "TX1" to Landing.REFUSED)),
        )
    }

    @Test
    fun landingIsNeverExpiredWhenABroadcastMayLackAStoredAttempt() {
        // #3135: a cancel or replacement the network took whose attempt was not stored (a failed store, an unreadable answer) may have confirmed in
        // the slot. Every stored attempt reads refused past the last valid round, yet the send is not shown clean, so it is not expired.
        val attempts = listOf(attempt(), attempt(index = 1))
        val last = send.lastValid.toLong()
        val refused = mapOf("TX0" to Landing.REFUSED, "TX1" to Landing.REFUSED)
        assertEquals(
            mapOf(0 to AttemptLanding.NOT_CONFIRMED, 1 to AttemptLanding.NOT_CONFIRMED),
            landing(attempts, last, refused, everyBroadcastStored = false),
        )
        assertEquals(
            mapOf(0 to AttemptLanding.NOT_CONFIRMED),
            landing(listOf(attempt()), last + 5, mapOf("TX0" to Landing.REFUSED), everyBroadcastStored = false),
        )
        // Before the last valid round, or with an attempt confirmed or unread, the stored attempts decide as before.
        assertEquals(
            mapOf(0 to AttemptLanding.DROPPED, 1 to AttemptLanding.DROPPED),
            landing(attempts, last - 1, refused, everyBroadcastStored = false),
        )
        assertEquals(
            mapOf(0 to AttemptLanding.CONFIRMED, 1 to AttemptLanding.DROPPED),
            landing(attempts, last + 5, mapOf("TX0" to Landing.LANDED, "TX1" to Landing.REFUSED), everyBroadcastStored = false),
        )
        assertEquals(
            mapOf(0 to AttemptLanding.PENDING, 1 to AttemptLanding.DROPPED),
            landing(attempts, last + 5, mapOf("TX0" to Landing.PENDING, "TX1" to Landing.REFUSED), everyBroadcastStored = false),
        )
    }

    @Test
    fun landingRefusesAttemptsOfAnotherSlotOrTwoConfirmed() {
        val mixed = listOf(attempt(), attempt(index = 1, slot = AttemptSlot.Algorand("cd".repeat(32), send.firstValid.toLong(), send.lastValid.toLong())))
        val reads = mapOf("TX0" to Landing.PENDING, "TX1" to Landing.PENDING)
        assertFailsWith<IllegalArgumentException> { landing(mixed, params.lastRound, reads) }
        assertFailsWith<IllegalArgumentException> { landing(listOf(attempt(), attempt(index = 1, sendId = "another")), params.lastRound, reads) }
        assertFailsWith<IllegalArgumentException> { landing(emptyList(), params.lastRound, reads) }
        assertFailsWith<IllegalStateException> {
            landing(listOf(attempt(), attempt(index = 1)), params.lastRound, mapOf("TX0" to Landing.LANDED, "TX1" to Landing.LANDED))
        }
    }

    /** The Lease sheet (#2797 T3) offers each send of the account whose attempts share one lease and pair of rounds, oldest first. */
    @Test
    fun theLeaseSheetOffersEachSendOfTheAccountWhoseLeaseIsStillOpen() {
        val later = AlgorandSend.plan(ALGORAND_TESTNET, funds, 1L, 0, signer, recipient, BigInteger.valueOf(3_000_000L))
        val laterAttempt = attempt(slot = AlgorandSend.attemptSlot(later), sendId = later.sendId, txid = "LATER").copy(sentAtMs = 5_000L)
        val sends = AlgorandSlot.leaseSendsOf(listOf(laterAttempt, attempt(index = 1), attempt()), ALGORAND_TESTNET, account.address, params.lastRound)

        assertEquals(listOf(listOf("TX0", "TX1"), listOf("LATER")), sends.map { send -> send.map { it.txid } })
    }

    @Test
    fun theLeaseSheetOffersNoSendPastItsLastValidRoundNorOneWithoutALeaseNorAnotherAccountsOrNetworks() {
        val last = send.lastValid.toLong()
        fun offered(attempts: List<SendAttempt>, round: Long = params.lastRound) =
            AlgorandSlot.leaseSendsOf(attempts, ALGORAND_TESTNET, account.address, round).size

        assertEquals(1, offered(listOf(attempt()), last - 1))
        assertEquals(0, offered(listOf(attempt()), last), "the network has reached the send's last valid round, so its lease can no longer be taken")
        assertEquals(0, offered(listOf(attempt(slot = AttemptSlot.Algorand(null, send.firstValid.toLong(), send.lastValid.toLong())))))
        assertEquals(0, offered(listOf(attempt(slot = AttemptSlot.Algorand("ab".repeat(31), send.firstValid.toLong(), send.lastValid.toLong())))))
        assertEquals(0, offered(listOf(attempt(account = AlgoAddress.encode(other)))))
        assertEquals(0, offered(listOf(attempt(chain = TxStore.networkKey(ALGORAND_MAINNET)))))
        assertEquals(0, offered(listOf(attempt(sendId = null))))
        val otherRounds = attempt(index = 1, slot = AttemptSlot.Algorand(leaseHex(), send.firstValid.toLong(), send.lastValid.toLong() + 1))
        assertEquals(0, offered(listOf(attempt(), otherRounds)), "attempts of one send in two slots are not the send's slot beyond doubt")
    }

    /** A send placed in a pending send's lease pays the cancel's fee (Decision 2026-12-10, #2797), raised to the network's fee for its own size. */
    @Test
    fun aReplacementPaysTheCancelsFeeRaisedToTheNetworksFeeForItsSize() {
        val attempts = listOf(attempt())
        val amount = BigInteger.valueOf(1_500_000L)
        val start = ReplacementFee.algorandCancelFee(params.minFee, attempts)
        assertEquals(BigInteger.valueOf(10_000L), start)
        assertEquals(start, AlgorandSlot.replaceFeeOf(attempts, account, funds, other, amount, null, start))

        val congested = AlgorandFunds(funds.balance, params.copy(feePerByte = 100L))
        val fee = AlgorandSlot.replaceFeeOf(attempts, account, congested, other, amount, null, start)
        assertTrue(fee > start, "under congestion the fee per byte of the replacement is above the cancel's fee")
        assertEquals(fee, AlgorandSlot.replaceOf(attempts, account, congested, other, amount, null, fee).fee)
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.replaceOf(attempts, account, congested, other, amount, null, fee - BigInteger.ONE) }

        val asset = AlgorandSlot.Asset(usdc, BigInteger.valueOf(3_000_000L), true)
        val assetFee = AlgorandSlot.replaceFeeOf(attempts, account, congested, other, amount, asset, start)
        assertEquals(assetFee, AlgorandSlot.replaceOf(attempts, account, congested, other, amount, asset, assetFee).fee)
        assertFailsWith<IllegalArgumentException> { AlgorandSlot.replaceOf(attempts, account, congested, other, amount, asset, assetFee - BigInteger.ONE) }
    }

    /** A send in a pending send's lease asks Lensly for no cancel (#2806): Cancel never uses the stored cancel of a send with more than one attempt. */
    @Test
    fun aSendInAPendingSendsLeaseAsksLenslyForNoCancel() {
        val replacement = AlgorandSlot.replaceOf(listOf(attempt()), account, funds, other, BigInteger.valueOf(1_500_000L), null, fee)
        assertNull(algorandRequestCancel(replacement, funds, signsCancel = true, replaces = true))
        assertNotNull(algorandRequestCancel(send, funds, signsCancel = true, replaces = false))
        assertNull(algorandRequestCancel(send, funds, signsCancel = false, replaces = false))
    }

    private fun AlgorandFunds.at(lastRound: Long) = AlgorandFunds(balance, params.copy(lastRound = lastRound), holdings)
}
