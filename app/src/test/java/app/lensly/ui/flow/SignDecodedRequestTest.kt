package app.lensly.ui.flow

import app.airvault.chains.evm.signer.EvmSigner
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignResponse
import app.airvault.core.signer.SignerApp
import app.airvault.core.signer.SignerRef
import app.airvault.core.signer.canonicalBytes
import app.lensly.core.parse.CANNOT_BE_READ
import app.lensly.core.wallet.WalletKeyAccess
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test

/**
 * The request is decoded before the keys open, and a decode that fails opens none (#1910). A recording signer stands in for a chain app, so the
 * order of the steps is what the test reads.
 */
class SignDecodedRequestTest {
    private val request = AppRequest(
        RequestHeader(EvmSigner.manifest.id, ChainId("eip155:1"), RequestKind.TRANSACTION, listOf(SignerRef(null, emptyList())), null),
        byteArrayOf(1, 2, 3),
    )

    private val approval = checkNotNull(
        Approval.of(
            Review(
                title = "Test",
                chain = ChainId("eip155:1"),
                network = NetworkLabel("Test", testnet = true, detail = null),
                summary = emptyList(),
                facts = emptyList(),
                sections = emptyList(),
                warnings = emptyList(),
                coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
            ),
            emptySet(),
            "wallet",
            0,
            request.canonicalBytes(),
        ),
    )

    @Test
    fun decodeRunsBeforeTheKeysOpenAndReadsTheApprovedBody() {
        val events = mutableListOf<String>()
        val bodies = mutableListOf<ByteArray>()
        val response = signDecodedRequest(RecordingSigner(events, bodies), request, approval) { sign ->
            events += "open"
            sign(WalletKeyAccess(ByteArray(64)))
        }

        assertEquals(listOf("decode", "open", "sign:decoded"), events)
        assertContentEquals(request.body, bodies.single())
        assertEquals(RecordingSigner.UR_TYPE, response.urType)
    }

    @Test
    fun aDecodeThatFailsRefusesWithoutOpeningTheKeys() {
        for (failure in listOf(StackOverflowError(), IllegalStateException("decoder bug"))) {
            val events = mutableListOf<String>()
            val refused = assertFailsWith<IllegalArgumentException> {
                signDecodedRequest(RecordingSigner(events, mutableListOf(), failure), request, approval) { sign ->
                    events += "open"
                    sign(WalletKeyAccess(ByteArray(64)))
                }
            }

            assertEquals(CANNOT_BE_READ, refused.message)
            assertEquals(listOf("decode"), events)
        }
    }

    /**
     * A chain app that records the steps in [events], and the body that decode reads in [bodies]. Its chain-app members are the EVM signer's, which
     * these tests do not use.
     */
    private class RecordingSigner(
        private val events: MutableList<String>,
        private val bodies: MutableList<ByteArray>,
        private val failure: Throwable? = null,
    ) : SignerApp<String> {
        override val manifest = EvmSigner.manifest
        override val addresses = EvmSigner.addresses
        override val parser = EvmSigner.parser

        override fun decode(request: AppRequest): String {
            events += "decode"
            bodies += request.body
            failure?.let { throw it }
            return "decoded"
        }

        override fun sign(decoded: String, approval: Approval, keys: KeyAccess): SignResponse {
            events += "sign:$decoded"
            return SignResponse(UR_TYPE, ByteArray(0))
        }

        companion object {
            const val UR_TYPE = "test-response"
        }
    }
}
