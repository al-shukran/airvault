package app.airvault.chains.evm.signer

import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import app.airvault.chains.evm.CALLDATA_HASH_LABEL
import app.airvault.chains.evm.calldataHash
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.OUTSIDE_BASIC_LATIN_NOTE
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SectionStyle
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.Warning
import app.airvault.core.model.boolText
import app.airvault.core.model.checked
import app.airvault.core.model.isPrintableText
import app.airvault.core.model.isSingleLinePrintable
import app.airvault.core.model.outsideBasicLatin
import app.airvault.core.model.printableEscaped
import app.lensly.core.parse.CANNOT_BE_READ
import app.lensly.core.parse.ParserLimits
import app.lensly.core.registry.AbiRows
import app.lensly.core.registry.Amounts
import app.lensly.core.registry.CallSteps
import app.lensly.core.registry.ShownSteps
import app.lensly.core.registry.DenylistEntry
import app.lensly.core.registry.DenylistSeverity
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.HyperliquidNetwork
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.OffChainDomain
import app.lensly.core.registry.ProxyBinding
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.Registry
import app.lensly.core.registry.SwapRouterSteps
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.registry.UniversalRouterSteps
import app.lensly.core.registry.WhitelistEntry
import app.lensly.core.registry.batchName
import app.lensly.core.registry.isHypeSystemAddress
import app.lensly.core.registry.isHyperEvm
import app.lensly.core.registry.isSystemAddress
import app.lensly.core.registry.hyperCoreSystemAddressOf
import app.lensly.core.registry.offChainDomainOf
import app.lensly.core.registry.offChainLabelOf
import app.lensly.core.registry.sameTypeName
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric

/** The outcome of [EvmReviewBuilder.review]: the review the owner reads, or the reason the request is refused. */
sealed interface EvmReviewResult {
    class Ok(val review: Review) : EvmReviewResult

    /**
     * [rows] are set when the refusal is for a contract call Lensly cannot decode: the whole call as review rows, so the refusal can show its
     * raw data. Each calldata word is a row indented under the "Calldata" heading.
     */
    class Refused(val reason: String, val rows: List<ReviewRow> = emptyList()) : EvmReviewResult
}

/**
 * Builds the review of an EVM request (spec 3.2) in the core model. It is the review the app's sign pipeline shows today: the same rows, the
 * same warnings and the same refusals. Each DANGER warning names the check the owner ticks before signing ([Warning.acknowledge]). A BLOCK
 * denylist match refuses the request, as it does today. Nothing here signs or reads a key.
 *
 * [sender] is the address of the account that signs. [decodeCall] reads the arguments of a whitelisted call. The app passes the Parser
 * Sandbox's decoder, so that calldata is read in the sandbox, and the signed whitelist then decides the rest.
 */
class EvmReviewBuilder(
    private val registry: Registry,
    private val decodeCall: (ByteArray, List<WhitelistParam>) -> CallDecode,
    private val proxyPolicy: ProxyPolicy = ProxyPolicy.DEFAULT,
    private val unknownCalls: UnknownCallPolicy = UnknownCallPolicy.REFUSE,
) {
    /**
     * The review of [parsed] for the account at [sender], or the refusal that says why it cannot be shown. [derivationPath] is the path
     * of the key that signs, which the header shows under the sender when given.
     */
    fun review(parsed: ParsedRequest, sender: String, derivationPath: String? = null): EvmReviewResult = try {
        val request = parsed.request
        // The size and origin checks come first, in the order the sign pipeline runs them, so a request is refused for the same reason.
        if (request.signData.size > EthSignRequest.MAX_SIGN_DATA_BYTES) throw Refusal(SIGN_DATA_TOO_LARGE)
        val origin = request.origin
        if (origin != null && !isSingleLinePrintable(origin)) throw Refusal(UNREADABLE_ORIGIN)
        // Typed data is reviewed on the chain its domain names (see reviewChainId). A request that names no chain is refused.
        val chainId = reviewChainId(parsed) ?: throw Refusal(noChainRefusal(parsed))
        EvmReviewResult.Ok(Build(parsed, sender, derivationPath, chainId).build().checked())
    } catch (refusal: Refusal) {
        EvmReviewResult.Refused(refusal.reason, refusal.rows)
    }

    /** One review as it is built. Its rows, warnings and coverage collect here until [build] returns the review. */
    private inner class Build(
        private val parsed: ParsedRequest,
        private val sender: String,
        private val derivationPath: String?,
        private val chainId: Long,
    ) {
        private val request = parsed.request
        private val network: NetworkEntry? = registry.network(chainId)
        private val networkName = network?.name ?: "Unknown network (chain id $chainId)"
        // A message that the request names no chain for is read on Ethereum mainnet, but it is bound to no network, so the header
        // names none. Typed data is bound to the chain its domain names, so only a domain that names no chain makes the header name none.
        private val bindsNoChain = when (request.dataType) {
            DataType.PERSONAL_MESSAGE -> request.chainId == null
            DataType.TYPED_DATA -> (parsed.typed as? TypedDataParser.Result.Ok)?.data?.domainChainId == null
            else -> false
        }
        // Typed data whose signed domain names no chain. Its header shows Any Chain (bindsNoChain), and its chain ID exclusion says so.
        private val domainNamesNoChain = request.dataType == DataType.TYPED_DATA &&
            (parsed.typed as? TypedDataParser.Result.Ok)?.data?.let { it.domainChainId == null } == true
        // A Hyperliquid action runs on the network its own message names. Its domain chain only carries the signature, so it sets neither the header's name nor its badge.
        private val hyperliquidNetwork = (parsed.typed as? TypedDataParser.Result.Ok)?.data
            ?.let { offChainLabelOf(it.domain, it.primaryType)?.hyperliquidNetwork(it.message) }
        private val headerNetwork = if (bindsNoChain) {
            NetworkLabel(name = ANY_CHAIN_NAME, testnet = false, detail = null)
        } else {
            NetworkLabel(
                name = hyperliquidNetwork?.label ?: networkName,
                testnet = hyperliquidNetwork?.let { it == HyperliquidNetwork.TESTNET } ?: (network?.testnet == true),
                detail = network?.let { "Chain ID $chainId" },
            )
        }
        // The chain ID exclusion says what the header shows, so it is chosen from the facts that choose the header, in the same order:
        // Any Chain first, then a Hyperliquid network that the message names, then the network of the chain ID.
        private val chainIdReason = when {
            bindsNoChain -> if (domainNamesNoChain) CHAINLESS_DOMAIN_CHAIN_ID_REASON else NO_CHAIN_READ_REASON
            hyperliquidNetwork != null -> HYPERLIQUID_CHAIN_ID_REASON
            else -> HEADER_CHAIN_ID_REASON
        }
        private val chain = ChainId("eip155:$chainId")
        private val header = ArrayList<ReviewRow>()
        private val sections = ArrayList<ReviewSection>()
        private val facts = ArrayList<ReviewRow>()
        private val warnings = ArrayList<Warning>()

        // The warnings made for parts Lensly cannot read (Bulker actions, router commands, SwapRouter calls), by identity (#2659).
        private val unreadParts: MutableSet<Warning> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

        /**
         * The decoded set (FS-656-P1): the paths of the signed values ([EvmTxField.paths], [EvmMessageField.path] or [typedPaths]), and the origin
         * and the chain ID the request names beside them. No row adds to it, so a signed value that no row shows and no exclusion names blocks
         * the review.
         */
        private val decoded = HashSet<FieldPath>()
        private val excluded = HashMap<FieldPath, String>()

        init {
            header += ReviewRow(FROM_LABEL, DisplayValue.Address(chain, sender), null)
            derivationPath?.let { path ->
                header += ReviewRow("Derivation Path", DisplayValue.Text(path), null)
                if (BIP44_ADDRESS_PATH.matches(path)) warnings += Warning(Danger.CAUTION, CODE_BIP44_ADDRESS, BIP44_ADDRESS_WARNING)
            }
        }

        fun build(): Review = when (request.dataType) {
            DataType.PERSONAL_MESSAGE -> message()
            DataType.TYPED_DATA -> typed()
            else -> transaction()
        }

        private fun message(): Review {
            val message = EvmMessageField.Message(request.signData)
            decoded += message.path
            val bytes = messageBytesOf(message)
            header += ReviewRow("Type", DisplayValue.Text(PERSONAL_MESSAGE_TYPE), null)
            // A 32-byte message may be a hash that happens to read as text, so its bytes are always shown, next to the text.
            val hashRows = if (bytes.size == WORD_BYTES && printableMessage(bytes) != null) {
                listOf(ReviewRow("Message Bytes", DisplayValue.Bytes(bytes), message.path))
            } else {
                emptyList()
            }
            val value = messageValue(bytes)
            val label = if (value is DisplayValue.Message) "Message (Text)" else "Message (Hex)"
            // A message shown as text that holds a character outside basic Latin can look the same as other text, so its row says so.
            val notes = if (value is DisplayValue.Message && outsideBasicLatin(value.text)) listOf(OUTSIDE_BASIC_LATIN_NOTE) else emptyList()
            sections += ReviewSection(
                "Message",
                listOf(ReviewRow(label, value, message.path, notes = notes)) + hashRows +
                    ReviewRow("Size", DisplayValue.Text(sizeText(bytes)), message.path),
            )
            printableMessage(bytes)?.let(::lighterReview)?.let { lighter ->
                sections.add(0, lighter.section)
                warnings += lighter.warnings
            }
            warnings += Warning(Danger.CAUTION, CODE_MESSAGE, PERSONAL_MESSAGE_WARNING)
            // A contract such as a Safe takes the signature of a 32-byte hash as the approval of a transaction this review cannot show. A hash
            // can be ground until every byte is a printable character, so any 32-byte message gets the warning, whether or not it reads as text.
            if (bytes.size == WORD_BYTES) {
                warnings += Warning(Danger.DANGER, CODE_MESSAGE_HASH, MESSAGE_HASH_WARNING, FieldPath("evm.message"), ACK_MESSAGE_HASH)
            }
            // An EIP-191 signature commits to no chain, so it is valid on every one, whichever chain the request names or none.
            val chainWarning = if (request.chainId == null) PERSONAL_MESSAGE_NO_CHAIN_WARNING else PERSONAL_MESSAGE_CHAIN_WARNING
            warnings += Warning(Danger.CAUTION, CODE_MESSAGE_CHAIN, chainWarning)
            return assemble(SIGN_MESSAGE_FUNCTION, listOf(SummaryPart.Text("Signs a message with this account.")), heading = "Request")
        }

        private fun typed(): Review {
            val typed = when (val result = parsed.typed) {
                is TypedDataParser.Result.Ok -> result
                is TypedDataParser.Result.Rejected -> throw Refusal(EvmRefusals.shown(result.reason))
                null -> throw Refusal(CANNOT_BE_READ)
            }
            val typedData = typed.data
            // A domain may name another chain than the request's, or none. The signature is then shown under the chain it names, and it is never
            // refused for that. Only a denylist match refuses.
            val domainChain = typedData.domainChainId
            val offChain = offChainLabelOf(typedData.domain, typedData.primaryType)
            val verifyingContract = (typedData.domain.fields["verifyingContract"] as? TypedValue.BytesValue)
                ?.let { checksum(it.bytes.toHex()) }
            // Typed data that names no chain is valid on every chain, so it is matched against the entries of all of them.
            val denyChains = if (domainChain == null) listOf<Long?>(null) else listOfNotNull(request.chainId, domainChain.longValueExact()).distinct()
            val denied = denyChains.flatMap { registry.typedDenylistMatches(it, verifyingContract, typedData.primaryType, typedData.parties(offChainDomainOf(typedData.domain))) }
            denied.firstOrNull { it.severity == DenylistSeverity.BLOCK }?.let { throw Refusal(it.reason) }
            denied.forEach { warnings += denylistWarning(it, field = null) }
            header += ReviewRow("Type", DisplayValue.Text(TYPED_DATA_TYPE), null)
            header += ReviewRow(DOMAIN_HASH_LABEL, DisplayValue.Text(hashText(typedData.domainSeparator()), mono = true), null)
            header += ReviewRow(MESSAGE_HASH_LABEL, DisplayValue.Text(hashText(typedData.messageHash()), mono = true), null)
            chainRow(domainChain, request.chainId)?.let { header += it }
            chainCaution(domainChain, request.chainId)?.let { warnings += it }
            if (offChain != null) {
                header += ReviewRow(offChain.title, DisplayValue.Text(offChainNote(offChain.label)), null)
                warnings += Warning(Danger.CAUTION, CODE_OFF_CHAIN, offChainCautionText(offChain.label), acknowledge = offChainAck(offChain.label))
                offChain.hyperliquidNetwork(typedData.message)?.let { header += hyperliquidNetworkRow(it) }
                if (offChain.hashesAction(typedData.primaryType)) header += ReviewRow(HASHED_ACTION_LABEL, DisplayValue.Text(HASHED_ACTION_NOTE), null)
            }
            actionWarning(typedData.primaryType, typedData.message, offChain)?.let { warnings += it }
            otherTypeWarning(offChainDomainOf(typedData.domain), typedData.primaryType)?.let { warnings += it }
            val domainNetworkName = domainChain?.let { networkNameOf(it) } ?: networkName
            val part = typedPart(
                typedData, registry, chainId, chain, networkName,
                domainNetworkName = domainNetworkName,
                stringAddressMembers = offChain?.stringAddressMembers.orEmpty(),
            )
            decoded += typedPaths(typedData)
            warnings += part.warnings
            if (part.unknownToken) warnings += registryWarning(TOKEN_UNREGISTERED, field = null)
            sections += ReviewSection("Domain", part.domain)
            if (part.summary.isNotEmpty()) sections += ReviewSection("Summary", part.summary)
            sections += ReviewSection("Message", part.fields)
            // The members the message adds beside its typed fields. The signature does not cover them, so each name is labelled as unsigned.
            if (typed.unsigned.isNotEmpty()) {
                sections += ReviewSection(
                    "Not Signed",
                    typed.unsigned.map { (name, text) ->
                        val shownName = printableOrHex(name)
                        val shownText = printableOrHex(text)
                        // A name or value shown as text, not as hex, with a character outside basic Latin can look like other text:
                        // say so, as on signed rows. The check reads the text itself, so an escaped line or paragraph separator counts.
                        val outside = (shownName == printableEscaped(name) && outsideBasicLatin(name)) ||
                            (shownText == printableEscaped(text) && outsideBasicLatin(text))
                        val basicLatin = if (outside) listOf(OUTSIDE_BASIC_LATIN_NOTE) else emptyList()
                        ReviewRow("Unsigned: $shownName", DisplayValue.Text(shownText), null, notes = listOf(NOT_SIGNED_NOTE) + basicLatin)
                    },
                )
            }
            val summary = listOf(SummaryPart.Text("Signs typed data of type ${typedData.primaryType}."))
            val title = hyperEvmMoveTitle(typedData.primaryType, typedData.message, offChain) ?: typedData.primaryType
            return assemble(title, summary, heading = "Request")
        }

        /**
         * The row that names the chain a typed-data signature is for, or null when the request names that same chain. A domain that names no
         * chain says so, since its signature is then valid on any chain.
         */
        private fun chainRow(domainChain: BigInteger?, requestChain: Long?): ReviewRow? {
            if (domainChain == null) return ReviewRow(ANY_CHAIN_LABEL, DisplayValue.Text(ANY_CHAIN_NOTE), null)
            if (domainChain == requestChain?.let { BigInteger.valueOf(it) }) return null
            return ReviewRow(
                "Signature for Chain $domainChain (${networkNameOf(domainChain)})",
                DisplayValue.Text("The domain names chain ID $domainChain, and the request names ${requestedChain(requestChain)}."),
                null,
            )
        }

        /**
         * The CAUTION of a typed-data signature for a chain other than the request's, or for no chain: it is valid on the chain the domain names,
         * and the owner must check that chain before signing. Null when the request names the same chain as the domain.
         */
        private fun chainCaution(domainChain: BigInteger?, requestChain: Long?): Warning? {
            if (domainChain != null && domainChain == requestChain?.let { BigInteger.valueOf(it) }) return null
            val text = if (domainChain == null) {
                ANY_CHAIN_NOTE
            } else {
                "The signature is valid on chain ID $domainChain (${networkNameOf(domainChain)}), and the request names " +
                    "${requestedChain(requestChain)}. Check that chain before you sign."
            }
            return Warning(Danger.CAUTION, CODE_TYPED_CHAIN, text, acknowledge = ACK_TYPED_CHAIN)
        }

        private fun networkNameOf(chain: BigInteger): String = registry.network(chain.toLong())?.name ?: UNKNOWN_NETWORK

        private fun requestedChain(requestChain: Long?): String = requestChain?.let { "chain ID $it" } ?: "no chain ID"

        private fun transaction(): Review {
            val fields = when (val result = parsed.tx) {
                is UnsignedTx.Result.Ok -> result.tx.signedFields()
                is UnsignedTx.Result.Rejected -> throw Refusal(EvmRefusals.shown(result.reason))
                null -> throw Refusal(CANNOT_BE_READ)
            }
            // The review shows the transaction that the signature covers: EvmSigned builds it from the fields of the decoded one. Those fields
            // must rebuild the bytes that get signed. Otherwise it shows another transaction.
            val tx = EvmSigned(fields).tx
            if (tx.encode()?.contentEquals(request.signData) != true) throw Refusal(CANNOT_BE_READ)
            if (tx.chainId != BigInteger.valueOf(chainId)) {
                throw Refusal(CHAIN_MISMATCH)
            }
            if (tx.nonce.bitLength() >= Long.SIZE_BITS) throw Refusal(NONCE_TOO_LARGE)
            val to = tx.to ?: throw Refusal(CONTRACT_CREATION)
            val calldata = Numeric.hexStringToByteArray(tx.data)
            // A batch is read only on a contract known to run it. On any other contract the same calldata is an unknown call.
            val multicall = parsed.multicall?.takeIf { isBatchContract(to, calldata) }
            val call = parsed.call
            // A token's system address takes no native coin, with or without call data: HyperCore may not credit it, and it may be lost.
            // Only HYPE's own address moves HYPE.
            if (tx.value.signum() > 0 && isHyperEvm(chainId) && isSystemAddress(to) && !isHypeSystemAddress(to)) {
                warnings += Warning(Danger.DANGER, CODE_SYSTEM_DESTINATION, NATIVE_SYSTEM_DESTINATION_TEXT, FieldPath("evm.to"), ACK_SYSTEM_DESTINATION)
            }
            val (title, summary, read) = when {
                calldata.isEmpty() -> nativeTransaction(tx, to)
                multicall != null -> multicallTransaction(tx, to, calldata, multicall)
                call == null -> Permit2Revoke.of(to, tx.value, calldata)?.let { permit2RevokeTransaction(tx, to, it) } ?: gapTransaction(tx, to, calldata)
                else -> callTransaction(tx, to, calldata, call)
            }
            fields.forEach { decoded += it.paths(read) }
            // A cancel (#2807) has one exact shape: no calldata, no value, and the account that signs it as its recipient. Lensly cannot see the
            // chain, so the sentence says only what any transaction with this nonce does to another one, never that a send is pending.
            val cancel = calldata.isEmpty() && tx.value.signum() == 0 && sameAddress(to, sender)
            if (cancel) warnings += Warning(Danger.CAUTION, CODE_CANCEL, cancelWarning(tx.nonce, nativeAmount(BigInteger.ZERO)))
            // The denylist is checked after the call, as the sign pipeline checks it: a BLOCK match refuses, and a WARN match needs the owner's check.
            val denied = registry.denylistMatches(chainId, to, calldata)
            // The refusal keeps the call's rows built so far, so a call Lensly cannot decode still shows its raw data.
            denied.firstOrNull { it.severity == DenylistSeverity.BLOCK }?.let { throw Refusal(it.reason, sections.flatMap { s -> s.rows }) }
            denied.forEach { warnings += denylistWarning(it, FieldPath("evm.to")) }
            header += ReviewRow("Transaction Type", DisplayValue.Text(txTypeText(tx.type)), FieldPath("evm.type"))
            header += ReviewRow("Nonce", DisplayValue.Number(tx.nonce), FieldPath("evm.nonce"))
            // A cancel's facts open with the nonce it uses, as the approved frame lensly-eth draws it; the Nonce row above stays.
            if (cancel) facts += ReviewRow("Nonce", DisplayValue.Number(tx.nonce), FieldPath("evm.nonce"))
            facts += feeRows(tx)
            feeNote(tx)?.let { facts += ReviewRow("Fee Note", DisplayValue.Text(it), null) }
            if (tx.accessList.isNotEmpty()) {
                sections += accessListSection(tx.accessList)
            } else {
                excluded[FieldPath("evm.accessList")] = "the transaction has no access list"
            }
            return assemble(if (cancel) CANCEL_TITLE else title, summary, heading = "Transaction")
        }

        /** A native transfer: its value in the network's coin, to [to]. A native transfer shows its value even at zero. */
        private fun nativeTransaction(tx: UnsignedTx, to: String): Triple<String, List<SummaryPart>, CalldataRead> {
            excluded[FieldPath("evm.data.calldata")] = "a native transfer carries no calldata"
            if (registry.isListed(chainId, to)) warnListedContract()
            targetRow("To", to)
            valueRow(tx.value, always = true)
            val title = if (isHyperEvm(chainId) && isHypeSystemAddress(to)) MOVE_TO_HYPERCORE else "Native Transfer"
            val summary = listOf(sendOf(tx.value, network?.nativeDecimals, network?.nativeSymbol, sender, to))
            return Triple(title, summary, CalldataRead.Empty)
        }

        /** A decoded contract call on [to]. A token call sends no native currency, so the request is refused when it does. */
        private fun callTransaction(
            tx: UnsignedTx,
            to: String,
            calldata: ByteArray,
            call: ContractCall,
        ): Triple<String, List<SummaryPart>, CalldataRead> {
            // The labels are shown only when the decoded call is exactly the calldata that gets signed.
            val checked = CheckedCall.of(call, calldata) ?: throw Refusal(CANNOT_BE_READ)
            if (tx.value.signum() != 0) throw Refusal(TOKEN_CALL_VALUE)
            targetRow("Contract", to)
            functionRow(call.signature)
            valueRow(tx.value, always = false)
            // A contract outside the registry is an unknown token. Its decimals are not known, so its amounts stay raw.
            val token = registry.token(chainId, to)
            val part = callPart(checked, to, token)
            sections += ReviewSection("Arguments", rowsOf(part.params, "evm.data", 0) + noteRows(part.note))
            part.warnings.forEach { warnings += it.toWarning("evm.data") }
            if (part.unregistered) warnings += registryWarning(TOKEN_UNREGISTERED, FieldPath("evm.to"))
            // The bridge title needs the token's own system address. Any other transfer to a system address keeps its plain title and is warned.
            val moves = movesToHyperCore(call, to, FieldPath("evm.data"))
            return Triple(if (moves) MOVE_TO_HYPERCORE else part.function, part.sentence, CalldataRead.Call(checked))
        }

        /**
         * True when [call] on [contract] sends the token to its own system address on HyperEVM, which moves it to HyperCore. A transfer or
         * transferFrom to any other system address is warned at [field], whether it stands alone or sits in a batch.
         */
        private fun movesToHyperCore(call: ContractCall, contract: String, field: FieldPath): Boolean {
            val recipient = when (call) {
                is ContractCall.Transfer -> call.to
                is ContractCall.TransferFrom -> call.to
                else -> return false
            }.lowercase()
            if (!isHyperEvm(chainId) || !isSystemAddress(recipient)) return false
            val own = hyperCoreSystemAddressOf(chainId, contract)
            if (recipient == own) return true
            // A token Lensly does not list has no known index, so Lensly cannot say which system address, if any, is its own.
            val text = if (own == null) UNLISTED_SYSTEM_DESTINATION_TEXT else SYSTEM_DESTINATION_TEXT
            warnings += Warning(Danger.DANGER, CODE_SYSTEM_DESTINATION, text, field, ACK_SYSTEM_DESTINATION)
            return false
        }

        /**
         * Permit2's revoke (#3407): Permit2's approve of [revoke]'s token and spender with amount 0 and expiration 0, sending no native currency.
         * It is shown as an ERC-20 approve is, by its arguments, and it earns no warning: under outside fact O6 of FS-656 it only removes an
         * allowance. Only a transaction makes it: inside a batch the same call is an unknown call ([checkCalls]), as Permit2 sees the batch as its caller.
         */
        private fun permit2RevokeTransaction(tx: UnsignedTx, to: String, revoke: Permit2Revoke): Triple<String, List<SummaryPart>, CalldataRead> {
            targetRow("Contract", to)
            functionRow(Permit2Revoke.SIGNATURE)
            valueRow(tx.value, always = false)
            val params = listOf(
                addressParam("token", revoke.token),
                addressParam("spender", revoke.spender),
                ParamRow("amount", text(amountText(BigInteger.ZERO, registry.token(chainId, revoke.token))), "amount"),
                ParamRow("expiration", DisplayValue.Number(BigInteger.ZERO), "expiration"),
            )
            sections += ReviewSection("Arguments", rowsOf(params, "evm.data", 0))
            val sentence = listOf(plain("Sets the Permit2 allowance of "), party(revoke.spender), plain(" for "), party(revoke.token), plain(" to 0."))
            return Triple(PERMIT2_REVOKE_TITLE, sentence, CalldataRead.Permit2(revoke))
        }

        /**
         * A call Lensly cannot decode. The signed whitelist decides it: an approved call is reviewed with its approved meaning and its
         * arguments, and an unapproved one is refused, or reviewed under the Warn policy with its raw data.
         */
        private fun gapTransaction(tx: UnsignedTx, to: String, calldata: ByteArray): Triple<String, List<SummaryPart>, CalldataRead> {
            targetRow("Contract", to)
            return when (val gap = whitelisted(to, calldata, tx.value)) {
                is Gap.Approved -> {
                    functionRow(gap.signature)
                    valueRow(tx.value, always = false)
                    sections += ReviewSection("Arguments", rowsOf(approvedDetails(gap, calldata), "evm.data", 0))
                    gap.steps.lines.takeIf { it.isNotEmpty() }?.let { lines ->
                        sections += ReviewSection("Steps", lines.map { ReviewRow(it, null, null) }, SectionStyle.Steps)
                    }
                    warnings += approvedWarnings(gap, FieldPath("evm.data.function"))
                    val summary = listOf(
                        SummaryPart.Text("Calls ${gap.function} on "),
                        SummaryPart.Counterparty(to),
                        SummaryPart.Text(", which the signed list approves."),
                    )
                    Triple(gap.function, summary, gap.read)
                }
                is Gap.Unknown -> {
                    valueRow(tx.value, always = false)
                    sections += ReviewSection("Arguments", rowsOf(unknownParams(calldata, gap.selector), "evm.data", 0))
                    warnings += Warning(
                        Danger.DANGER,
                        CODE_UNKNOWN_CALL,
                        UNKNOWN_CALL_WARNING,
                        FieldPath("evm.data.selector"),
                        ACK_UNKNOWN_CALL,
                    )
                    val summary = listOf(SummaryPart.Text("Calls an unknown function on "), SummaryPart.Counterparty(to), SummaryPart.Text("."))
                    Triple("0x${gap.selector}", summary, gap.read)
                }
            }
        }

        /** A multicall. Its calldata must be exactly what its calls encode to, and each call is decided where it sits. */
        private fun multicallTransaction(
            tx: UnsignedTx,
            to: String,
            calldata: ByteArray,
            multicall: Multicall,
        ): Triple<String, List<SummaryPart>, CalldataRead> {
            val batch = CheckedBatch.of(multicall, calldata) ?: throw Refusal(CANNOT_BE_READ)
            val shape = batch.shape
            if (multicall.deepestLevel() > ParserLimits.MAX_NESTED_DEPTH) throw Refusal(TOO_DEEP_REFUSAL)
            if (multicall.callCount() > ParserLimits.MAX_NESTED_CALLS) throw Refusal(TOO_MANY_CALLS_REFUSAL)
            targetRow("Contract", to)
            functionRow(shape.signature)
            header += rowsOf(batchListedRows(to, calldata, tx.value, FieldPath("evm.data.function")), "evm.data", 0)
            multicall.deadline?.let { header += ReviewRow(DEADLINE_LABEL, DisplayValue.Number(it), FieldPath("evm.data.deadline")) }
            valueRow(tx.value, always = false)
            val rows = ArrayList<ReviewRow>()
            val funded = FundedBatch.of(batch, tx.value) ?: throw Refusal(VALUE_MISMATCH_REFUSAL)
            val read = checkCalls(to, funded, caller = sender, level = 1, parent = "evm.data", rows = rows)
            if (rows.isNotEmpty()) sections += ReviewSection("Calls", rows)
            val summary = listOf(SummaryPart.Text("Runs ${multicall.callCount()} calls in one transaction."))
            return Triple(shape.function, summary, read)
        }

        /**
         * Decides each call of the batch of [funded] and lists it in [rows] at [level]. A nested batch is checked against its own calldata and
         * the value it receives (a [FundedBatch]), and its calls one level down. The value of [funded] is what the call that holds the batch
         * sends. Each call is described with the
         * value it really receives: its own value in `aggregate3Value`, zero in the other Multicall3 shapes, and [value] in Uniswap's
         * `multicall`, which delegates. A `multicall` on a contract not known to delegate is refused when it sends value, because the split is
         * unknown. [caller] is the address that calls [to]. A Multicall3 call is made by Multicall3, so its contract sees
         * Multicall3 as its message sender. A `multicall` keeps its [caller] only on a contract known to delegate (Uniswap's SwapRouter02);
         * on any other contract its calls are ordinary calls made by [to]. A call that fails any check refuses the whole request. It returns
         * how each call was read, which names the signed values of the batch.
         */
        private fun checkCalls(
            to: String,
            funded: FundedBatch,
            caller: String,
            level: Int,
            parent: String,
            rows: MutableList<ReviewRow>,
        ): CalldataRead.Batch {
            val batch = funded.checked
            val value = funded.value
            val shape = batch.shape
            val multicall = batch.batch
            val delegates = !shape.hasTarget && SwapRouterSteps.delegatesItsBatch(chainId, to)
            val callerOfCalls = if (delegates) caller else to
            // A `multicall` passes value to its calls only if its contract chooses to, so unless it is known to delegate the split is unknown.
            if (!shape.hasTarget && !delegates && value.signum() > 0) throw Refusal(UNATTRIBUTED_VALUE_REFUSAL)
            if (shape.hasTarget && !shape.hasValue && value.signum() > 0) {
                warnings += Warning(Danger.DANGER, CODE_STRANDED_VALUE, strandedValueWarning(to), FieldPath("$parent.function"), strandedValueAck(to))
            }
            val reads = multicall.calls.mapIndexed { index, inner ->
                // A Multicall3 call sends its own value, or none. A call of a multicall that delegates sees the value
                // of its batch. Any other multicall sends none, or is refused above.
                val sent = if (shape.hasTarget) inner.value ?: BigInteger.ZERO else value
                // A Multicall3 call names its own contract. Any other call goes to the contract its batch goes to.
                val contract = inner.target ?: to
                val prefix = "$parent.call[$index]"
                // Every call of the batch meets the denylist, as the request does: a BLOCK match refuses it, and a WARN match stays on its row.
                val denied = registry.denylistMatches(chainId, contract, inner.calldata)
                denied.firstOrNull { it.severity == DenylistSeverity.BLOCK }?.let { throw Refusal(it.reason, rows.toList()) }
                denied.forEach { warnings += denylistWarning(it, FieldPath("$prefix.function")) }
                val target = inner.target?.let(::checksum)
                val flags = flagsOf(shape, inner)
                // Multicall3 keeps the value of a call that fails when the batch lets it fail.
                if (shape.hasValue && inner.allowFailure == true && sent.signum() > 0) {
                    warnings += Warning(Danger.CAUTION, CODE_FAILING_CALL_VALUE, failingCallValueWarning(to), FieldPath("$prefix.function"))
                }
                val nested = inner.nested
                val lone = inner.call
                when {
                    nested != null && isBatchContract(contract, inner.calldata) -> {
                        val nestedBatch = CheckedBatch.of(nested, inner.calldata) ?: throw Refusal(CANNOT_BE_READ)
                        val proxyRows = batchListedRows(contract, inner.calldata, sent, FieldPath("$prefix.function"))
                        callRows(rows, prefix, index, level, nestedBatch.shape.function, target, flags + proxyRows, note = null)
                        nested.deadline?.let { rows += ReviewRow(DEADLINE_LABEL, DisplayValue.Number(it), FieldPath("$prefix.deadline"), level) }
                        val nestedFunded = FundedBatch.of(nestedBatch, sent) ?: throw Refusal(VALUE_MISMATCH_REFUSAL)
                        checkCalls(contract, nestedFunded, callerOfCalls, level + 1, prefix, rows)
                    }
                    lone != null -> {
                        // The labels are shown only when the decoded call is exactly the calldata that gets signed.
                        val checked = CheckedCall.of(lone, inner.calldata) ?: throw Refusal(CANNOT_BE_READ)
                        val part = callPart(checked, contract, registry.token(chainId, contract), callerOfCalls)
                        callRows(rows, prefix, index, level, part.function, target, flags + part.params, part.note)
                        part.warnings.forEach { warnings += it.toWarning(prefix) }
                        if (part.unregistered) warnings += registryWarning(TOKEN_UNREGISTERED, FieldPath("$prefix.function"))
                        movesToHyperCore(lone, contract, FieldPath("$prefix.function"))
                        CalldataRead.Call(checked)
                    }
                    else -> when (val gap = whitelisted(contract, inner.calldata, sent, callerOfCalls)) {
                        is Gap.Approved -> {
                            callRows(
                                rows,
                                prefix,
                                index,
                                level,
                                gap.function,
                                target,
                                flags + approvedDetails(gap, inner.calldata),
                                note = null,
                            )
                            gap.steps.lines.forEach { rows += ReviewRow(it, null, null, level) }
                            warnings += approvedWarnings(gap, FieldPath("$prefix.function"), batched = !callerOfCalls.equals(sender, ignoreCase = true))
                            gap.read
                        }
                        is Gap.Unknown -> {
                            callRows(
                                rows,
                                prefix,
                                index,
                                level,
                                "0x${gap.selector}",
                                target,
                                flags + unknownParams(inner.calldata, gap.selector),
                                note = null,
                            )
                            warnings += Warning(
                                Danger.DANGER,
                                CODE_UNKNOWN_CALL,
                                UNKNOWN_CALL_WARNING,
                                FieldPath("$prefix.selector"),
                                ACK_UNKNOWN_CALL,
                            )
                            gap.read
                        }
                    }
                }
            }
            return CalldataRead.Batch(batch, reads)
        }

        /**
         * What the signed whitelist decides for an undecodable call to [contract] that sends [value]. An approved call carries its arguments,
         * decoded and checked against the calldata before they are shown. A refusal names its reason and the call's raw data. [caller] is the
         * address the contract sees as its message sender: the signer, or the Multicall3 contract that calls it inside a batch.
         */
        private fun whitelisted(contract: String, calldata: ByteArray, value: BigInteger, caller: String = sender): Gap {
            val entry = whitelistEntry(contract, calldata)
            val proxy = entry?.takeIf { it.upgradeable }?.proxy
            val details = undecodedRows(contract, value, calldata, proxy)
            if (entry == null) {
                if (unknownCalls == UnknownCallPolicy.REFUSE) throw Refusal(UNKNOWN_CALL_REFUSAL, details)
                return Gap.Unknown(calldata.copyOfRange(0, minOf(SELECTOR_BYTES, calldata.size)).toHex(), CalldataRead.Unread(calldata))
            }
            warnListedContract()
            refuseProxy(entry, details)
            val arguments = when (val result = decodeCall(calldata, entry.params)) {
                is CallDecode.Ok -> result.params
                is CallDecode.Refused -> throw Refusal(EvmRefusals.shown(result.reason), details)
            }
            // The decoder must answer with exactly the params the entry declares, in their order.
            if (arguments.map { it.param } != entry.params) throw Refusal(CANNOT_BE_READ, details)
            // The labels are shown only when the decoded values are exactly the arguments that get signed.
            val checked = CheckedArguments.of(arguments, calldata) ?: throw Refusal(CANNOT_BE_READ, details)
            val token = registry.token(chainId, contract)
            val steps = CallSteps.describe(registry, chainId, contract, entry.selector, entry.signature, sender, value, checked.arguments, caller)
            val params = checked.arguments.flatMapIndexed { index, argument ->
                AbiRows.typed(argument) { amount ->
                    if (token != null && argument.param.name in AMOUNT_PARAMS) amountText(amount, token) else null
                }.map { row ->
                    // An address argument is shown as an address, so it gets the grouping, its names and the lookalike check.
                    val shown = if (row.isAddress) DisplayValue.Address(chain, row.text) else DisplayValue.Text(row.text)
                    // A string argument is signed text: outside basic Latin it carries the note (#2396).
                    ParamRow(row.label, shown, "arg[$index]", if (row.isText && outsideBasicLatin(row.text)) listOf(OUTSIDE_BASIC_LATIN_NOTE) else emptyList())
                }
            } + steps.addresses.map { ParamRow("Recipient", DisplayValue.Address(chain, checksum(it)), null) }
            return Gap.Approved(
                signature = entry.signature,
                function = entry.signature.substringBefore('('),
                meaning = entry.meaning,
                params = params,
                proxy = proxy,
                steps = steps,
                read = CalldataRead.Approved(checked),
            )
        }

        /** Refuses an upgradeable [entry] when the owner's proxy policy does not allow it. [details] are the rows the refusal shows. */
        private fun refuseProxy(entry: WhitelistEntry, details: List<ReviewRow>) {
            if (!entry.upgradeable) return
            if (proxyPolicy == ProxyPolicy.BIND_TO_IMPLEMENTATION) throw Refusal(BOUND_PROXY_REFUSAL, details)
            if (proxyPolicy == ProxyPolicy.REFUSE_ALL_PROXIES) throw Refusal(ANY_PROXY_REFUSAL, details)
        }

        /**
         * Adds [LISTED_CONTRACT_WARNING], once for the whole transaction. Every path that approves a call by the signed list comes here:
         * a call ([whitelisted]), a batch the listed contract runs, also one of no calls ([batchListedRows]), and a transaction that is itself
         * a plain transfer to it ([nativeTransaction]). A transfer with no calldata inside a batch is an unknown call ([checkCalls]) and keeps
         * that DANGER alone.
         */
        private fun warnListedContract() {
            if (warnings.any { it.code == CODE_LISTED_CONTRACT }) return
            warnings += Warning(Danger.DANGER, CODE_LISTED_CONTRACT, LISTED_CONTRACT_WARNING, acknowledge = ACK_LISTED_CONTRACT)
        }

        /**
         * The list checks of the contract that runs a whitelisted batch, which a batch skips because [whitelisted] decides only its calls.
         * The batch earns the listed-contract warning, and an upgradeable entry is refused or warned about as a normal whitelisted call is.
         * It returns the implementation rows to show, or none.
         */
        private fun batchListedRows(contract: String, calldata: ByteArray, value: BigInteger, field: FieldPath): List<ParamRow> {
            val entry = whitelistEntry(contract, calldata) ?: return emptyList()
            warnListedContract()
            if (!entry.upgradeable) return emptyList()
            refuseProxy(entry, undecodedRows(contract, value, calldata, entry.proxy))
            warnings += Warning(Danger.DANGER, CODE_PROXY, PROXY_WARNING, field, ACK_UPGRADE)
            return implementationRows(entry.proxy)
        }

        private fun implementationRows(proxy: ProxyBinding?): List<ParamRow> = buildList {
            proxy?.implementationAddress?.let { add(ParamRow("Implementation", DisplayValue.Address(chain, it), null)) }
            proxy?.implementationCodeHash?.let { add(ParamRow("Implementation Code Hash", DisplayValue.Text(it), null)) }
        }

        /**
         * The rows of one call's arguments: the approved meaning first, then the arguments, then the selector, the signed calldata in full, and
         * each word after the selector. The arguments preview a bytes value, so the calldata row is what shows every byte of it. The proxy
         * binding comes last. The call's value is not repeated here: a top-level call shows the header's amount, and a batch call shows its
         * own value in the flags its shape carries.
         */
        private fun approvedDetails(gap: Gap.Approved, calldata: ByteArray): List<ParamRow> = buildList {
            add(ParamRow("Approved Meaning", DisplayValue.Text(gap.meaning), null))
            addAll(gap.params)
            // A value the steps leave unshown has a plain line here, after the arguments that show it. It is not a warning.
            gap.steps.unshown.forEach { add(ParamRow(STEPS_NOTE_LABEL, DisplayValue.Text(it), null)) }
            add(ParamRow("Selector", DisplayValue.Text("0x" + calldata.copyOfRange(0, SELECTOR_BYTES).toHex()), "selector"))
            add(calldataRow(calldata))
            wordsOf(calldata).forEachIndexed { index, word -> add(ParamRow("Word ${index + 1}", DisplayValue.Bytes(word), null)) }
            addAll(implementationRows(gap.proxy))
        }

        /**
         * The warnings an approved call earns: its signed meaning, a proxy under Warn and confirm, and its step warnings. A step of a call made
         * by a batch ([batched]) that pays an account other than the signer is a DANGER the owner must tick, since the payment does not
         * reach the signer.
         */
        private fun approvedWarnings(gap: Gap.Approved, field: FieldPath, batched: Boolean = false): List<Warning> = buildList {
            // A call with described steps needs no "cannot read" caution or tick: its steps say what it does.
            if (!gap.steps.described) {
                add(
                    Warning(
                        Danger.CAUTION,
                        CODE_WHITELIST,
                        "Lensly cannot read this call. The signed list approves it: ${gap.meaning}",
                        field,
                        ACK_WHITELIST,
                    ),
                )
            }
            if (gap.proxy != null) add(Warning(Danger.DANGER, CODE_PROXY, PROXY_WARNING, field, ACK_UPGRADE))
            val paysOther = batched && gap.steps.addresses.isNotEmpty()
            gap.steps.warnings.forEach {
                add(if (paysOther) Warning(Danger.DANGER, CODE_STEPS, it, field, ACK_STEP_PAYEE) else Warning(Danger.CAUTION, CODE_STEPS, it, field))
            }
            // A command Lensly does not read keeps the level its warning has, and it gets a check, which the owner ticks: its own, or with
            // more such parts in the transaction the one that counts them (see assemble, #2659).
            gap.steps.unreadCommands.forEach { command ->
                val level = if (paysOther) Danger.DANGER else Danger.CAUTION
                val warning = Warning(level, CODE_STEPS, UniversalRouterSteps.unreadCommandWarning(command), field, unreadCommandAck(command))
                unreadParts += warning
                add(warning)
            }
        }

        /** The review of one call, as the owner reads it: what it does, its arguments and the warnings it earns. */
        private fun callPart(checked: CheckedCall, contract: String, token: TokenEntry?, caller: String = sender): CallPart {
            val call = checked.call
            val symbol = token?.symbol
            val note = if (token == null) UNKNOWN_DECIMALS_NOTE else null
            val unregistered = token == null
            return when (call) {
                is ContractCall.Transfer -> CallPart(
                    function = call.name,
                    params = listOf(addressParam("to", call.to), ParamRow("value", text(amountText(call.value, token)), "value")),
                    warnings = emptyList(),
                    note = note,
                    unregistered = unregistered,
                    sentence = listOf(sendOf(call.value, token?.decimals, token?.symbol, sender, checksum(call.to))),
                )
                // On a contract outside the token list the number is an allowance or an NFT's token id, and Lensly cannot tell which, so it
                // is not stated as a spend and it is warned (#4170). That holds for a number as large as an unlimited allowance too, since a token id
                // can be a hash, so such a number carries both warnings.
                is ContractCall.Approve -> if (token == null) {
                    CallPart(
                        function = "${call.name} (token or NFT)",
                        params = listOf(addressParam("spender", call.spender), ParamRow("amount or tokenId", DisplayValue.Number(call.value), "value")),
                        warnings = unlimitedWarnings(call.unlimited, symbol, "value") +
                            CallWarning(Danger.DANGER, CODE_TOKEN_OR_NFT, TOKEN_OR_NFT_APPROVAL_WARNING, ACK_TOKEN_OR_NFT, "value"),
                        note = null,
                        unregistered = true,
                        sentence = listOf(plain("Approves "), party(call.spender), plain(" for a token amount or an NFT token ID: ${call.value}.")),
                    )
                } else CallPart(
                    function = call.name,
                    params = listOf(addressParam("spender", call.spender), ParamRow("value", text(amountText(call.value, token)), "value")),
                    warnings = unlimitedWarnings(call.unlimited, symbol, "value"),
                    note = note,
                    unregistered = unregistered,
                    // An approval of 0 of a listed token removes the allowance. On an unlisted contract the number can be an NFT's token id, so
                    // it keeps the sentence of an approval.
                    sentence = if (token != null && call.value.signum() == 0) {
                        listOf(plain("Removes the approval of "), party(call.spender), plain(" to spend ${token.symbol}."))
                    } else {
                        listOf(
                            plain("Approves "),
                            party(call.spender),
                            plain(" to spend "),
                            amountPart(call.value, token, call.unlimited),
                            plain("."),
                        )
                    },
                )
                is ContractCall.TransferFrom -> if (token != null) {
                    CallPart(
                        function = call.name,
                        params = listOf(
                            addressParam("from", call.from),
                            addressParam("to", call.to),
                            ParamRow("value", text(amountText(call.value, token)), "value"),
                        ),
                        warnings = foreignFromWarnings(call.from, caller),
                        note = null,
                        unregistered = false,
                        sentence = listOf(
                            plain("Moves "),
                            mono(displayAmount(call.value, token)),
                            plain(" from "),
                            party(call.from),
                            plain(" to "),
                            party(call.to),
                            plain("."),
                        ),
                    )
                } else {
                    // The contract is not known, so its third argument is a token amount or a token id. Neither is shown as an amount.
                    CallPart(
                        function = "${call.name} (token or NFT)",
                        params = listOf(
                            addressParam("from", call.from),
                            addressParam("to", call.to),
                            ParamRow("amount or tokenId", DisplayValue.Number(call.value), "value"),
                        ),
                        warnings = foreignFromWarnings(call.from, caller),
                        note = null,
                        unregistered = true,
                        sentence = listOf(plain("Moves a token or NFT from "), party(call.from), plain(" to "), party(call.to), plain(".")),
                    )
                }
                is ContractCall.IncreaseAllowance -> CallPart(
                    function = call.name,
                    params = listOf(
                        addressParam("spender", call.spender),
                        ParamRow("addedValue", text(amountText(call.addedValue, token)), "addedValue"),
                    ),
                    warnings = unlimitedWarnings(call.unlimited, symbol, "addedValue"),
                    note = note,
                    unregistered = unregistered,
                    sentence = listOf(
                        plain("Raises the allowance of "),
                        party(call.spender),
                        plain(" by "),
                        amountPart(call.addedValue, token, call.unlimited),
                        plain("."),
                    ),
                )
                is ContractCall.DecreaseAllowance -> CallPart(
                    function = call.name,
                    params = listOf(
                        addressParam("spender", call.spender),
                        ParamRow("subtractedValue", text(amountText(call.subtractedValue, token)), "subtractedValue"),
                    ),
                    warnings = emptyList(),
                    note = note,
                    unregistered = unregistered,
                    sentence = listOf(
                        plain("Lowers the allowance of "),
                        party(call.spender),
                        plain(" by "),
                        mono(displayAmount(call.subtractedValue, token)),
                        plain("."),
                    ),
                )
                is ContractCall.SetApprovalForAll -> CallPart(
                    function = call.name,
                    params = listOf(addressParam("operator", call.operator), ParamRow("approved", text(boolText(call.approved)), "approved")),
                    warnings = if (call.approved) {
                        listOf(CallWarning(Danger.DANGER, CODE_ALL_NFTS, ALL_NFTS_WARNING, ACK_ALL_NFTS, "approved"))
                    } else {
                        emptyList()
                    },
                    note = null,
                    unregistered = unregistered,
                    sentence = if (call.approved) {
                        listOf(plain("Grants "), party(call.operator), plain(" control of all tokens of "), party(contract), plain("."))
                    } else {
                        listOf(plain("Removes "), party(call.operator), plain(" as operator of "), party(contract), plain("."))
                    },
                )
                is ContractCall.SafeTransferFrom -> CallPart(
                    function = call.name,
                    params = listOf(
                        addressParam("from", call.from),
                        addressParam("to", call.to),
                        ParamRow("tokenId", DisplayValue.Number(call.tokenId), "tokenId"),
                    ),
                    warnings = foreignFromWarnings(call.from, caller),
                    note = null,
                    unregistered = unregistered,
                    sentence = listOf(
                        plain("Sends token #${call.tokenId} from "),
                        party(call.from),
                        plain(" to "),
                        party(call.to),
                        plain("."),
                    ),
                )
            }
        }

        /**
         * The DANGER warning on a transfer that moves tokens out of [from], an account other than the one that calls it ([caller], the signer
         * unless a batch makes the call). It spends an approval that account gave, so the owner must confirm it.
         */
        private fun foreignFromWarnings(from: String, caller: String): List<CallWarning> {
            if (from.equals(caller, ignoreCase = true)) return emptyList()
            val message = if (from.equals(sender, ignoreCase = true)) {
                "Moves tokens out of your account ${checksum(from)} through a batch contract that spends an approval you gave it. " +
                    "Sign only if you meant that."
            } else {
                "Moves tokens out of ${checksum(from)}, which is not your account. Sign only if that account approved this transfer."
            }
            return listOf(CallWarning(Danger.DANGER, CODE_FOREIGN_FROM, message, ACK_FOREIGN_FROM, "from"))
        }

        /** The unlimited-approval warning of a call whose amount is unlimited, in the field [field] of the call. */
        private fun unlimitedWarnings(unlimited: Boolean, symbol: String?, field: String): List<CallWarning> =
            if (unlimited) listOf(CallWarning(Danger.DANGER, CODE_UNLIMITED, unlimitedApprovalWarning(symbol), ACK_UNLIMITED, field)) else emptyList()

        /** A call's address argument, shown in full so the Address Book can name it. */
        private fun addressParam(label: String, address: String): ParamRow =
            ParamRow(label, DisplayValue.Address(chain, checksum(address)), label)

        private fun flagsOf(shape: MulticallShape, inner: InnerCall): List<ParamRow> = buildList {
            if (shape.hasAllowFailure) add(ParamRow("allowFailure (bool)", DisplayValue.Text(boolText(checkNotNull(inner.allowFailure))), "allowFailure"))
            if (shape.hasValue) inner.value?.let { add(ParamRow("value (uint256)", DisplayValue.Text(nativeAmount(it)), "callValue")) }
        }

        /**
         * The rows of one call of a batch: its number and function, then its contract and details one level deeper. [details] name the
         * fields they show under [prefix].
         */
        private fun callRows(
            rows: MutableList<ReviewRow>,
            prefix: String,
            index: Int,
            level: Int,
            function: String,
            target: String?,
            details: List<ParamRow>,
            note: String?,
        ) {
            rows += ReviewRow("Call ${index + 1}", DisplayValue.Text(function), FieldPath("$prefix.function"), level - 1)
            target?.let { rows += ReviewRow("Contract", DisplayValue.Address(chain, it), FieldPath("$prefix.target"), level) }
            rows += rowsOf(details, prefix, level)
            note?.let { rows += ReviewRow("Amount Note", DisplayValue.Text(it), null, level) }
        }

        /** The rows of [params], each shown under [prefix] at [depth]. A row with no field shows no decoded field. */
        private fun rowsOf(params: List<ParamRow>, prefix: String, depth: Int): List<ReviewRow> = params.map { param ->
            ReviewRow(param.label, param.value, param.field?.let { FieldPath("$prefix.$it") }, depth, notes = param.notes)
        }

        /** The native value of a transaction. A call that sends none shows no amount, and its coverage says why. */
        private fun valueRow(value: BigInteger, always: Boolean) {
            val field = FieldPath("evm.value")
            if (!always && value.signum() == 0) {
                excluded[field] = "a call that sends no native currency shows no amount"
                return
            }
            header += ReviewRow("Amount", DisplayValue.Text(nativeAmount(value)), field)
            if (network == null) header += ReviewRow("Amount Note", DisplayValue.Text(assumedAmountNote(value)), null)
        }

        private fun targetRow(label: String, to: String) {
            header += ReviewRow(label, DisplayValue.Address(chain, to), FieldPath("evm.to"))
        }

        private fun functionRow(signature: String) {
            header += ReviewRow("Function", DisplayValue.Text(signature), FieldPath("evm.data.function"))
        }

        private fun accessListSection(entries: List<AccessListEntry>): ReviewSection {
            val rows = ArrayList<ReviewRow>()
            val field = FieldPath("evm.accessList")
            for (entry in entries) {
                rows += ReviewRow("Address", DisplayValue.Address(chain, checksum(entry.address)), field)
                for (key in entry.storageKeys) rows += ReviewRow("Storage Key", DisplayValue.Text(key, mono = true), field, depth = 1)
            }
            return ReviewSection("Access List", rows)
        }

        /** The fee rows of [tx], in the units of the network. On an unknown network the fee stays in base units. */
        private fun feeRows(tx: UnsignedTx): List<ReviewRow> = buildList {
            add(ReviewRow("Gas Limit", DisplayValue.Number(tx.gasLimit), FieldPath("evm.gasLimit")))
            when (tx.type) {
                TxType.LEGACY_EIP155, TxType.EIP2930 -> {
                    val gasPrice = checkNotNull(tx.gasPrice)
                    add(ReviewRow("Gas Price", DisplayValue.Text(gwei(gasPrice)), FieldPath("evm.gasPrice")))
                    add(ReviewRow("Max Fee", DisplayValue.Text(nativeAmount(tx.gasLimit * gasPrice)), null))
                }
                TxType.EIP1559 -> {
                    val maxFee = checkNotNull(tx.maxFeePerGas)
                    add(ReviewRow("Max Fee per Gas", DisplayValue.Text(gwei(maxFee)), FieldPath("evm.maxFeePerGas")))
                    add(
                        ReviewRow(
                            "Max Priority Fee",
                            DisplayValue.Text(gwei(checkNotNull(tx.maxPriorityFeePerGas))),
                            FieldPath("evm.maxPriorityFeePerGas"),
                        ),
                    )
                    add(ReviewRow("Max Fee", DisplayValue.Text(nativeAmount(tx.gasLimit * maxFee)), null))
                }
            }
        }

        /** The note under the fee. A rollup gets the L2 caveat. An unknown chain gets the assumed value and a caveat. */
        private fun feeNote(tx: UnsignedTx): String? = when {
            network == null -> unknownFeeNote(maxFeeWei(tx))
            network.feeModel == FeeModel.L2_ROLLUP -> L2_FEE_NOTE
            else -> null
        }

        /** A native amount in the network's coin. An unknown network has no known coin, so it stays in base units. */
        private fun nativeAmount(wei: BigInteger): String =
            network?.let { "${Amounts.format(wei, it.nativeDecimals)} ${it.nativeSymbol}" } ?: "$wei $UNKNOWN_UNIT"

        /** Whether [contract] is known to run the batch [calldata] holds: Multicall3 for its own shapes, or a contract the signed whitelist approves. */
        private fun isBatchContract(contract: String, calldata: ByteArray): Boolean {
            val shape = MulticallShape.of(calldata) ?: return false
            return (shape.hasTarget && contract.equals(MULTICALL3_ADDRESS, ignoreCase = true)) || whitelistEntry(contract, calldata) != null
        }

        private fun whitelistEntry(contract: String, calldata: ByteArray): WhitelistEntry? {
            if (calldata.size < SELECTOR_BYTES) return null
            return registry.whitelist(chainId, contract, "0x" + calldata.copyOfRange(0, SELECTOR_BYTES).toHex())
        }

        /**
         * What a refusal of an undecodable call shows, as review rows: its contract, network, value and selector, the implementation a bound
         * proxy is bound to, and then the calldata after the selector, one 32-byte word per row under a "Calldata" heading.
         */
        private fun undecodedRows(contract: String, value: BigInteger, calldata: ByteArray, proxy: ProxyBinding?): List<ReviewRow> = buildList {
            val selector = calldata.copyOfRange(0, minOf(SELECTOR_BYTES, calldata.size)).toHex()
            add(ReviewRow("Contract", DisplayValue.Address(chain, checksum(contract)), null))
            add(ReviewRow("Network", DisplayValue.Text(networkName), null, notes = listOf("Chain $chainId")))
            add(ReviewRow("Value", DisplayValue.Text(nativeAmount(value), mono = true), null))
            add(ReviewRow("Selector", DisplayValue.Text("0x$selector", mono = true), null))
            proxy?.implementationAddress?.let { add(ReviewRow("Approved Implementation", DisplayValue.Address(chain, it), null)) }
            proxy?.implementationCodeHash?.let {
                add(ReviewRow("Approved Code Hash", DisplayValue.Text("0x" + groupedHex(it.removePrefix("0x")), mono = true), null))
            }
            add(ReviewRow("Calldata", null, null))
            wordsOf(calldata).forEachIndexed { index, word ->
                add(ReviewRow("WORD ${index + 1}", DisplayValue.Text("0x" + groupedHex(word.toHex()), mono = true), null, depth = 1))
            }
        }

        /**
         * Names the network, shows its coverage, puts the request's rows first and the origin it claims after them all. A chain outside the
         * registry is a registry warning.
         */
        private fun assemble(title: String, summary: List<SummaryPart>, heading: String): Review {
            val chainField = FieldPath("evm.chainId")
            decoded += chainField
            excluded[chainField] = chainIdReason
            if (network == null) warnings += registryWarning(NETWORK_UNREGISTERED, field = null)
            // Two or more parts Lensly cannot read, over the whole transaction, share one check that states their number (#2659).
            val unreadCount = warnings.count { it in unreadParts }
            if (unreadCount >= 2) warnings.replaceAll { if (it in unreadParts) it.copy(acknowledge = unreadPartsAck(unreadCount)) else it }
            sections.add(0, ReviewSection(heading, header))
            request.origin?.let(::addOriginRow)
            return Review(
                title = title,
                chain = chain,
                network = headerNetwork,
                summary = summary,
                facts = facts,
                sections = sections,
                warnings = warnings,
                coverage = Coverage(decoded = decoded, excluded = excluded),
            )
        }

        /**
         * The claimed [origin] ends the rows of the transaction's own review, so it is below each recipient and amount of the transaction. The
         * section of a send's cancel ([CancelShape.shownIn]), which pays the signing account with value 0, is added after it.
         */
        private fun addOriginRow(origin: String) {
            val field = FieldPath("evm.origin")
            decoded += field
            // A claimed origin with a character outside basic Latin can look the same as another origin, so its row says so.
            val notes = if (outsideBasicLatin(origin)) listOf(OUTSIDE_BASIC_LATIN_NOTE) else emptyList()
            val row = ReviewRow(CLAIMED_ORIGIN_LABEL, DisplayValue.Text(origin), field, notes = notes)
            val last = sections.removeAt(sections.lastIndex)
            sections += last.copy(rows = last.rows + row)
        }
    }

    /** A refusal raised while a review is built. It carries the reason the request is refused, and the rows of the call that caused it, if any. */
    private class Refusal(val reason: String, val rows: List<ReviewRow> = emptyList()) : RuntimeException(reason, null, false, false)
}

/** A row of a call's details: a label, its value, and the name of the field it shows relative to the call. A row with no field shows none. */
private class ParamRow(val label: String, val value: DisplayValue?, val field: String?, val notes: List<String> = emptyList())

/** A warning on a call, with its field named relative to the call, so the batch can place it under the call's own prefix. */
private class CallWarning(val level: Danger, val code: String, val message: String, val acknowledge: String, val field: String) {
    fun toWarning(prefix: String): Warning = Warning(level, code, message, FieldPath("$prefix.$field"), acknowledge)
}

/** One call as the review reads it. A lone call and a call of a batch share it. */
private class CallPart(
    val function: String,
    val params: List<ParamRow>,
    val warnings: List<CallWarning>,
    val note: String?,
    val unregistered: Boolean,
    val sentence: List<SummaryPart>,
)

/** What the signed whitelist decides for an undecodable call: approved, with its facts, or unapproved, with its selector. */
private sealed interface Gap {
    /** How the review reads the call's calldata, which names the signed values its rows must show. */
    val read: CalldataRead

    class Approved(
        val signature: String,
        val function: String,
        val meaning: String,
        val params: List<ParamRow>,
        val proxy: ProxyBinding?,
        val steps: ShownSteps,
        override val read: CalldataRead,
    ) : Gap

    class Unknown(val selector: String, override val read: CalldataRead) : Gap
}

/** The rows of a call Lensly cannot read: its selector, its calldata in full, and the hash of that calldata for comparison with Lumio. */
private fun unknownParams(calldata: ByteArray, selector: String): List<ParamRow> = listOf(
    ParamRow("Selector", DisplayValue.Text("0x$selector"), "selector"),
    calldataRow(calldata),
    ParamRow(CALLDATA_HASH_LABEL, DisplayValue.Text(calldataHash(calldata), mono = true), null),
)

/** The signed calldata in full, as its own row. A call whose arguments are shown carries this row, so no byte is only a preview. */
private fun calldataRow(calldata: ByteArray): ParamRow = ParamRow("Calldata", DisplayValue.Bytes(calldata), "calldata")

/** The calldata after its selector, in 32-byte words. The last word is shorter when the calldata does not end on a word boundary. */
private fun wordsOf(calldata: ByteArray): List<ByteArray> =
    (SELECTOR_BYTES until calldata.size step WORD_BYTES).map { start ->
        calldata.copyOfRange(start, minOf(start + WORD_BYTES, calldata.size))
    }

private fun noteRows(note: String?): List<ReviewRow> = note?.let { listOf(ReviewRow("Amount Note", DisplayValue.Text(it), null)) }.orEmpty()

private fun registryWarning(message: String, field: FieldPath?): Warning =
    Warning(Danger.CAUTION, CODE_REGISTRY, message, field, ACK_REGISTRY)

private fun denylistWarning(entry: DenylistEntry, field: FieldPath?): Warning =
    Warning(Danger.DANGER, CODE_DENYLIST, entry.reason, field, ACK_DENYLIST)

/** The note under the header row of an off-chain signature: what its domain matches, and what Lensly cannot tell. */
private fun offChainNote(label: String): String =
    "The domain matches $label's published message format. Lensly cannot tell what the requester does with the signature."

/** The CAUTION of an off-chain signature: it is for the product, and it can act for the account there. */
private fun offChainCautionText(label: String): String =
    "This signature is for $label. It can authorize actions in your $label account. Check the message before you sign."

/** The tick of an off-chain signature for [label]. */
private fun offChainAck(label: String): String = "I understand this signature goes to $label, and Lensly cannot tell what it does."

/** The tick of a call Lensly does not read, by the phrase its check names. */
private fun unreadCommandAck(command: String): String = "I understand Lensly cannot read $command."

/** The one tick of a transaction with [n] parts Lensly cannot read, [n] being 2 or more (#2659). */
private fun unreadPartsAck(n: Int): String = "I understand Lensly cannot read $n parts of this transaction."

/** The top label of a transfer that moves an asset from HyperCore to HyperEVM. */
private const val MOVE_TO_HYPEREVM = "Move to HyperEVM"

private const val CODE_SYSTEM_DESTINATION = "evm.hypercore-system-destination"
private const val SYSTEM_DESTINATION_TEXT = "This sends tokens to a HyperCore system address that does not belong to this token. HyperCore may not " +
    "credit them, and they may be lost. Check the address before you sign."
private const val UNLISTED_SYSTEM_DESTINATION_TEXT = "This sends tokens to a HyperCore system address. Lensly cannot confirm this system " +
    "address belongs to this token. Funds sent to the wrong system address may be lost. Check the address before you sign."
private const val NATIVE_SYSTEM_DESTINATION_TEXT = "This sends HYPE to a HyperCore system address that belongs to a token, not to HYPE. HyperCore may " +
    "not credit it, and it may be lost. Check the address before you sign."
private const val ACK_SYSTEM_DESTINATION = "I understand these tokens may be lost."

/** The title of Permit2's revoke (#3407). It is no call's name (Tables.lean), so it is not read as the ERC-20 `approve`. */
private const val PERMIT2_REVOKE_TITLE = "approve (Permit2)"

/** The top label of a transfer that moves an asset from HyperEVM to HyperCore. */
private const val MOVE_TO_HYPERCORE = "Move to HyperCore"

/** The Hyperliquid actions that send an asset from HyperCore to HyperEVM. */
private val HYPEREVM_MOVE_TYPES = setOf("HyperliquidTransaction:SpotSend", "HyperliquidTransaction:SendAsset")

/**
 * The top label of a SpotSend or SendAsset whose destination is a system address, which moves the asset to HyperEVM, or null for any
 * other message. The label adds to the review. Every field of the message is still shown, and nothing is refused or changed.
 */
private fun hyperEvmMoveTitle(primaryType: String, message: TypedValue.StructValue, offChain: OffChainDomain?): String? {
    if (offChain == null || HYPEREVM_MOVE_TYPES.none { sameTypeName(it, primaryType) }) return null
    val destination = (message.fields["destination"] as? TypedValue.TextValue)?.value ?: return null
    return MOVE_TO_HYPEREVM.takeIf { isSystemAddress(destination) }
}

/** The primary types that approve an agent key on any domain: the review gives each the agent-approval DANGER. */
internal val AGENT_GRANT_TYPES = setOf("ApproveAgent", "UpdateAgent")

/**
 * The DANGER of a message that lets a key act for the account or moves its funds, or null for any other primary type. An agent approval is
 * an ApproveAgent or UpdateAgent on any domain, or a message that the labelled product names as its approval and that carries the agent.
 */
private fun actionWarning(primaryType: String, message: TypedValue.StructValue, offChain: OffChainDomain?): Warning? = when {
    offChain?.isAgentApproval(primaryType, message) == true || primaryType.substringAfterLast(':') in AGENT_GRANT_TYPES ->
        Warning(Danger.DANGER, CODE_TYPED_ACTION, APPROVE_AGENT_TEXT, acknowledge = ACK_APPROVE_AGENT)
    primaryType.substringAfterLast(':') == "ConvertToMultiSigUser" ->
        Warning(Danger.DANGER, CODE_TYPED_ACTION, MULTI_SIG_TEXT, acknowledge = ACK_MULTI_SIG)
    primaryType.substringAfterLast(':') == "ApproveBuilderFee" ->
        Warning(Danger.DANGER, CODE_TYPED_ACTION, BUILDER_FEE_TEXT, acknowledge = ACK_BUILDER_FEE)
    primaryType.substringAfterLast(':') == "TokenDelegate" ->
        Warning(Danger.DANGER, CODE_TYPED_ACTION, TOKEN_DELEGATE_TEXT, acknowledge = ACK_TOKEN_DELEGATE)
    primaryType.substringAfterLast(':') in setOf("Withdraw", "withdraw3") ->
        Warning(Danger.DANGER, CODE_TYPED_ACTION, WITHDRAW_TEXT, acknowledge = ACK_WITHDRAW)
    primaryType.substringAfterLast(':') == "SendToEvmWithData" ->
        Warning(Danger.DANGER, CODE_TYPED_ACTION, SEND_TO_EVM_TEXT, acknowledge = ACK_SEND_TO_EVM)
    primaryType.substringAfterLast(':') == "SendAsset" && (message.fields["fromSubAccount"] as? TypedValue.TextValue)?.value?.isNotEmpty() == true ->
        Warning(Danger.CAUTION, CODE_TYPED_ACTION, SUB_ACCOUNT_TEXT, acknowledge = ACK_SUB_ACCOUNT)
    else -> null
}

private fun amountText(raw: BigInteger, token: TokenEntry?): String =
    if (token == null) "$raw $UNKNOWN_UNIT (unknown token, decimals unknown)" else "$raw (${Amounts.format(raw, token.decimals)} ${token.symbol})"

private fun displayAmount(raw: BigInteger, token: TokenEntry?): String =
    if (token == null) "$raw $UNKNOWN_UNIT" else "${Amounts.format(raw, token.decimals)} ${token.symbol}"

/**
 * The send of [raw] base units from [from] to [to]. Its amount is in the units of [unit] with [decimals] places, and without decimals, or
 * for a coin or token Lensly does not know, it is in base units.
 */
private fun sendOf(raw: BigInteger, decimals: Int?, unit: String?, from: String, to: String): SummaryPart.Send =
    if (decimals == null || unit == null) {
        SummaryPart.Send(raw.toString(), UNKNOWN_UNIT, from, to)
    } else {
        SummaryPart.Send(Amounts.format(raw, decimals), unit, from, to)
    }

private fun amountPart(raw: BigInteger, token: TokenEntry?, unlimited: Boolean): SummaryPart =
    if (unlimited) plain("an unlimited amount") else mono(displayAmount(raw, token))

private fun plain(text: String): SummaryPart = SummaryPart.Text(text)

private fun mono(text: String): SummaryPart = SummaryPart.Mono(text)

private fun party(address: String): SummaryPart = SummaryPart.Counterparty(checksum(address))

private fun text(text: String): DisplayValue = DisplayValue.Text(text)

private fun txTypeText(type: TxType): String = when (type) {
    TxType.LEGACY_EIP155 -> "Legacy"
    TxType.EIP2930 -> "EIP-2930"
    TxType.EIP1559 -> "EIP-1559"
}

private fun gwei(wei: BigInteger): String = "${Amounts.format(wei, GWEI_DECIMALS)} gwei"

/** The note under an unknown chain's native amount: [wei] read with 18 decimals, labelled as an assumption. */
private fun assumedAmountNote(wei: BigInteger): String =
    "≈ ${assumedEighteen(wei)} if 18 decimals (assumption, not verified)"

/** The fee note for an unknown chain: the maximum fee under the 18-decimal assumption, and a warning that the total may be higher. */
private fun unknownFeeNote(maxFee: BigInteger): String =
    "${assumedAmountNote(maxFee)}. The fee model is unknown, so the total may be higher."

/** [wei] as an amount with 18 decimals, with at least one digit after the point, so 10^18 reads as "1.0". */
private fun assumedEighteen(wei: BigInteger): String {
    val text = Amounts.format(wei, ASSUMED_DECIMALS)
    return if ('.' in text) text else "$text.0"
}

/** The most the sender can pay for execution: gas limit times gas price, or times the max fee per gas. */
private fun maxFeeWei(tx: UnsignedTx): BigInteger = tx.gasLimit * checkNotNull(tx.gasPrice ?: tx.maxFeePerGas)

/** The arguments of [calldata], which is what follows its selector. A calldata shorter than a selector has none. */
internal fun argumentsOf(calldata: ByteArray): ByteArray = calldata.copyOfRange(minOf(SELECTOR_BYTES, calldata.size), calldata.size)

private fun checksum(address: String): String = Keys.toChecksumAddress(address)

/** Hex in groups of eight digits, as a calldata word or a hash is read on a refusal. */
private fun groupedHex(hex: String): String = hex.chunked(8).joinToString(" ")

/** A hash as the review shows it: 0x and every byte in hex, never shortened. The signer compares its recomputed hashes in this form. */
internal fun hashText(hash: ByteArray): String = "0x" + hash.toHex()

private fun messageValue(bytes: ByteArray): DisplayValue =
    printableMessage(bytes)?.let { DisplayValue.Message(it) } ?: DisplayValue.Bytes(bytes)

/** The message as UTF-8 text, when every character is one a reader can see. Otherwise null. */
private fun printableMessage(bytes: ByteArray): String? =
    utf8OrNull(bytes)?.takeIf { text -> isPrintableText(text) }

private fun utf8OrNull(bytes: ByteArray): String? = try {
    StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (e: CharacterCodingException) {
    null
}

/** The length of a message: its characters when it reads as text, and its bytes. */
private fun sizeText(bytes: ByteArray): String {
    val text = printableMessage(bytes) ?: return "${bytes.size} bytes"
    return "${text.codePointCount(0, text.length)} characters, ${bytes.size} bytes"
}

/** The warning on an approval that lets the spender take every token. [symbol] is the token, or null when it is unknown. */
internal fun unlimitedApprovalWarning(symbol: String?): String =
    "${ContractCall.UNLIMITED_APPROVAL_PREFIX} this contract can spend all your ${symbol ?: "tokens of this contract"}"

/** The label of the row that names the account a request is signed for. The signer checks its key against this row. */
internal const val FROM_LABEL = "From"

/** The labels of the hashes a typed-data review shows. The signer recomputes the first two and checks them against these rows. */
internal const val DOMAIN_HASH_LABEL = "Domain Hash"
internal const val MESSAGE_HASH_LABEL = "Message Hash"

/** The unit of an amount whose coin or token is not known. The amount is then shown as raw base units. */
internal const val UNKNOWN_UNIT = "base units"

/** The note on a token amount whose decimals are not known. */
internal const val UNKNOWN_DECIMALS_NOTE = "Decimals unknown: raw integer amount, not verified"

/** The name of a token that is not in the registry. */
internal const val UNKNOWN_TOKEN_NAME = "Unknown token"

/** The warning on `setApprovalForAll(operator, true)`: the operator controls every token of the contract. */
internal const val ALL_NFTS_WARNING = "Grants control of ALL your NFTs in this collection"

internal const val TOKEN_OR_NFT_APPROVAL_WARNING = "Approval: Lensly cannot tell whether this contract is a token or an NFT collection. " +
    "The number can be an NFT token ID, which lets the spender take that NFT, or an amount of tokens the spender can spend."
internal const val ACK_TOKEN_OR_NFT = "I understand this approval can let the spender take an NFT or tokens."

/** The warning on a call Lensly cannot read that the signed whitelist does not approve. */
internal const val UNKNOWN_CALL_WARNING =
    "Unknown contract call. Lensly does not read this call, so it cannot say what it does. Check the contract and the calldata before you sign."

/** The Function of a personal message. A message has no recipient, amount, nonce or fee, and its text is its only parameter. */
internal const val SIGN_MESSAGE_FUNCTION = "Sign Message"

/** The check the owner ticks for a DANGER warning on an unlimited approval, by name. */
internal const val ACK_UNLIMITED = "I understand this approval is unlimited."

/** The check the owner ticks for an unknown call, by name. */
internal const val ACK_UNKNOWN_CALL = "I understand Lensly cannot say what this call does."

/** The warning on a batch at [batch] that gets native currency but sends none of it to its calls. */
internal fun strandedValueWarning(batch: String): String =
    "This batch sends native currency, but its calls receive none of it. The amount stays in the ${batchContract(batch)} and ${whoCanTake(batch)}."

/** The CAUTION on a call of a batch at [batch] that may fail and carries native currency. */
internal fun failingCallValueWarning(batch: String): String =
    "If this step fails, its value stays in the ${batchContract(batch)} and ${whoCanTake(batch)}."

/**
 * Who can take an amount left in [batch]. Multicall3 adds the call values of `aggregate3Value` unchecked, so anyone can take it (#3649). Lensly
 * has no record of the code of any other batch contract, so for one it says it cannot tell.
 */
private fun whoCanTake(batch: String): String =
    if (batch.equals(MULTICALL3_ADDRESS, ignoreCase = true)) "can be taken by anyone" else "Lensly cannot say who can take it"

/** "Multicall3 contract" for the real one, and "contract at <short address>" for any other batch contract. */
private fun batchContract(batch: String): String =
    if (batch.equals(MULTICALL3_ADDRESS, ignoreCase = true)) "Multicall3 contract" else "contract at ${batchName(batch)}"

/** The check the owner ticks for a batch at [batch] that strands the amount it sends, by name. */
internal fun strandedValueAck(batch: String): String = "I understand this amount stays in the contract and ${whoCanTake(batch)}."

/** The check the owner ticks for a request that the denylist warns about, by name. */
internal const val ACK_DENYLIST = "I understand this request matches a known-dangerous request."

/** The check the owner ticks when the chain or the contract is outside the registry. */
internal const val ACK_REGISTRY = "I have checked the chain ID and the contract."

/** The check the owner ticks for an approved call, once the owner has read its signed meaning. */
internal const val ACK_WHITELIST = "I have read what this call is approved to do."

/** The check the owner ticks for an operator grant over every token of a contract. */
internal const val ACK_ALL_NFTS = "I understand this grants control of all NFTs in this collection."

/** The check the owner ticks for a batch call whose router step pays an account other than the signer, by name. */
internal const val ACK_STEP_PAYEE = "I understand this call pays an account other than mine."

/** The one DANGER on a transaction that calls a router or DeFi contract on the signed list, whatever Lensly reads of the call (#2590). */
internal const val LISTED_CONTRACT_WARNING = "Lensly cannot check this contract. This calls a router or DeFi contract. " +
    "Lensly cannot check what it does with your ETH or tokens. They can be lost."

/** The check the owner ticks for [LISTED_CONTRACT_WARNING], by name. */
internal const val ACK_LISTED_CONTRACT = "I understand Lensly cannot check this contract."

/** The check the owner ticks for a transfer that moves tokens out of an account other than the signer, by name. */
internal const val ACK_FOREIGN_FROM = "I understand these tokens move out of another account."

/** The check the owner ticks for a whitelisted proxy under Warn and confirm. */
internal const val ACK_UPGRADE = "I accept that this proxy's code cannot be checked offline."

/** The DANGER on a typed message whose primary type names a permit that matches no layout Lensly reads (#1948). */
internal const val UNREAD_PERMIT_WARNING = "Lensly cannot read this permit. It can let another address spend your tokens."

/** The check ticked for [UNREAD_PERMIT_WARNING], by name. */
internal const val ACK_UNREAD_PERMIT = "I understand Lensly cannot read this permit."

/** The DANGER on an EIP-3009 authorization (TransferWithAuthorization, ReceiveWithAuthorization) (#2937). */
internal const val TRANSFER_AUTHORIZATION_WARNING =
    "This signature can move tokens with no transaction from you. Check who gets them and how many before you sign."

/** The check ticked for [TRANSFER_AUTHORIZATION_WARNING], by name. */
internal const val ACK_TRANSFER_AUTHORIZATION = "I understand this signature can move tokens."

internal const val CODE_UNLIMITED = "evm.unlimited-approval"
internal const val CODE_UNREAD_PERMIT = "evm.unread-permit"
internal const val CODE_TRANSFER_AUTHORIZATION = "evm.transfer-authorization"
internal const val CODE_ALL_NFTS = "evm.approval-for-all"
internal const val CODE_TOKEN_OR_NFT = "evm.approval-token-or-nft"
internal const val CODE_FOREIGN_FROM = "evm.foreign-from"
internal const val CODE_UNKNOWN_CALL = "evm.unknown-call"
internal const val CODE_STRANDED_VALUE = "evm.stranded-value"
internal const val CODE_FAILING_CALL_VALUE = "evm.failing-call-value"
internal const val CODE_DENYLIST = "evm.denylist"
internal const val CODE_REGISTRY = "evm.registry"
internal const val CODE_WHITELIST = "evm.whitelisted-call"
internal const val CODE_PROXY = "evm.proxy"
internal const val CODE_STEPS = "evm.steps"
internal const val CODE_LISTED_CONTRACT = "evm.listed-contract"
internal const val CODE_MESSAGE = "evm.personal-message"
private const val CODE_MESSAGE_CHAIN = "evm.personal-message.chain"
internal const val CODE_MESSAGE_HASH = "evm.personal-message.hash"
internal const val MESSAGE_HASH_WARNING = "This message is 32 bytes long, so it may be a hash. A contract such as a Safe can accept its " +
    "signature as approval of a transaction Lensly cannot show."

/** The check the owner ticks for a personal message that is a 32-byte hash, by name. */
internal const val ACK_MESSAGE_HASH = "I understand this signature may approve a transaction Lensly cannot show."
private const val CODE_BIP44_ADDRESS = "evm.bip44-address"

/** The title of a cancel (#2807): a transaction of no value and no calldata to the account that signs it. */
internal const val CANCEL_TITLE = "Cancel Transaction"
internal const val CODE_CANCEL = "evm.cancel"

/**
 * The CAUTION of a cancel (#2807), word for word from the approved frame. [zero] is the zero amount as the Amount row shows it, with the
 * network's coin. It is true in every case shown: the shape fixes value 0 and this account as the recipient, and only one transaction can
 * confirm with this account's nonce [nonce].
 */
private fun cancelWarning(nonce: BigInteger, zero: String): String =
    "Cancel of nonce $nonce. This sends $zero to this same account. It can stop a pending transaction that uses nonce $nonce, but only if " +
        "this one confirms first."

/** Whether [a] and [b] are the same EVM address, in any letter case. */
private fun sameAddress(a: String, b: String): Boolean = Numeric.cleanHexPrefix(a).equals(Numeric.cleanHexPrefix(b), ignoreCase = true)

internal const val SIGN_DATA_TOO_LARGE = "The data to sign is larger than 64 KiB"
internal const val CHAIN_MISMATCH = "The transaction and the request are for different chains."
internal const val NONCE_TOO_LARGE = "The transaction nonce is too large to show"
internal const val CONTRACT_CREATION = "Contract creation is not supported"
internal const val TOKEN_CALL_VALUE = "Token calls must not send native currency"
internal const val NO_NETWORK = "The request does not name a network"
internal const val UNREADABLE_ORIGIN = "The request names an origin with a character Lensly cannot show."
internal const val UNKNOWN_CALL_REFUSAL = "Unknown Contract Call"
internal const val BOUND_PROXY_REFUSAL = "This contract is an upgradeable proxy. Lensly cannot confirm offline that its code is still the " +
    "approved version, so your Proxy Policy refuses it."
internal const val ANY_PROXY_REFUSAL = "This contract is an upgradeable proxy, and your Proxy Policy refuses every proxy."
private const val PROXY_WARNING = "This contract is an upgradeable proxy. Lensly cannot confirm offline that its code is still the " +
    "version the signed list approves."
private const val NETWORK_UNREGISTERED = "This network is not in Lensly's registry, so Lensly cannot check its coin or decimals."
private const val TOKEN_UNREGISTERED = "This contract is not in Lensly's token registry, so Lensly cannot check its name or decimals."
private const val PERSONAL_MESSAGE_WARNING = "The signature proves you hold this account to whoever checks it, and a site can use it to " +
    "act for you. Sign only a message from a site you trust."
private const val PERSONAL_MESSAGE_CHAIN_WARNING = "This signature is valid on every EVM chain, not only the chain the request names."
private const val PERSONAL_MESSAGE_NO_CHAIN_WARNING = "This message names no chain, so its signature is not bound to a network. " +
    "It is valid on every EVM chain."

/** The path of a BIP44 address key, m/44'/60'/0'/0/N (Rabby derives its keys so). N of 0 is account 0's own key, so it is not one. */
private val BIP44_ADDRESS_PATH = Regex("""m/44'/60'/0'/0/[1-9][0-9]*""")
private const val BIP44_ADDRESS_WARNING = "This key is a BIP44 address key, not one of this wallet's accounts. Check its address and path before you sign."
private const val PERSONAL_MESSAGE_TYPE = "Personal Message"
private const val TYPED_DATA_TYPE = "Typed data (EIP-712)"

/** The name a typed-data domain's chain has when it is not in Lensly's network registry. */
private const val UNKNOWN_NETWORK = "Unknown Network"

/** The title and note of a typed-data signature whose domain names no chain. */
private const val ANY_CHAIN_LABEL = "Signature for Any Chain"
private const val ANY_CHAIN_NAME = "Any Chain"
private const val ANY_CHAIN_NOTE = "The domain names no chain ID, so this signature is valid on any chain."
private const val HEADER_CHAIN_ID_REASON = "the header names the network by its chain ID"
private const val CHAINLESS_DOMAIN_CHAIN_ID_REASON = "the signed domain names no chain ID; the header shows Any Chain"
private const val NO_CHAIN_READ_REASON = "Lensly read no chain ID in this request; the header shows Any Chain"
private const val HYPERLIQUID_CHAIN_ID_REASON = "the header names the Hyperliquid network that the message names"

/** The note under a member that a message adds beside its typed fields. The signature does not cover it. */
private const val NOT_SIGNED_NOTE = "Not signed. The signature covers only the typed fields above."

/** The codes and ticks of a typed-data CAUTION or DANGER: its chain, its off-chain product and its action. */
private const val CODE_TYPED_CHAIN = "evm.typed.chain"
private const val CODE_OFF_CHAIN = "evm.typed.off-chain"
private const val CODE_TYPED_ACTION = "evm.typed.action"
private const val ACK_TYPED_CHAIN = "I understand this signature may be valid on another chain."
internal const val ACK_APPROVE_AGENT = "I understand this lets another key act for this account."
private const val ACK_WITHDRAW = "I understand this withdraws funds from this account."
internal const val APPROVE_AGENT_TEXT = "This approves another key to act for this account. Check the agent address and name before you sign."
private const val ACK_MULTI_SIG = "I understand this hands control of this account to other keys."
private const val MULTI_SIG_TEXT = "This hands control of this account to the listed signers. Your own key can no longer act alone. " +
    "Check the signers and the threshold before you sign."
private const val ACK_BUILDER_FEE = "I understand this lets another party take a fee on my orders."
private const val BUILDER_FEE_TEXT = "This lets the builder take a fee of up to the maximum fee rate on every order you place. " +
    "Check the builder address and the maximum fee rate before you sign."
private const val ACK_TOKEN_DELEGATE = "I understand this moves HYPE to or from a validator."
private const val TOKEN_DELEGATE_TEXT = "This stakes HYPE with a validator, or takes it back from one. Staked HYPE is locked for a while. " +
    "Check the validator, the amount and whether it undelegates before you sign."
private const val ACK_SUB_ACCOUNT = "I understand this sends from a sub-account."
private const val SUB_ACCOUNT_TEXT = "This sends from a sub-account, not from the account that signs. Check the sub-account address before you sign."
private const val ACK_SEND_TO_EVM = "I understand this sends funds to another chain, with data that the receiver runs."
private const val SEND_TO_EVM_TEXT = "This sends funds from this account to a recipient on another chain, and passes the data to the receiving contract. " +
    "The recipient may not be you. Check the recipient, the chain and the data before you sign."
private const val WITHDRAW_TEXT = "This withdraws funds from this account. Check the destination and amount before you sign."

/** The row that says a message carries a hash of its action, which Lensly cannot read. */
private const val HASHED_ACTION_LABEL = "Action Details Are Hashed by Hyperliquid and Cannot Be Shown"
private const val HASHED_ACTION_NOTE = "This message carries a hash of the action. Lensly cannot read the action, so it cannot show what it does. " +
    "It can be an order, a transfer into a vault, a transfer between sub-accounts, or another action."

/** The row that names the Hyperliquid network a message is for. Only the mainnet holds real funds. */
private fun hyperliquidNetworkRow(network: HyperliquidNetwork): ReviewRow = ReviewRow(
    "Network",
    DisplayValue.Text(network.label),
    null,
    notes = if (network == HyperliquidNetwork.MAINNET) listOf("This is the live network. It holds real funds.") else emptyList(),
)
private const val L2_FEE_NOTE = "L1 data fee is not computable offline; total may be higher"
private const val DEADLINE_LABEL = "deadline (uint256)"

/** The label of a plain line under a call's details that names a value its steps do not show, and why ([ShownSteps.unshown]). */
private const val STEPS_NOTE_LABEL = "Steps Note"

/** The label of the origin a request names. The request sets it, so the review does not vouch for it. */
private const val CLAIMED_ORIGIN_LABEL = "Claimed by Request (Not Verified)"

private const val GWEI_DECIMALS = 9
private const val ASSUMED_DECIMALS = 18
private const val SELECTOR_BYTES = 4
private const val WORD_BYTES = 32
private val AMOUNT_PARAMS = setOf("amount", "value", "wad")
internal const val VALUE_MISMATCH_REFUSAL =
    "The values of the calls do not add up to the amount the batch sends, so the contract would reject it and Lensly cannot show it."
internal const val UNATTRIBUTED_VALUE_REFUSAL =
    "Lensly cannot tell how this batch splits the amount it sends among its calls, so it cannot show what each call receives."
internal val TOO_DEEP_REFUSAL = "The calls nest deeper than ${ParserLimits.MAX_NESTED_DEPTH} levels, so Lensly cannot show every call."
internal val TOO_MANY_CALLS_REFUSAL = "The transaction holds more than ${ParserLimits.MAX_NESTED_CALLS} calls, so Lensly cannot show every call."
