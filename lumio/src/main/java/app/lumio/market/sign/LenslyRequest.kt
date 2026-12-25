package app.lumio.market.sign

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.chains.solana.signer.SolCluster
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.airvault.chains.solana.signer.SolanaMessage
import app.airvault.chains.solana.wallet.SolanaWallet
import app.airvault.core.islands.Islands
import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import app.lumio.market.sign.message.SignBytes
import app.lensly.app.export.partsOf
import app.lensly.core.evm.TxSigner
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.ur.EthSignature
import app.lensly.core.ur.SolSignRequestEncoder
import app.lensly.core.ur.SolSignature
import app.lensly.core.wallet.Ed25519Signer
import com.sparrowwallet.hummingbird.UR
import org.web3j.utils.Numeric

/**
 * The bytes Lensly is asked to sign for one account, and the check of its reply. The request is written with the encoders of every send, so every
 * released Lensly reads it.
 */
sealed interface LenslyRequest {
    /** The frames of the request under [requestId]. Throws IllegalArgumentException when the bytes cannot be read or Lensly would refuse them. */
    fun parts(requestId: ByteArray): List<String>

    /**
     * The signature that [reply] carries, when it answers [requestId] and verifies for the account over exactly the bytes of this request. Throws
     * IllegalArgumentException, with the words to show, for every other reply. A request of a wallet whose Lensly announced pairing feature 2
     * reads an unknown map key as one to ignore; every other request refuses it.
     */
    fun signature(requestId: ByteArray, reply: UR): ByteArray

    /** A message or typed data that a reader of the message package took from the site's bytes. */
    class Read(private val bytes: SignBytes) : LenslyRequest {
        override fun parts(requestId: ByteArray): List<String> = bytes.parts(requestId)

        override fun signature(requestId: ByteArray, reply: UR): ByteArray = bytes.signature(requestId, reply)
    }

    /** An EIP-1559 [transaction] without its signature, for the account at [accountIndex] with the address [from]. */
    class Ethereum(
        private val from: String,
        private val accountIndex: Int,
        private val fingerprint: Long,
        private val chainId: Long,
        private val transaction: ByteArray,
        private val origin: String,
        private val mayAddSignatureKeys: Boolean = false,
    ) : LenslyRequest {
        override fun parts(requestId: ByteArray): List<String> = partsOf(
            EthSignRequestEncoder.encode(
                EthSignRequest(
                    requestId = requestId,
                    signData = transaction,
                    dataType = DataType.TYPED_TRANSACTION,
                    chainId = chainId,
                    derivationPath = EvmWallet.pathOf(accountIndex),
                    sourceFingerprint = fingerprint.toInt(),
                    address = Numeric.hexStringToByteArray(from),
                    origin = origin,
                ),
            ),
        )

        override fun signature(requestId: ByteArray, reply: UR): ByteArray {
            val answer = (EthSignature.decode(reply, allowUnknownKeys = mayAddSignatureKeys) as? EthSignature.Result.Ok)?.signature ?: throw IllegalArgumentException(NOT_A_SIGNATURE)
            val signer = answer.signature.takeIf { it.size == EVM_SIGNATURE_BYTES }?.let { TxSigner.recoverSigner(transaction, it) }
            requireAccepted(answer.requestId.contentEquals(requestId), verifies = signer != null, paired = signer.equals(from, ignoreCase = true))
            return answer.signature
        }
    }

    /** A legacy or version 0 [message], for the Solana account at [accountIndex] with the public key [key]. */
    class Solana(
        private val accountIndex: Int,
        private val key: ByteArray,
        private val fingerprint: Long,
        private val message: ByteArray,
        private val origin: String,
        private val mayAddSignatureKeys: Boolean = false,
    ) : LenslyRequest {
        /**
         * The blockhash that the reply must still be in time for, or null when there is none to read: a transaction whose first instruction advances a
         * durable nonce holds the nonce value there, which does not run out with time.
         */
        val expiringBlockhash: ByteArray?
            get() {
                val read = (SolanaMessage.decode(message) as? SolanaMessage.Result.Ok)?.message ?: return null
                val first = read.instructions.firstOrNull()
                val advancesNonce = first != null &&
                    read.accountKeys.getOrNull(first.programIdIndex)?.all { it == 0.toByte() } == true &&
                    first.data.contentEquals(ADVANCE_NONCE)
                return read.recentBlockhash.takeUnless { advancesNonce }
            }

        /** The request as Lensly reads it under [requestId]: the sheet runs Lensly's checks on it. */
        internal fun request(requestId: ByteArray) = SolSignRequest(
            requestId = requestId,
            signData = message,
            derivationPath = SolanaWallet.pathOf(accountIndex),
            sourceFingerprint = fingerprint.toInt(),
            address = key,
            origin = origin,
            signType = SolSignType.TRANSACTION,
            cluster = SolCluster.MAINNET_BETA,
        )

        override fun parts(requestId: ByteArray): List<String> {
            require(SolanaMessage.decode(message) is SolanaMessage.Result.Ok) { "Lumio could not read this transaction." }
            return partsOf(SolSignRequestEncoder.encode(request(requestId)))
        }

        override fun signature(requestId: ByteArray, reply: UR): ByteArray {
            val answer = (SolSignature.decode(reply, allowUnknownKeys = mayAddSignatureKeys) as? SolSignature.Result.Ok)?.signature ?: throw IllegalArgumentException(NOT_A_SIGNATURE)
            // The signature is checked against the account's own key, so a valid signature is by the connected account.
            requireAccepted(answer.requestId.contentEquals(requestId), verifies = Ed25519Signer.verify(key, message, answer.signature), paired = true)
            return answer.signature
        }
    }
}

/** The origin of Lumio's own requests: its sends and cancels, and the Solana timing check. */
internal const val LUMIO_ORIGIN = "Lumio"
private const val EVM_SIGNATURE_BYTES = 65
private const val NOT_A_SIGNATURE = "This code is not a signature from Lensly."
private const val OTHER_REQUEST = "This signature is for a different request."
private const val OTHER_ACCOUNT = "This signature does not match the account. Scan the reply Lensly shows for this request."

/** The System Program's AdvanceNonceAccount, index 4 as a little-endian u32. */
private val ADVANCE_NONCE = byteArrayOf(4, 0, 0, 0)

/** Takes the same island decision as a send does on the three facts of a reply, and throws the refusal's words. */
private fun requireAccepted(answersThisRequest: Boolean, verifies: Boolean, paired: Boolean) {
    val verdict = PairedSignature.decide(answersThisRequest = answersThisRequest, signatureVerifies = verifies, signerIsPairedAccount = paired) {}
    if (verdict is Verdict.Refused) {
        throw IllegalArgumentException(if ((verdict.reasons and Islands.OTHER_REQUEST) != 0) OTHER_REQUEST else OTHER_ACCOUNT)
    }
}
