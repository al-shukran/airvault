package app.airvault.chains.evm.signer

import app.airvault.core.model.ChainId
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.EMPTY_ARRAY_LABEL
import app.airvault.core.model.FieldPath
import app.airvault.core.model.NOT_PRINTABLE_NOTE
import app.airvault.core.model.OUTSIDE_BASIC_LATIN_NOTE
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.Warning
import app.airvault.core.model.boolText
import app.airvault.core.model.dateText
import app.airvault.core.model.outsideBasicLatin
import app.airvault.core.model.printableEscaped
import app.airvault.core.model.utf8Hex
import app.lensly.core.registry.Amounts
import app.lensly.core.registry.Registry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import org.web3j.crypto.Keys

/**
 * The rows and warnings of one typed message (EIP-712) as its review shows them: the domain, the summary of a Permit, Permit2 or EIP-3009 payload, and
 * every field of the message, nested.
 */
internal class TypedPart(
    val domain: List<ReviewRow>,
    val summary: List<ReviewRow>,
    val fields: List<ReviewRow>,
    val warnings: List<Warning>,
    val unknownToken: Boolean,
)

/** Reads [typed] for the review on [chain] (chain ID [chainId]), whose network is named [networkName]. */
internal fun typedPart(
    typed: TypedData,
    registry: Registry,
    chainId: Long,
    chain: ChainId,
    networkName: String,
    /** The name the domain's chain ID row gives it: the request's network, or the off-chain domain that names another chain. */
    domainNetworkName: String = networkName,
    /** The top-level `string` members of the message that hold an address. One that is a valid 0x address is shown as an address. */
    stringAddressMembers: Set<String> = emptySet(),
): TypedPart {
    val domain = typed.fold(EIP712_DOMAIN, typed.domain, TypedRows { path, type, value ->
        domainRow(chain, domainNetworkName, path, type, value)
    })
    val fields = typed.fold(typed.primaryType, typed.message, TypedRows { path, type, value ->
        messageRow(chain, stringAddressMembers, path, type, value)
    })
    val permit = permitSummary(typed, registry, chainId, chain)
    // A primary type named a permit that matches no layout Lensly reads can still grant an allowance, so it is never shown without a warning.
    val unread = if (permit == null && typed.primaryType.contains("permit", ignoreCase = true)) {
        listOf(Warning(Danger.DANGER, CODE_UNREAD_PERMIT, UNREAD_PERMIT_WARNING, acknowledge = ACK_UNREAD_PERMIT))
    } else {
        emptyList()
    }
    // An EIP-3009 authorization moves tokens once signed, whether or not its layout is read, so it always carries the DANGER (#2937). A namespace
    // prefix ("Foo:TransferWithAuthorization") does not hide it (#4035); the layout summary above still reads only the exact names.
    val authorization = if (typed.primaryType.substringAfterLast(':') in TRANSFER_AUTHORIZATION_TYPES) {
        listOf(Warning(Danger.DANGER, CODE_TRANSFER_AUTHORIZATION, TRANSFER_AUTHORIZATION_WARNING, acknowledge = ACK_TRANSFER_AUTHORIZATION))
    } else {
        emptyList()
    }
    return TypedPart(
        domain = domain,
        summary = permit?.rows.orEmpty(),
        fields = fields,
        warnings = permit?.warnings.orEmpty() + unread + authorization,
        unknownToken = permit?.unknownToken == true,
    )
}

/**
 * The review's decoded set of [typed] (FS-656-P1): the path of each value the signed digest covers, reduced from the domain and the message by
 * the same [fold] that hashes them, never from the rows.
 */
internal fun typedPaths(typed: TypedData): List<FieldPath> =
    typed.fold(EIP712_DOMAIN, typed.domain, TypedPaths("eip712.domain")) + typed.fold(typed.primaryType, typed.message, TypedPaths("eip712"))

/** The path of each atomic value under [prefix], and of each empty array, since its length is signed. */
private class TypedPaths(private val prefix: String) : TypedAlgebra<List<FieldPath>> {
    override fun leaf(path: String, type: String, value: TypedValue): List<FieldPath> = listOf(FieldPath("$prefix.$path"))

    override fun struct(path: String, type: String, members: List<Pair<String, List<FieldPath>>>): List<FieldPath> = members.flatMap { it.second }

    override fun array(path: String, type: String, items: List<List<FieldPath>>): List<FieldPath> =
        if (items.isEmpty()) listOf(FieldPath("$prefix.$path")) else items.flatten()
}

internal val STRING_ADDRESS = Regex("0x[0-9a-fA-F]{40}")

/**
 * The rows of a typed struct as the review shows them, reduced by [TypedData.fold]. [leafRow] builds the row of one atomic value. A struct or an
 * array below the message is a header row, "label (type)", and its members or items follow it one level deeper. An empty array shows a "(none)"
 * row under its header, since its length is signed. The message itself is the root, so it has no row of its own.
 */
private class TypedRows(private val leafRow: (path: String, type: String, value: TypedValue) -> ReviewRow) : TypedAlgebra<List<ReviewRow>> {
    override fun leaf(path: String, type: String, value: TypedValue): List<ReviewRow> = listOf(leafRow(path, type, value))

    override fun struct(path: String, type: String, members: List<Pair<String, List<ReviewRow>>>): List<ReviewRow> =
        headerRows(path, type) + members.flatMap { it.second }

    override fun array(path: String, type: String, items: List<List<ReviewRow>>): List<ReviewRow> {
        val none = if (items.isEmpty()) {
            listOf(ReviewRow(EMPTY_ARRAY_LABEL, null, FieldPath("eip712.$path"), depthOf(path) + 1, spokenLabel = "${labelOf(path)}, none"))
        } else {
            emptyList()
        }
        return headerRows(path, type) + none + items.flatten()
    }
}

/** The label of the node at [path]: its member name, or its item index in brackets such as "[2]". */
private fun labelOf(path: String): String =
    if (path.endsWith(']')) path.substring(path.lastIndexOf('[')) else path.substringAfterLast('.')

/** The depth of the node at [path]: one level for each member or item it sits under. */
private fun depthOf(path: String): Int = path.count { it == '.' || it == '[' }

/** The header row of the struct or array at [path], or none for the message, whose path is empty. */
private fun headerRows(path: String, type: String): List<ReviewRow> =
    if (path.isEmpty()) emptyList() else listOf(ReviewRow("${labelOf(path)} ($type)", null, null, depthOf(path)))

/** The row of one value of the message. A top-level `string` member named in [stringAddressMembers] that holds a valid address is shown as one. */
private fun messageRow(chain: ChainId, stringAddressMembers: Set<String>, path: String, type: String, value: TypedValue): ReviewRow {
    val field = FieldPath("eip712.$path")
    val label = "${labelOf(path)} ($type)"
    // A nested path holds a dot or a bracket, which no member name does, so only a top-level member can match here.
    val address = (value as? TypedValue.TextValue)?.value
        ?.takeIf { type == "string" && path in stringAddressMembers && STRING_ADDRESS.matches(it) }
    // The signed value stays the string. Only its display changes: shown as an address row, grouped, in the signed characters and case.
    if (address != null) return ReviewRow(label, DisplayValue.Address(chain, address), field)
    val text = valueText(type, value)
    val shown = if (type == "address") DisplayValue.Address(chain, text) else DisplayValue.Text(text)
    return ReviewRow(label, shown, field, depthOf(path), notes = notesOf(value))
}

/** The row of one domain member, under the name the domain shows it by. Each member of a domain is atomic, so it is a leaf. */
private fun domainRow(chain: ChainId, domainNetworkName: String, path: String, type: String, value: TypedValue): ReviewRow {
    val field = FieldPath("eip712.domain.$path")
    val text = valueText(type, value)
    return when (path) {
        "name" -> ReviewRow("Name", DisplayValue.Text(text), field, notes = notesOf(value))
        "version" -> ReviewRow("Version", DisplayValue.Text(text), field, notes = notesOf(value))
        "chainId" -> ReviewRow("Chain ID", DisplayValue.Text("$text ($domainNetworkName)"), field)
        "verifyingContract" -> ReviewRow("Verifying Contract", DisplayValue.Address(chain, text), field)
        "salt" -> ReviewRow("Salt", DisplayValue.Text(text), field, notes = notesOf(value))
        else -> ReviewRow(path, DisplayValue.Text(text), field, notes = notesOf(value))
    }
}

/** A value as the review reads it: digits, a checksummed address, hex bytes, true or false, or text. */
private fun valueText(type: String, value: TypedValue): String = when (value) {
    is TypedValue.IntValue -> value.value.toString()
    is TypedValue.BytesValue -> if (type == "address") checksumOf(value.bytes) else "0x" + value.bytes.toHex()
    is TypedValue.FlagValue -> boolText(value.value)
    is TypedValue.TextValue -> if (value.value.isEmpty()) "(empty)" else quotedOrHex(value.value)
    is TypedValue.StructValue, is TypedValue.ArrayValue -> error("the parser reads only atomic values here")
}

/**
 * The note a value's row carries: a text the review shows as hex says so under its value, outside the value. A text shown as text that holds a
 * character outside basic Latin says that other text can look the same.
 */
private fun notesOf(value: TypedValue): List<String> {
    val text = (value as? TypedValue.TextValue)?.value ?: return emptyList()
    return when {
        text.isEmpty() -> emptyList()
        printableEscaped(text) == null -> listOf(NOT_PRINTABLE_NOTE)
        outsideBasicLatin(text) -> listOf(OUTSIDE_BASIC_LATIN_NOTE)
        else -> emptyList()
    }
}

/**
 * [text] as a typed review shows a string: in straight double quotes when every character is printable, otherwise its UTF-8 bytes in hex.
 * Hex never starts with a quote, so the two forms never show the same text.
 * A quote inside the string is written as `\"`, so the first quote a reader meets that is not escaped is the closing one.
 */
private fun quotedOrHex(text: String): String = printableEscaped(text)?.let { "\"" + it.replace("\"", "\\\"") + "\"" } ?: utf8Hex(text)

private const val NOT_PRINTABLE_SUFFIX = " (not printable)"
private const val SHOWN_AS_BYTES_SUFFIX = " (shown as bytes)"

/**
 * [text] as a review shows it: the text itself when every character is printable, otherwise its UTF-8 bytes in hex. A backslash, a line
 * break, a tab and the Unicode line and paragraph separators are escaped, so the text stays on one line. Two different strings with no
 * unpaired surrogate never show the same text here, and no caller cuts the text. Every shipped caller gets its text from
 * the typed-data parser, which decodes the input with a strict UTF-8 decoder and refuses a lone surrogate, raw or escaped.
 * " (not printable)" follows only text that fails the printable check. Printable text that ends in either note is shown as its bytes
 * with " (shown as bytes)", so it cannot look like another value and carries a note that is true for it.
 */
internal fun printableOrHex(text: String): String {
    val escaped = printableEscaped(text) ?: return utf8Hex(text) + NOT_PRINTABLE_SUFFIX
    val endsInNote = escaped.endsWith(NOT_PRINTABLE_SUFFIX) || escaped.endsWith(SHOWN_AS_BYTES_SUFFIX)
    return if (endsInNote) utf8Hex(text) + SHOWN_AS_BYTES_SUFFIX else escaped
}

private fun checksumOf(bytes: ByteArray): String = Keys.toChecksumAddress("0x" + bytes.toHex())

/** The rows a Permit or Permit2 payload shows, the warnings they earn, and whether the registry lacks one of its tokens. */
private class PermitRows(val rows: List<ReviewRow>, val warnings: List<Warning>, val unknownToken: Boolean)

/**
 * Collects the summary rows of a payload. Each row names the message field it shows, so the coverage check accounts for it. A token the
 * registry does not hold sets [unknownToken]. A null [chainId] looks up no token, so every token of the payload is unknown.
 */
private class PermitSummary(private val registry: Registry, private val chainId: Long?, private val chain: ChainId) {
    private val rows = ArrayList<ReviewRow>()
    private val warnings = ArrayList<Warning>()
    private var unknownToken = false

    fun address(label: String, address: ByteArray, field: FieldPath?) {
        rows += ReviewRow(label, DisplayValue.Address(chain, checksumOf(address)), field)
    }

    fun text(label: String, text: String, field: FieldPath?) {
        rows += ReviewRow(label, DisplayValue.Text(text), field)
    }

    /** A token row: its name and symbol when the registry holds it, otherwise Unknown token with its address. */
    fun token(label: String, contract: ByteArray, field: FieldPath?): TokenEntry? {
        val address = checksumOf(contract)
        val entry = lookup(contract)
        text(label, if (entry != null) "${entry.name} (${entry.symbol}) $address" else "$UNKNOWN_TOKEN_NAME $address", field)
        return entry
    }

    /** The registry's entry for the token [contract], with no row of its own. A token the registry does not hold sets [unknownToken]. */
    fun lookup(contract: ByteArray): TokenEntry? {
        val entry = chainId?.let { registry.token(it, checksumOf(contract)) }
        if (entry == null) unknownToken = true
        return entry
    }

    /** An amount that moves once, not an allowance: no amount is read as unlimited. An unknown token shows the raw integer. */
    fun transferAmount(label: String, raw: BigInteger, token: TokenEntry?, field: FieldPath) {
        text(label, if (token != null) "${Amounts.format(raw, token.decimals)} ${token.symbol}" else "$raw (decimals unknown)", field)
    }

    /**
     * An amount of [bits] bits. It is unlimited when [ContractCall.isUnlimited] reads it so, or when it is the largest value its type holds.
     * The decimals of a known token format it; an unknown token shows the raw integer.
     */
    fun amount(label: String, raw: BigInteger, bits: Int, token: TokenEntry?, field: FieldPath) {
        val unlimited = ContractCall.isUnlimited(raw) || raw == BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
        val amount = if (token != null) "${Amounts.format(raw, token.decimals)} ${token.symbol}" else "$raw (decimals unknown)"
        text(label, if (unlimited) "Unlimited (raw $raw)" else amount, field)
        if (unlimited) warnings += Warning(Danger.DANGER, CODE_UNLIMITED, unlimitedApprovalWarning(token?.symbol), field, ACK_UNLIMITED)
    }

    fun date(label: String, seconds: BigInteger, field: FieldPath?) {
        text(label, dateText(seconds), field)
    }

    /** A DAI-style `allowed` flag: true grants the spender every token, so it carries the unlimited warning; false grants nothing. */
    fun allowed(label: String, allowed: Boolean, token: TokenEntry?, field: FieldPath) {
        text(label, if (allowed) "Yes, unlimited" else "No", field)
        if (allowed) warnings += Warning(Danger.DANGER, CODE_UNLIMITED, unlimitedApprovalWarning(token?.symbol), field, ACK_UNLIMITED)
    }

    /** A DAI-style expiry: the contract reads 0 as no expiry, so 0 says so instead of a 1970 date that reads as expired. */
    fun expiry(label: String, seconds: BigInteger, field: FieldPath) {
        if (seconds.signum() == 0) text(label, "No expiry", field) else date(label, seconds, field)
    }

    fun build() = PermitRows(rows, warnings, unknownToken)
}

/** The EIP-3009 authorizations: a signature that moves tokens from `from` to `to` with no transaction from the signer. */
private val TRANSFER_AUTHORIZATION_TYPES = setOf("TransferWithAuthorization", "ReceiveWithAuthorization")

/** The members of an EIP-3009 authorization. Both of its primary types share them. */
private val TRANSFER_AUTHORIZATION_LAYOUT: List<Pair<String, String>> = listOf(
    "from" to "address",
    "to" to "address",
    "value" to "uint256",
    "validAfter" to "uint256",
    "validBefore" to "uint256",
    "nonce" to "bytes32",
)

/**
 * The Permit, Permit2 and EIP-3009 layouts a review reads: the members each primary type holds, and the members of the structs it uses. A
 * Permit2 witness transfer has the layout of its plain transfer plus a witness member, whose type and members are free and are shown as rows of
 * the message.
 */
private val PERMIT_LAYOUTS: Map<String, List<Pair<String, String>>> = mapOf(
    "Permit" to listOf(
        "owner" to "address",
        "spender" to "address",
        "value" to "uint256",
        "nonce" to "uint256",
        "deadline" to "uint256",
    ),
    "PermitSingle" to listOf("details" to "PermitDetails", "spender" to "address", "sigDeadline" to "uint256"),
    "PermitBatch" to listOf("details" to "PermitDetails[]", "spender" to "address", "sigDeadline" to "uint256"),
    "PermitTransferFrom" to listOf(
        "permitted" to "TokenPermissions",
        "spender" to "address",
        "nonce" to "uint256",
        "deadline" to "uint256",
    ),
    "PermitBatchTransferFrom" to listOf(
        "permitted" to "TokenPermissions[]",
        "spender" to "address",
        "nonce" to "uint256",
        "deadline" to "uint256",
    ),
    "PermitWitnessTransferFrom" to listOf(
        "permitted" to "TokenPermissions",
        "spender" to "address",
        "nonce" to "uint256",
        "deadline" to "uint256",
    ),
    "PermitBatchWitnessTransferFrom" to listOf(
        "permitted" to "TokenPermissions[]",
        "spender" to "address",
        "nonce" to "uint256",
        "deadline" to "uint256",
    ),
) + TRANSFER_AUTHORIZATION_TYPES.associateWith { TRANSFER_AUTHORIZATION_LAYOUT }

/** The DAI-style `Permit(holder, spender, nonce, expiry, allowed)`, read when a primary type `Permit` lacks the ERC-2612 layout. */
private val DAI_PERMIT_LAYOUT: List<Pair<String, String>> = listOf(
    "holder" to "address",
    "spender" to "address",
    "nonce" to "uint256",
    "expiry" to "uint256",
    "allowed" to "bool",
)

/** The layout key of a DAI-style permit. It is no identifier, so no primary type names it. */
private const val DAI_PERMIT = "Permit (DAI)"

private val PERMIT_NESTED_LAYOUTS: Map<String, List<Pair<String, String>>> = mapOf(
    "PermitDetails" to listOf("token" to "address", "amount" to "uint160", "expiration" to "uint48", "nonce" to "uint48"),
    "TokenPermissions" to listOf("token" to "address", "amount" to "uint256"),
)

/**
 * The summary of a Permit (ERC-2612 or DAI-style), Permit2 or EIP-3009 payload: its token, spender, amount or grant, and deadline, or for EIP-3009
 * its sender, payee, amount and validity. Null for any other
 * payload, and for a payload that lacks a member of the layout of its primary type, so every field of it is still shown and nothing is guessed.
 */
private fun permitSummary(typed: TypedData, registry: Registry, chainId: Long, chain: ChainId): PermitRows? {
    val layout = permitLayoutOf(typed) ?: return null
    // A domain that names no chain is valid on every chain, so its tokens are not looked up on the chain the request is read on.
    val summary = PermitSummary(registry, if (typed.domainChainId == null) null else chainId, chain)
    val message = typed.message.fields
    fun field(path: String) = FieldPath("eip712.$path")
    // A Permit names no token: the token is the contract that verifies it, the domain's verifying contract.
    fun domainToken() = (typed.domain.fields["verifyingContract"] as? TypedValue.BytesValue)?.bytes
        ?.let { summary.token("Token", it, field("domain.verifyingContract")) }
    when (layout) {
        "Permit" -> {
            val token = domainToken()
            summary.address("Owner", bytesOf(message, "owner"), field("owner"))
            summary.address("Spender", bytesOf(message, "spender"), field("spender"))
            summary.amount("Amount", uintOf(message, "value"), bits = 256, token = token, field = field("value"))
            summary.date("Deadline", uintOf(message, "deadline"), field("deadline"))
        }
        DAI_PERMIT -> {
            val token = domainToken()
            summary.address("Spender", bytesOf(message, "spender"), field("spender"))
            summary.allowed("Allowed", flagOf(message, "allowed"), token, field("allowed"))
            summary.expiry("Expiry", uintOf(message, "expiry"), field("expiry"))
        }
        "PermitSingle" -> {
            val details = fieldsOf(message, "details")
            summary.address("Spender", bytesOf(message, "spender"), field("spender"))
            val token = summary.token("Token", bytesOf(details, "token"), field("details.token"))
            summary.amount("Amount", uintOf(details, "amount"), bits = 160, token = token, field = field("details.amount"))
            summary.date("Expires", uintOf(details, "expiration"), field("details.expiration"))
            summary.date("Signature Deadline", uintOf(message, "sigDeadline"), field("sigDeadline"))
        }
        "PermitBatch" -> {
            summary.address("Spender", bytesOf(message, "spender"), field("spender"))
            val details = itemsOf(message, "details")
            details.forEachIndexed { index, item ->
                val fields = (item as TypedValue.StructValue).fields
                val suffix = numbered(index, details.size)
                val path = "details[$index]"
                val token = summary.token("Token$suffix", bytesOf(fields, "token"), field("$path.token"))
                summary.amount("Amount$suffix", uintOf(fields, "amount"), bits = 160, token = token, field = field("$path.amount"))
                summary.date("Expires$suffix", uintOf(fields, "expiration"), field("$path.expiration"))
            }
            summary.date("Signature Deadline", uintOf(message, "sigDeadline"), field("sigDeadline"))
        }
        "PermitTransferFrom", "PermitWitnessTransferFrom" -> {
            summary.address("Spender", bytesOf(message, "spender"), field("spender"))
            val permitted = fieldsOf(message, "permitted")
            val token = summary.token("Token", bytesOf(permitted, "token"), field("permitted.token"))
            summary.amount("Amount", uintOf(permitted, "amount"), bits = 256, token = token, field = field("permitted.amount"))
            summary.date("Deadline", uintOf(message, "deadline"), field("deadline"))
        }
        "PermitBatchTransferFrom", "PermitBatchWitnessTransferFrom" -> {
            summary.address("Spender", bytesOf(message, "spender"), field("spender"))
            val permitted = itemsOf(message, "permitted")
            permitted.forEachIndexed { index, item ->
                val fields = (item as TypedValue.StructValue).fields
                val suffix = numbered(index, permitted.size)
                val path = "permitted[$index]"
                val token = summary.token("Token$suffix", bytesOf(fields, "token"), field("$path.token"))
                summary.amount("Amount$suffix", uintOf(fields, "amount"), bits = 256, token = token, field = field("$path.amount"))
            }
            summary.date("Deadline", uintOf(message, "deadline"), field("deadline"))
        }
        // EIP-3009 names no token: the token is the domain's verifying contract, as for a Permit. Its row is the domain's.
        "TransferWithAuthorization", "ReceiveWithAuthorization" -> {
            val token = (typed.domain.fields["verifyingContract"] as? TypedValue.BytesValue)?.bytes?.let { summary.lookup(it) }
            summary.address("From", bytesOf(message, "from"), field("from"))
            summary.address("To", bytesOf(message, "to"), field("to"))
            summary.transferAmount("Amount", uintOf(message, "value"), token, field("value"))
            summary.date("Valid After", uintOf(message, "validAfter"), field("validAfter"))
            summary.date("Valid Before", uintOf(message, "validBefore"), field("validBefore"))
        }
    }
    return summary.build()
}

/** " 1", " 2" and so on for the items of a list of more than one, and nothing for a list of one. */
private fun numbered(index: Int, count: Int): String = if (count > 1) " ${index + 1}" else ""

/**
 * The layout of [typed]: its primary type when that is a Permit or Permit2 type whose members declare its layout, or [DAI_PERMIT] for a
 * `Permit` that declares the DAI layout instead. Null for any other payload, and when a struct it uses lacks its own layout.
 */
private fun permitLayoutOf(typed: TypedData): String? {
    val nested = PERMIT_NESTED_LAYOUTS.all { (name, members) ->
        typed.types[name]?.let { declaresLayout(typed.types, name, members) } ?: true
    }
    if (!nested) return null
    val primary = typed.primaryType
    val layout = PERMIT_LAYOUTS[primary] ?: return null
    if (declaresLayout(typed.types, primary, layout)) return primary
    return if (primary == "Permit" && declaresLayout(typed.types, primary, DAI_PERMIT_LAYOUT)) DAI_PERMIT else null
}

/** True when the struct [name] declares every member of [layout] with its type. A member beyond the layout does not change the summary. */
private fun declaresLayout(types: Map<String, List<TypedField>>, name: String, layout: List<Pair<String, String>>): Boolean {
    val declared = types[name]?.map { it.name to it.type } ?: return false
    return layout.all { it in declared }
}

private fun fieldsOf(fields: Map<String, TypedValue>, name: String): Map<String, TypedValue> =
    (fields.getValue(name) as TypedValue.StructValue).fields

private fun itemsOf(fields: Map<String, TypedValue>, name: String): List<TypedValue> =
    (fields.getValue(name) as TypedValue.ArrayValue).items

private fun bytesOf(fields: Map<String, TypedValue>, name: String): ByteArray =
    (fields.getValue(name) as TypedValue.BytesValue).bytes

private fun flagOf(fields: Map<String, TypedValue>, name: String): Boolean =
    (fields.getValue(name) as TypedValue.FlagValue).value

private fun uintOf(fields: Map<String, TypedValue>, name: String): BigInteger =
    (fields.getValue(name) as TypedValue.IntValue).value
