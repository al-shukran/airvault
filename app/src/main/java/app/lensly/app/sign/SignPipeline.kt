package app.lensly.app.sign

import app.airvault.chains.evm.signer.CancelShape
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.ParsedRequest
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.core.islands.Islands
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.isSingleLinePrintable
import app.lensly.app.AddressNotes
import app.lensly.app.SigningAccount
import app.lensly.app.autoAccountName
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.parse.RequestParser
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.Registry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.wallet.EvmKey

/** The outcome of [SignPipeline.prepare]: a review for the user to confirm, or a refusal that says why. */
sealed interface Prepared {
    /**
     * The review the owner reads, built by [EvmReviewBuilder] from the request that gets signed. [signer] is the account that signs, and
     * [addressNotes] are the notes of the review's addresses, which the port reads. [key] is the key that signs, which [walletId] holds.
     * [acceptance] is the island's acceptance of [request]. [cancel] is the cancel the request asks to sign with its transaction (#2806), which
     * [review] shows, or null when it asks for none.
     * Nothing is signed here: the sign flow signs the approved request through the chain app.
     */
    data class Ready(
        val review: Review,
        val signer: SigningAccount,
        val request: EthSignRequest,
        val key: EvmKey,
        val walletId: String,
        val acceptance: RequestAcceptance,
        val addressNotes: Map<String, AddressNotes> = emptyMap(),
        val cancel: UnsignedTx? = null,
    ) : Prepared {
        /** The account whose own key signs, or null for a BIP44 address key, which belongs to no account of the wallet. */
        val accountIndex: Int? get() = key.accountIndex
    }

    /** [rows] are set when the refusal is for a contract call Lensly cannot decode, so the refusal can show the whole call. */
    data class Refused(val reason: String, val rows: List<ReviewRow> = emptyList()) : Prepared
}

/**
 * Checks a scanned eth-sign-request, as the Parser Sandbox parsed it, against the wallet and the registry, and builds the review the owner
 * confirms. A failed check returns [Prepared.Refused] with a plain reason. Signing is the chain app's, in `EvmSigner`, not this class's.
 *
 * The review is built by [EvmReviewBuilder]. It refuses a BLOCK denylist match and a call it cannot decode, unless the signed whitelist
 * approves the contract and selector or [unknownCalls] is WARN. A chain outside the registry is not refused: its review shows it as unknown,
 * with a warning. [proxyPolicy] decides what a whitelisted proxy gets. [unknownCalls] is REFUSE unless the caller passes the owner's setting,
 * so a caller that does not read the setting keeps the refusal.
 *
 * The pipeline parses nothing itself. The request arrives parsed, and [parser] decodes the calldata of a whitelisted call.
 */
class SignPipeline(
    private val registry: Registry,
    private val parser: RequestParser,
    private val proxyPolicy: ProxyPolicy = ProxyPolicy.DEFAULT,
    private val unknownCalls: UnknownCallPolicy = UnknownCallPolicy.REFUSE,
) {
    private val reviews = EvmReviewBuilder(registry, parser::decodeCall, proxyPolicy, unknownCalls)

    /**
     * Checks the request of [parsed] against [wallet]. A Mnemonic wallet's request names its master fingerprint and the path of its key, which
     * [EvmKey.of] reads: m/44'/60'/N'/0/0 for account N, or m/44'/60'/0'/0/N for a BIP44 address key below the account count. A Single Key
     * wallet has neither, so its request must name the wallet's address, and only that address signs. The derivation path is not read for a
     * Single Key.
     *
     * A request that carries a cancel (#2806) is refused whole with [READER_FALLBACK] unless [CancelShape.of] reads it as the cancel of its
     * transaction that the signing account sends to itself. Its review then shows the cancel too.
     */
    fun prepare(parsed: ParsedRequest, wallet: WalletView): Prepared {
        val request = parsed.request
        // The size check comes before any decoding of the payload.
        if (request.signData.size > EthSignRequest.MAX_SIGN_DATA_BYTES) {
            return Prepared.Refused("The data to sign is larger than 64 KiB")
        }
        // The origin is the wallet's claim, and the review shows it as text. A claim with a character the owner cannot read is refused.
        val origin = request.origin
        if (origin != null && !isSingleLinePrintable(origin)) return Prepared.Refused(UNREADABLE_ORIGIN)
        val masterFingerprint = wallet.masterFingerprint
        val key: EvmKey
        val address: String
        val path: String?
        val acceptance: RequestAcceptance
        if (masterFingerprint == null) {
            val requestedAddress = request.address
                ?: return Prepared.Refused("The request does not say which address to sign with")
            key = EvmKey.SINGLE_KEY
            address = wallet.addressAt(key.account, key.index)
            // A Single Key wallet has no fingerprint and one account, so only the requested address can refuse the request. The island
            // compares it with the wallet's address.
            val verdict = RequestAcceptance.decideForAddress(
                walletMatches = true,
                account = 0,
                accountCount = 1,
                address = addressBytes(address),
                named = requestedAddress,
            )
            acceptance = when (verdict) {
                is Verdict.Accepted -> verdict.acceptance
                is Verdict.Refused -> return Prepared.Refused(requestRefusal(verdict.reasons))
            }
            path = null
        } else {
            val sourceFingerprint = request.sourceFingerprint
                ?: return Prepared.Refused("The request does not say which wallet it is for")
            val found = EvmKey.of(request.derivationPath, wallet.accountCount)
            val foundAddress = found?.let { wallet.addressAt(it.account, it.index) }
            // The island decides the account and the address. An address the request does not name is not compared, and no address is
            // derived for an unknown account.
            val verdict = RequestAcceptance.decideForAddress(
                walletMatches = sourceFingerprint == masterFingerprint,
                account = EvmKey.numberOf(request.derivationPath),
                accountCount = wallet.accountCount,
                address = foundAddress?.let(::addressBytes),
                named = request.address,
            )
            acceptance = when (verdict) {
                is Verdict.Accepted -> verdict.acceptance
                is Verdict.Refused -> return Prepared.Refused(requestRefusal(verdict.reasons))
            }
            key = checkNotNull(found) { "An accepted request names a known account" }
            address = checkNotNull(foundAddress) { "An accepted account has an address" }
            path = key.path
        }

        // A BIP44 address key is no account, so it takes no account's name. Its review names its own address and path instead.
        val label = when (val account = key.accountIndex) {
            null -> "Address ${key.index}"
            else -> wallet.accountNames[account] ?: autoAccountName(wallet.autoNameBase, account)
        }
        val built = when (val result = reviews.review(parsed, address, path)) {
            is EvmReviewResult.Ok -> result.review
            is EvmReviewResult.Refused -> return Prepared.Refused(result.reason, result.rows)
        }
        val cancel = request.cancelSignData?.let { signData ->
            val send = (parsed.tx as? UnsignedTx.Result.Ok)?.tx
            send?.let { CancelShape.decode(signData, request.dataType)?.let { cancel -> CancelShape.of(it, cancel, address) } }
                ?: return Prepared.Refused(READER_FALLBACK)
        }
        val review = cancel?.let { CancelShape.shownIn(built, it, label, registry.network(it.chainId.longValueExact())) } ?: built
        return Prepared.Ready(
            review = review,
            signer = SigningAccount(name = label, walletName = wallet.name, address = address, isAddressKey = key.accountIndex == null),
            request = request,
            key = key,
            walletId = wallet.id,
            acceptance = acceptance,
            cancel = cancel,
        )
    }

    /**
     * The refusal of a request that [RequestAcceptance.decideForAddress] refuses, for its [reasons]. The reason is the first of the checks that fail,
     * in the order they have always been reported: the wallet, then the account, then the address.
     */
    private fun requestRefusal(reasons: Int): String = when {
        (reasons and Islands.DIFFERENT_WALLET) != 0 -> "This request is for a different wallet"
        (reasons and Islands.UNKNOWN_ACCOUNT) != 0 -> "Unknown account"
        else -> "This request is for a different address"
    }

    private companion object {
        const val UNREADABLE_ORIGIN = "The request names an origin with a character Lensly cannot show."
    }
}

/** The addresses a review names, each once: the counterparties of its summary and the address of every row it shows. */
fun evmCounterparties(review: Review): List<String> {
    val rows = review.facts + review.sections.flatMap { it.rows }
    val named = rows.mapNotNull { (it.value as? DisplayValue.Address)?.address }
    val summary = review.summary.filterIsInstance<SummaryPart.Counterparty>().map { it.address }
    return (summary + named).distinct()
}
