package app.lensly.ui.flow

import app.airvault.chains.evm.signer.EvmSigner
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignerApp
import app.airvault.core.signer.SignerRef
import app.airvault.core.signer.canonicalBytes
import app.lensly.core.parse.CANNOT_BE_READ
import app.lensly.core.wallet.WalletKeyAccess
import kotlinx.coroutines.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test

/**
 * The guard every main-process decode of request bytes runs through (#1910). A failure of any kind, an Error included, gives the failed value. A
 * cancellation, a locked wallet and a review that is not saved propagate, as the flow handles them.
 */
class GuardedDecodeTest {
    @Test
    fun aDecodeThatReturnsPassesItsValueThrough() {
        assertEquals("decoded", guardedDecode("refused") { "decoded" })
    }

    @Test
    fun aRuntimeExceptionGivesTheFailedValue() {
        assertEquals("refused", guardedDecode("refused") { throw IllegalStateException("boom") })
        assertEquals("refused", guardedDecode("refused") { throw IllegalArgumentException("boom") })
    }

    @Test
    fun anErrorGivesTheFailedValue() {
        assertEquals("refused", guardedDecode("refused") { throw StackOverflowError() })
        assertEquals("refused", guardedDecode("refused") { throw AssertionError("boom") })
    }

    @Test
    fun aStackOverflowInsideTheDecodeGivesTheFailedValue() {
        fun deeper(depth: Int): Int = deeper(depth + 1) + 1

        assertEquals("refused", guardedDecode("refused") { deeper(0).toString() })
    }

    @Test
    fun aCancellationPropagatesAndIsNotARefusal() {
        assertFailsWith<CancellationException> {
            guardedDecode("refused") { throw CancellationException("cancelled") }
        }
    }

    @Test
    fun aLockedWalletPropagatesForTheFlowToShow() {
        assertFailsWith<WalletUnavailable> {
            guardedDecode("refused") { throw WalletUnavailable() }
        }
    }

    @Test
    fun aReviewThatIsNotSavedPropagatesForTheFlowToShow() {
        assertFailsWith<ReviewNotSaved> {
            guardedDecode("refused") { throw ReviewNotSaved() }
        }
    }

    /**
     * A signer entry that decodes a request body and fails with an Error refuses the request, and the app keeps running (#1910). The routing calls
     * are written as WalletMatch writes them, which GuardedDecodeSitesTest checks: refusalBeforeRouting gives the unreadable refusal, and
     * isForSingleKey matches no wallet. decode refuses the request as unreadable before any key opens.
     */
    @Test
    fun aSignerEntryThatFailsRefusesTheRequest() {
        for (failure in listOf(StackOverflowError(), OutOfMemoryError("decoder"), AssertionError("decoder"))) {
            val signer = FailingSigner(failure)

            assertEquals(CANNOT_BE_READ, guardedDecode(CANNOT_BE_READ) { signer.refusalBeforeRouting(request) })
            assertEquals(false, guardedDecode(false) { signer.isForSingleKey(request, "0x0000000000000000000000000000000000000000") })
            var opened = false
            val refused = assertFailsWith<IllegalArgumentException> {
                signDecodedRequest(signer, request, approval) { sign ->
                    opened = true
                    sign(WalletKeyAccess(ByteArray(64)))
                }
            }
            assertEquals(CANNOT_BE_READ, refused.message)
            assertEquals(false, opened, "the keys opened for a request whose decode failed")
        }
    }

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

    /** A chain app whose entries that decode a body all throw [failure]. Its chain-app members are the EVM signer's, which this test does not use. */
    private class FailingSigner(private val failure: Throwable) : SignerApp<String> {
        override val manifest = EvmSigner.manifest
        override val addresses = EvmSigner.addresses
        override val parser = EvmSigner.parser

        override fun refusalBeforeRouting(request: AppRequest): String? = throw failure

        override fun isForSingleKey(request: AppRequest, address: String): Boolean = throw failure

        override fun decode(request: AppRequest): String = throw failure
    }
}
