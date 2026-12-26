package app.airvault.chains.solana.signer

import app.airvault.chains.solana.lumioNonceAccountOf
import app.airvault.core.islands.Islands
import app.airvault.core.model.isSingleLinePrintable
import app.lensly.core.registry.SolanaFees
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.ur.PathStep
import fr.acinq.bitcoin.Base58

/** A warning the review shows beside a Solana request. The owner reads each one before the request can be signed. */
enum class SolanaWarning {
    /** An instruction calls a program Lensly does not read. Lensly shows its raw bytes. */
    UNKNOWN_PROGRAM,

    /**
     * A durable nonce names an authority that is not the signing account. Only the authority can advance the nonce, so this account
     * cannot. The review shows this at error level.
     */
    NONCE_AUTHORITY_NOT_SIGNER,

    /**
     * A transaction advances a durable nonce. It has no expiry: it stays valid until the nonce advances, and advancing the nonce cancels it.
     */
    DURABLE_NONCE,

    /**
     * An account comes from an address lookup table, whether or not an instruction uses it. The table is not in the request, so Lensly cannot
     * check the address offline.
     */
    LOOKUP_TABLE,

    /** A token transfer or a token account creation names a mint the token list does not hold. Lensly shows the mint, and no name. */
    UNKNOWN_TOKEN,

    /** A plain SPL Transfer names no mint, so its decimals are not known. Lensly shows its amount in base units. */
    DECIMALS_UNKNOWN,

    /**
     * A token transfer runs under Token-2022. Its mint may carry extensions that Lensly cannot read offline: a transfer fee, which can make
     * the recipient receive less than the amount shown, a transfer hook, which runs another program, or a permanent delegate, which can move
     * the tokens later. The review shows this at CAUTION.
     */
    TOKEN_2022,

    /**
     * An instruction hands control to another address: a token approval above 0 gives a delegate the right to spend, an authority change that
     * names a new authority or a nonce authority change gives the new authority the account, and an assign gives the account to another program. The review shows
     * this at error level, as the owner cannot take it back by signing again.
     */
    HANDS_OVER_CONTROL,

    /** A token approval of 0 (#4083): it gives its delegate no amount to spend. */
    ZERO_APPROVAL,

    /**
     * An authority change that names no new authority (#4083). It hands control to no address. A removed mint or freeze authority cannot be
     * set again; the owner of a token account can set its close authority again, so the text says only that the removal can be permanent.
     */
    REMOVES_AUTHORITY,

    /**
     * An instruction creates an account and gives it to a program that is not the System Program or a token program. That program decides
     * what the deposit can do afterwards. The review shows this at CAUTION.
     */
    NEW_ACCOUNT_OWNER,

    /**
     * An instruction closes a token account and sends its remaining SOL to an address that is not the signing account. The review shows
     * this at CAUTION.
     */
    CLOSE_TO_OTHER_ADDRESS,

    /**
     * The transaction has the shape of a cancel ([SolanaRequestReview.isCancel], #2807): it uses the durable nonce of this account's own nonce
     * account and sends 0 SOL to this same account. Offline, Lensly cannot see whether a pending send uses that nonce, so the warning says only
     * what can happen. The review shows this at CAUTION.
     */
    CANCEL,
}

/**
 * A Solana request as Lensly reviews it before it signs. [accountIndex] is N of the account `m/44'/501'/N'` that signs, and [signer] is
 * its 32-byte public key. A transaction holds its parsed [message] and its [instructions], in order. A message to sign holds its parsed
 * [offchainMessage]. [lookups] lists each lookup-table account that the instructions use, in the order they first appear. [tokens] names
 * the mints the review shows. [cluster] is the cluster the request states, or null when it states none. [origin] is the origin the wallet
 * names: a claim the review shows as unverified. [fees] are the network constants its fees are computed with. Every field holds public data only.
 */
class SolanaRequestReview internal constructor(
    val signType: SolSignType,
    val accountIndex: Int,
    val signer: ByteArray,
    val message: SolanaMessage?,
    val instructions: List<SolanaInstruction>,
    val lookups: List<SolanaMessageAccount.Lookup>,
    val offchainMessage: SolanaOffchainMessage?,
    val tokens: SolanaTokenList,
    val cluster: SolCluster?,
    val origin: String?,
    val fees: SolanaFees = SolanaFees.DEFAULT,
) {
    /** The address of the signing account, in base58. */
    val signerAddress: String get() = Base58.encode(signer)

    /** The fee payer of a transaction, in base58. Null for a message. */
    val feePayer: String? get() = message?.feePayer

    /** The token a mint names, when [tokens] holds it. A mint from a lookup table cannot be named, so it names no token. */
    fun tokenOf(mint: SolanaMessageAccount): SolanaToken? = (mint as? SolanaMessageAccount.Static)?.let { tokens.token(it.address) }

    /** The mints the instructions name, through a token transfer or a token account creation, in order and once each. */
    val mints: List<SolanaMessageAccount>
        get() = instructions.mapNotNull { instruction ->
            when (instruction) {
                is SolanaInstruction.TokenTransferChecked -> instruction.mint
                is SolanaInstruction.AssociatedTokenCreate -> instruction.mint
                is SolanaInstruction.TokenApprove -> instruction.mint
                is SolanaInstruction.TokenBurn -> instruction.mint
                else -> null
            }
        }.distinct()

    /** The compute limit the transaction sets, or null when it sets none. A transaction sets at most one, or it is refused. */
    val computeUnitLimit: UInt?
        get() = instructions.filterIsInstance<SolanaInstruction.SetComputeUnitLimit>().singleOrNull()?.units

    /**
     * The priority fee in lamports: the compute price times the units the transaction pays for. Those are the limit it sets. With no limit
     * they are the defaults of its instructions, see [defaultUnits]. Zero when the transaction sets no price. The island rounds it up.
     */
    val priorityFeeLamports: ULong
        get() = priorityFee(feeUnits, priceMicroLamports)

    /** Whether [priorityFeeLamports] is an upper bound rather than the exact fee: the transaction sets a price and no limit. */
    val priorityFeeIsBound: Boolean
        get() = computeUnitLimit == null && instructions.any { it is SolanaInstruction.SetComputeUnitPrice }

    /**
     * The base fee in lamports: [SolanaFees.lamportsPerSignature] for each signature the network charges, see [chargedSignatures]. Zero for
     * a message. The island computes it, capped at the largest u64.
     */
    val baseFeeLamports: ULong
        get() = Islands.solanaBaseFee(chargedSignatures, fees.lamportsPerSignature).toULong()

    /**
     * The most the transaction can cost in fees: the base fee and the priority fee, capped at the largest u64. It is exact unless
     * [priorityFeeIsBound] is set. The island computes it.
     */
    val maxFeeLamports: ULong
        get() = Islands.solanaMaxFee(chargedSignatures, fees.lamportsPerSignature, feeUnits.toLong(), priceMicroLamports.toLong()).toULong()

    /**
     * The signatures the network charges the base fee for: those the transaction requires, and those each signature-verify instruction
     * (Ed25519, secp256k1 or secp256r1) checks. The network reads that count from the first data byte of the instruction, and counts 0
     * when the data is empty. Zero for a message.
     */
    private val chargedSignatures: Long
        get() {
            val tx = message ?: return 0L
            val verified = tx.instructions
                .filter { tx.account(it.programIdIndex).let { program -> SIGNATURE_VERIFY_PROGRAMS.any(program::isStatic) } }
                .sumOf { (it.data.firstOrNull()?.toInt() ?: 0) and 0xff }
            return (tx.header.numRequiredSignatures + verified).toLong()
        }

    /** The compute price the transaction sets, in micro-lamports per unit, or 0 when it sets none. */
    private val priceMicroLamports: ULong
        get() = instructions.filterIsInstance<SolanaInstruction.SetComputeUnitPrice>().singleOrNull()?.microLamports ?: 0uL

    /** The units the priority fee is charged on: the limit the transaction sets, else the defaults of its instructions, see [defaultUnits]. */
    private val feeUnits: UInt
        get() = computeUnitLimit ?: defaultUnits()

    /** The recent blockhash of a transaction, in base58. For a durable nonce it is the nonce's stored value. Null for a message. */
    val recentBlockhash: String?
        get() = message?.let { Base58.encode(it.recentBlockhash) }

    /** The required signers other than this account and the fee payer, in base58, in the order the message lists them. */
    val otherRequiredSigners: List<String>
        get() {
            val tx = message ?: return emptyList()
            return (0 until tx.header.numRequiredSignatures)
                .map { Base58.encode(tx.accountKeys[it]) }
                .filter { it != signerAddress && it != tx.feePayer }
        }

    /**
     * The accounts that are not signers and that no instruction uses, as a program or as an account, in message order: the static keys,
     * then the lookup-table slots the message loads. A lookup slot is in the signed bytes as its table key and index.
     */
    val unusedAccounts: List<SolanaMessageAccount>
        get() {
            val tx = message ?: return emptyList()
            val used = tx.instructions.flatMapTo(HashSet()) { it.accountIndices + it.programIdIndex }
            return (tx.header.numRequiredSignatures until tx.accountCount)
                .filter { it !in used }
                .map { tx.account(it) }
        }

    /**
     * The units a transaction with no limit pays for, as the runtime allocates them: each instruction of the message is counted by its
     * program, capped at [SolanaFees.maxUnits]. A nonce setup is two instructions, so it counts twice.
     */
    private fun defaultUnits(): UInt {
        val tx = message ?: return 0u
        return minOf(tx.instructions.sumOf { defaultUnitsOf(tx.account(it.programIdIndex)) }, fees.maxUnits).toUInt()
    }

    /**
     * The default compute units of one instruction, by the program it calls. A System Program or compute budget instruction is a builtin and
     * gets [SolanaFees.builtinUnitsPerInstruction]: the runtime counts a compute budget instruction too when the transaction sets no limit.
     * Any other program, including one a lookup table names, gets [SolanaFees.defaultUnitsPerInstruction].
     */
    private fun defaultUnitsOf(program: SolanaMessageAccount): Long =
        when ((program as? SolanaMessageAccount.Static)?.address) {
            SYSTEM_PROGRAM, COMPUTE_BUDGET_PROGRAM -> fees.builtinUnitsPerInstruction
            else -> fees.defaultUnitsPerInstruction
        }

    /** Every warning this review shows, in a fixed order. */
    val warnings: List<SolanaWarning>
        get() = buildList {
            if (instructions.any { it is SolanaInstruction.Raw }) add(SolanaWarning.UNKNOWN_PROGRAM)
            if (nonceAuthorityIsNotSigner) add(SolanaWarning.NONCE_AUTHORITY_NOT_SIGNER)
            if (instructions.any { it is SolanaInstruction.AdvanceNonce }) add(SolanaWarning.DURABLE_NONCE)
            if (instructions.any { it is SolanaInstruction.TokenTransfer }) add(SolanaWarning.DECIMALS_UNKNOWN)
            if (mints.any { tokenOf(it) == null }) add(SolanaWarning.UNKNOWN_TOKEN)
            if (lookups.isNotEmpty() || unusedAccounts.any { it is SolanaMessageAccount.Lookup }) add(SolanaWarning.LOOKUP_TABLE)
            if (instructions.any { it.isToken2022Transfer }) add(SolanaWarning.TOKEN_2022)
            if (instructions.any { it.handsOverControl }) add(SolanaWarning.HANDS_OVER_CONTROL)
            if (instructions.any { it is SolanaInstruction.TokenApprove && it.amount == 0uL }) add(SolanaWarning.ZERO_APPROVAL)
            if (instructions.any { it is SolanaInstruction.TokenSetAuthority && it.newAuthority == null }) add(SolanaWarning.REMOVES_AUTHORITY)
            if (instructions.any { it is SolanaInstruction.SystemCreateAccount && it.owner !in SYSTEM_AND_TOKEN_PROGRAMS }) {
                add(SolanaWarning.NEW_ACCOUNT_OWNER)
            }
            if (instructions.any { it is SolanaInstruction.TokenCloseAccount && it.destination != SolanaMessageAccount.Static(signerAddress) }) {
                add(SolanaWarning.CLOSE_TO_OTHER_ADDRESS)
            }
            if (isCancel) add(SolanaWarning.CANCEL)
        }

    /**
     * Whether the transaction has the shape of a cancel (#2807): first an Advance Nonce whose authority is the signer and whose nonce account is
     * the signer's own nonce account ([lumioNonceAccountOf]), then only compute budget instructions, then exactly one System Transfer of 0
     * lamports from the signer to the signer. Every instruction of the message is one of these. Any other shape is reviewed as before.
     */
    val isCancel: Boolean
        get() {
            val tx = message ?: return false
            if (instructions.size != tx.instructions.size) return false
            val self = SolanaMessageAccount.Static(signerAddress)
            val advance = instructions.firstOrNull() as? SolanaInstruction.AdvanceNonce ?: return false
            val transfer = instructions.last() as? SolanaInstruction.SystemTransfer ?: return false
            return advance.authority == self &&
                advance.nonceAccount == SolanaMessageAccount.Static(Base58.encode(lumioNonceAccountOf(signer))) &&
                instructions.subList(1, instructions.size - 1).all { it.isComputeBudget } &&
                transfer.lamports == 0uL && transfer.from == self && transfer.to == self
        }

    /**
     * Whether a durable nonce, in its advance or its setup, names an authority other than the signing account. The check is by key. An
     * account from a lookup table never signs, so it is never the signer.
     */
    private val nonceAuthorityIsNotSigner: Boolean
        get() = instructions.any { instruction ->
            val authority = when (instruction) {
                is SolanaInstruction.AdvanceNonce -> instruction.authority
                is SolanaInstruction.CreateNonceAccount -> instruction.authority
                else -> return@any false
            }
            authority != SolanaMessageAccount.Static(signerAddress)
        }
}

/**
 * The priority fee of [units] compute units at [microLamportsPerUnit] micro-lamports each, in lamports. The island rounds the fee up to a
 * whole lamport and caps it at the largest u64, as `get_prioritization_fee` in Agave's compute-budget crate does.
 */
fun priorityFee(units: UInt, microLamportsPerUnit: ULong): ULong =
    Islands.solanaPriorityFee(units.toLong(), microLamportsPerUnit.toLong()).toULong()

/** The Ed25519, secp256k1 and secp256r1 signature-verify programs. The network charges the base fee for each signature they check. */
private val SIGNATURE_VERIFY_PROGRAMS = listOf(
    "Ed25519SigVerify111111111111111111111111111",
    "KeccakSecp256k11111111111111111111111111111",
    "Secp256r1SigVerify1111111111111111111111111",
)

/** The programs a new account can be given to without a warning. */
private val SYSTEM_AND_TOKEN_PROGRAMS = setOf(SYSTEM_PROGRAM, TOKEN_PROGRAM, TOKEN_2022_PROGRAM)

/**
 * Whether this instruction gives another address the right to spend an account's tokens, or ownership of an account. An approval of 0 and an
 * authority change with no new authority give neither.
 */
private val SolanaInstruction.handsOverControl: Boolean
    get() = (this is SolanaInstruction.TokenApprove && amount != 0uL) ||
        (this is SolanaInstruction.TokenSetAuthority && newAuthority != null) ||
        this is SolanaInstruction.AuthorizeNonce || this is SolanaInstruction.SystemAssign

/** Whether this instruction is one of the compute budget instructions Lensly reads: they set the fee and the limits, and move nothing. */
private val SolanaInstruction.isComputeBudget: Boolean
    get() = this is SolanaInstruction.SetComputeUnitLimit || this is SolanaInstruction.SetComputeUnitPrice ||
        this is SolanaInstruction.SetHeapSize || this is SolanaInstruction.SetAccountDataLimit

/** Whether this instruction is a token transfer that the Token-2022 program runs. */
private val SolanaInstruction.isToken2022Transfer: Boolean
    get() = (this is SolanaInstruction.TokenTransfer || this is SolanaInstruction.TokenTransferChecked) &&
        (programId as? SolanaMessageAccount.Static)?.address == TOKEN_2022_PROGRAM

/**
 * Checks a sol-sign-request against the Solana accounts of its wallet, and builds the review the owner reads. Nothing here signs, and
 * nothing here reads a key. The caller passes the public keys of the wallet's Solana accounts, in account order, and the [tokens] the
 * review names. Without [tokens] every mint is unknown.
 */
object SolanaRequestCheck {
    /** The outcome of [check]: a review to show, or the reason the request is refused. Nothing is signed for a refusal. */
    sealed interface Result {
        class Ok(val review: SolanaRequestReview) : Result

        class Refused(val reason: String) : Result
    }

    /** The reason for a path that is not m/44'/501'/N'. */
    const val PATH_REFUSED = "The derivation path is not m/44'/501'/N'."

    /** The reason for an account N that the wallet does not have. */
    const val UNKNOWN_ACCOUNT = "This wallet has no such Solana account."

    /** The reason for a request whose signer address is not the account's key. */
    const val DIFFERENT_ADDRESS = "This request is for a different address."

    /** The reason for a transaction that sets its compute limit or its compute price more than once. */
    const val DUPLICATE_COMPUTE_BUDGET = "The transaction sets its compute limit or its compute price more than once."

    /**
     * The reason for a transaction with a compute budget instruction that Lensly does not read exactly. The network applies such an instruction
     * whatever its accounts or extra bytes, so the fee shown could be less than the fee charged.
     */
    const val UNREAD_COMPUTE_BUDGET = "The transaction has a compute budget instruction that Lensly cannot read, so it cannot show the fee."

    /** The reason for a transaction that sends to an account from an address lookup table, which Lensly cannot check offline. */
    const val LOOKUP_RECIPIENT_REFUSAL =
        "This transaction sends to an account from an address lookup table, which Lensly cannot check offline."

    /** The reason for a transaction that lists one account twice. */
    const val DUPLICATE_ACCOUNT = "The transaction lists an account twice."

    /** The reason for a transaction that the account does not sign. */
    const val NOT_A_SIGNER = "This account does not sign this transaction."

    /** The reason for a transaction that calls a program Lensly does not read, when the Unknown contract calls setting refuses it. */
    const val UNKNOWN_PROGRAM_REFUSAL =
        "This transaction calls a program that Lensly does not read, and your Unknown Contract Calls setting refuses it."

    /** The reason for a message whose bytes decode as a transaction. Lensly does not sign a transaction as a message. */
    const val TRANSACTION_AS_MESSAGE = "These bytes are a Solana transaction. Lensly does not sign a transaction as a message."

    /** The reason for an off-chain message that does not name the requesting account as a signer. */
    const val SIGNER_NOT_NAMED = "This message does not name this account as a signer."

    /**
     * The reason for an off-chain message that names the requesting account, but not as its first signer, or names it again later. The
     * review shows this account as the signer and the rest of the list as other signers, so it could not show that position.
     */
    const val SIGNER_NOT_FIRST = "This message must name this account as its first signer, and only once."

    /** The reason for an origin with a character Lensly cannot show. The review shows the origin as the wallet's claim, so it must read. */
    const val UNREADABLE_ORIGIN = "The request names an origin with a character Lensly cannot show."

    private const val PURPOSE = 44
    private const val SOLANA_COIN_TYPE = 501

    /** The account number N of a Solana derivation path, m/44'/501'/N', or null for any other path. */
    fun accountIndexOf(path: List<PathStep>): Int? {
        if (path.size != 3) return null
        val (purpose, coin, account) = path
        if (purpose != PathStep(PURPOSE, true) || coin != PathStep(SOLANA_COIN_TYPE, true) || !account.hardened) return null
        return account.index
    }

    /**
     * Checks [request] against [accountKeys], the public keys of the wallet's Solana accounts. Account N is the key at position N. A
     * request is refused when its path is not m/44'/501'/N', when the wallet has no account N, when it names a signer address other than
     * account N's key, or when a transaction cannot be read, lists an account twice, or does not take account N as a signer. A
     * transaction that sets its compute limit or price more than once is refused, and so is one that sends SOL or tokens to an account
     * from an address lookup table. A transaction that calls a program Lensly does not read is refused when [unknownCalls] is REFUSE, and
     * reviewed under an error-level warning when it is WARN, which is the default. A message is refused unless it is a Solana off-chain
     * message that names account N as its first signer and nowhere else, and bytes that decode as a transaction are refused as a message
     * whatever their format. A request whose origin holds a character Lensly cannot show is refused first.
     */
    fun check(
        request: SolSignRequest,
        accountKeys: List<ByteArray>,
        tokens: SolanaTokenList = SolanaTokenList.EMPTY,
        unknownCalls: UnknownCallPolicy = UnknownCallPolicy.WARN,
        fees: SolanaFees = SolanaFees.DEFAULT,
    ): Result {
        val signData = readSignData(request)
        val instructions = instructionsOf(signData)
        requestOnlyRefusal(request, signData, instructions)?.let { return Result.Refused(it) }
        val index = accountIndexOf(request.derivationPath) ?: return Result.Refused(PATH_REFUSED)
        val signer = accountKeys.getOrNull(index) ?: return Result.Refused(UNKNOWN_ACCOUNT)
        return checkSigner(request, signData, instructions, index, signer, tokens, unknownCalls, fees)
    }

    /**
     * The refusal of [request] by the rules whose inputs are the request, its [signData] and the [instructions] of that sign data, or null when
     * none of them refuses it. These rules read no account key, so [SolanaSigner.decode] runs them before any key is opened, and [check],
     * [checkSigner] and [SolanaSigner.sign] run them first (#2250). The rules that read the wallet's keys or the signing key ([UNKNOWN_ACCOUNT],
     * [DIFFERENT_ADDRESS], [NOT_A_SIGNER], [SIGNER_NOT_NAMED], [SIGNER_NOT_FIRST]) and the Unknown Contract Calls setting are not here.
     */
    fun requestOnlyRefusal(request: SolSignRequest, signData: SignData, instructions: List<SolanaInstruction>): String? {
        if (request.origin?.let(::isSingleLinePrintable) == false) return UNREADABLE_ORIGIN
        if (accountIndexOf(request.derivationPath) == null) return PATH_REFUSED
        return when (signData) {
            is SignData.Transaction -> transactionRefusal(signData.message, instructions)
            is SignData.Message -> messageRefusal(signData)
        }
    }

    /** The request-only refusal of a transaction: one that cannot be read, lists an account twice, or breaks a compute budget or lookup rule. */
    private fun transactionRefusal(decoded: SolanaMessage.Result, instructions: List<SolanaInstruction>): String? {
        val message = when (decoded) {
            is SolanaMessage.Result.Ok -> decoded.message
            is SolanaMessage.Result.Rejected -> return SolanaRefusals.shown(decoded.reason)
        }
        val keys = message.accountKeys
        if (keys.map { it.toList() }.toSet().size != keys.size) return DUPLICATE_ACCOUNT
        if (instructions.count { it is SolanaInstruction.SetComputeUnitLimit } > 1 ||
            instructions.count { it is SolanaInstruction.SetComputeUnitPrice } > 1
        ) {
            return DUPLICATE_COMPUTE_BUDGET
        }
        if (instructions.any { it is SolanaInstruction.Raw && it.programId.isStatic(COMPUTE_BUDGET_PROGRAM) }) return UNREAD_COMPUTE_BUDGET
        if (instructions.any { instruction -> valueRecipients(instruction).any { it is SolanaMessageAccount.Lookup } }) {
            return LOOKUP_RECIPIENT_REFUSAL
        }
        return null
    }

    /** The request-only refusal of a message to sign: bytes that decode as a transaction, or bytes that are not a Solana off-chain message. */
    private fun messageRefusal(signData: SignData.Message): String? {
        if (signData.asTransaction) return TRANSACTION_AS_MESSAGE
        val rejected = signData.offchain as? SolanaOffchainMessage.Result.Rejected ?: return null
        return SolanaRefusals.shown(rejected.reason)
    }

    /**
     * The sign data of a request, read before any key is opened: a transaction message, or an off-chain message and whether the bytes also read as a
     * transaction. A read that fails is kept in the value, and the check that applies the rules gives its refusal.
     */
    sealed interface SignData {
        class Transaction(val message: SolanaMessage.Result) : SignData

        class Message(val asTransaction: Boolean, val offchain: SolanaOffchainMessage.Result) : SignData
    }

    /** The sign data of [request], read as [checkSigner] checks it. Nothing is refused here. */
    fun readSignData(request: SolSignRequest): SignData = when (request.signType) {
        SolSignType.TRANSACTION -> SignData.Transaction(SolanaMessage.decode(request.signData))
        SolSignType.MESSAGE -> SignData.Message(
            asTransaction = SolanaMessage.decode(request.signData) is SolanaMessage.Result.Ok,
            offchain = SolanaOffchainMessage.parse(request.signData),
        )
    }

    /**
     * The instructions of the transaction that [signData] holds, decoded as the review reads them. A message, or a request whose bytes do not
     * read as a transaction, has none. Nothing is refused here: [SolanaSigner.decode] calls this before any key is opened.
     */
    fun instructionsOf(signData: SignData): List<SolanaInstruction> = when (signData) {
        is SignData.Transaction -> (signData.message as? SolanaMessage.Result.Ok)?.message?.decodeInstructions().orEmpty()
        is SignData.Message -> emptyList()
    }

    /**
     * Checks [request] against account [index], whose public key is [signer]. [check] calls it with the key of the wallet's stored account. It
     * reads the instructions of [signData] itself, as [instructionsOf] does. [unknownCalls] has no default: every caller names the Unknown Contract
     * Calls setting in force, so an omitted setting does not compile and cannot review an unknown program under Warn (#3622).
     */
    fun checkSigner(
        request: SolSignRequest,
        signData: SignData,
        index: Int,
        signer: ByteArray,
        tokens: SolanaTokenList = SolanaTokenList.EMPTY,
        unknownCalls: UnknownCallPolicy,
        fees: SolanaFees = SolanaFees.DEFAULT,
    ): Result = checkSigner(request, signData, instructionsOf(signData), index, signer, tokens, unknownCalls, fees)

    /**
     * Checks [request] against account [index], whose public key is [signer], with the [instructions] of [signData] that [instructionsOf] decoded
     * before any key was opened. The signer calls it at sign time with the key the key access derived, so a key that is not the account the request
     * names signs nothing, under the same rules that the review applied. It decodes no request byte. [unknownCalls] has no default, as in the
     * other overload (#3622).
     */
    fun checkSigner(
        request: SolSignRequest,
        signData: SignData,
        instructions: List<SolanaInstruction>,
        index: Int,
        signer: ByteArray,
        tokens: SolanaTokenList = SolanaTokenList.EMPTY,
        unknownCalls: UnknownCallPolicy,
        fees: SolanaFees = SolanaFees.DEFAULT,
    ): Result {
        requestOnlyRefusal(request, signData, instructions)?.let { return Result.Refused(it) }
        val named = request.address
        if (named != null && !named.contentEquals(signer)) return Result.Refused(DIFFERENT_ADDRESS)
        return when (signData) {
            is SignData.Transaction -> transaction(
                signData.message, instructions, index, signer, tokens, unknownCalls, request.cluster, request.origin, fees,
            )
            is SignData.Message -> messageToSign(signData, index, signer, tokens, request.cluster, request.origin, fees)
        }
    }

    private fun transaction(
        decoded: SolanaMessage.Result,
        instructions: List<SolanaInstruction>,
        index: Int,
        signer: ByteArray,
        tokens: SolanaTokenList,
        unknownCalls: UnknownCallPolicy,
        cluster: SolCluster?,
        origin: String?,
        fees: SolanaFees,
    ): Result {
        val message = when (decoded) {
            is SolanaMessage.Result.Ok -> decoded.message
            is SolanaMessage.Result.Rejected -> return Result.Refused(SolanaRefusals.shown(decoded.reason))
        }
        // The request-only rules (requestOnlyRefusal) have already run.
        if (message.accountKeys.take(message.header.numRequiredSignatures).none { it.contentEquals(signer) }) return Result.Refused(NOT_A_SIGNER)
        if (unknownCalls == UnknownCallPolicy.REFUSE && instructions.any { it is SolanaInstruction.Raw }) {
            return Result.Refused(UNKNOWN_PROGRAM_REFUSAL)
        }
        val lookups = message.instructions
            .flatMap { listOf(it.programIdIndex) + it.accountIndices }
            .map { message.account(it) }
            .filterIsInstance<SolanaMessageAccount.Lookup>()
            .distinct()
        return Result.Ok(
            SolanaRequestReview(
                signType = SolSignType.TRANSACTION,
                accountIndex = index,
                signer = signer,
                message = message,
                instructions = instructions,
                lookups = lookups,
                offchainMessage = null,
                tokens = tokens,
                cluster = cluster,
                origin = origin,
                fees = fees,
            ),
        )
    }

    /** The accounts an instruction moves value or control to: the SOL recipient, the token destination and authority, a delegate, a new authority. */
    private fun valueRecipients(instruction: SolanaInstruction): List<SolanaMessageAccount> = when (instruction) {
        is SolanaInstruction.SystemTransfer -> listOf(instruction.to)
        is SolanaInstruction.TokenTransfer -> listOf(instruction.destination, instruction.authority)
        is SolanaInstruction.TokenTransferChecked -> listOf(instruction.destination, instruction.authority)
        is SolanaInstruction.TokenApprove -> if (instruction.amount == 0uL) emptyList() else listOf(instruction.delegate)
        is SolanaInstruction.TokenSetAuthority -> listOfNotNull(instruction.newAuthority)
        is SolanaInstruction.TokenCloseAccount -> listOf(instruction.destination)
        is SolanaInstruction.WithdrawNonce -> listOf(instruction.to)
        else -> emptyList()
    }

    /**
     * A message is signed only in the off-chain format, and only for an account it names as its first signer and nowhere else; the island
     * decides that (islands/src/solana_offchain.rs). Bytes that decode as a transaction are refused whatever their format, so a signature
     * Lensly makes over a message is never a transaction signature.
     */
    private fun messageToSign(
        signData: SignData.Message,
        index: Int,
        signer: ByteArray,
        tokens: SolanaTokenList,
        cluster: SolCluster?,
        origin: String?,
        fees: SolanaFees,
    ): Result {
        // The request-only rules (requestOnlyRefusal) have already run, a transaction sent as a message included.
        val offchain = when (val parsed = signData.offchain) {
            is SolanaOffchainMessage.Result.Ok -> parsed.message
            is SolanaOffchainMessage.Result.Rejected -> return Result.Refused(SolanaRefusals.shown(parsed.reason))
        }
        val reasons = Islands.solanaOffchainSigners(signer, offchain.signers.fold(ByteArray(0), ByteArray::plus))
        if (reasons and Islands.OFFCHAIN_NOT_NAMED != 0) return Result.Refused(SIGNER_NOT_NAMED)
        if (reasons != Islands.ACCEPT) return Result.Refused(SIGNER_NOT_FIRST)
        return Result.Ok(
            SolanaRequestReview(
                signType = SolSignType.MESSAGE,
                accountIndex = index,
                signer = signer,
                message = null,
                instructions = emptyList(),
                lookups = emptyList(),
                offchainMessage = offchain,
                tokens = tokens,
                cluster = cluster,
                origin = origin,
                fees = fees,
            ),
        )
    }
}
