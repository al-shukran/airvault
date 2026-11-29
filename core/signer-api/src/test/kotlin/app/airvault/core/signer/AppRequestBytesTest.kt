package app.airvault.core.signer

import app.airvault.core.model.AppId
import app.airvault.core.model.ChainId
import app.lensly.core.ur.PathStep
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class AppRequestBytesTest {
    private val base = request()

    @Test
    fun theSameRequestHasTheSameEncoding() {
        assertContentEquals(base.canonicalBytes(), request().canonicalBytes())
    }

    /** Every field of the header and the body changes the encoding, and no two of the changed requests share one (#656). */
    @Test
    fun everyFieldOfTheHeaderAndTheBodyChangesTheEncoding() {
        val changed = listOf(
            base.copy(header = base.header.copy(app = AppId("other-app"))),
            base.copy(header = base.header.copy(chain = ChainId("other:chain"))),
            base.copy(header = base.header.copy(kind = RequestKind.MESSAGE)),
            base.copy(header = base.header.copy(signers = listOf(signerOf(fingerprint = FINGERPRINT xor 1)))),
            base.copy(header = base.header.copy(signers = listOf(signerOf(fingerprint = null)))),
            base.copy(header = base.header.copy(signers = listOf(signerOf(path = PATH.drop(1))))),
            base.copy(header = base.header.copy(signers = listOf(signerOf(path = PATH.map { it.copy(index = it.index + 1) })))),
            base.copy(header = base.header.copy(signers = listOf(signerOf(path = PATH.map { it.copy(hardened = !it.hardened) })))),
            base.copy(header = base.header.copy(signers = listOf(signerOf(), signerOf()))),
            base.copy(header = base.header.copy(signers = emptyList())),
            base.copy(header = base.header.copy(requestId = null)),
            base.copy(header = base.header.copy(requestId = ByteArray(0))),
            base.copy(header = base.header.copy(requestId = byteArrayOf(9))),
            base.copy(body = byteArrayOf(9)),
        )

        val encodings = (listOf(base) + changed).map { it.canonicalBytes().toList() }

        assertEquals(encodings.size, encodings.toSet().size)
    }

    /** The fields are separated by their lengths, so a byte moved from the body into the request ID changes the encoding (#656). */
    @Test
    fun aByteMovedFromTheBodyIntoTheRequestIdChangesTheEncoding() {
        val split = base.copy(header = base.header.copy(requestId = byteArrayOf(1)), body = byteArrayOf(2, 3))
        val moved = base.copy(header = base.header.copy(requestId = byteArrayOf(1, 2)), body = byteArrayOf(3))

        assertNotEquals(split.canonicalBytes().toList(), moved.canonicalBytes().toList())
    }

    private fun request(): AppRequest = AppRequest(
        RequestHeader(
            app = AppId("algorand"),
            chain = ChainId("algorand:wGHE2Pwdvd7S12BL5FaOP20EGYesN73k"),
            kind = RequestKind.TRANSACTION,
            signers = listOf(signerOf()),
            requestId = byteArrayOf(1, 2),
        ),
        byteArrayOf(3, 4),
    )

    private fun signerOf(fingerprint: Int? = FINGERPRINT, path: List<PathStep> = PATH) = SignerRef(fingerprint, path)

    private companion object {
        const val FINGERPRINT = 0x12345678
        val PATH = listOf(PathStep(44, hardened = true), PathStep(283, hardened = true), PathStep(0, hardened = true))
    }
}
