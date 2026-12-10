package app.airvault.chains.evm.signer

import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.Warning
import app.lensly.core.registry.Amounts
import app.lensly.core.registry.NetworkEntry
import java.math.BigInteger

/**
 * The cancel Lensly signs together with a send (#2806). The wallet sends it as key 8 of the eth-sign-request, and Lensly signs it only when it
 * is the cancel of that send: the same chain ID, the same transaction type and the same nonce, sent by the key that signs the send to its own
 * address ([of]'s signer), with a value of 0, no calldata, no access list, and a fee above the send's. Both are signed with the one key path the
 * request names, so the cancel cannot name another key. Each sentence the review shows of the cancel is then true by this check. Only [decode]
 * reads the cancel's bytes: the app calls it inside guardedDecode, and the signer in its decode, before any key is opened (#1910).
 */
object CancelShape {
    /** The heading of the review section that shows the cancel. */
    const val HEADING = "Also Signed: Its Cancel"

    /** The code of the banner sentence that says Lensly signs the cancel too. */
    const val WARNING_CODE = "evm.presigned-cancel"

    private const val GWEI_DECIMALS = 9

    /**
     * The cancel that [cancelSignData] holds, read as a transaction of [dataType], or null when it does not read. The reader takes only the
     * canonical form, and the signer signs only bytes its fields rebuild (TxSigner.payloadOf).
     */
    fun decode(cancelSignData: ByteArray, dataType: DataType): UnsignedTx? {
        return (UnsignedTx.decode(cancelSignData, dataType) as? UnsignedTx.Result.Ok)?.tx
    }

    /**
     * [cancel] when it is the cancel of [send] that [signer], the address of the key that signs [send], sends to itself. Null when any rule fails,
     * and the request is then refused whole. It reads no bytes: [decode] read [cancel].
     */
    fun of(send: UnsignedTx, cancel: UnsignedTx, signer: String): UnsignedTx? {
        val sameSlot = cancel.chainId == send.chainId && cancel.type == send.type && cancel.nonce == send.nonce
        val toSigner = cancel.to != null && cancel.to.equals(signer, ignoreCase = true)
        val movesNothing = cancel.value.signum() == 0 && cancel.data == "0x" && cancel.accessList.isEmpty()
        return cancel.takeIf { sameSlot && toSigner && movesNothing && paysMore(cancel, send) }
    }

    /**
     * Whether [cancel] pays a higher fee than [send], field by field, as a replacement must: a higher gas price, or for EIP-1559 a higher max fee
     * per gas and a higher priority fee. Lumio's cancel fee is above the send's in each field (ReplacementFee.evmMinimum).
     */
    private fun paysMore(cancel: UnsignedTx, send: UnsignedTx): Boolean = when (cancel.type) {
        TxType.LEGACY_EIP155, TxType.EIP2930 -> above(cancel.gasPrice, send.gasPrice)
        TxType.EIP1559 -> above(cancel.maxFeePerGas, send.maxFeePerGas) && above(cancel.maxPriorityFeePerGas, send.maxPriorityFeePerGas)
    }

    private fun above(fee: BigInteger?, than: BigInteger?): Boolean = fee != null && than != null && fee > than

    /**
     * [review] with [cancel] shown: one more banner sentence (a caution, with no check to tick) and the section [HEADING] with its To, Value,
     * Nonce, fee per gas and Max Fee. [accountName] names the account that signs, which the cancel pays. [network] gives the coin, as the send's
     * fee rows use it; an unknown network shows base units.
     */
    fun shownIn(review: Review, cancel: UnsignedTx, accountName: String, network: NetworkEntry?): Review {
        val zero = amount(BigInteger.ZERO, network)
        val maxFee = amount(cancel.gasLimit * checkNotNull(cancel.gasPrice ?: cancel.maxFeePerGas), network)
        val sentence = "Lensly also signs a cancel for this send: $zero to this same account, nonce ${cancel.nonce}, max fee $maxFee. " +
            "Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first."
        val feePerGas = when (cancel.type) {
            TxType.LEGACY_EIP155, TxType.EIP2930 -> ReviewRow("Gas Price", DisplayValue.Text(gwei(checkNotNull(cancel.gasPrice))), null)
            TxType.EIP1559 -> ReviewRow("Max Fee per Gas", DisplayValue.Text(gwei(checkNotNull(cancel.maxFeePerGas))), null)
        }
        val rows = listOf(
            ReviewRow("To", DisplayValue.Text("Your account · $accountName"), null),
            ReviewRow("Value", DisplayValue.Text(zero, mono = true), null),
            ReviewRow("Nonce", DisplayValue.Number(cancel.nonce), null),
            feePerGas,
            ReviewRow("Max Fee", DisplayValue.Text(maxFee, mono = true), null),
        )
        return review.copy(
            warnings = review.warnings + Warning(Danger.CAUTION, WARNING_CODE, sentence),
            sections = review.sections + ReviewSection(HEADING, rows),
        )
    }

    /** Whether [review] shows a cancel of nonce [nonce]: its banner sentence and its section, whose Nonce row is [nonce]. */
    fun isShownIn(review: Review, nonce: BigInteger): Boolean {
        val section = review.sections.singleOrNull { it.heading == HEADING } ?: return false
        val shownNonce = section.rows.singleOrNull { it.label == "Nonce" }?.value as? DisplayValue.Number
        return shownNonce?.value == nonce && review.warnings.count { it.code == WARNING_CODE } == 1
    }

    /** An amount of the network's coin, as the send's fee rows show it. An unknown network has no known coin, so it stays in base units. */
    private fun amount(wei: BigInteger, network: NetworkEntry?): String =
        network?.let { "${Amounts.format(wei, it.nativeDecimals)} ${it.nativeSymbol}" } ?: "$wei $UNKNOWN_UNIT"

    private fun gwei(wei: BigInteger): String = "${Amounts.format(wei, GWEI_DECIMALS)} gwei"
}
