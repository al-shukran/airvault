package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.AlgoTxn
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.Warning
import app.airvault.core.model.text

/**
 * The cancel Lensly signs together with an Algorand send (#2806). The wallet sends it as key 7 of the algo-sign-request, the cancel's canonical
 * msgpack, and Lensly signs it with the send's own key path only when it is the cancel of that send ([of]): a payment of 0 ALGO from the signing
 * account to itself with no close-to, rekey, group or note ([AlgorandRequestReview.isCancel], the #2798 cancel shape), with the send's own lease,
 * first and last valid rounds, genesis ID and genesis hash, for the same account. Each sentence the review shows of the cancel is then true by
 * this check. Only [read] reads the cancel's bytes on the signer's side: [AlgorandSigner.decode] calls it before any key is opened (#1910), and
 * the app's review reads them through its own guarded check.
 */
object AlgorandCancelShape {
    /** The heading of the review section that shows the cancel. */
    const val HEADING = "Also Signed: Its Cancel"

    /** The code of the banner sentence that says Lensly signs the cancel too. */
    const val WARNING_CODE = "algorand.presigned-cancel"

    /**
     * The cancel that [send] carries, as a request of its own: its bytes as the sign data of a transaction, under the send's request ID, path,
     * named address and origin, with no cancel of its own. Null when [send] carries none. It reads no bytes.
     */
    fun requestOf(send: AlgoSignRequest): AlgoSignRequest? {
        val cancel = send.cancelSignData ?: return null
        return AlgoSignRequest(
            requestId = send.requestId,
            signData = cancel,
            derivationPath = send.derivationPath,
            sourceFingerprint = send.sourceFingerprint,
            address = send.address,
            origin = send.origin,
            signType = AlgoSignType.TRANSACTION,
        )
    }

    /**
     * The cancel that [send] carries, read as the review reads a transaction, or null when it carries none. Throws [AlgoTxnException] when it does
     * not read.
     */
    fun read(send: AlgoSignRequest): AlgoTxn? = send.cancelSignData?.let { AlgoTxnDecoder.decode(it) }

    /**
     * [cancel] when it is the cancel of [send], both reviewed for the same account, or null when any rule fails, and the request is then refused
     * whole. Every warning of the cancel's own review is one the send's review shows too, in the same words, or the cancel-shape warning, whose
     * place the banner sentence takes; a cancel with any other warning is refused, so no warning of it goes unshown. It reads no bytes.
     */
    fun of(send: AlgorandRequestReview, cancel: AlgorandRequestReview): AlgorandRequestReview? {
        val sendTxn = send.txn
        val cancelTxn = cancel.txn
        val sendLease = sendTxn.lease ?: return null
        val sameAccount = cancel.accountIndex == send.accountIndex && cancel.signer.contentEquals(send.signer)
        val sameSlot = cancelTxn.lease?.contentEquals(sendLease) == true &&
            cancelTxn.firstValid == sendTxn.firstValid &&
            cancelTxn.lastValid == sendTxn.lastValid
        val sameNetwork = cancel.network == send.network &&
            cancelTxn.genesisId == sendTxn.genesisId &&
            cancelTxn.genesisHash.contentEquals(sendTxn.genesisHash)
        val warningsShown = cancel.warnings.all {
            it == AlgorandWarning.CANCEL || (it in send.warnings && cancel.warningText(it) == send.warningText(it))
        }
        return cancel.takeIf { it.isCancel && sameAccount && sameSlot && sameNetwork && warningsShown }
    }

    /**
     * [review] with [cancel] shown: one more banner sentence (a caution, with no check to tick) and the section [HEADING] with its To, Value, Lease,
     * Valid Rounds and Fee, as the approved frame presign-algo draws them. [accountName] names the account that signs, which the cancel pays. The
     * fee is written as the Fee row writes it.
     */
    fun shownIn(review: Review, cancel: AlgorandRequestReview, accountName: String): Review = review.copy(
        warnings = review.warnings + Warning(Danger.CAUTION, WARNING_CODE, sentenceOf(cancel)),
        sections = review.sections + ReviewSection(HEADING, listOf(ReviewRow("To", DisplayValue.Text("Your account · $accountName"), null)) + checkedRowsOf(cancel)),
    )

    /**
     * Whether [review] shows [cancel]: its banner sentence once, in the words [shownIn] gives, and its section with the rows [shownIn] gives. The To
     * row names the account, which the signer does not hold, so only its label is compared here; the app's appSign refuses an approved review that
     * is not the one it prepares again (#3268).
     */
    fun isShownIn(review: Review, cancel: AlgorandRequestReview): Boolean {
        val section = review.sections.singleOrNull { it.heading == HEADING } ?: return false
        val rows = section.rows.map { it.label to it.value.text() }
        val sameRows = rows.firstOrNull()?.first == "To" && rows.drop(1) == checkedRowsOf(cancel).map { it.label to it.value.text() }
        val banner = review.warnings.filter { it.code == WARNING_CODE }
        return sameRows && banner.size == 1 && banner.single().let { it.level == Danger.CAUTION && it.message == sentenceOf(cancel) }
    }

    /** The banner sentence of [cancel], word for word as the approved frame presign-algo writes it, with the fee as the Fee row prints it. */
    private fun sentenceOf(cancel: AlgorandRequestReview): String =
        "Lensly also signs a cancel for this send: 0 ALGO to this same account, same lease and rounds, fee ${algoAmount(cancel.txn.fee).text()}. " +
            "Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first."

    /** The rows of the section after To: the values [of] checked, then the cancel's own fee. */
    private fun checkedRowsOf(cancel: AlgorandRequestReview): List<ReviewRow> = listOf(
        ReviewRow("Value", DisplayValue.Text(ZERO, mono = true), null),
        ReviewRow("Lease", DisplayValue.Text(SAME_AS_THIS_SEND), null),
        ReviewRow("Valid Rounds", DisplayValue.Text(SAME_AS_THIS_SEND), null),
        ReviewRow("Fee", algoAmount(cancel.txn.fee), null),
    )

    private const val ZERO = "0 ALGO"
    private const val SAME_AS_THIS_SEND = "Same as this send"
}
