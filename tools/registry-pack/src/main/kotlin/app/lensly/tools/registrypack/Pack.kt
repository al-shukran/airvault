package app.lensly.tools.registrypack

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.digests.KeccakDigest
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/** A registry package's content: the entries file and the signed payload share this shape. */
@Serializable
data class PackageDto(
    val formatVersion: Int,
    /** The catalog schema the package needs. The app refuses a package that needs a schema newer than it reads. */
    val minSchemaVersion: Int = 1,
    val sequence: Long,
    val createdAt: String,
    val networks: List<NetworkDto>,
    val tokens: List<TokenDto>,
    /** Optional. Omitted, the app keeps its built-in whitelist. An empty list clears it. */
    val whitelist: List<WhitelistDto>? = null,
    /** Optional. Omitted, the app keeps its built-in denylist. An empty list clears it. Needs minSchemaVersion 2. */
    val denylist: List<DenylistDto>? = null,
    /** Optional. Omitted, the app keeps its built-in wallets. An empty list clears them. Needs minSchemaVersion 2. */
    val wallets: List<WalletDto>? = null,
    /** Optional. Omitted, the app keeps its built-in Solana fee constants. Needs minSchemaVersion 6. */
    val solanaFees: SolanaFeesDto? = null,
    /** The IDs (16 lowercase hex digits) of the signing keys this package revokes. Needs minSchemaVersion 6. Omitted when empty. */
    val revokedKeys: List<String> = emptyList(),
)

/** The network constants behind a Solana review's fee: the base fee of a signature, the default compute units of an instruction, and the cap. */
@Serializable
data class SolanaFeesDto(
    val lamportsPerSignature: Long,
    val defaultUnitsPerInstruction: Long,
    val builtinUnitsPerInstruction: Long,
    val maxUnits: Long,
)

/**
 * One known-dangerous request. It names a selector, a contract on a chain, or both, or a typed-data [primaryType], or a [party]: an
 * address that appears in the request as its spender, operator, sender or recipient. [condition] narrows
 * a selector to the risky calls: UNLIMITED for an unlimited amount, APPROVED for an operator grant of true.
 */
@Serializable
data class DenylistDto(
    val chainId: Long? = null,
    val contract: String? = null,
    val party: String? = null,
    val selector: String? = null,
    val primaryType: String? = null,
    val condition: DenylistCondition = DenylistCondition.ANY,
    val severity: DenylistSeverity,
    val reason: String,
)

@Serializable
enum class DenylistCondition { ANY, UNLIMITED, APPROVED }

/** WARN asks the owner to confirm; BLOCK refuses the request and shows its reason. */
@Serializable
enum class DenylistSeverity { WARN, BLOCK }

/** One online wallet of the Wallet Compatibility Registry, with the code formats the vault reads and writes for it. */
@Serializable
data class WalletDto(
    val name: String,
    val ecosystems: List<String>,
    val formats: List<String>,
    val note: String,
    val limitations: String,
)

/** One contract call the whitelist approves. [selector] must be the Keccak-256 selector of [signature]. */
@Serializable
data class WhitelistDto(
    val chainId: Long,
    val contract: String,
    val selector: String,
    val signature: String,
    val meaning: String,
    val proxy: ProxyDto? = null,
    /** The arguments of the call, in signature order. Their count and types must equal the signature's. */
    val params: List<ParamDto>,
    /** True when the target is an upgradeable proxy, which must then name its [proxy] binding. */
    val upgradeable: Boolean,
)

/**
 * One argument of a whitelisted call: its name, its canonical ABI type, and whether it is a token amount. A tuple argument may name
 * its fields in [components], in field order. Dynamic, array and tuple arguments need minSchemaVersion 3.
 */
@Serializable
data class ParamDto(
    val name: String,
    val type: String,
    val tokenRef: Boolean = false,
    /** Names the fields of the tuple at the base of [type], under any arrays. Omitted when the entry names none. */
    val components: List<ParamDto>? = null,
)

/** The implementation a whitelisted proxy is bound to: its address, its code hash, or both. */
@Serializable
data class ProxyDto(
    val implementationAddress: String? = null,
    val implementationCodeHash: String? = null,
)

@Serializable
data class NetworkDto(
    val chainId: Long,
    val name: String,
    val nativeSymbol: String,
    val nativeDecimals: Int,
    val feeModel: FeeModel,
    val explorerName: String?,
    val testnet: Boolean,
    val featured: Boolean,
    val kind: NetworkKind,
    val parentChainId: Long?,
)

@Serializable
data class TokenDto(
    val chainId: Long,
    val contract: String,
    val symbol: String,
    val name: String,
    val decimals: Int,
)

@Serializable
enum class FeeModel { L1, L2_ROLLUP }

@Serializable
enum class NetworkKind { LAYER_1, LAYER_2 }

/**
 * Builds, checks and signs registry packages. The app reader is `core/registry/update`; the two must agree.
 *
 * File: `LRP2` | u32 big-endian payload length | 8-byte key ID | payload | 64-byte Ed25519 signature.
 * Key ID: the first 8 bytes of the SHA-256 of the signing public key. The app picks its trusted key by this ID.
 * Payload: canonical JSON (sorted keys, no whitespace, entries sorted by chain ID and then contract). The `whitelist`,
 * `denylist` and `wallets` keys are written whenever the source has them, even when empty, because an omitted list means
 * "keep the app's own" and an empty one means "clear it". A package without a whitelist keeps the bytes it had before.
 * Signed message: `LENSLY-REGISTRY-v2\n`, the key ID, then the payload bytes.
 */
internal object Pack {
    const val FORMAT_VERSION = 2
    /** The newest catalog schema the app reads. A package may not need a newer one. */
    const val SCHEMA_VERSION = 6

    /** The schema that adds dynamic, array and tuple arguments, and the names of tuple fields, to whitelist entries. */
    private const val ARGUMENTS_SCHEMA = 3

    /** The schema that adds each network's kind, parent chain and featured flag. */
    private const val NETWORKS_SCHEMA = 4

    /** The schema that adds the denylist's party. */
    private const val PARTY_SCHEMA = 5

    /** The schema that adds the Solana fee constants and the revoked key IDs. */
    private const val FEES_AND_REVOCATION_SCHEMA = 6

    /**
     * The smallest value of each Solana fee constant, the build's own (`SolanaFees.DEFAULT`), and the factor of it that a package may reach
     * at most. A package can raise a fee but never understate one. The app enforces the same bounds; keep the two equal.
     */
    private val FEE_FLOORS = linkedMapOf(
        "lamportsPerSignature" to 5_000L,
        "defaultUnitsPerInstruction" to 200_000L,
        "builtinUnitsPerInstruction" to 3_000L,
        "maxUnits" to 1_400_000L,
    )
    private const val FEE_CEILING_FACTOR = 1_000L

    const val MAX_BYTES = 1 shl 20

    private val MAGIC = "LRP2".toByteArray(StandardCharsets.US_ASCII)
    private val DOMAIN = "LENSLY-REGISTRY-v2\n".toByteArray(StandardCharsets.US_ASCII)
    private const val KEY_ID_OFFSET = 8
    private const val KEY_ID_BYTES = 8
    private const val HEADER_BYTES = KEY_ID_OFFSET + KEY_ID_BYTES
    private const val SIGNATURE_BYTES = 64
    private const val MAX_TEXT = 64
    private const val MAX_MEANING = 240
    private const val MAX_DECIMALS = 36
    private val CONTRACT = Regex("0x[0-9a-f]{40}")
    private val SELECTOR = Regex("0x[0-9a-f]{8}")
    private val KEY_ID = Regex("[0-9a-f]{${KEY_ID_BYTES * 2}}")
    private val CODE_HASH = Regex("0x[0-9a-f]{64}")
    private val json = Json

    /**
     * Builds a signed package from entries JSON. The same entries and seed always give the same bytes. A package may add a
     * revocation only when [recoveryKey] says the seed is a recovery key's: the app refuses one signed by any other. The keys in
     * [standing] (the revocations already in force) may be restated by any key.
     */
    fun build(
        entriesJson: String,
        seed: ByteArray,
        recoveryKey: Boolean = false,
        standing: Set<String> = emptySet(),
    ): Pair<ByteArray, PackageDto> {
        val content = json.decodeFromString<PackageDto>(entriesJson)
        validate(content)
        require(recoveryKey || standing.containsAll(content.revokedKeys)) {
            "only a package signed by a recovery key can add a revocation; pass --pinned with the trusted key list that names this key as " +
                "recovery, or --revoked with the standing list when the package only restates it"
        }
        requireNotSelfRevoking(content, publicKeyOf(seed))
        val bytes = encode(canonicalPayload(content), seed)
        require(bytes.size <= MAX_BYTES) { "package is ${bytes.size} bytes; the limit is $MAX_BYTES" }
        verify(bytes, publicKeyOf(seed)) // refuse to write a package that does not read back
        return bytes to content
    }

    /** Checks the structure, signature, content and canonical form of [bytes], and returns its content. */
    fun verify(bytes: ByteArray, publicKey: ByteArray): PackageDto {
        val payload = open(bytes, publicKey)
        val content = json.decodeFromString<PackageDto>(String(payload, StandardCharsets.UTF_8))
        validate(content)
        requireNotSelfRevoking(content, publicKey)
        require(canonicalPayload(content).contentEquals(payload)) { "payload is not in canonical form" }
        return content
    }

    /** A package that revokes the key that signed it would refuse itself the next time the app reads it. */
    private fun requireNotSelfRevoking(content: PackageDto, publicKey: ByteArray) {
        require(keyIdOf(publicKey).toHex() !in content.revokedKeys) { "a package cannot revoke the key that signed it" }
    }

    fun publicKeyOf(seed: ByteArray): ByteArray =
        Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded

    /** The key ID of [publicKey], as the app derives it: the first [KEY_ID_BYTES] bytes of its SHA-256. */
    fun keyIdOf(publicKey: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(KEY_ID_BYTES)

    /** Canonical payload bytes for [content]. Entries are sorted here, so the order in the source never matters. */
    fun canonicalPayload(content: PackageDto): ByteArray = CanonicalJson.write(
        buildMap {
            put("formatVersion", content.formatVersion)
            put("minSchemaVersion", content.minSchemaVersion)
            put("sequence", content.sequence)
            put("createdAt", content.createdAt)
            put("networks", content.networks.sortedBy { it.chainId }.map(::networkMap))
            put("tokens", content.tokens.sortedWith(compareBy<TokenDto>({ it.chainId }, { it.contract })).map(::tokenMap))
            content.whitelist?.let { put("whitelist", it.sortedWith(WHITELIST_ORDER).map(::whitelistMap)) }
            content.denylist?.let { put("denylist", it.sortedWith(DENYLIST_ORDER).map(::denylistMap)) }
            content.wallets?.let { put("wallets", it.sortedBy { wallet -> wallet.name }.map(::walletMap)) }
            content.solanaFees?.let { put("solanaFees", feesMap(it)) }
            if (content.revokedKeys.isNotEmpty()) put("revokedKeys", content.revokedKeys.sorted())
        },
    ).toByteArray(StandardCharsets.UTF_8)

    private val WHITELIST_ORDER = compareBy<WhitelistDto>({ it.chainId }, { it.contract }, { it.selector })

    private val DENYLIST_ORDER = compareBy<DenylistDto>(
        { it.chainId ?: 0L },
        { it.contract.orEmpty() },
        { it.party.orEmpty() },
        { it.selector.orEmpty() },
        { it.primaryType.orEmpty() },
        { it.condition.name },
        { it.severity.name },
        { it.reason },
    )

    /** The party key is left out when unset, so a package that names no party keeps the canonical bytes it was signed with. */
    private fun denylistMap(entry: DenylistDto): Map<String, Any?> = buildMap {
        put("chainId", entry.chainId)
        put("condition", entry.condition.name)
        put("contract", entry.contract)
        entry.party?.let { put("party", it) }
        put("primaryType", entry.primaryType)
        put("reason", entry.reason)
        put("selector", entry.selector)
        put("severity", entry.severity.name)
    }

    private fun feesMap(fees: SolanaFeesDto): Map<String, Any?> = mapOf(
        "builtinUnitsPerInstruction" to fees.builtinUnitsPerInstruction,
        "defaultUnitsPerInstruction" to fees.defaultUnitsPerInstruction,
        "lamportsPerSignature" to fees.lamportsPerSignature,
        "maxUnits" to fees.maxUnits,
    )

    private fun walletMap(wallet: WalletDto): Map<String, Any?> = mapOf(
        "ecosystems" to wallet.ecosystems,
        "formats" to wallet.formats,
        "limitations" to wallet.limitations,
        "name" to wallet.name,
        "note" to wallet.note,
    )

    private fun whitelistMap(entry: WhitelistDto): Map<String, Any?> = mapOf(
        "chainId" to entry.chainId,
        "contract" to entry.contract,
        "meaning" to entry.meaning,
        "params" to entry.params.map(::paramMap),
        "proxy" to entry.proxy?.let {
            mapOf("implementationAddress" to it.implementationAddress, "implementationCodeHash" to it.implementationCodeHash)
        },
        "selector" to entry.selector,
        "signature" to entry.signature,
        "upgradeable" to entry.upgradeable,
    )

    /** One argument as the payload writes it. The fields it names are written only when it names some, so an entry without them keeps its bytes. */
    private fun paramMap(param: ParamDto): Map<String, Any?> = buildMap<String, Any?> {
        put("name", param.name)
        put("tokenRef", param.tokenRef)
        put("type", param.type)
        param.components?.let { put("components", it.map(::paramMap)) }
    }

    private fun networkMap(network: NetworkDto): Map<String, Any?> = mapOf(
        "chainId" to network.chainId,
        "explorerName" to network.explorerName,
        "feeModel" to network.feeModel.name,
        "featured" to network.featured,
        "kind" to network.kind.name,
        "name" to network.name,
        "nativeDecimals" to network.nativeDecimals,
        "nativeSymbol" to network.nativeSymbol,
        "parentChainId" to network.parentChainId,
        "testnet" to network.testnet,
    )

    private fun tokenMap(token: TokenDto): Map<String, Any?> = mapOf(
        "chainId" to token.chainId,
        "contract" to token.contract,
        "decimals" to token.decimals,
        "name" to token.name,
        "symbol" to token.symbol,
    )

    private fun validate(content: PackageDto) {
        require(content.formatVersion == FORMAT_VERSION) { "formatVersion must be $FORMAT_VERSION" }
        require(content.minSchemaVersion in 1..SCHEMA_VERSION) { "minSchemaVersion must be 1 to $SCHEMA_VERSION" }
        require(content.sequence >= 1) { "sequence must be at least 1" }
        try {
            LocalDate.parse(content.createdAt)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("createdAt must be an ISO date (yyyy-mm-dd): ${content.createdAt}")
        }
        require(content.networks.map { it.chainId }.distinct().size == content.networks.size) {
            "a network chainId appears more than once"
        }
        for (network in content.networks) {
            require(network.chainId > 0) { "network chainId must be positive: ${network.chainId}" }
            // Release builds never see a testnet (RegistryLoader), so a package cannot add one.
            require(!network.testnet) { "network ${network.chainId}: a package cannot add a testnet" }
            require((network.kind == NetworkKind.LAYER_2) == (network.parentChainId != null)) {
                "network ${network.chainId}: a Layer 2 needs a parent chain, and a Layer 1 has none"
            }
            network.parentChainId?.let { parent ->
                require(content.networks.none { it.chainId == parent && it.kind != NetworkKind.LAYER_1 }) {
                    "network ${network.chainId}: parent chain $parent must be a Layer 1"
                }
            }
            requireText("network ${network.chainId} name", network.name)
            requireText("network ${network.chainId} nativeSymbol", network.nativeSymbol)
            // Lensly refuses a symbol with a space, which could spell another token's full address or the words of a pool (#2547).
            require(' ' !in network.nativeSymbol) { "network ${network.chainId} nativeSymbol must hold no space" }
            require(network.nativeDecimals in 0..MAX_DECIMALS) {
                "network ${network.chainId} nativeDecimals must be 0 to $MAX_DECIMALS"
            }
            network.explorerName?.let { requireText("network ${network.chainId} explorerName", it) }
        }
        require(content.tokens.map { it.chainId to it.contract }.distinct().size == content.tokens.size) {
            "a token appears more than once"
        }
        for (token in content.tokens) {
            require(token.chainId > 0) { "token chainId must be positive: ${token.chainId}" }
            require(CONTRACT.matches(token.contract)) {
                "token contract must be 0x followed by 40 lowercase hex digits: ${token.contract}"
            }
            requireText("token ${token.contract} symbol", token.symbol)
            require(' ' !in token.symbol) { "token ${token.contract} symbol must hold no space" }
            requireText("token ${token.contract} name", token.name)
            require(token.decimals in 0..MAX_DECIMALS) {
                "token ${token.contract} decimals must be 0 to $MAX_DECIMALS"
            }
        }
        val approvals = content.whitelist.orEmpty().map { Triple(it.chainId, it.contract, it.selector) }
        require(approvals.distinct().size == approvals.size) {
            "a whitelist entry appears more than once (same chainId, contract and selector)"
        }
        for (entry in content.whitelist.orEmpty()) {
            require(entry.chainId > 0) { "whitelist chainId must be positive: ${entry.chainId}" }
            require(CONTRACT.matches(entry.contract)) {
                "whitelist contract must be 0x followed by 40 lowercase hex digits: ${entry.contract}"
            }
            val (_, types) = requireNotNull(AbiSyntax.signature(entry.signature)) {
                "whitelist signature must be a canonical ABI signature the app accepts, such as name(type,type): ${entry.signature}"
            }
            require(SELECTOR.matches(entry.selector) && entry.selector == selectorOf(entry.signature)) {
                "whitelist selector ${entry.selector} is not the Keccak-256 selector of ${entry.signature}"
            }
            requireText("whitelist ${entry.signature} meaning", entry.meaning, MAX_MEANING)
            require(entry.params.size == types.size) {
                "whitelist ${entry.signature}: params must name every argument"
            }
            entry.params.forEachIndexed { index, param -> validateParam(entry.signature, param, types[index], top = true) }
            require(!entry.upgradeable || entry.proxy != null) {
                "whitelist ${entry.signature}: an upgradeable entry must name its proxy binding"
            }
            require(entry.upgradeable || entry.proxy == null) {
                "whitelist ${entry.signature}: a proxy binding belongs to an upgradeable entry"
            }
            entry.proxy?.let { proxy ->
                require(proxy.implementationAddress != null || proxy.implementationCodeHash != null) {
                    "whitelist ${entry.signature}: a proxy names its implementation, its code hash, or both"
                }
                proxy.implementationAddress?.let {
                    require(CONTRACT.matches(it)) {
                        "implementation address must be 0x followed by 40 lowercase hex digits: $it"
                    }
                }
                proxy.implementationCodeHash?.let {
                    require(CODE_HASH.matches(it)) {
                        "implementation code hash must be 0x followed by 64 lowercase hex digits"
                    }
                }
            }
        }
        // A dynamic, array or tuple argument, or a named tuple field, needs schema 3. The application refuses it at schema 2.
        val needsArgumentSchema = content.whitelist.orEmpty().any { entry ->
            entry.params.any { param -> param.components != null || AbiSyntax.type(param.type) !is AbiType.Atomic }
        }
        require(!needsArgumentSchema || content.minSchemaVersion >= ARGUMENTS_SCHEMA) {
            "a whitelist entry with dynamic, array or tuple arguments needs minSchemaVersion $ARGUMENTS_SCHEMA"
        }
        require(content.networks.isEmpty() || content.minSchemaVersion >= NETWORKS_SCHEMA) {
            "a package with networks needs minSchemaVersion $NETWORKS_SCHEMA"
        }
        require(content.denylist.orEmpty().none { it.party != null } || content.minSchemaVersion >= PARTY_SCHEMA) {
            "a denylist party needs minSchemaVersion $PARTY_SCHEMA"
        }
        require(
            (content.solanaFees == null && content.revokedKeys.isEmpty()) || content.minSchemaVersion >= FEES_AND_REVOCATION_SCHEMA,
        ) { "Solana fees and revoked keys need minSchemaVersion $FEES_AND_REVOCATION_SCHEMA" }
        content.solanaFees?.let { fees ->
            val values = mapOf(
                "lamportsPerSignature" to fees.lamportsPerSignature,
                "defaultUnitsPerInstruction" to fees.defaultUnitsPerInstruction,
                "builtinUnitsPerInstruction" to fees.builtinUnitsPerInstruction,
                "maxUnits" to fees.maxUnits,
            )
            for ((name, floor) in FEE_FLOORS) {
                require(values.getValue(name) in floor..floor * FEE_CEILING_FACTOR) {
                    "Solana fees: $name must be $floor to ${floor * FEE_CEILING_FACTOR}"
                }
            }
        }
        require(content.revokedKeys.all { KEY_ID.matches(it) } && content.revokedKeys.distinct().size == content.revokedKeys.size) {
            "a revoked key is a key ID of 16 lowercase hex digits, listed once"
        }
        val newLists = content.denylist != null || content.wallets != null
        require(!newLists || content.minSchemaVersion >= 2) { "a denylist or wallets list needs minSchemaVersion 2" }
        content.denylist?.forEachIndexed { index, entry -> validateDenylist(index + 1, entry) }
        content.wallets?.let { wallets ->
            require(wallets.map { it.name }.distinct().size == wallets.size) { "a wallet appears more than once (same name)" }
            wallets.forEach(::validateWallet)
        }
    }

    /**
     * Checks one argument against its type in the signature, as the application does. A token amount is a top-level uint. A tuple that
     * names its fields names each one with the type the tuple gives it, and a field can be neither a token amount nor unnamed.
     */
    private fun validateParam(signature: String, param: ParamDto, type: AbiType, top: Boolean) {
        val what = "whitelist $signature: param ${param.name}"
        requireText("whitelist $signature param name", param.name)
        require(param.type == type.canonical) { "$what must be ${type.canonical}" }
        require(!param.tokenRef || (top && type is AbiType.Atomic && type.canonical.startsWith("uint"))) {
            "$what: only a top-level uint can be a token amount"
        }
        param.components?.let { fields ->
            var base = type
            while (base is AbiType.ArrayOf) base = base.element
            val tuple = requireNotNull(base as? AbiType.TupleOf) { "$what names components, but ${type.canonical} is not a tuple" }
            require(fields.size == tuple.components.size) {
                "$what names ${fields.size} components for ${tuple.components.size} fields"
            }
            fields.forEachIndexed { index, field -> validateParam(signature, field, tuple.components[index], top = false) }
        }
    }

    private fun validateDenylist(number: Int, entry: DenylistDto) {
        val what = "denylist entry $number"
        entry.chainId?.let { require(it > 0) { "$what: chainId must be positive: $it" } }
        entry.contract?.let {
            require(entry.chainId != null) { "$what: a contract needs a chainId" }
            require(CONTRACT.matches(it)) { "$what: contract must be 0x followed by 40 lowercase hex digits: $it" }
        }
        entry.selector?.let {
            require(SELECTOR.matches(it)) { "$what: selector must be 0x and 8 lowercase hex digits: $it" }
        }
        entry.party?.let { require(CONTRACT.matches(it)) { "$what: party must be 0x followed by 40 lowercase hex digits: $it" } }
        entry.primaryType?.let { requireText("$what primaryType", it) }
        require(entry.selector != null || entry.contract != null || entry.primaryType != null || entry.party != null) {
            "$what names a selector, a contract, a party or a primaryType"
        }
        require(entry.primaryType == null || entry.selector == null) { "$what names a selector or a primaryType, not both" }
        require(entry.condition == DenylistCondition.ANY || entry.selector != null) {
            "$what: only a selector can name an amount or an approval"
        }
        requireText("$what reason", entry.reason, MAX_MEANING)
    }

    private fun validateWallet(wallet: WalletDto) {
        val name = wallet.name
        requireText("wallet name", name)
        require(wallet.ecosystems.isNotEmpty()) { "wallet $name names no ecosystem" }
        wallet.ecosystems.forEach { requireText("wallet $name ecosystem", it) }
        require(wallet.formats.isNotEmpty()) { "wallet $name names no code format" }
        wallet.formats.forEach { requireText("wallet $name format", it) }
        requireText("wallet $name note", wallet.note, MAX_MEANING)
        requireText("wallet $name limitations", wallet.limitations, MAX_MEANING)
    }

    /** Non-blank, at most [max] characters, and no control or format characters (no spoofing marks). */
    private fun requireText(what: String, value: String, max: Int = MAX_TEXT) {
        require(
            value.isNotBlank() &&
                value.length <= max &&
                value.none { it.category == CharCategory.CONTROL || it.category == CharCategory.FORMAT },
        ) { "$what must be 1 to $max printable characters" }
    }

    private fun encode(payload: ByteArray, seed: ByteArray): ByteArray {
        val keyId = keyIdOf(publicKeyOf(seed))
        val message = DOMAIN + keyId + payload
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(seed, 0))
        signer.update(message, 0, message.size)
        return ByteBuffer.allocate(HEADER_BYTES + payload.size + SIGNATURE_BYTES)
            .put(MAGIC)
            .putInt(payload.size)
            .put(keyId)
            .put(payload)
            .put(signer.generateSignature())
            .array()
    }

    private fun open(bytes: ByteArray, publicKey: ByteArray): ByteArray {
        require(bytes.size <= MAX_BYTES) { "package is larger than $MAX_BYTES bytes" }
        require(bytes.size > HEADER_BYTES + SIGNATURE_BYTES) { "package is truncated" }
        require(bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            "not a version $FORMAT_VERSION registry package (magic ${String(MAGIC, StandardCharsets.US_ASCII)} expected)"
        }
        val declared = ByteBuffer.wrap(bytes, MAGIC.size, 4).int.toLong() and 0xffffffffL
        require(declared == (bytes.size - HEADER_BYTES - SIGNATURE_BYTES).toLong()) {
            "payload length does not match the file size"
        }
        val keyId = bytes.copyOfRange(KEY_ID_OFFSET, HEADER_BYTES)
        require(keyId.contentEquals(keyIdOf(publicKey))) { "package is signed with another key (key ID ${keyId.toHex()})" }
        val payload = bytes.copyOfRange(HEADER_BYTES, bytes.size - SIGNATURE_BYTES)
        val signature = bytes.copyOfRange(bytes.size - SIGNATURE_BYTES, bytes.size)
        val message = DOMAIN + keyId + payload
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
        verifier.update(message, 0, message.size)
        require(verifier.verifySignature(signature)) { "signature does not verify with this public key" }
        return payload
    }
}

/** The Function Selector of [signature]: the first four bytes of its Keccak-256 hash, as 0x and 8 lowercase hex digits. */
internal fun selectorOf(signature: String): String {
    val input = signature.toByteArray(StandardCharsets.US_ASCII)
    val digest = KeccakDigest(256)
    digest.update(input, 0, input.size)
    val hash = ByteArray(32)
    digest.doFinal(hash, 0)
    return "0x" + hash.copyOf(4).toHex()
}

internal fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

internal fun String.hexToBytes(): ByteArray {
    val hex = trim()
    require(hex.length % 2 == 0 && hex.all { it.digitToIntOrNull(16) != null }) { "not hexadecimal" }
    return ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
