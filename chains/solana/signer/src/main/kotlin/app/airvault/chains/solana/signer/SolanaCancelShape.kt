package app.airvault.chains.solana.signer

import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.Warning
import app.airvault.core.model.unsignedText

/**
 * The cancel Lensly signs together with a Solana send (#2806). The wallet sends it as key 8 of the sol-sign-request, the cancel's unsigned message,
 * and Lensly signs it with the send's own key path only when it is the cancel of that send ([of]): it advances the same durable nonce as the send,
 * in its first instruction, with the same nonce account, authority and nonce value; then only compute budget instructions; then exactly one transfer
 * of 0 SOL from the signing account to itself ([SolanaRequestReview.isCancel], the #2807 cancel shape); the signing account pays the fee and is its
 * only signer; and it holds no other account. Each sentence the review shows of the cancel is then true by this check. Only [read] reads the
 * cancel's bytes: [SolanaSigner.decode] calls it before any key is opened (#1910), and the app's review reads them through its own guarded check.
 */
object SolanaCancelShape {
    /** The heading of the review section that shows the cancel. */
    const val HEADING = "Also Signed: Its Cancel"

    /** The code of the banner sentence that says Lensly signs the cancel too. */
    const val WARNING_CODE = "solana.presigned-cancel"

    /** A cancel read from its send before any key is opened: the cancel as a request of its own, its sign data and that sign data's instructions. */
    class Read(val request: SolSignRequest, val signData: SolanaRequestCheck.SignData, val instructions: List<SolanaInstruction>)

    /**
     * The cancel that [send] carries, as a request of its own: its message as the sign data of a transaction, under the send's request ID, path,
     * named address, origin and cluster, with no cancel of its own. Null when [send] carries none. It reads no bytes.
     */
    fun requestOf(send: SolSignRequest): SolSignRequest? {
        val message = send.cancelSignData ?: return null
        return SolSignRequest(
            requestId = send.requestId,
            signData = message,
            derivationPath = send.derivationPath,
            sourceFingerprint = send.sourceFingerprint,
            address = send.address,
            origin = send.origin,
            signType = SolSignType.TRANSACTION,
            cluster = send.cluster,
        )
    }

    /** The cancel that [send] carries, read as the review reads a request ([SolanaRequestCheck.readSignData]), or null when it carries none. */
    fun read(send: SolSignRequest): Read? {
        val request = requestOf(send) ?: return null
        val signData = SolanaRequestCheck.readSignData(request)
        return Read(request, signData, SolanaRequestCheck.instructionsOf(signData))
    }

    /**
     * [cancel] when it is the cancel of [send], both reviewed for the same account, or null when any rule fails, and the request is then refused
     * whole. Every warning of the cancel's own review is one the send's review shows too, or the cancel-shape warning, whose place the banner
     * sentence takes; a cancel with any other warning is refused, so no warning of it goes unshown. It reads no bytes.
     */
    fun of(send: SolanaRequestReview, cancel: SolanaRequestReview): SolanaRequestReview? {
        val sendTx = send.message ?: return null
        val cancelTx = cancel.message ?: return null
        val sendAdvance = send.instructions.firstOrNull() as? SolanaInstruction.AdvanceNonce ?: return null
        val sameAccount = cancel.accountIndex == send.accountIndex && cancel.signer.contentEquals(send.signer) && cancel.cluster == send.cluster
        val sameNonce = cancel.instructions.firstOrNull() == sendAdvance && cancelTx.recentBlockhash.contentEquals(sendTx.recentBlockhash)
        val onlySigner = cancelTx.header.numRequiredSignatures == 1 && cancel.feePayer == cancel.signerAddress
        val nothingElse = cancel.unusedAccounts.isEmpty() && cancelTx.addressTableLookups.isEmpty()
        val warningsShown = cancel.warnings.all { it == SolanaWarning.CANCEL || it in send.warnings }
        return cancel.takeIf { it.isCancel && sameAccount && sameNonce && onlySigner && nothingElse && warningsShown }
    }

    /**
     * [review] with [cancel] shown: one more banner sentence (a caution, with no check to tick) and the section [HEADING] with its To, Value,
     * Nonce Account, Priority Fee and Max Fee, as the approved frame presign-sol draws them. [accountName] names the account that signs, which the
     * cancel pays. The fees say "up to" when they rest on the default compute limit, as the send's own fee rows do.
     */
    fun shownIn(review: Review, cancel: SolanaRequestReview, accountName: String): Review {
        val bound = if (cancel.priorityFeeIsBound) "up to " else ""
        val sentence = "Lensly also signs a cancel for this send: 0 SOL to this same account, same nonce, max fee ${unsignedText(cancel.maxFeeLamports)} " +
            "lamports. Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it lands first."
        val rows = listOf(
            ReviewRow("To", DisplayValue.Text("Your account · $accountName"), null),
            ReviewRow("Value", DisplayValue.Text(ZERO, mono = true), null),
            ReviewRow("Nonce Account", DisplayValue.Text(SAME_NONCE_ACCOUNT), null),
            ReviewRow("Priority Fee", DisplayValue.Text("$bound${unsignedText(cancel.priorityFeeLamports)} lamports", mono = true), null),
            ReviewRow("Max Fee", DisplayValue.Text("$bound${unsignedText(cancel.maxFeeLamports)} lamports", mono = true), null),
        )
        return review.copy(
            warnings = review.warnings + Warning(Danger.CAUTION, WARNING_CODE, sentence),
            sections = review.sections + ReviewSection(HEADING, rows),
        )
    }

    /**
     * Whether [review] shows a cancel: its banner sentence once, and its section with the rows [shownIn] gives, where the Value and Nonce Account
     * say what [of] checked. The To row names the account, and the fees rest on the network constants of the app's registry, which the signer does
     * not hold, so only their labels are compared here; the app's appSign refuses an approved review that is not the one it prepares again (#3268).
     */
    fun isShownIn(review: Review): Boolean {
        val section = review.sections.singleOrNull { it.heading == HEADING } ?: return false
        val shown = section.rows.map { it.label to (it.value as? DisplayValue.Text)?.text }
        val expected = listOf("To", "Value", "Nonce Account", "Priority Fee", "Max Fee")
        val checked = mapOf("Value" to ZERO, "Nonce Account" to SAME_NONCE_ACCOUNT)
        val sameRows = shown.map { it.first } == expected && shown.all { (label, text) -> checked[label]?.let { it == text } ?: true }
        return sameRows && review.warnings.count { it.code == WARNING_CODE } == 1
    }

    private const val ZERO = "0 SOL"
    private const val SAME_NONCE_ACCOUNT = "Same as this send"
}
