package app.lumio.market.sign.message

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EIP712_DOMAIN
import app.airvault.chains.evm.signer.TypedAlgebra
import app.airvault.chains.evm.signer.TypedData
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.evm.signer.TypedValue
import app.airvault.chains.evm.signer.fold
import app.airvault.core.model.NOT_PRINTABLE_NOTE
import app.airvault.core.model.printableEscaped
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.approval.Permit
import java.math.BigInteger
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric

private const val TYPED_WARNING = "Lumio cannot check what this signature allows. It can be used later, with no further request to you."
/** Shown instead of [TYPED_WARNING] for a Known permit of 0 (decision 2026-12-17): Lumio has read it and it grants nothing. */
internal const val PERMIT_ZERO_WARNING = "This signature sets an allowance to 0. It removes the permission; it does not give a new one."
private val TYPED_NOTES = listOf(
    "Values are shown as they are signed. Token amounts are in the token's smallest unit.",
    "Check the fields on Lensly before you sign.",
)
private const val ANY_CHAIN = "Any Chain"

/**
 * Reads an `eth_signTypedData_v4` of the account at [accountIndex] of the wallet with [fingerprint], on the connected network called
 * [networkName]. The sheet, the request and the digest the reply is checked against all come from the same document bytes.
 * [mayAddSignatureKeys] is true when the wallet's Lensly may add keys to its signature responses (pairing feature 2).
 */
fun readTypedData(request: SiteRequest.TypedData, networkName: String, accountIndex: Int, fingerprint: Long, mayAddSignatureKeys: Boolean = false): SignReading {
    val host = request.origin.shown
    val unreadable = SignReading.Refused(SignRefusal.unreadable(host))
    val document = documentOf(request.params.getOrNull(1)) ?: return unreadable
    val eth = ethRequest(ByteArray(16), request.account, accountIndex, fingerprint, request.chainId, DataType.TYPED_DATA, document, host)
    val typed = (readAsLensly(eth)?.typed as? TypedDataParser.Result.Ok)?.data ?: return unreadable
    val domainChain = typed.domainChainId
    if (domainChain != null && domainChain != BigInteger.valueOf(request.chainId)) {
        return SignReading.Refused(SignRefusal.otherNetwork(host, domainChain, networkName))
    }
    val signing = EvmSignBytes(
        request.account, accountIndex, fingerprint, request.chainId, DataType.TYPED_DATA, document, typed.digest(), host, mayAddSignatureKeys,
    )
    return SignReading.Ready(signing, sheetOf(typed, host, if (domainChain == null) ANY_CHAIN else networkName, permitOfZero(document, request)))
}

/** The bytes of the document a site sent, as a JSON string or as the object itself. */
internal fun documentOf(param: JsonElement?): ByteArray? = when {
    param is JsonObject -> utf8Of(param.toString())
    param is JsonPrimitive && param.isString -> utf8Of(param.content)
    else -> null
}

/** True when [document] removes a permission: a Known permit (EIP-2612 or Permit2) of amount 0, or a DAI-style permit with "allowed" false. A Known DAI-style permit (allowed) grants everything. */
private fun permitOfZero(document: ByteArray, request: SiteRequest.TypedData): Boolean =
    ((Permit.read(document, request.account, request.chainId) as? Permit.Read.Known)?.permit?.amount)?.signum() == 0 ||
        Permit.removesPermission(document, request.account, request.chainId)

private fun sheetOf(typed: TypedData, host: String, network: String, permitOfZero: Boolean): TypedDataSheet {
    var signingFor: SignField? = null
    var verifyingContract: String? = null
    val domain = ArrayList<SignField>()
    for (member in typed.types.getValue(EIP712_DOMAIN)) {
        val value = typed.domain.fields.getValue(member.name)
        when {
            member.name == "name" && member.type == "string" -> signingFor = fieldOf(member.name, member.type, value)
            // The parser refuses a verifying contract of another type.
            member.name == "verifyingContract" -> verifyingContract = fieldOf(member.name, member.type, value).value
            // The network row says the chain.
            member.name == "chainId" -> Unit
            else -> domain += fieldOf(member.name, member.type, value)
        }
    }
    return TypedDataSheet(
        title = "Sign a Request from $host?",
        warnings = listOf(if (permitOfZero) PERMIT_ZERO_WARNING else TYPED_WARNING),
        network = network,
        signingFor = signingFor,
        verifyingContract = verifyingContract,
        domain = domain,
        primaryType = typed.primaryType,
        fields = typed.fold(typed.primaryType, typed.message, Fields),
        notes = TYPED_NOTES,
    )
}

/** Every value of the message as one field, in the order it is hashed. An empty struct or array is signed too, so it has a field. */
private object Fields : TypedAlgebra<List<SignField>> {
    override fun leaf(path: String, type: String, value: TypedValue) = listOf(fieldOf(path, type, value))

    override fun struct(path: String, type: String, members: List<Pair<String, List<SignField>>>) =
        members.flatMap { it.second }.ifEmpty { empty(path, "{}") }

    override fun array(path: String, type: String, items: List<List<SignField>>) = items.flatten().ifEmpty { empty(path, "[]") }

    private fun empty(path: String, value: String) = listOf(SignField(path, value, SignField.Kind.EMPTY))
}

private fun fieldOf(name: String, type: String, value: TypedValue): SignField = when (value) {
    is TypedValue.IntValue -> SignField(name, value.value.toString(), SignField.Kind.NUMBER)
    is TypedValue.FlagValue -> SignField(name, value.value.toString(), SignField.Kind.BOOL)
    is TypedValue.BytesValue -> if (type == "address") {
        SignField(name, Keys.toChecksumAddress(Numeric.toHexString(value.bytes)), SignField.Kind.ADDRESS)
    } else {
        SignField(name, Numeric.toHexString(value.bytes), SignField.Kind.BYTES)
    }
    // Line breaks are escaped, so one value cannot pass for the fields after it. A text with a character that cannot be seen is shown as bytes.
    is TypedValue.TextValue -> printableEscaped(value.value)?.let { SignField(name, it, SignField.Kind.TEXT) }
        ?: SignField(name, Numeric.toHexString(value.value.toByteArray(Charsets.UTF_8)), SignField.Kind.BYTES, NOT_PRINTABLE_NOTE)
    is TypedValue.StructValue, is TypedValue.ArrayValue -> error("A struct or an array is not one value.")
}
