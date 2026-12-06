package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.airvault.core.model.checked
import app.airvault.core.model.text
import app.airvault.core.signer.EcdsaSignature
import app.lensly.core.evm.TypedDataSigner
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.Registry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.ur.PathStep
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.web3j.crypto.Hash

/**
 * FS-656 property 1 for EVM typed data (EIP-712): the digest that gets signed is rebuilt from the fields the review shows (its rows), and
 * nothing else. The values come from the decoded document. The rebuild uses [Eip712Reference], an encoder written
 * for these tests from the EIP-712 rules, not the encoder of [TypedData]. The review also shows the domain separator and the message hash
 * it signs over, so the rebuilt hashes must equal those two rows.
 *
 * Covered here: a Permit, the Permit2 layouts (single, transfer and batch), a permit whose domain names no chain, a mail message with a
 * chain-only domain, an EIP-3009 transfer with a bytes32 nonce, a struct inside an array, a bytes20 value, a domain with a salt, and signed
 * integers (int8 and int256, at their bounds and below zero).
 */
class EvmTypedDataSignedBytesFromReviewTest {
    private val builder = EvmReviewBuilder(REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) }, ProxyPolicy.DEFAULT, UnknownCallPolicy.WARN)

    @Test
    fun everyTypedDataFixtureIsRebuiltFromItsReviewedFields() {
        for ((name, json) in fixtures()) {
            val typed = typedOf(json)
            val reviewed = reviewOf(json)
            val reference = Eip712Reference(typed, reviewed.coveredFields())
            assertContentEquals(signedDigest(typed), reference.digest(), "$name: rebuilt digest differs")
            assertEquals(hashText(reference.domainSeparator()), reviewed.valueOf(DOMAIN_HASH_LABEL), "$name: the domain separator row differs")
            assertEquals(hashText(reference.messageHash()), reviewed.valueOf(MESSAGE_HASH_LABEL), "$name: the message hash row differs")
        }
    }

    /** The check has teeth: a signed field the review leaves out is named, and the digest cannot be rebuilt without it. */
    @Test
    fun aSignedFieldTheReviewLeavesOutIsNamedAndNotRebuilt() {
        val json = permitJson()
        val covered = reviewOf(json).coveredFields() - FieldPath("eip712.nonce")
        val refused = assertFailsWith<IllegalStateException> { Eip712Reference(typedOf(json), covered).digest() }
        assertTrue(refused.message.orEmpty().contains("eip712.nonce"), refused.message)
    }

    /** A reviewed value that changes changes the rebuilt digest: one more unit of the Permit amount. */
    @Test
    fun aChangedReviewedValueChangesTheRebuiltDigest() {
        val changed = permitJson(value = "1000001")
        val rebuilt = Eip712Reference(typedOf(changed), reviewOf(changed).coveredFields()).digest()
        assertFalse(rebuilt.contentEquals(signedDigest(typedOf(permitJson()))), "a changed amount rebuilds the same digest")
    }

    /** The guard sees the full set: without any one exclusion, the review of each fixture blocks the request. */
    @Test
    fun removingAnyExclusionBlocksTheReview() {
        for ((name, json) in fixtures()) {
            val reviewed = reviewOf(json)
            assertTrue(reviewed.coverage.excluded.isNotEmpty(), "$name: names no exclusion")
            for (field in reviewed.coverage.excluded.keys) {
                val without = reviewed.copy(coverage = Coverage(reviewed.coverage.decoded, reviewed.coverage.excluded - field)).checked()
                assertTrue(
                    without.warnings.any { it.code == "coverage" && it.level == Danger.BLOCK },
                    "$name: removing the exclusion of ${field.value} does not block",
                )
            }
        }
    }

    /** The only exclusion of a typed data review is its chain ID. Nothing else is left out. */
    @Test
    fun theOnlyExclusionOfEveryTypedDataReviewIsTheChainId() {
        for ((name, json) in fixtures()) {
            assertEquals(setOf(FieldPath("evm.chainId")), reviewOf(json).coverage.excluded.keys, "$name: the exclusions differ")
        }
    }

    /**
     * The chain ID exclusion gives a reason that is true for its fixture (#2247): a domain that names no chain says so and that the header
     * shows Any Chain, and the header does; a domain that names a chain gets the header reason. The fixtures hold both kinds.
     */
    @Test
    fun theChainIdExclusionReasonIsTrueForItsDomain() {
        val kinds = HashSet<Boolean>()
        for ((name, json) in fixtures()) {
            val review = reviewOf(json)
            val chainless = typedOf(json).domainChainId == null
            kinds += chainless
            val reason = review.coverage.excluded[FieldPath("evm.chainId")]
            if (chainless) {
                assertEquals(CHAINLESS_DOMAIN_REASON, reason, "$name: the chain ID reason differs")
                assertEquals("Any Chain", review.network.name, "$name: the header does not show Any Chain")
            } else {
                assertEquals(HEADER_REASON, reason, "$name: the chain ID reason differs")
                assertNotEquals("Any Chain", review.network.name, "$name: the header shows Any Chain")
            }
        }
        assertEquals(setOf(true, false), kinds, "the fixtures do not hold both a chainless domain and a domain with a chain")
    }

    /** A signed integer shows its signed value: a negative one keeps its minus sign. The rebuild of its bytes is in the fixture test. */
    @Test
    fun aSignedIntegerShowsItsSignedValue() {
        for ((type, value) in signedIntegers()) {
            assertEquals(value, reviewOf(signedJson(type, value)).valueOf("delta ($type)"), "$type $value: the row shows another value")
        }
    }

    /** The review of [json] on the request's chain. */
    private fun reviewOf(json: String): Review = assertIs<EvmReviewResult.Ok>(builder.review(requestOf(json), OWNER)).review

    /** Every field a row shows (in its facts, sections or network). An exclusion names a field the review leaves out, so it does not count. */
    private fun Review.coveredFields(): Set<FieldPath> =
        (facts + sections.flatMap { it.rows } + listOfNotNull(network.row)).mapNotNullTo(HashSet()) { it.field }

    /** The value of the one row labelled [label]. */
    private fun Review.valueOf(label: String): String = sections.flatMap { it.rows }.single { it.label == label }.value.text()

    /** The digest the signer hashes for [typed]: the digest [TypedDataSigner] passes to its key. */
    private fun signedDigest(typed: TypedData): ByteArray {
        var digest: ByteArray? = null
        TypedDataSigner.signatureOf(typed) { hash ->
            digest = hash
            EcdsaSignature(ByteArray(32), ByteArray(32), 0)
        }
        return checkNotNull(digest)
    }

    private fun typedOf(json: String): TypedData =
        assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(json.toByteArray(StandardCharsets.UTF_8))).data

    private fun requestOf(json: String): ParsedRequest = EvmRequestParser.parsedOf(
        EthSignRequest(
            requestId = null,
            signData = json.toByteArray(StandardCharsets.UTF_8),
            dataType = DataType.TYPED_DATA,
            chainId = 1L,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "dapp.example",
        ),
    )

    /**
     * An EIP-712 encoder written for these tests from the standard: encodeType, typeHash, encodeData, hashStruct, the domain separator and
     * the digest. It reads each value from the decoded document. A leaf whose field [covered] does not hold stops the rebuild, and the
     * exception names the path. Arrays are hashed as the concatenation of their encoded items.
     */
    private class Eip712Reference(private val typed: TypedData, private val covered: Set<FieldPath>) {
        fun digest(): ByteArray = keccak(byteArrayOf(0x19, 0x01) + domainSeparator() + messageHash())

        fun domainSeparator(): ByteArray = hashStruct("EIP712Domain", typed.domain, "domain")

        fun messageHash(): ByteArray = hashStruct(typed.primaryType, typed.message, "")

        private fun hashStruct(type: String, value: TypedValue.StructValue, path: String): ByteArray =
            keccak(keccak(encodeType(type).toByteArray(StandardCharsets.UTF_8)) + encodeData(type, value, path))

        /** The type of [type] and the struct types it uses, each in its own form, the struct types sorted by name. */
        private fun encodeType(type: String): String {
            val referenced = sortedSetOf<String>()
            fun collect(name: String) {
                for (member in typed.types.getValue(name)) {
                    val base = member.type.substringBefore('[')
                    if (base in typed.types && referenced.add(base)) collect(base)
                }
            }
            collect(type)
            referenced.remove(type)
            return (listOf(type) + referenced).joinToString("") { name ->
                typed.types.getValue(name).joinToString(",", "$name(", ")") { "${it.type} ${it.name}" }
            }
        }

        private fun encodeData(type: String, value: TypedValue.StructValue, path: String): ByteArray =
            typed.types.getValue(type).fold(ByteArray(0)) { acc, member ->
                acc + encodeValue(member.type, value.fields.getValue(member.name), memberPath(path, member.name))
            }

        private fun encodeValue(type: String, value: TypedValue, path: String): ByteArray = when {
            type.endsWith("]") -> {
                val element = type.substringBeforeLast('[')
                val items = (value as TypedValue.ArrayValue).items
                keccak(items.withIndex().fold(ByteArray(0)) { acc, (index, item) -> acc + encodeValue(element, item, "$path[$index]") })
            }
            type in typed.types -> hashStruct(type, value as TypedValue.StructValue, path)
            else -> leaf(type, value, path)
        }

        private fun leaf(type: String, value: TypedValue, path: String): ByteArray {
            val field = FieldPath("eip712.$path")
            check(field in covered) { "signed field ${field.value} is not among the reviewed fields" }
            return when {
                type == "string" -> keccak((value as TypedValue.TextValue).value.toByteArray(StandardCharsets.UTF_8))
                type == "bytes" -> keccak((value as TypedValue.BytesValue).bytes)
                type == "bool" -> word(if ((value as TypedValue.FlagValue).value) BigInteger.ONE else BigInteger.ZERO)
                type == "address" -> ByteArray(12) + (value as TypedValue.BytesValue).bytes
                type.startsWith("bytes") -> (value as TypedValue.BytesValue).bytes.copyOf(32)
                type.startsWith("uint") -> word((value as TypedValue.IntValue).value)
                type.startsWith("int") -> signedWord((value as TypedValue.IntValue).value, type.removePrefix("int").toInt())
                else -> error("the reference encoder has no rule for $type")
            }
        }

        /** An intN as one 32-byte word in two's complement. The value must fit N bits: a negative one is 2^256 less its magnitude. */
        private fun signedWord(value: BigInteger, bits: Int): ByteArray {
            val half = BigInteger.ONE.shiftLeft(bits - 1)
            require(value >= half.negate() && value < half) { "the value does not fit int$bits" }
            return word(value.mod(TWO_256))
        }

        /** A uint256 as one 32-byte word, big-endian. */
        private fun word(value: BigInteger): ByteArray {
            require(value.signum() >= 0 && value.bitLength() <= 256) { "the reference encodes uint256 values only" }
            val raw = value.toByteArray().takeLast(32).toByteArray()
            return ByteArray(32 - raw.size) + raw
        }

        private fun memberPath(path: String, name: String): String = if (path.isEmpty()) name else "$path.$name"

        private fun keccak(bytes: ByteArray): ByteArray = Hash.sha3(bytes)
    }

    private fun fixtures(): List<Pair<String, String>> = listOf(
        "an ERC-2612 permit" to permitJson(),
        "a Permit2 single permit with a nested struct and an extra member" to permitSingleWithMemoJson(),
        "a Permit2 signature transfer with a nested struct" to permitTransferFromJson(),
        "a Permit2 batch transfer with an array of structs" to permitBatchTransferFromJson(),
        "a permit whose domain names no chain" to chainlessPermitJson(),
        "a mail message under a domain with a chain ID only" to mailJson(),
        "an EIP-3009 transfer with a bytes32 nonce" to transferWithAuthorizationJson(),
        "a struct inside an array" to nestedRecipientJson(),
        "a bytes20 value that holds an address" to bytes20Json(),
        "a domain with a name and a salt" to saltDomainJson(),
    ) + signedIntegers().map { (type, value) -> "a $type holding $value" to signedJson(type, value) }

    /** Signed integers at both bounds of int8 and int256, and below zero. */
    private fun signedIntegers(): List<Pair<String, String>> = listOf(
        "int8" to "-128",
        "int8" to "-1",
        "int8" to "127",
        "int256" to BigInteger.ONE.shiftLeft(255).negate().toString(),
        "int256" to "-1",
        "int256" to BigInteger.ONE.shiftLeft(255).subtract(BigInteger.ONE).toString(),
    )

    private fun signedJson(type: String, value: String): String =
        """{"types":{"Ledger":[{"name":"delta","type":"$type"}]},"primaryType":"Ledger","domain":{"name":"Shop","chainId":1},""" +
            """"message":{"delta":"$value"}}"""

    private fun permitJson(value: String = "1000000"): String =
        """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
            """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
            """"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
            """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}]},"primaryType":"Permit",""" +
            """"domain":{"name":"USD Coin","version":"2","chainId":1,"verifyingContract":"$USDC"},""" +
            """"message":{"owner":"$OWNER","spender":"$SPENDER","value":"$value","nonce":"0","deadline":"1900000000"}}"""

    private fun permitSingleWithMemoJson(): String =
        """{"types":{"PermitSingle":[{"name":"details","type":"PermitDetails"},{"name":"spender","type":"address"},""" +
            """{"name":"sigDeadline","type":"uint256"},{"name":"memo","type":"string"}],""" +
            """"PermitDetails":[{"name":"token","type":"address"},{"name":"amount","type":"uint160"},""" +
            """{"name":"expiration","type":"uint48"},{"name":"nonce","type":"uint48"}]},""" +
            """"primaryType":"PermitSingle","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
            """"message":{"details":{"token":"$USDC","amount":"1000000","expiration":"1900000000","nonce":"0"},""" +
            """"spender":"$SPENDER","sigDeadline":"1900000000","memo":"hi"}}"""

    private fun permitTransferFromJson(): String =
        """{"types":{"PermitTransferFrom":[{"name":"permitted","type":"TokenPermissions"},{"name":"spender","type":"address"},""" +
            """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}],""" +
            """"TokenPermissions":[{"name":"token","type":"address"},{"name":"amount","type":"uint256"}]},""" +
            """"primaryType":"PermitTransferFrom","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
            """"message":{"permitted":{"token":"$USDC","amount":"1000000"},"spender":"$SPENDER",""" +
            """"nonce":"0","deadline":"1900000000"}}"""

    private fun permitBatchTransferFromJson(): String =
        """{"types":{"PermitBatchTransferFrom":[{"name":"permitted","type":"TokenPermissions[]"},{"name":"spender","type":"address"},""" +
            """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}],""" +
            """"TokenPermissions":[{"name":"token","type":"address"},{"name":"amount","type":"uint256"}]},""" +
            """"primaryType":"PermitBatchTransferFrom","domain":{"name":"Permit2","chainId":1,"verifyingContract":"$PERMIT2"},""" +
            """"message":{"permitted":[{"token":"$USDC","amount":"5"},{"token":"$USDC","amount":"6"}],""" +
            """"spender":"$SPENDER","nonce":"0","deadline":"1900000000"}}"""

    private fun chainlessPermitJson(): String =
        """{"types":{"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},""" +
            """{"name":"nonce","type":"uint256"},{"name":"deadline","type":"uint256"}]},"primaryType":"Permit",""" +
            """"domain":{"name":"USD Coin","version":"2","verifyingContract":"$USDC"},""" +
            """"message":{"owner":"$OWNER","spender":"$SPENDER","value":"1000000","nonce":"0","deadline":"1900000000"}}"""

    private fun mailJson(): String =
        """{"types":{"Mail":[{"name":"from","type":"address"},{"name":"contents","type":"string"},{"name":"amount","type":"uint256"}]},""" +
            """"primaryType":"Mail","domain":{"name":"Mailer","chainId":1},""" +
            """"message":{"from":"$OWNER","contents":"Hello","amount":"42"}}"""

    private fun transferWithAuthorizationJson(): String =
        """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},""" +
            """{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],""" +
            """"TransferWithAuthorization":[{"name":"from","type":"address"},{"name":"to","type":"address"},{"name":"value","type":"uint256"},""" +
            """{"name":"validAfter","type":"uint256"},{"name":"validBefore","type":"uint256"},{"name":"nonce","type":"bytes32"}]},""" +
            """"primaryType":"TransferWithAuthorization",""" +
            """"domain":{"name":"USD Coin","version":"2","chainId":1,"verifyingContract":"$USDC"},""" +
            """"message":{"from":"$OWNER","to":"$RECIPIENT","value":"1000000","validAfter":"0","validBefore":"1900000000",""" +
            """"nonce":"0x${"11".repeat(32)}"}}"""

    private fun nestedRecipientJson(): String =
        """{"types":{"Orders":[{"name":"items","type":"Item[]"}],"Item":[{"name":"receiver","type":"address"},{"name":"amount","type":"uint256"}]},""" +
            """"primaryType":"Orders","domain":{"name":"Shop","chainId":1},""" +
            """"message":{"items":[{"receiver":"$OWNER","amount":"1"},{"receiver":"$RECIPIENT","amount":"2"}]}}"""

    private fun bytes20Json(): String =
        """{"types":{"Note":[{"name":"tag","type":"bytes20"}]},"primaryType":"Note","domain":{"name":"Shop","chainId":1},""" +
            """"message":{"tag":"$RECIPIENT"}}"""

    private fun saltDomainJson(): String =
        """{"types":{"Note":[{"name":"text","type":"string"}]},"primaryType":"Note",""" +
            """"domain":{"name":"Shop","salt":"0x${"11".repeat(32)}"},"message":{"text":"hi"}}"""

    private companion object {
        const val OWNER = "0x0bf93ea5a1fa4ce3dd22c7ffd314462d3869777f"
        const val SPENDER = "0x1111111111111111111111111111111111111111"
        const val RECIPIENT = "0x6666666666666666666666666666666666666666"
        const val USDC = "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"
        const val PERMIT2 = "0x000000000022D473030F116dDEE9F6B43aC78BA3"
        const val CHAINLESS_DOMAIN_REASON = "the signed domain names no chain ID; the header shows Any Chain"
        const val HEADER_REASON = "the header names the network by its chain ID"
        val PATH = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
        val TWO_256: BigInteger = BigInteger.ONE.shiftLeft(256)

        val REGISTRY = Registry(
            networks = listOf(
                NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
            ),
            tokens = listOf(TokenEntry(1, USDC.lowercase(), "USDC", "USD Coin", 6)),
        )
    }
}
