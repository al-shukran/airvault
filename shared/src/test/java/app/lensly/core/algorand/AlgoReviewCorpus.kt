package app.lensly.core.algorand

import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.signer.AlgorandRequestCheck

/**
 * The transactions the Algorand review tests sign besides the py-algorand-sdk vectors ([AlgoTxnVectors]): the fixtures the review refuses, with
 * its reason, and the two transactions the review tests build. Shared by the rebuild tests, so each one checks the same corpus.
 */
internal object AlgoReviewCorpus {
    private val sender = ByteArray(32) { 7 }
    private val receiver = ByteArray(32) { 9 }
    private val network = AlgorandNetwork.TESTNET

    /** The fixtures the review refuses before any review exists, with the reason it gives. Nothing is signed from them. */
    val refused: Map<String, String> = mapOf(
        "pay_rekey" to AlgorandRequestCheck.REKEY_REFUSED,
        "axfer_rekey" to AlgorandRequestCheck.REKEY_REFUSED,
        "axfer_full_16_keys" to AlgorandRequestCheck.REKEY_REFUSED,
        "axfer_clawback" to AlgorandRequestCheck.CLAWBACK_REFUSED,
    )

    /**
     * Transactions the review tests build that no reviewed vector carries: a payment with a lease and a group, an opt-in with both, and a cancel
     * as Lumio builds one (#2798). The production encoder writes them, so their bytes are what the signer would sign.
     */
    fun constructed(): List<Pair<String, ByteArray>> = listOf(
        "a payment with a lease, a group, a note and a close-to" to AlgoTxnEncoder.encodePayment(
            Payment(
                sender = sender,
                fee = 1_000UL,
                firstValid = 100UL,
                lastValid = 200UL,
                genesisId = network.genesisId,
                genesisHash = network.genesisHash,
                note = byteArrayOf(0x68, 0x69),
                lease = ByteArray(32) { 1 },
                group = ByteArray(32) { 2 },
                rekeyTo = null,
                receiver = receiver,
                amount = 1_500_000UL,
                closeTo = ByteArray(32) { 5 },
            ),
        ),
        "an opt-in with a lease and a group" to AlgoTxnEncoder.encodeAssetTransfer(
            AssetTransfer(
                sender = sender,
                fee = 1_000UL,
                firstValid = 100UL,
                lastValid = 200UL,
                genesisId = network.genesisId,
                genesisHash = network.genesisHash,
                note = ByteArray(0),
                lease = ByteArray(32) { 1 },
                group = ByteArray(32) { 2 },
                rekeyTo = null,
                assetId = 31_566_704UL,
                amount = 0UL,
                receiver = sender,
                closeTo = null,
                assetSender = null,
            ),
        ),
        "a cancel: 0 ALGO to the account itself, with a lease" to AlgoTxnEncoder.encodePayment(
            Payment(
                sender = sender,
                fee = 10_000UL,
                firstValid = 47_811_340UL,
                lastValid = 47_812_340UL,
                genesisId = network.genesisId,
                genesisHash = network.genesisHash,
                note = ByteArray(0),
                lease = ByteArray(32) { 3 },
                group = null,
                rekeyTo = null,
                receiver = sender,
                amount = 0UL,
                closeTo = null,
            ),
        ),
    )
}
