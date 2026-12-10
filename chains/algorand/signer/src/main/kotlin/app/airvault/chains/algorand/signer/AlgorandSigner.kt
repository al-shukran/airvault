package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignResponse
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.AlgoTxn
import app.airvault.chains.algorand.AlgorandAddressCodec
import app.airvault.chains.algorand.algorandManifest
import app.airvault.chains.algorand.bytesToSign
import app.airvault.core.model.AddressCodec
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainManifest
import app.airvault.core.model.Curve
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.RequestParser
import app.airvault.core.signer.SignResponse
import app.airvault.core.signer.SignerApp
import app.lensly.core.parse.READER_FALLBACK

/**
 * The Lensly side of the Algorand chain app: its manifest, its request parser, its address rules every Algorand side shares, and the signing of
 * an approved request.
 */
object AlgorandSigner : SignerApp<AlgorandDecoded> {
    override val manifest: ChainManifest = algorandManifest

    override val parser: RequestParser = AlgorandRequestParser

    override val addresses: AddressCodec = AlgorandAddressCodec

    /**
     * Reads the request before any key is opened: its sign request, and the transaction its sign data reads to. A request to sign a message is
     * refused here, since Lensly signs only transactions. A transaction that a rule of the check refuses from the transaction alone
     * ([AlgorandRequestCheck.requestOnlyRefusal]) is [AlgorandDecoded.Rejected] with that rule's reason, so no key is opened for it (#2887). So is
     * a request whose header does not name exactly one signer on the request's own path, which [sign] refuses from the request and its header
     * alone (#3060). A path that is not m/44'/283'/N'/0/0 is already refused by [AlgoSignRequest.decode]. The cancel the request carries (#2806)
     * is read here too, and one that does not read, or that those rules refuse, refuses the whole request with the reader's fallback sentence.
     */
    override fun decode(request: AppRequest): AlgorandDecoded {
        val algo = when (val decoded = AlgoSignRequest.decode(request.body)) {
            is AlgoSignRequest.Result.Ok -> decoded.request
            is AlgoSignRequest.Result.Rejected -> return AlgorandDecoded.Rejected(AlgorandRefusals.shown(decoded.reason))
        }
        val path = request.header.signers.singleOrNull()?.path
        if (path != algo.derivationPath) return AlgorandDecoded.Rejected(AlgorandRequestCheck.PATH_REFUSED)
        if (algo.signType != AlgoSignType.TRANSACTION) return AlgorandDecoded.Rejected(AlgorandRequestCheck.NOT_A_TRANSACTION)
        val txn = try {
            AlgoTxnDecoder.decode(algo.signData)
        } catch (e: AlgoTxnException) {
            return AlgorandDecoded.Rejected(AlgorandRefusals.shown(e.message))
        }
        AlgorandRequestCheck.requestOnlyRefusal(txn)?.let { return AlgorandDecoded.Rejected(it) }
        val cancel = try {
            AlgorandCancelShape.read(algo)
        } catch (e: AlgoTxnException) {
            return AlgorandDecoded.Rejected(READER_FALLBACK)
        }
        if (cancel != null && AlgorandRequestCheck.requestOnlyRefusal(cancel) != null) return AlgorandDecoded.Rejected(READER_FALLBACK)
        return AlgorandDecoded.Ok(request, algo, txn, cancel)
    }

    /**
     * Signs the approved transaction that [decoded] holds with the Ed25519 key of the path its header names, and answers with the `algo-signature`.
     * The transaction is checked under the same rules as its review: the key must be the transaction's sender, and the transaction must not rekey,
     * clawback or name another network. The signature covers "TX" followed by the bytes [AlgoSigned] builds from the review's signed fields.
     * Every refusal that does not need the account's public key runs before that key is read.
     *
     * A request that carries a cancel (#2806) gets the cancel signed with the same key, in the same answer, only when [AlgorandCancelShape.of]
     * finds it to be the cancel of this transaction for the same account, and the approved review shows it; otherwise the whole request is refused
     * with the reader's fallback sentence before any signature is made.
     */
    override fun sign(decoded: AlgorandDecoded, approval: Approval, keys: KeyAccess): SignResponse {
        val ok = when (decoded) {
            is AlgorandDecoded.Ok -> decoded
            is AlgorandDecoded.Rejected -> throw IllegalArgumentException(AlgorandRefusals.shown(decoded.reason))
        }
        val request = ok.request
        val algo = ok.algo
        require(approval.review.chain == request.header.chain) { "The approval is for another chain." }
        val path = Path(request.header.signers.singleOrNull()?.path ?: throw IllegalArgumentException(AlgorandRequestCheck.PATH_REFUSED))
        require(algo.derivationPath == path.steps) { AlgorandRequestCheck.PATH_REFUSED }
        val index = AlgorandRequestCheck.accountIndexOf(path.steps) ?: throw IllegalArgumentException(AlgorandRequestCheck.PATH_REFUSED)
        AlgorandRequestCheck.requestOnlyRefusal(ok.txn)?.let { throw IllegalArgumentException(it) }
        val account = keys.publicKey(Curve.ED25519_BIP32, path).bytes
        val review = when (val checked = AlgorandRequestCheck.checkSigner(algo.signData, ok.txn, index, account)) {
            is AlgorandRequestCheck.Result.Ok -> checked.review
            is AlgorandRequestCheck.Result.Refused -> throw IllegalArgumentException(checked.reason)
        }
        // The signed bytes are built from the review's signed fields alone, and must be the bytes the owner reviewed: fail closed.
        val signed = try {
            AlgoSigned(review.signedFields()).bytes
        } catch (e: AlgoTxnException) {
            throw IllegalArgumentException(READER_FALLBACK, e)
        }
        require(signed.contentEquals(algo.signData)) { READER_FALLBACK }
        val cancel = cancelOf(ok, review, approval, index, account)
        val signature = keys.signEd25519(Curve.ED25519_BIP32, path, bytesToSign(signed))
        val cancelSignature = cancel?.let { keys.signEd25519(Curve.ED25519_BIP32, path, bytesToSign(it)) }
        return SignResponse(AlgoSignResponse.UR_TYPE, AlgoSignResponse.cbor(algo.requestId, signature, account, cancelSignature))
    }
}

/**
 * The bytes of the cancel that [decoded] carries (#2806), checked before any signature is made, or null when it carries none. [AlgorandSigner.decode]
 * read it before any key was opened, so no byte is read here (#1910). It must pass the check under the account [index] whose key is [key], be the
 * cancel of the transaction that [send] reviews ([AlgorandCancelShape.of]), be shown by [approval]'s review, and be signed as its review's fields
 * spell it out, or the whole request is refused with the reader's fallback sentence.
 */
private fun cancelOf(decoded: AlgorandDecoded.Ok, send: AlgorandRequestReview, approval: Approval, index: Int, key: ByteArray): ByteArray? {
    val bytes = decoded.algo.cancelSignData ?: return null
    val txn = decoded.cancel ?: throw IllegalArgumentException(READER_FALLBACK)
    val checked = AlgorandRequestCheck.checkSigner(bytes, txn, index, key)
    val cancel = (checked as? AlgorandRequestCheck.Result.Ok)?.review?.let { AlgorandCancelShape.of(send, it) } ?: throw IllegalArgumentException(READER_FALLBACK)
    require(AlgorandCancelShape.isShownIn(approval.review, cancel)) { READER_FALLBACK }
    val signed = try {
        AlgoSigned(cancel.signedFields()).bytes
    } catch (e: AlgoTxnException) {
        throw IllegalArgumentException(READER_FALLBACK, e)
    }
    require(signed.contentEquals(bytes)) { READER_FALLBACK }
    return signed
}

/** An Algorand request read before any key is opened. A refusal of the read is kept as its reason, which [AlgorandSigner.sign] throws. */
sealed interface AlgorandDecoded {
    class Ok(
        val request: AppRequest,
        val algo: AlgoSignRequest,
        val txn: AlgoTxn,
        /** The cancel the request carries (#2806), read before any key is opened, or null when it carries none. */
        val cancel: AlgoTxn? = null,
    ) : AlgorandDecoded

    class Rejected(val reason: String) : AlgorandDecoded
}
