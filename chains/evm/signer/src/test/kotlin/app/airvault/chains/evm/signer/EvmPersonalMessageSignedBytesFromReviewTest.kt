package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.core.model.Coverage
import app.airvault.core.model.Danger
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.FieldPath
import app.airvault.core.model.Review
import app.airvault.core.model.checked
import app.airvault.core.signer.EcdsaSignature
import app.lensly.core.evm.MessageSigner
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.Registry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.ur.PathStep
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
 * FS-656 property 1 for EVM personal messages (EIP-191, personal_sign): the digest that gets signed is rebuilt from the review's rows and
 * its exclusions. The message bytes are read back from the Message row the review shows (its text, or its hex when the bytes are not
 * readable text), and the digest is the EIP-191 hash of those bytes, written here from the standard rather than taken from the signer.
 *
 * Covered here: ASCII text, a message that names no chain, bytes that are not UTF-8 (shown as hex), an empty message, a 32-byte printable
 * message, a 32-byte hash, multi-byte UTF-8, a line break and tab, and a 300-byte message.
 */
class EvmPersonalMessageSignedBytesFromReviewTest {
    private val builder = EvmReviewBuilder(REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) }, ProxyPolicy.DEFAULT, UnknownCallPolicy.WARN)

    @Test
    fun everyPersonalMessageFixtureIsRebuiltFromItsShownMessage() {
        for ((name, message, chainId) in fixtures()) {
            val reviewed = reviewOf(message, chainId)
            assertTrue(FieldPath("evm.message") in reviewed.coveredFields(), "$name: no row shows the message")
            assertContentEquals(signedDigest(message), eip191(shownMessage(reviewed)), "$name: rebuilt digest differs")
        }
    }

    /** The check has teeth: a message the review shows no row of is named, and its digest cannot be rebuilt. */
    @Test
    fun aSignedMessageTheReviewLeavesOutIsNamedAndNotRebuilt() {
        val reviewed = reviewOf("hello".toByteArray(StandardCharsets.UTF_8), 1L)
        val withoutRows = reviewed.copy(
            sections = reviewed.sections.map { section ->
                section.copy(rows = section.rows.map { row -> if (row.field == FieldPath("evm.message")) row.copy(field = null) else row })
            },
        )
        val refused = assertFailsWith<IllegalStateException> { eip191(shownMessage(withoutRows)) }
        assertTrue(refused.message.orEmpty().contains("evm.message"), refused.message)
    }

    /** A shown value that changes changes the rebuilt digest: "hellO" rebuilds a digest that "hello" was not signed with. */
    @Test
    fun aChangedShownMessageChangesTheRebuiltDigest() {
        val rebuilt = eip191(shownMessage(reviewOf("hellO".toByteArray(StandardCharsets.UTF_8), 1L)))
        assertFalse(rebuilt.contentEquals(signedDigest("hello".toByteArray(StandardCharsets.UTF_8))), "a changed message rebuilds the same digest")
    }

    /** The guard sees the full set: without any one exclusion, the review of each fixture blocks the request. */
    @Test
    fun removingAnyExclusionBlocksTheReview() {
        for ((name, message, chainId) in fixtures()) {
            val reviewed = reviewOf(message, chainId)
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

    /**
     * The chain ID exclusion reason is true for the header it sits under (#2247): a message that names no chain shows Any Chain, and its
     * reason says Lensly read no chain ID; a message that names a chain gets the header reason. The fixtures hold both kinds.
     */
    @Test
    fun theChainIdExclusionReasonIsTrueForItsHeader() {
        val kinds = HashSet<Boolean>()
        for ((name, message, chainId) in fixtures()) {
            val review = reviewOf(message, chainId)
            val chainless = chainId == null
            kinds += chainless
            val reason = review.coverage.excluded[FieldPath("evm.chainId")]
            if (chainless) {
                assertEquals(NO_CHAIN_READ_REASON, reason, "$name: the chain ID reason differs")
                assertEquals("Any Chain", review.network.name, "$name: the header does not show Any Chain")
            } else {
                assertEquals(HEADER_REASON, reason, "$name: the chain ID reason differs")
                assertNotEquals("Any Chain", review.network.name, "$name: the header shows Any Chain")
            }
        }
        assertEquals(setOf(true, false), kinds, "the fixtures do not hold both a message that names no chain and one that names a chain")
    }

    private fun reviewOf(message: ByteArray, chainId: Long?): Review =
        assertIs<EvmReviewResult.Ok>(builder.review(parsedOf(message, chainId), SENDER)).review

    /** Every field a row shows (in its facts, sections or network) and every field an exclusion names. */
    private fun Review.coveredFields(): Set<FieldPath> =
        (facts + sections.flatMap { it.rows } + listOfNotNull(network.row)).mapNotNullTo(HashSet()) { it.field } + coverage.excluded.keys

    /**
     * The message bytes the review shows: the text of its Message row, or the bytes of that row when the review shows hex. Only the row of
     * evm.message is read. A review with no such row signs nothing it shows, so the rebuild stops with the field named.
     */
    private fun shownMessage(reviewed: Review): ByteArray {
        val row = reviewed.sections.flatMap { it.rows }.singleOrNull { it.field == FieldPath("evm.message") && it.label.startsWith("Message (") }
        return when (val value = row?.value) {
            is DisplayValue.Message -> value.text.toByteArray(StandardCharsets.UTF_8)
            is DisplayValue.Bytes -> value.bytes
            else -> error("signed field evm.message is not among the reviewed fields")
        }
    }

    /** The digest the signer hashes for [message]: the digest [MessageSigner] passes to its key. */
    private fun signedDigest(message: ByteArray): ByteArray {
        var digest: ByteArray? = null
        MessageSigner.signatureOf(EvmMessageField.Message(message)) { hash ->
            digest = hash
            EcdsaSignature(ByteArray(32), ByteArray(32), 0)
        }
        return checkNotNull(digest)
    }

    /** The EIP-191 digest of [message]: keccak256 of 0x19, "Ethereum Signed Message:" with a newline, the decimal length and the message. */
    private fun eip191(message: ByteArray): ByteArray =
        Hash.sha3(byteArrayOf(0x19) + "Ethereum Signed Message:\n${message.size}".toByteArray(StandardCharsets.UTF_8) + message)

    private fun parsedOf(message: ByteArray, chainId: Long?): ParsedRequest = EvmRequestParser.parsedOf(
        EthSignRequest(
            requestId = null,
            signData = message,
            dataType = DataType.PERSONAL_MESSAGE,
            chainId = chainId,
            derivationPath = PATH,
            sourceFingerprint = null,
            address = null,
            origin = "dapp.example",
        ),
    )

    private fun fixtures(): List<Triple<String, ByteArray, Long?>> = listOf(
        Triple("an ASCII text message", "hello".toByteArray(StandardCharsets.UTF_8), 1L),
        Triple("a text message that names no chain", "hello".toByteArray(StandardCharsets.UTF_8), null),
        Triple("bytes that are not UTF-8, shown as hex", byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00), 1L),
        Triple("an empty message", ByteArray(0), 1L),
        Triple("a 32-byte printable message", "a".repeat(32).toByteArray(StandardCharsets.UTF_8), 1L),
        Triple("a 32-byte hash", Hash.sha3("any safe transaction".toByteArray(StandardCharsets.UTF_8)), 1L),
        Triple("multi-byte UTF-8 text", "café".toByteArray(StandardCharsets.UTF_8), 1L),
        Triple("text with a line break and a tab", "Sign in\nto Example\tnow".toByteArray(StandardCharsets.UTF_8), 1L),
        Triple("a 300-byte message", "x".repeat(300).toByteArray(StandardCharsets.UTF_8), 1L),
    )

    private companion object {
        const val SENDER = "0x3333333333333333333333333333333333333333"
        const val NO_CHAIN_READ_REASON = "Lensly read no chain ID in this request; the header shows Any Chain"
        const val HEADER_REASON = "the header names the network by its chain ID"
        val PATH = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))

        val REGISTRY = Registry(
            networks = listOf(
                NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
            ),
            tokens = emptyList(),
        )
    }
}
