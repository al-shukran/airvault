package app.lumio.market.sign.approval

import app.airvault.abi.AbiDecoder
import app.airvault.chains.evm.signer.ContractCall
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.TypedDataParser
import app.lensly.core.registry.DenylistCondition
import app.lensly.core.registry.Registry
import app.lensly.core.registry.UnknownCallPolicy
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.LenslyRequest
import app.lumio.market.sign.message.EvmSignBytes
import app.lumio.market.sign.message.SignReading
import app.lumio.market.sign.message.documentOf
import app.lumio.market.sign.message.ethRequest
import app.lumio.market.sign.message.readAsLensly
import app.lumio.market.sign.message.readTypedData
import app.lumio.market.sign.tradingkey.SignPayload
import app.lumio.market.sign.tradingkey.TradingKeyReading
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.market.sign.transaction.SiteTransactionParams
import app.lumio.market.sign.transaction.SiteTransactionResult
import java.math.BigInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.web3j.utils.Numeric

/** The connected account that signs a site's request, its network, and whether its Lensly may add keys to its signature responses (pairing feature 2). */
class ApprovalSigner(
    val chain: EvmChain,
    val accountName: String,
    val accountIndex: Int,
    val fingerprint: Long,
    val mayAddSignatureKeys: Boolean = false,
)

/**
 * Reads a site's request as a token approval or a permit. [prepare] builds the transaction of a call with Lumio's nonce and fee,
 * [ownPendingWarning] is the warning of a nonce that an earlier send still holds, and [registry] is the one Lensly's review reads with.
 */
class ApprovalReader(
    private val reads: ContractReads,
    private val registry: Registry,
    private val prepare: suspend (ApprovalSigner, from: String, host: String, SiteTransactionParams.Call) -> SiteTransactionResult,
    private val ownPendingWarning: (SiteTransaction) -> String?,
) {
    /**
     * The approval in [request], or null when it holds none. An amount of 0 holds none: it removes an approval, so the approval sheet's words would
     * say the opposite (#4083). Null also for a request that Lensly's checks refuse: the request's own kind decides
     * what happens to those. A failed network read is thrown.
     */
    suspend fun read(request: SiteRequest.Signing, signer: ApprovalSigner): ApprovalDraft? = when (request) {
        is SiteRequest.SignTransaction, is SiteRequest.SendTransaction -> approve(request, signer)
        is SiteRequest.TypedData -> permit(request, signer)
        is SiteRequest.PersonalSign, is SiteRequest.SignHash -> null
    }

    private suspend fun approve(request: SiteRequest.Signing, signer: ApprovalSigner): ApprovalDraft? {
        val method = if (request is SiteRequest.SendTransaction) "eth_sendTransaction" else "eth_signTransaction"
        val call = SiteTransactionParams.parse(method, request.params, request.chainId)
            as? SiteTransactionParams.Call ?: return null
        val approve = ApproveCall.of(call.to, call.value, call.data)?.takeIf { it.amount.signum() != 0 } ?: return null
        val token = ApprovalToken.ofApprove(reads, signer.chain, approve.tokenContract, approve.amount) ?: return null
        val first = (prepare(signer, request.account, request.origin.shown, call) as? SiteTransactionResult.Ready)?.transaction ?: return null
        // Read once, here: an edited amount keeps the nonce, and the choice of an amount runs on the main thread, where no vault is read.
        val ownPending = ownPendingWarning(first)

        fun choiceOf(amount: BigInteger, transaction: SiteTransaction) = ApprovalChoice(
            amount = amount,
            request = LenslyRequest.Ethereum(
                request.account, signer.accountIndex, signer.fingerprint, request.chainId, transaction.payload, request.origin.shown,
                mayAddSignatureKeys = signer.mayAddSignatureKeys,
            ),
            // The sheet has no fee row, so the fee note, which says when the fee can be higher than the warning names, comes after the warning.
            otherWarnings = listOfNotNull(transaction.feeWarning, transaction.feeNote.takeIf { transaction.feeWarning != null }, ownPending) +
                besidesOwn(transaction.lenslyWarnings, amount),
            answer = { SiteAnswer.Signed(JsonPrimitive(Numeric.toHexString(transaction.signedTransaction(it)))) },
            transaction = transaction,
        )

        val approval = approve.approval(request.chainId, token)
        return ApprovalDraft(approval, choiceOf(approve.amount, first)) { amount ->
            val edited = first.withData(registry, signer.accountIndex, signer.fingerprint, approve.dataFor(amount), request.origin.shown)
            (edited as? SiteTransactionResult.Ready)?.let { choiceOf(amount, it.transaction) }
        }
    }

    private suspend fun permit(request: SiteRequest.TypedData, signer: ApprovalSigner): ApprovalDraft? {
        val document = documentOf(request.params.getOrNull(1)) ?: return null
        // A recorded trading-key request is not a permit: the message reader shows its warning or refuses it (#3876).
        if (TradingKeyReading.of(SignPayload.Typed(document)) != TradingKeyReading.None) return null
        val permit = (Permit.read(document, request.account, request.chainId) as? Permit.Read.Known)?.permit ?: return null
        // A permit of 0 removes an approval: test it before the token is read, so a failing read cannot hide its sheet (#4224). A DAI-style permit has no amount.
        if (permit.amount?.signum() == 0) return null
        val approvalOf = permit.approval(ApprovalToken.ofPermit(reads, signer.chain, permit.tokenContract))
        val asked = approvalOf.asked

        fun choiceOf(amount: BigInteger): ApprovalChoice? {
            val bytes = permit.documentFor(amount)
            val params = JsonArray(listOf(JsonPrimitive(request.account), JsonPrimitive(bytes.decodeToString())))
            val reading = readTypedData(request.copy(params = params), signer.chain.name, signer.accountIndex, signer.fingerprint, signer.mayAddSignatureKeys)
            val signing = (reading as? SignReading.Ready)?.request as? EvmSignBytes ?: return null
            return ApprovalChoice(
                amount = amount,
                request = LenslyRequest.Read(signing),
                otherWarnings = typedWarnings(request, signer, bytes, amount),
                answer = { SiteAnswer.Signed(signing.result(it)) },
            )
        }

        val first = choiceOf(asked) ?: return null
        return ApprovalDraft(approvalOf, first, ::choiceOf)
    }

    /** The warnings of Lensly's review of the typed data [document]. A document it refuses answers the site with its reason. */
    private fun typedWarnings(request: SiteRequest.TypedData, signer: ApprovalSigner, document: ByteArray, amount: BigInteger): List<String> {
        val eth = ethRequest(
            ByteArray(REQUEST_ID_BYTES), request.account, signer.accountIndex, signer.fingerprint, request.chainId, DataType.TYPED_DATA, document, request.origin.shown,
        )
        val parsed = readAsLensly(eth) ?: throw ProviderFailure(PageProvider.INTERNAL, "Lumio could not read this request.")
        val builder = EvmReviewBuilder(registry, AbiDecoder::decode, unknownCalls = UnknownCallPolicy.WARN)
        return when (val result = builder.review(parsed, request.account)) {
            is EvmReviewResult.Refused -> throw ProviderFailure(PageProvider.INTERNAL, result.reason)
            is EvmReviewResult.Ok -> besidesOwn(
                result.review.warnings.map { it.message }, amount, (parsed.typed as? TypedDataParser.Result.Ok)?.data?.primaryType,
            )
        }
    }

    /**
     * [warnings] without those that the approval sheet's own texts state: Lensly's warnings of an unlimited amount when [amount] is unlimited, and
     * on a permit of [primaryType] the denylist's warning about permits as a kind. A denylist entry that names a contract or an address is kept.
     */
    private fun besidesOwn(warnings: List<String>, amount: BigInteger, primaryType: String? = null): List<String> {
        val unlimited = ContractCall.isUnlimited(amount)
        val stated = registry.denylistEntries()
            .filter { it.contract == null && it.party == null }
            .filter { (unlimited && it.condition == DenylistCondition.UNLIMITED) || (primaryType != null && it.primaryType == primaryType) }
            .map { it.reason }
            .toSet()
        return warnings.filterNot { it in stated || (unlimited && it.startsWith(ContractCall.UNLIMITED_APPROVAL_PREFIX)) }
    }

    private companion object {
        const val REQUEST_ID_BYTES = 16
    }
}
