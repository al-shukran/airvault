package app.lensly.core.btc

import app.airvault.chains.bitcoin.signer.BtcReview
import app.lensly.core.wallet.Mnemonic
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Psbt
import kotlin.math.ceil

/**
 * One payment that spends five coins at four addresses of one account, for the two screenshots of it: Lumio's review and Lensly's
 * review of the same unsigned request. The coins are two at receive address 0, one at receive 1, one at receive 2 and one at change
 * address 0 on testnet4 Native Segwit. The amount is more than the four largest coins hold, so the send spends all five, and the change
 * goes to change address 0. The fee is the estimated vsize at 2 sat/vB, as Lumio's send pays it, and the change is the rest.
 */
class BtcMultiAddressSpend private constructor(
    /** The seed every key of the payment comes from. */
    val seed: ByteArray,
    /** The account that holds the five coins. */
    val account: BtcAccount,
    /** The five coins, largest first, so the change coin is last. */
    val coins: List<BtcCoin>,
    /** The paid address: receive address 5 of account 1, which no key of [account] owns. */
    val recipient: String,
    val amountSats: Long,
    val feeRateSatPerVb: Double,
    /** The change address index the send pays, and the change it pays there. */
    val changeIndex: Int,
    val changeSats: Long,
    val feeSats: Long,
    val psbt: Psbt,
) {
    val network: BtcNetwork get() = account.network

    /** The unsigned transaction that Lensly reviews and signs. */
    val tx: Transaction get() = psbt.global.tx

    /** Lensly's review of [psbt], as the sign flow shows it. */
    fun lenslyReview(): BtcReview = BtcFixtures.signerOf(account, seed).review(psbt)

    companion object {
        /** The rate of every send in this fixture, in sat/vB. */
        const val FEE_RATE = 2.0

        /** The amount paid, above the four largest coins, so a send spends the fifth one too. */
        private const val AMOUNT_SATS = 440_000L

        /** The seed of the fixture: the 24-word BIP39 test vector of 256 zero bits, which holds no funds. */
        private val TEST_SEED: ByteArray by lazy { Mnemonic.toSeed(List(23) { "abandon" } + "art") }

        /** The payment of [seed], which defaults to the test vector, so every caller builds the same account. */
        fun of(seed: ByteArray = TEST_SEED): BtcMultiAddressSpend {
            val account = BtcAccount.fromSeed(seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
            val other = BtcAccount.fromSeed(seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, accountIndex = 1)
            val held = listOf(
                BtcCoin(BtcFixtures.funding(account, branch = 0, index = 0, amount = 130_000L, salt = 1), vout = 0, branch = 0, index = 0),
                BtcCoin(BtcFixtures.funding(account, branch = 0, index = 2, amount = 110_000L, salt = 2), vout = 0, branch = 0, index = 2),
                BtcCoin(BtcFixtures.funding(account, branch = 0, index = 0, amount = 100_000L, salt = 3), vout = 0, branch = 0, index = 0),
                BtcCoin(BtcFixtures.funding(account, branch = 0, index = 1, amount = 90_000L, salt = 4), vout = 0, branch = 0, index = 1),
                BtcCoin(BtcFixtures.funding(account, branch = 1, index = 0, amount = 80_000L, salt = 5), vout = 0, branch = 1, index = 0),
            )
            val total = held.sumOf { it.valueSats }
            fun outputs(change: Long): List<TxOut> = listOf(
                TxOut(Satoshi(AMOUNT_SATS), ByteVector(other.scriptPubKey(0, 5))),
                TxOut(Satoshi(change), ByteVector(account.scriptPubKey(1, 0))),
            )
            val vsize = BtcFeeRate.estimatedVsize(BtcUnsignedPsbt.transaction(held, outputs(change = 0L)), account.scriptType)
            val fee = ceil(vsize * FEE_RATE).toLong()
            val change = total - AMOUNT_SATS - fee
            // A remainder below the dust limit is not paid out, so the send would have no change output and the picture would differ.
            require(change >= 546) { "The fixture's change must be a paid output, above the dust limit." }
            return BtcMultiAddressSpend(
                seed = seed,
                account = account,
                coins = held,
                recipient = other.receiveAddress(5),
                amountSats = AMOUNT_SATS,
                feeRateSatPerVb = FEE_RATE,
                changeIndex = 0,
                changeSats = change,
                feeSats = fee,
                psbt = BtcUnsignedPsbt.build(account.watchOnly(), held, outputs(change)),
            )
        }
    }
}
