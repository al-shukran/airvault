package app.lensly.ui.flow

import android.content.Context
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.algorandManifest
import app.airvault.chains.bitcoin.signer.BitcoinSigner
import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcRefusal
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.airvault.chains.bitcoin.signer.NOT_A_PSBT
import app.airvault.chains.bitcoin.signer.chainOfAccount
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.evm.evmManifest
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EvmRefusals
import app.airvault.chains.evm.signer.EvmSigner
import app.airvault.chains.evm.signer.EvmRequestBody
import app.airvault.chains.evm.signer.ParsedRequest
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolanaCancelShape
import app.lensly.core.parse.READER_FALLBACK
import app.airvault.chains.solana.signer.SolanaDecoded
import app.airvault.chains.solana.signer.SolanaRefusals
import app.airvault.chains.solana.signer.SolanaSigner
import app.airvault.chains.solana.signer.toReview
import app.airvault.chains.solana.solanaManifest
import app.airvault.core.model.Approval
import app.airvault.core.model.AppId
import app.airvault.core.model.ChainId
import app.airvault.core.model.Curve
import app.airvault.core.islands.Islands
import app.airvault.core.islands.RequestAcceptance
import app.airvault.core.islands.Verdict
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.SignerRef
import app.airvault.core.signer.ScopedKeyAccess
import app.airvault.core.signer.SignResponse
import app.airvault.core.signer.SignerApp
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.AddressBookStore
import app.lensly.app.AddressNotes
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.EVM_FAMILY
import app.lensly.app.RegistryHolder
import app.lensly.app.ReviewHistory
import app.lensly.app.SOLANA_FAMILY
import app.lensly.app.SettingsStore
import app.lensly.app.SigningAccount
import app.lensly.app.SolanaTokensHolder
import app.lensly.app.VaultGate
import app.lensly.app.WalletApp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.WalletStore
import app.lensly.app.addressNotesOf
import app.lensly.app.inputAddresses
import app.lensly.app.autoAccountName
import app.lensly.app.export.partsOf
import app.lensly.app.internalAccountsOf
import app.lensly.app.requestParser
import app.lensly.app.sign.AppPrepared
import app.lensly.app.sign.AppReviewEntry
import app.lensly.app.sign.AsaCatalogHolder
import app.lensly.app.sign.Prepared
import app.lensly.app.sign.ReviewRecord
import app.lensly.app.sign.SignPipeline
import app.lensly.app.sign.WalletView
import app.lensly.app.sign.algorandCounterparties
import app.lensly.app.sign.appRequestFactsOf
import app.lensly.app.sign.appReviewRecordOf
import app.lensly.app.sign.bitcoinRecordFactsOf
import app.lensly.app.sign.bitcoinReviewRecordOf
import app.lensly.app.sign.counterpartiesOf
import app.lensly.app.sign.evmCounterparties
import app.lensly.app.visualIdentity
import app.lensly.chains.installedSignerOf
import app.lensly.ui.sign.bitcoinReviewOf
import app.airvault.chains.algorand.signer.AlgorandCancelShape
import app.airvault.chains.algorand.signer.AlgorandDecoded
import app.airvault.chains.algorand.signer.AlgorandRefusals
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AsaCatalog
import app.lensly.core.parse.CANNOT_BE_READ
import app.lensly.core.parse.RequestParser
import app.lensly.core.parse.ScanReply
import app.lensly.core.registry.SolanaFees
import app.lensly.core.registry.UnknownCallPolicy
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaTokenList
import app.lensly.core.ur.DEFAULT_MAX_FRAGMENT
import app.lensly.core.ur.framesOf
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.AccountAddresses
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import app.airvault.chains.algorand.signer.toReview
import com.sparrowwallet.hummingbird.UR

/** The refusal of a Bitcoin request that could not be reviewed for a reason other than its rules. Nothing is signed for it. */
private const val BITCOIN_UNREADABLE = "This Bitcoin request could not be reviewed. Nothing was signed."

/** The refusal of a Solana request to a Single Key wallet, which has no Solana accounts. Nothing is signed for it. */
private const val SOLANA_NO_ACCOUNTS = "This wallet has no Solana accounts."

/** The refusal of a Solana request that could not be reviewed for a reason other than its rules. Nothing is signed for it. */
private const val SOLANA_UNREADABLE = "This Solana request could not be reviewed. Nothing was signed."

/** The refusal of a Solana request with no requestId, which its response must echo. Nothing is signed for it. */
private const val SOLANA_NO_REQUEST_ID = "Request has no ID"

/** The refusal of a Solana key that is not the public key the wallet stores for the reviewed account. Nothing is signed for it. */
private const val SOLANA_KEY_MISMATCH = "Key does not match account"

/** The refusal of an Algorand request to a Single Key wallet, which has no Algorand accounts. Nothing is signed for it. */
private const val ALGORAND_NO_ACCOUNTS = "This wallet has no Algorand accounts."

/** The refusal of an Ethereum request that could not be reviewed for a reason other than its rules. Nothing is signed for it. */
private const val EVM_UNREADABLE = "This Ethereum request could not be reviewed. Nothing was signed."

/** The refusal of an Algorand request that could not be reviewed for a reason other than its rules. Nothing is signed for it. */
private const val ALGORAND_UNREADABLE = "This Algorand request could not be reviewed. Nothing was signed."

/** The refusal of a request whose header or body is not the one its approval was given for. Nothing is signed for it (#656). */
private const val NOT_THE_APPROVED_REQUEST = "This request changed after you approved it. Nothing was signed."

/**
 * The refusal of a request whose review, prepared again at sign time, is not the review that was approved: a registry package, a setting or a
 * fault changed what Lensly shows for it. Nothing is signed for it.
 */
private const val NOT_THE_APPROVED_REVIEW = "What Lensly shows for this request changed after you approved it. Nothing was signed."

/** The refusal of a typed-data request whose signData asks to sign other data than its body carries. Nothing is signed for it (#2020). */
private const val SIGN_DATA_BODY_MISMATCH = "This request asks to sign different data from what it contains."

/**
 * Runs one main-process decode or check of request bytes that the Parser Sandbox has accepted. Any failure of [decode], an Error such as a
 * StackOverflowError included, gives [failed]: the refusal, or the fallback, that the site gives for bytes it cannot read. The decoders read
 * the core's ParserLimits, as the sandbox does, so no limit is passed here. A cancellation, a [WalletUnavailable] and a [ReviewNotSaved]
 * propagate, as the flow handles them. Every main-process decode of request bytes goes through here, so no decode is left unguarded (#1910).
 */
internal inline fun <T> guardedDecode(failed: T, decode: () -> T): T = try {
    decode()
} catch (e: CancellationException) {
    throw e
} catch (e: WalletUnavailable) {
    throw e
} catch (e: ReviewNotSaved) {
    throw e
} catch (e: Throwable) {
    failed
}

/**
 * Decodes [request] with [signer] under [guardedDecode], then signs the decoded request with the keys that [openKeys] hands to it. [openKeys] runs
 * only after the decode, so a body that does not decode is refused as unreadable before any key is opened (#1910).
 */
internal fun <D : Any> signDecodedRequest(
    signer: SignerApp<D>,
    request: AppRequest,
    approval: Approval,
    openKeys: ((KeyAccess) -> SignResponse) -> SignResponse,
): SignResponse {
    val decoded = guardedDecode<D?>(null) { signer.decode(request) } ?: throw IllegalArgumentException(CANNOT_BE_READ)
    // Solana and Algorand return a body they cannot read as a Rejected value, not a throw, so that refusal is checked here too.
    if (decoded is SolanaDecoded.Rejected || decoded is AlgorandDecoded.Rejected) throw IllegalArgumentException(CANNOT_BE_READ)
    return openKeys { keys -> signer.sign(decoded, approval, keys) }
}

/**
 * The refusal of a typed-data request whose signData does not read to the typed data its body carries, or null when they agree, and for every
 * other request. The review shows the body's typed data and the signature covers it, so signData must read to that same data. The sign path no
 * longer reads signData (#1910), so this check runs before any key is opened, and a read that fails refuses the request as unreadable.
 */
private fun typedDataRefusalOf(parsed: ParsedRequest): String? {
    if (parsed.request.dataType != DataType.TYPED_DATA) return null
    val carried = (parsed.typed as? TypedDataParser.Result.Ok)?.data ?: return EVM_UNREADABLE
    val read = guardedDecode(TypedDataParser.Result.Rejected(EVM_UNREADABLE)) { TypedDataParser.parse(parsed.request.signData) }
    return when (read) {
        is TypedDataParser.Result.Rejected -> EvmRefusals.shown(read.reason)
        is TypedDataParser.Result.Ok -> {
            val same = read.data.domainSeparator().contentEquals(carried.domainSeparator()) &&
                read.data.messageHash().contentEquals(carried.messageHash())
            if (same) null else SIGN_DATA_BODY_MISMATCH
        }
    }
}

/**
 * The app's [SignFlowPorts]. Wallet reads go through the open session, and only [appSign] gets keys that can sign. The address
 * check and the review use the public xpub, so the mnemonic is not needed to show them, with two exceptions: the Bitcoin review
 * opens the seed to derive the account and its public keys, and hands `BtcSigner` a `PublicKeyAccess`, which cannot sign
 * (FS-656 P3.5, P3.5b); a Single Key wallet's address is derived from its private key (P3.6). Everything scanned is parsed by
 * [parser], which is the Parser Sandbox.
 */
internal class VaultSignPorts(
    private val context: Context,
    private val gate: VaultGate,
    private val parser: RequestParser = context.requestParser(),
    /** Checks a Solana request against the wallet's keys and token list. A test replaces it with one that throws. */
    private val checkSolana: (SolSignRequest, List<ByteArray>, SolanaTokenList, UnknownCallPolicy, SolanaFees) -> SolanaRequestCheck.Result =
        SolanaRequestCheck::check,
    /** Checks an Algorand request against the wallet's keys and asset catalog. A test replaces it with one that skips the account and address rules. */
    private val checkAlgorand: (AlgoSignRequest, List<ByteArray>, AsaCatalog) -> AlgorandRequestCheck.Result = AlgorandRequestCheck::check,
    /** Writes [ReviewRecord] [record] of wallet [walletId] through [session]. */
    private val writeRecord: (VaultSession, String, ReviewRecord) -> Unit = { session, walletId, record ->
        ReviewHistory(session).append(walletId, record)
    },
) : SignFlowPorts {

    override suspend fun wallets(): List<WalletView> = withContext(Dispatchers.IO) {
        readWallet { session ->
            WalletStore(session).list().mapIndexedNotNull { position, meta -> viewOf(session, meta, position) }
        }
    }

    override suspend fun scan(parts: List<String>): ScanReply = withContext(Dispatchers.IO) { parser.scan(parts) }

    /** An App whose record cannot be read is refused as the wallet that cannot be read always was, and is never offered as an install (#3045). */
    override suspend fun isInstalled(walletId: String, app: WalletApp): Boolean = withContext(Dispatchers.IO) {
        readWallet { session ->
            val store = WalletStore(session)
            if (app in store.meta(walletId)?.unreadableApps.orEmpty()) null else app in store.installedApps(walletId)
        }
    }

    override suspend fun canInstall(walletId: String, app: WalletApp): Boolean = withContext(Dispatchers.IO) {
        readWallet { session -> WalletStore(session).meta(walletId)?.kind == WalletKind.MNEMONIC }
    }

    /** The account that signs a request, as its review names it: its name, its wallet's name and its address. */
    private fun signerOf(wallet: WalletView, index: Int, address: String): SigningAccount = SigningAccount(
        name = wallet.accountNames[index] ?: autoAccountName(wallet.autoNameBase, index),
        walletName = wallet.name,
        address = address,
    )

    /** The notes of a review's addresses, and whether the Address Book could not be read, so no lookalike check was made (#3533). */
    internal class ReadNotes(val notes: Map<String, AddressNotes>, val bookUnread: Boolean)

    /**
     * The notes of [addresses] that a review of wallet [walletId] shows: what the Address Book and the vault's accounts say of each, on every
     * chain. A damaged Address Book shows as none, so the review still opens, and is reported as unread, so the review does not read as
     * checked (#3533). Only the book's own read sets that mark: a vault that is closed or damaged during the read throws [WalletUnavailable],
     * and the request is refused as the wallet's, since the wallet and not the book could not be read (#3541). The read signs nothing.
     */
    internal fun addressNotesFor(walletId: String, addresses: Collection<String>, chain: ChainId): ReadNotes {
        if (addresses.isEmpty()) return ReadNotes(emptyMap(), bookUnread = false)
        return readWallet { session ->
            val book = try {
                AddressBookStore(session).load()
            } catch (e: VaultException) {
                null
            }
            ReadNotes(addressNotesOf(addresses, chain, internalAccountsOf(WalletStore(session), walletId), book.orEmpty()), book == null)
        }
    }

    override suspend fun checkPassword(password: CharArray): PasswordCheck = checkAppPassword(gate, password)

    /**
     * Reviews the request [request] of an installed chain app against wallet [walletId]. Every installed chain app has a review on the one sign
     * flow, and any other app is refused.
     */
    override suspend fun appPrepare(walletId: String, request: AppRequest): AppPrepared = when (request.header.app) {
        algorandManifest.id -> algorandPrepare(walletId, request)
        solanaManifest.id -> solanaPrepare(walletId, request)
        bitcoinManifest.id -> bitcoinPrepare(walletId, request)
        evmManifest.id -> evmPrepare(walletId, request)
        else -> AppPrepared.Refused(UNKNOWN_REQUEST)
    }

    /** The words for a Solana or Algorand request the island refused but its check accepted: the account first, then the address. */
    private fun keyRefusal(reasons: Int, unknownAccount: String, differentAddress: String): String =
        if ((reasons and Islands.UNKNOWN_ACCOUNT) != 0) unknownAccount else differentAddress

    /**
     * Reviews the Algorand [appRequest] against wallet [walletId]. The request must name the wallet's master fingerprint, and the review uses
     * the Algorand public keys the wallet stores, so the seed is not read here. A request the rules refuse is [AppPrepared.Refused]. A request that
     * carries a cancel (#2806) is refused whole with [READER_FALLBACK] unless [AlgorandCancelShape.of] finds it to be the cancel of its
     * transaction; its review then shows the cancel too.
     */
    private suspend fun algorandPrepare(walletId: String, appRequest: AppRequest): AppPrepared = withContext(Dispatchers.IO) {
        val decoded = guardedDecode(AlgoSignRequest.Result.Rejected(ALGORAND_UNREADABLE)) { AlgoSignRequest.decode(appRequest.body) }
        val request = when (decoded) {
            is AlgoSignRequest.Result.Ok -> decoded.request
            is AlgoSignRequest.Result.Rejected -> return@withContext AppPrepared.Refused(AlgorandRefusals.shown(decoded.reason))
        }
        val wallet = readWallet { session ->
            val listed = WalletStore(session).list()
            val position = listed.indexOfFirst { it.id == walletId }
            if (position < 0) null else viewOf(session, listed[position], position)
        }
        val masterFingerprint = wallet.masterFingerprint ?: return@withContext AppPrepared.Refused(ALGORAND_NO_ACCOUNTS)
        val sourceFingerprint = request.sourceFingerprint
            ?: return@withContext AppPrepared.Refused("The request does not say which wallet it is for")
        val keys = readWallet { WalletStore(it).algorandKeys(walletId) }
        val named = guardedDecode<ByteArray?>(ByteArray(0)) { AlgorandRequestCheck.namedKey(request.address) }
        // The island decides the wallet, the account and the address. A request for another wallet gives that reason first.
        val verdict = RequestAcceptance.decideForKeys(
            walletMatches = sourceFingerprint == masterFingerprint,
            account = AlgorandRequestCheck.accountIndexOf(request.derivationPath),
            keys = keys,
            named = named,
        )
        if (verdict is Verdict.Refused && (verdict.reasons and Islands.DIFFERENT_WALLET) != 0) {
            return@withContext AppPrepared.Refused("This request is for a different wallet")
        }
        val assets = AsaCatalogHolder.get(context)
        val checked = guardedDecode(AlgorandRequestCheck.Result.Refused(ALGORAND_UNREADABLE)) { checkAlgorand(request, keys, assets) }
        // The check refuses what the island refused, in the words it has always shown. A check that accepts it is refused all the same.
        val acceptance = when (verdict) {
            is Verdict.Accepted -> verdict.acceptance
            is Verdict.Refused -> return@withContext AppPrepared.Refused(
                (checked as? AlgorandRequestCheck.Result.Refused)?.reason
                    ?: keyRefusal(verdict.reasons, AlgorandRequestCheck.UNKNOWN_ACCOUNT, AlgorandRequestCheck.DIFFERENT_ADDRESS),
            )
        }
        when (checked) {
            is AlgorandRequestCheck.Result.Ok -> {
                val review = checked.review
                // A cancel signed with the send (#2806) is checked under the same rules, and it must be the cancel of this send, or the whole request
                // is refused. It is shown beside the send, and one hold signs both.
                val cancel = AlgorandCancelShape.requestOf(request)?.let { cancelRequest ->
                    val cancelChecked = guardedDecode<AlgorandRequestCheck.Result>(AlgorandRequestCheck.Result.Refused(READER_FALLBACK)) {
                        checkAlgorand(cancelRequest, keys, assets)
                    }
                    (cancelChecked as? AlgorandRequestCheck.Result.Ok)?.review?.let { AlgorandCancelShape.of(review, it) }
                        ?: return@withContext AppPrepared.Refused(READER_FALLBACK)
                }
                val signer = signerOf(wallet, review.accountIndex, review.signerAddress)
                val shown = review.toReview()
                val counterparties = algorandCounterparties(review)
                val notes = addressNotesFor(walletId, counterparties, ALGORAND_FAMILY)
                AppPrepared.Ready(
                    walletId = walletId,
                    request = appRequest,
                    review = cancel?.let { AlgorandCancelShape.shownIn(shown, it, signer.name) } ?: shown,
                    accountIndex = review.accountIndex,
                    signer = signer,
                    addressChain = ALGORAND_FAMILY,
                    counterparties = counterparties,
                    addressNotes = notes.notes,
                    acceptance = acceptance,
                    signsCancel = cancel != null,
                    addressBookUnread = notes.bookUnread,
                )
            }
            is AlgorandRequestCheck.Result.Refused -> AppPrepared.Refused(checked.reason)
        }
    }

    /**
     * Reviews the Solana [appRequest] against wallet [walletId]. The request must name a requestId, which its response echoes, and the wallet's
     * master fingerprint. The review uses the Solana public keys the wallet stores, so the seed is not read here. A request the rules refuse is
     * [AppPrepared.Refused]. A request that carries a cancel (#2806) is refused whole with [READER_FALLBACK] unless [SolanaCancelShape.of] finds it
     * to be the cancel of its transaction; its review then shows the cancel too.
     */
    private suspend fun solanaPrepare(walletId: String, appRequest: AppRequest): AppPrepared = withContext(Dispatchers.IO) {
        val decoded = guardedDecode(SolSignRequest.Result.Rejected(SOLANA_UNREADABLE)) { SolSignRequest.decode(appRequest.body) }
        val request = when (decoded) {
            is SolSignRequest.Result.Ok -> decoded.request
            is SolSignRequest.Result.Rejected -> return@withContext AppPrepared.Refused(SolanaRefusals.shown(decoded.reason))
        }
        if (request.requestId == null) return@withContext AppPrepared.Refused(SOLANA_NO_REQUEST_ID)
        val wallet = readWallet { session ->
            val listed = WalletStore(session).list()
            val position = listed.indexOfFirst { it.id == walletId }
            if (position < 0) null else viewOf(session, listed[position], position)
        }
        val masterFingerprint = wallet.masterFingerprint ?: return@withContext AppPrepared.Refused(SOLANA_NO_ACCOUNTS)
        val sourceFingerprint = request.sourceFingerprint
            ?: return@withContext AppPrepared.Refused("The request does not say which wallet it is for")
        val keys = readWallet { WalletStore(it).solanaKeys(walletId) }
        // The island decides the wallet, the account and the address. A request for another wallet gives that reason first.
        val verdict = RequestAcceptance.decideForKeys(
            walletMatches = sourceFingerprint == masterFingerprint,
            account = SolanaRequestCheck.accountIndexOf(request.derivationPath),
            keys = keys,
            named = request.address,
        )
        if (verdict is Verdict.Refused && (verdict.reasons and Islands.DIFFERENT_WALLET) != 0) {
            return@withContext AppPrepared.Refused("This request is for a different wallet")
        }
        val unknownCalls = readWallet { SettingsStore(it).load().unknownCallPolicy }
        val tokens = SolanaTokensHolder.get(context)
        val fees = RegistryHolder.get(context).solanaFees
        val checked = guardedDecode(SolanaRequestCheck.Result.Refused(SOLANA_UNREADABLE)) { checkSolana(request, keys, tokens, unknownCalls, fees) }
        // The check refuses what the island refused, in the words it has always shown. A check that accepts it is refused all the same.
        val acceptance = when (verdict) {
            is Verdict.Accepted -> verdict.acceptance
            is Verdict.Refused -> return@withContext AppPrepared.Refused(
                (checked as? SolanaRequestCheck.Result.Refused)?.reason
                    ?: keyRefusal(verdict.reasons, SolanaRequestCheck.UNKNOWN_ACCOUNT, SolanaRequestCheck.DIFFERENT_ADDRESS),
            )
        }
        when (checked) {
            is SolanaRequestCheck.Result.Ok -> {
                val review = checked.review
                // A cancel signed with the send (#2806) is checked under the same rules, and it must be the cancel of this send, or the whole request
                // is refused. It is shown beside the send, and one hold signs both.
                val cancel = SolanaCancelShape.requestOf(request)?.let { cancelRequest ->
                    val cancelChecked = guardedDecode<SolanaRequestCheck.Result>(SolanaRequestCheck.Result.Refused(READER_FALLBACK)) {
                        checkSolana(cancelRequest, keys, tokens, unknownCalls, fees)
                    }
                    (cancelChecked as? SolanaRequestCheck.Result.Ok)?.review?.let { SolanaCancelShape.of(review, it) }
                        ?: return@withContext AppPrepared.Refused(READER_FALLBACK)
                }
                val signer = signerOf(wallet, review.accountIndex, review.signerAddress)
                val shown = review.toReview()
                val counterparties = counterpartiesOf(shown)
                val notes = addressNotesFor(walletId, counterparties, SOLANA_FAMILY)
                AppPrepared.Ready(
                    walletId = walletId,
                    request = appRequest,
                    review = cancel?.let { SolanaCancelShape.shownIn(shown, it, signer.name) } ?: shown,
                    accountIndex = review.accountIndex,
                    signer = signer,
                    addressChain = SOLANA_FAMILY,
                    counterparties = counterparties,
                    addressNotes = notes.notes,
                    acceptance = acceptance,
                    signsCancel = cancel != null,
                    addressBookUnread = notes.bookUnread,
                )
            }
            is SolanaRequestCheck.Result.Refused -> AppPrepared.Refused(checked.reason)
        }
    }

    /**
     * Reviews the Bitcoin [appRequest] against wallet [walletId], under the owner's Bitcoin policies. The request keeps the signer references of
     * wallet [walletId] alone, so its signature names the one account it was reviewed under, and its header names the chain of the first of them. A request whose claimed inputs belong to two vault
     * wallets is refused as [BtcRefusal.SeveralAccounts], since one signature cannot cover both. A request the rules refuse is [AppPrepared.Refused].
     */
    private suspend fun bitcoinPrepare(walletId: String, appRequest: AppRequest): AppPrepared = withContext(Dispatchers.IO) {
        val parsed = guardedDecode(null) { BtcPsbt.parse(BtcPsbt.requestPsbt(appRequest.body)) }
            ?: return@withContext AppPrepared.Refused(NOT_A_PSBT)
        val wallet = readWallet { session ->
            val listed = WalletStore(session).list()
            val position = listed.indexOfFirst { it.id == walletId }
            if (position < 0) null else viewOf(session, listed[position], position)
        }
        val masterFingerprint = wallet.masterFingerprint ?: return@withContext AppPrepared.Refused(BtcRefusal.NoStoredAccount.reason)
        val vaultFingerprints = readWallet { session ->
            WalletStore(session).list().mapNotNull { meta -> meta.masterFingerprintHex?.toLongOrNull(16)?.toInt() }.toSet()
        }
        val claimed = appRequest.header.signers.mapNotNull { it.fingerprint }.filter { it in vaultFingerprints }.distinct()
        if (claimed.size > 1) return@withContext AppPrepared.Refused(BtcRefusal.SeveralAccounts.reason)
        val signers = appRequest.header.signers.filter { it.fingerprint == masterFingerprint }
        // The network is the routed wallet's own account path's, not a cosigner's whose path the parser met first (#1953).
        val chain = signers.firstOrNull()?.let(::chainOfAccount) ?: appRequest.header.chain
        val request = appRequest.copy(header = appRequest.header.copy(signers = signers, chain = chain))
        val session = gate.openSession() ?: throw WalletUnavailable()
        try {
            val settings = SettingsStore(session).load()
            // A damaged Address Book is checked against as empty, and the review says it could not be read (#3533).
            val book = try {
                AddressBookStore(session).load()
            } catch (e: VaultException) {
                null
            }
            val reviewed = WalletStore(session).bitcoinReview(
                walletId,
                parsed,
                settings.bitcoinInputPolicy,
                settings.bitcoinSigningSource(),
                settings.bitcoinFeeThresholds,
                book.orEmpty(),
            )
            val shown = bitcoinReviewOf(reviewed.review, reviewed.account.network, reviewed.account.scriptType, reviewed.signer.address)
            // A cancel signed with the send (#2806) is shown beside it, and one hold signs both.
            val review = reviewed.cancel?.let { BtcCancelShape.shownIn(shown, it, reviewed.signer.name) } ?: shown
            AppPrepared.Ready(
                walletId = walletId,
                request = request,
                review = review,
                accountIndex = reviewed.account.index,
                signer = reviewed.signer,
                addressChain = BITCOIN_FAMILY,
                counterparties = listOf(reviewed.signer.address) + reviewed.review.inputAddresses() + reviewed.review.outputs.mapNotNull { it.address },
                addressNotes = reviewed.addressNotes,
                acceptance = reviewed.acceptance,
                bitcoin = bitcoinRecordFactsOf(reviewed, review),
                signsCancel = reviewed.cancel != null,
                addressBookUnread = book == null,
            )
        } catch (e: BtcRefusedException) {
            AppPrepared.Refused(e.refusal.reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw WalletUnavailable()
        } catch (e: IOException) {
            // A stored record of the wallet, its secret included, that cannot be read: the wallet is unreadable, as the reveal path says.
            throw WalletUnavailable()
        } catch (e: RuntimeException) {
            AppPrepared.Refused(BITCOIN_UNREADABLE)
        }
    }

    /**
     * Reviews the Ethereum [appRequest] against wallet [walletId], by the rules [SignPipeline] checks: the wallet's master fingerprint and account
     * path, or its address for a Single Key, and the registry. The request is read again from its body, as the sign flow reads it. A request the
     * rules refuse is [AppPrepared.Refused], with the undecoded call the refusal shows, if any.
     */
    private suspend fun evmPrepare(walletId: String, appRequest: AppRequest): AppPrepared = withContext(Dispatchers.IO) {
        val parsed = guardedDecode(null) { EvmRequestBody.decode(appRequest.body) }
            ?: return@withContext AppPrepared.Refused(CANNOT_BE_READ)
        val wallet = readWallet { session ->
            val listed = WalletStore(session).list()
            val position = listed.indexOfFirst { it.id == walletId }
            if (position < 0) null else viewOf(session, listed[position], position)
        }
        val settings = readWallet { SettingsStore(it).load() }
        val prepared = guardedDecode(Prepared.Refused(EVM_UNREADABLE)) {
            SignPipeline(RegistryHolder.get(context), parser, settings.proxyPolicy, settings.unknownCallPolicy).prepare(parsed, wallet)
        }
        when (prepared) {
            is Prepared.Ready -> {
                typedDataRefusalOf(parsed)?.let { return@withContext AppPrepared.Refused(it) }
                val counterparties = evmCounterparties(prepared.review)
                val notes = addressNotesFor(walletId, counterparties, EVM_FAMILY)
                // The review does not read the path of a Single Key request, so the signature is made at the path of its one key.
                val request = if (wallet.masterFingerprint == null) {
                    appRequest.copy(header = appRequest.header.copy(signers = listOf(SignerRef(null, EvmSigner.singleKeyPath.steps))))
                } else {
                    appRequest
                }
                AppPrepared.Ready(
                    walletId = walletId,
                    request = request,
                    review = prepared.review,
                    accountIndex = prepared.accountIndex,
                    signer = prepared.signer,
                    addressChain = EVM_FAMILY,
                    counterparties = counterparties,
                    addressNotes = notes.notes,
                    acceptance = prepared.acceptance,
                    signsCancel = prepared.cancel != null,
                    addressBookUnread = notes.bookUnread,
                )
            }
            is Prepared.Refused -> AppPrepared.Refused(prepared.reason, prepared.rows)
        }
    }

    /**
     * Signs the approved request through its app's `SignerApp.sign`, with the wallet's key access scoped to the app's key scopes, so a path outside
     * them throws [KeyScopeViolation] before any key is derived. The seed is zeroed inside [WalletStore.withKeys]. A Bitcoin refusal reads as the
     * refusal of any other app: its reason is the message. The request, its header and its body, and the wallet and account that sign it, must be
     * the ones [approval] was given for, or nothing is signed and no key is opened (#656). The request is then prepared again, and it must be ready
     * for the same wallet, account and signer, and its review must be the approved one, word for word, or nothing is signed and no key is opened
     * (#2192). So every value the owner approved, a fee from the registry included, is the one Lensly computes for the request it signs.
     */
    override suspend fun appSign(ready: AppPrepared.Ready, approval: Approval): List<String> = withContext(Dispatchers.Default) {
        val session = gate.openSession() ?: throw WalletUnavailable()
        try {
            if (!approval.approves(ready.walletId, ready.accountIndex, ready.request.canonicalBytes())) {
                throw IllegalArgumentException(NOT_THE_APPROVED_REQUEST)
            }
            // Every check of appPrepare, the island's verdict included, runs again on the request that is signed, before any key is opened.
            when (val again = appPrepare(ready.walletId, ready.request)) {
                is AppPrepared.Refused -> throw IllegalArgumentException(again.reason)
                is AppPrepared.Ready -> {
                    if (again.walletId != ready.walletId || again.accountIndex != ready.accountIndex || again.signer != ready.signer) {
                        throw IllegalArgumentException(NOT_THE_APPROVED_REQUEST)
                    }
                    if (again.review != approval.review) throw IllegalArgumentException(NOT_THE_APPROVED_REVIEW)
                }
            }
            val signer = signerOfApp(session, ready.request.header.app) ?: throw IllegalArgumentException(UNKNOWN_REQUEST)
            val response = signDecodedRequest(signer, ready.request, approval) { sign ->
                WalletStore(session).withKeys(ready.walletId) { keys ->
                    val scoped = ScopedKeyAccess(signer.manifest.keys, keys)
                    sign(reviewedKeys(session, ready, scoped))
                }
            }
            partsOf(framesOf(UR(response.urType, response.cbor), DEFAULT_MAX_FRAGMENT))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw WalletUnavailable()
        } catch (e: IOException) {
            // A stored secret that cannot be read signs nothing: the wallet is unreadable, as the reveal path says.
            throw WalletUnavailable()
        } catch (e: BtcRefusedException) {
            throw IllegalArgumentException(e.refusal.reason)
        }
    }

    /**
     * The installed signer of app [app], which names itself in the header of each request. It is found by app and not by chain, so an Ethereum
     * request on a chain outside the manifest, which its review shows with a warning, is signed as well. The Bitcoin signer is built with the
     * owner's Bitcoin policies, and the Solana signer with the saved Unknown Contract Calls setting (#3546), so a signature is made under the
     * settings its review was made under. The installed instances hold the core defaults, and they are never used to sign a Bitcoin or Solana
     * request.
     */
    private fun signerOfApp(session: VaultSession, app: AppId): SignerApp<*>? = when (val installed = installedSignerOf(app)) {
        is BitcoinSigner -> SettingsStore(session).load().let {
            BitcoinSigner(it.bitcoinInputPolicy, it.bitcoinSigningSource(), it.bitcoinFeeThresholds)
        }
        is SolanaSigner -> SolanaSigner(SettingsStore(session).load().unknownCallPolicy)
        else -> installed
    }

    /**
     * The key access that signs [ready], over [keys]. A Solana key must be the public key the wallet stores for the reviewed account, or nothing
     * is signed. The approval holds no signer bytes, so the Solana signer cannot make that check, and the app makes it here, before any signature.
     */
    private fun reviewedKeys(session: VaultSession, ready: AppPrepared.Ready, keys: KeyAccess): KeyAccess {
        if (ready.request.header.app != solanaManifest.id) return keys
        val stored = ready.accountIndex?.let { WalletStore(session).solanaKeys(ready.walletId).getOrNull(it) }
            ?: throw IllegalArgumentException(SolanaRequestCheck.UNKNOWN_ACCOUNT)
        return StoredKeyAccess(keys, stored)
    }

    /**
     * Writes the [entry] of a chain app as a Review Record of its wallet, through the open session. A Bitcoin request keeps its own record shape,
     * and every other app keeps the generic one. NonCancellable, so a record that has started is written even when the screen that asked for it
     * is left.
     */
    override suspend fun recordApp(entry: AppReviewEntry): Unit = withContext(Dispatchers.IO + NonCancellable) {
        val session = gate.openSession() ?: throw ReviewNotSaved()
        try {
            val now = System.currentTimeMillis()
            val record = if (entry.request.header.app == bitcoinManifest.id) {
                bitcoinReviewRecordOf(entry, now)
            } else {
                val (origin, dataHash) = appRequestFactsOf(entry.request)
                val displayName = installedSignerOf(entry.request.header.app)?.manifest?.displayName.orEmpty()
                appReviewRecordOf(entry, now, origin, dataHash, displayName)
            }
            writeRecord(session, entry.walletId, record)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ReviewNotSaved()
        }
    }

    /**
     * The view of wallet [meta], which sits at [position] in the list the owner sees. Its name and Visual Identity, and the
     * Visual Identity of each account, come from the owner's profile records. A Single Key's address is the one its metadata
     * stores, so its key is not read. Null when the wallet's records cannot be read, so a scan of every wallet skips it.
     */
    private fun viewOf(session: VaultSession, meta: WalletMeta, position: Int): WalletView? {
        val store = WalletStore(session)
        return try {
            val profile = store.walletProfile(meta.id)
            val profiles = store.accountProfiles(meta.id, meta.accountCount)
            val identity = visualIdentity(profile.colour, profile.icon, position)
            val accountNames = profiles.mapNotNull { (index, accountProfile) -> accountProfile.name?.let { index to it } }.toMap()
            val accountIdentity = { index: Int ->
                profiles[index].let { accountProfile -> visualIdentity(accountProfile?.colour, accountProfile?.icon, index) }
            }
            when (meta.kind) {
                WalletKind.MNEMONIC -> {
                    val keys = meta.accountKeys
                    val fingerprint = meta.masterFingerprintHex?.toLongOrNull(16)?.toInt()
                    if (keys.size != meta.accountCount || fingerprint == null) {
                        null
                    } else {
                        WalletView(
                            id = meta.id,
                            masterFingerprint = fingerprint,
                            accountCount = meta.accountCount,
                            autoNameBase = meta.autoNameBase,
                            accountNames = accountNames,
                            addressAt = { account, index -> AccountAddresses.addressAt(keys[account], index) },
                            name = meta.name,
                            identity = identity,
                            accountIdentity = accountIdentity,
                            storedAccountPaths = store.storedAccountPaths(meta.id),
                        )
                    }
                }
                // The address is the only public fact a Single Key has. Its metadata stores it, so the key is not read (#2661).
                WalletKind.SINGLE_KEY -> WalletView.singleKey(
                    id = meta.id,
                    address = store.addresses(meta.id, 1).single(),
                    autoNameBase = meta.autoNameBase,
                    // The one account is index 0. Its name is absent while the owner has not renamed it.
                    accountName = accountNames[0],
                    name = meta.name,
                    identity = identity,
                    accountIdentity = accountIdentity(0),
                )
            }
        } catch (e: IllegalStateException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * Runs [read] on the open session. Throws [WalletUnavailable] when the vault is closed, when it is damaged (a damaged
     * vault throws IllegalStateException too), or when [read] finds nothing.
     */
    private inline fun <T : Any> readWallet(read: (VaultSession) -> T?): T {
        val session = gate.openSession() ?: throw WalletUnavailable()
        val value = try {
            read(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw WalletUnavailable()
        }
        return value ?: throw WalletUnavailable()
    }
}

/**
 * The key access a Solana request signs through. Every call is the one [keys] answers, and a signature is made only with the key the wallet
 * stores for the reviewed account: a key that is not [stored] signs nothing.
 */
internal class StoredKeyAccess(private val keys: KeyAccess, private val stored: ByteArray) : KeyAccess by keys {
    override fun publicKey(curve: Curve, path: Path): PublicKey = keys.publicKey(curve, path).also { requireStored(it.bytes) }

    override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature {
        requireStored(keys.publicKey(Curve.SECP256K1, path).bytes)
        return keys.signEcdsaSecp256k1(path, digest32)
    }

    override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray {
        requireStored(keys.publicKey(Curve.SECP256K1, path).bytes)
        return keys.signSchnorrBip340(path, digest32, tweak)
    }

    override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray {
        requireStored(keys.publicKey(curve, path).bytes)
        return keys.signEd25519(curve, path, message)
    }

    private fun requireStored(key: ByteArray) {
        if (!key.contentEquals(stored)) throw IllegalArgumentException(SOLANA_KEY_MISMATCH)
    }
}
