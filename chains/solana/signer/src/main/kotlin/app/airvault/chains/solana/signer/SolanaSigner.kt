package app.airvault.chains.solana.signer

import app.airvault.chains.solana.SolanaAddressCodec
import app.airvault.chains.solana.solanaManifest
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
import app.lensly.core.registry.UnknownCallPolicy

/** The reason for a request that names no requestId, which the response must echo. */
internal const val NO_REQUEST_ID = "The request has no requestId to echo."

/**
 * The Lensly side of the Solana chain app: its manifest, its request parser, its address codec, and the signing of an approved request.
 * [unknownCalls] is the Unknown Contract Calls setting in force, which the signer's own check applies (#3546). The app builds a signer with
 * the saved setting for each signature; a signer built without one refuses a program Lensly does not read, so an omitted setting never
 * signs what Refuse would refuse.
 */
class SolanaSigner(private val unknownCalls: UnknownCallPolicy = UnknownCallPolicy.REFUSE) : SignerApp<SolanaDecoded> {
    override val manifest: ChainManifest = solanaManifest

    override val parser: RequestParser = SolanaRequestParser

    override val addresses: AddressCodec = SolanaAddressCodec

    /**
     * Reads the request before any key is opened: its sign request, its sign data as the review reads it, and the instructions of that sign data.
     * A request that a rule of the check refuses from the request alone ([SolanaRequestCheck.requestOnlyRefusal]) is [SolanaDecoded.Rejected] with
     * that rule's reason, so no key is opened for it (#2250). So is a request that [sign] refuses from the request and its header alone: one with
     * no requestId, or whose header does not name exactly one signer on the request's own path. The cancel the request carries (#2806) is read here
     * too, and one that those rules refuse refuses the whole request with the reader's fallback sentence.
     */
    override fun decode(request: AppRequest): SolanaDecoded {
        val sol = when (val decoded = SolSignRequest.decode(request.body)) {
            is SolSignRequest.Result.Ok -> decoded.request
            is SolSignRequest.Result.Rejected -> return SolanaDecoded.Rejected(SolanaRefusals.shown(decoded.reason))
        }
        if (sol.requestId == null) return SolanaDecoded.Rejected(NO_REQUEST_ID)
        if (request.header.signers.singleOrNull()?.path != sol.derivationPath) return SolanaDecoded.Rejected(SolanaRequestCheck.PATH_REFUSED)
        val signData = SolanaRequestCheck.readSignData(sol)
        val instructions = SolanaRequestCheck.instructionsOf(signData)
        SolanaRequestCheck.requestOnlyRefusal(sol, signData, instructions)?.let { return SolanaDecoded.Rejected(it) }
        val cancel = SolanaCancelShape.read(sol)
        if (cancel != null && SolanaRequestCheck.requestOnlyRefusal(cancel.request, cancel.signData, cancel.instructions) != null) {
            return SolanaDecoded.Rejected(READER_FALLBACK)
        }
        return SolanaDecoded.Ok(request, sol, signData, instructions, cancel)
    }

    /**
     * Signs the sign data that [decoded] holds with the Ed25519 key of the path its header names, and answers with the `sol-signature`. The key must
     * be the account the request names, checked under the same rules as the review. A transaction is signed as the fields of its review encode it, and
     * those must equal the sign data. An off-chain message is signed the same way, from the fields of its review. Every refusal that does not need the
     * account's public key runs before that key is read.
     *
     * A request that carries a cancel (#2806) gets the cancel signed with the same key, in the same answer, only when [SolanaCancelShape.of] finds
     * it to be the cancel of this transaction for the same account, and the approved review shows it; otherwise the whole request is refused with
     * the reader's fallback sentence before any signature is made.
     */
    override fun sign(decoded: SolanaDecoded, approval: Approval, keys: KeyAccess): SignResponse {
        val ok = when (decoded) {
            is SolanaDecoded.Ok -> decoded
            is SolanaDecoded.Rejected -> throw IllegalArgumentException(SolanaRefusals.shown(decoded.reason))
        }
        val request = ok.request
        val sol = ok.sol
        require(approval.review.chain == request.header.chain) { "The approval is for another chain." }
        val requestId = requireNotNull(sol.requestId) { NO_REQUEST_ID }
        val path = Path(request.header.signers.singleOrNull()?.path ?: throw IllegalArgumentException(SolanaRequestCheck.PATH_REFUSED))
        require(sol.derivationPath == path.steps) { SolanaRequestCheck.PATH_REFUSED }
        val index = SolanaRequestCheck.accountIndexOf(path.steps) ?: throw IllegalArgumentException(SolanaRequestCheck.PATH_REFUSED)
        SolanaRequestCheck.requestOnlyRefusal(sol, ok.signData, ok.instructions)?.let { throw IllegalArgumentException(it) }
        val key = keys.publicKey(Curve.ED25519_SLIP10, path).bytes
        val checked = SolanaRequestCheck.checkSigner(sol, ok.signData, ok.instructions, index, key, unknownCalls = unknownCalls)
        val review = when (checked) {
            is SolanaRequestCheck.Result.Ok -> checked.review
            is SolanaRequestCheck.Result.Refused -> throw IllegalArgumentException(checked.reason)
        }
        // A transaction is signed as its review's fields spell it out. A message is signed as its review's fields spell it out,
        // and they must be the request's bytes.
        val signed = when (review.signType) {
            SolSignType.TRANSACTION -> SolanaSigned(review.signedFields()).bytes
            SolSignType.MESSAGE -> OffchainSigned(checkNotNull(review.offchainMessage).signedFields()).bytes
        }
        require(signed.contentEquals(sol.signData)) { READER_FALLBACK }
        val cancel = cancelOf(ok, review, approval, index, key, unknownCalls)
        val signature = keys.signEd25519(Curve.ED25519_SLIP10, path, signed)
        val cancelSignature = cancel?.let { keys.signEd25519(Curve.ED25519_SLIP10, path, it) }
        return SignResponse(SolSignResponse.UR_TYPE, SolSignResponse.cbor(requestId, signature, cancelSignature))
    }
}

/**
 * The message of the cancel that [decoded] carries (#2806), checked before any signature is made, or null when it carries none. [SolanaSigner.decode]
 * read it before any key was opened, so no byte is read here (#1910). It must pass the check under the account [index] whose key is [key], be the
 * cancel of the transaction that [send] reviews ([SolanaCancelShape.of]), be shown by [approval]'s review, and be signed as its review's fields
 * spell it out, or the whole request is refused with the reader's fallback sentence. The check applies [unknownCalls], as the send's does.
 */
private fun cancelOf(
    decoded: SolanaDecoded.Ok,
    send: SolanaRequestReview,
    approval: Approval,
    index: Int,
    key: ByteArray,
    unknownCalls: UnknownCallPolicy,
): ByteArray? {
    if (decoded.sol.cancelSignData == null) return null
    val read = decoded.cancel ?: throw IllegalArgumentException(READER_FALLBACK)
    val checked = SolanaRequestCheck.checkSigner(read.request, read.signData, read.instructions, index, key, unknownCalls = unknownCalls)
    val cancel = (checked as? SolanaRequestCheck.Result.Ok)?.review?.let { SolanaCancelShape.of(send, it) } ?: throw IllegalArgumentException(READER_FALLBACK)
    require(SolanaCancelShape.isShownIn(approval.review)) { READER_FALLBACK }
    val signed = SolanaSigned(cancel.signedFields()).bytes
    require(signed.contentEquals(read.request.signData)) { READER_FALLBACK }
    return signed
}

/** A sol-sign-request read before any key is opened. A refusal of the read is kept as its reason, which [SolanaSigner.sign] throws. */
sealed interface SolanaDecoded {
    class Ok(
        val request: AppRequest,
        val sol: SolSignRequest,
        val signData: SolanaRequestCheck.SignData,
        /** The instructions of [signData] as the review reads them, decoded before any key is opened. */
        val instructions: List<SolanaInstruction>,
        /** The cancel the request carries (#2806), read before any key is opened, or null when it carries none. */
        val cancel: SolanaCancelShape.Read? = null,
    ) : SolanaDecoded

    class Rejected(val reason: String) : SolanaDecoded
}
