package app.airvault.chains.evm.signer

import app.airvault.chains.evm.EVM_COIN_TYPE
import app.airvault.chains.evm.EvmAddressCodec
import app.airvault.chains.evm.ethereumMainnet
import app.airvault.chains.evm.evmManifest
import app.airvault.core.model.AddressCodec
import app.airvault.core.model.AddressKind
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.ChainManifest
import app.airvault.core.model.Curve
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.RequestParser
import app.airvault.core.signer.SignResponse
import app.airvault.core.signer.SignerApp
import app.lensly.core.evm.MessageSigner
import app.lensly.core.evm.TxSigner
import app.lensly.core.evm.TypedDataSigner
import app.lensly.core.parse.CANNOT_BE_READ
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.toHex
import org.web3j.crypto.Sign

/** The reason for a request that names no requestId, which the response must echo. The sign flow shows it before any wallet is looked for. */
private const val NO_REQUEST_ID = "Request has no ID"

/** The reason for an approved review that names no sender, which the signing key must match. */
private const val NO_SENDER = "The approved review names no sender."

/** The reason for a key that is not the sender the review shows, so nothing is signed for the request. */
private const val SENDER_MISMATCH = "Key does not match account"

/**
 * The reason for typed data whose hashes the approved review does not show, or that the request's signData does not read to, so nothing is
 * signed for the request. The app's prepare gives the same reason for the second case.
 */
const val HASHES_MISMATCH = "The review does not show the hashes of the typed data it signs."

/** The reason for a request that does not name exactly one signer, whose key the sign takes its path from. */
private const val NOT_ONE_SIGNER = "The request does not name exactly one signer."

/**
 * The Lensly (signer) side of the EVM chain app: its manifest, its request parser, its address codec, and the signing of an approved request.
 */
object EvmSigner : SignerApp<EvmDecoded> {
    override val manifest: ChainManifest = evmManifest

    override val parser: RequestParser = EvmRequestParser

    override val addresses: AddressCodec = EvmAddressCodec

    /**
     * A request that names no requestId is refused before any wallet is looked for, since its response must echo one (spec 7.3). The requestId is
     * the one the body names, the one the sign reads, and not the header's copy.
     */
    override fun refusalBeforeRouting(request: AppRequest): String? =
        if (EvmRequestBody.decode(request.body).request.requestId == null) NO_REQUEST_ID else null

    /**
     * A Single Key request names no master fingerprint, and its body names the address of its key. It is for the Single Key at [address], as the
     * wallet shows it. The letter case of the two addresses does not matter.
     */
    override fun isForSingleKey(request: AppRequest, address: String): Boolean {
        val requested = EvmRequestBody.decode(request.body).request.address ?: return false
        return ("0x" + requested.toHex()).equals(address, ignoreCase = true)
    }

    /**
     * The path of the one account a Single Key wallet holds: m/44'/60'/0'/0/0, the address of account 0. A request that names no path is signed
     * with this key, since a Single Key request names none. The approved sender still has to be the address of this key.
     */
    val singleKeyPath: Path = Path(
        listOf(
            PathStep(44, hardened = true),
            PathStep(EVM_COIN_TYPE, hardened = true),
            PathStep(0, hardened = true),
            PathStep(0, hardened = false),
            PathStep(0, hardened = false),
        ),
    )

    /** The body of [request], which [sign] signs, read before any key is opened. A body that does not read throws, as [EvmRequestBody.decode] does. */
    override fun decode(request: AppRequest): EvmDecoded = EvmDecoded(request, EvmRequestBody.decode(request.body))

    /**
     * Signs the request that [decoded] holds, which [approval] reviewed, with the key at the path its header names, and answers with the
     * `eth-signature`. The key must be the sender the review shows, so a key of another account signs nothing. The signature covers the data the
     * review shows: the transaction or message of the body, and the typed data of the body. The app checks, before any key is opened, that
     * signData reads to that typed data, so signData is not read here (#1910). The caller, VaultSignPorts.appSign, checks before any key is opened
     * that [approval] was given for this request's exact bytes, its wallet and its account, for every kind of request (#656, #1949). A request that
     * carries a cancel (#2806) gets the cancel signed with the same key, in the same answer, only when [CancelShape.of] finds the cancel that
     * [decode] read to be the cancel of this transaction from the approved sender, and the approved review shows it.
     */
    override fun sign(decoded: EvmDecoded, approval: Approval, keys: KeyAccess): SignResponse {
        val request = decoded.request
        val parsed = decoded.parsed
        // The approval must be of the review this body gets, on the chain reviewChainId names. For typed data that is the
        // domain's chain, not the header's.
        val reviewChain = reviewChainId(parsed) ?: throw IllegalArgumentException(noChainRefusal(parsed))
        require(approval.review.chain == ChainId("eip155:$reviewChain")) { "The approval is for another chain." }
        val requestId = requireNotNull(parsed.request.requestId) { NO_REQUEST_ID }
        val signer = request.header.signers.singleOrNull() ?: throw IllegalArgumentException(NOT_ONE_SIGNER)
        val path = Path(signer.path.ifEmpty { singleKeyPath.steps })
        // Every refusal that the request and the review give alone runs before the key is read (#2955).
        val approvedSender = senderOf(approval.review)
        val signatureWith = signingOf(parsed, approval.review)
        val cancelWith = cancelSigningOf(parsed, decoded.cancel, approval.review, approvedSender)
        val sender = addressOf(keys.publicKey(Curve.SECP256K1, path).bytes)
        require(sender.equals(approvedSender, ignoreCase = true)) { SENDER_MISMATCH }
        val signature = signatureWith { digest -> keys.signEcdsaSecp256k1(path, digest) }
        val cancelSignature = cancelWith?.invoke { digest -> keys.signEcdsaSecp256k1(path, digest) }
        return SignResponse(EvmSignResponse.UR_TYPE, EvmSignResponse.cbor(requestId, signature, cancelSignature = cancelSignature))
    }
}

/**
 * The signing of the data of [parsed], which [review] shows, given the digest signer. Every refusal of the data runs here, before it is returned,
 * so the caller reads no key for a request it refuses (#2955): a transaction or typed data that did not read, a transaction that is not its
 * signData, and typed data whose hashes [review] does not show.
 */
private fun signingOf(parsed: ParsedRequest, review: Review): ((ByteArray) -> EcdsaSignature) -> ByteArray {
    val signData = parsed.request.signData
    when (parsed.request.dataType) {
        DataType.TRANSACTION, DataType.TYPED_TRANSACTION -> {
            val signed = EvmSigned(txOf(parsed).signedFields())
            TxSigner.payloadOf(signData, signed)
            return { signDigest -> TxSigner.signatureOf(signData, signed, signDigest) }
        }
        DataType.PERSONAL_MESSAGE -> return { signDigest -> MessageSigner.signatureOf(EvmMessageField.Message(signData), signDigest) }
        DataType.TYPED_DATA -> {
            // The signature covers the typed data of the body, which the approved review shows. It is not parsed from signData here.
            val typed = when (val result = parsed.typed) {
                is TypedDataParser.Result.Ok -> result.data
                is TypedDataParser.Result.Rejected -> throw IllegalArgumentException(EvmRefusals.shown(result.reason))
                null -> throw IllegalArgumentException(CANNOT_BE_READ)
            }
            requireReviewedHashes(review, typed)
            return { signDigest -> TypedDataSigner.signatureOf(typed, signDigest) }
        }
    }
}

/**
 * The signing of the cancel that [parsed] carries (#2806), or null when it carries none. [read] is that cancel as [EvmDecoded] read it, before any
 * key was opened, so no byte is read here (#1910). It must be the cancel of the transaction of [parsed] that [sender] sends to itself
 * ([CancelShape.of]), and [review] must show it, or the whole request is refused with the reader's fallback sentence before any key is read.
 */
private fun cancelSigningOf(
    parsed: ParsedRequest,
    read: UnsignedTx?,
    review: Review,
    sender: String,
): (((ByteArray) -> EcdsaSignature) -> ByteArray)? {
    val signData = parsed.request.cancelSignData ?: return null
    val cancel = read?.let { CancelShape.of(txOf(parsed), it, sender) } ?: throw IllegalArgumentException(READER_FALLBACK)
    require(CancelShape.isShownIn(review, cancel.nonce)) { READER_FALLBACK }
    val signed = EvmSigned(cancel.signedFields())
    TxSigner.payloadOf(signData, signed)
    return { signDigest -> TxSigner.signatureOf(signData, signed, signDigest) }
}

/**
 * An EVM request read before any key is opened: the request, the body that [EvmRequestBody.decode] reads from it, and the cancel the body carries
 * (#2806), read here too, so that [EvmSigner.sign] reads no request bytes under the keys (#1910). [cancel] is null when the request carries none,
 * or when its bytes do not read, and sign then refuses a request that carries one.
 */
class EvmDecoded(val request: AppRequest, val parsed: ParsedRequest) {
    val cancel: UnsignedTx? = parsed.request.cancelSignData?.let { CancelShape.decode(it, parsed.request.dataType) }
}

/** The EIP-55 address of the key whose 33-byte compressed public key is [compressed]. */
private fun addressOf(compressed: ByteArray): String {
    val uncompressed = Sign.CURVE_PARAMS.curve.decodePoint(compressed).getEncoded(false)
    return EvmAddressCodec.fromPublicKey(ethereumMainnet, uncompressed, AddressKind.DEFAULT)
}

/** The sender the review shows: the address of its From row, which is the account the request is signed for. */
private fun senderOf(review: Review): String {
    val row = review.sections.flatMap { it.rows }.firstOrNull { it.label == FROM_LABEL }
    return (row?.value as? DisplayValue.Address)?.address ?: throw IllegalArgumentException(NO_SENDER)
}

/**
 * The domain separator and the message hash that the signature covers must be the ones the approved review shows. Both are recomputed from
 * the request and compared with their rows, so a review that shows other hashes, or lacks one, signs nothing.
 */
private fun requireReviewedHashes(review: Review, typed: TypedData) {
    require(hashRowOf(review, DOMAIN_HASH_LABEL) == hashText(typed.domainSeparator())) { HASHES_MISMATCH }
    require(hashRowOf(review, MESSAGE_HASH_LABEL) == hashText(typed.messageHash())) { HASHES_MISMATCH }
}

/** The text of the one row named [label], or null when the review has no such row or more than one. */
private fun hashRowOf(review: Review, label: String): String? =
    review.sections.flatMap { it.rows }.singleOrNull { it.label == label }?.value?.text()

/** The transaction of [parsed], which the request must decode to. */
private fun txOf(parsed: ParsedRequest): UnsignedTx = when (val tx = parsed.tx) {
    is UnsignedTx.Result.Ok -> tx.tx
    is UnsignedTx.Result.Rejected -> throw IllegalArgumentException(EvmRefusals.shown(tx.reason))
    null -> throw IllegalArgumentException(CANNOT_BE_READ)
}
