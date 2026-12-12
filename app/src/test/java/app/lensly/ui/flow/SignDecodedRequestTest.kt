package app.lensly.ui.flow

import app.airvault.chains.algorand.signer.AlgorandSigner
import app.airvault.chains.evm.signer.EvmSigner
import app.airvault.chains.solana.signer.SolanaSigner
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
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import app.lensly.core.wallet.WalletKeyAccess
import fr.acinq.bitcoin.Base58
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    @Test
    fun anUndecodableSolanaBodyRefusesWithoutOpeningTheKeys() {
        assertRefusedBeforeAnyKeyOpens(SolanaSigner(), request.copy(header = request.header.copy(app = SolanaSigner().manifest.id)))
    }

    @Test
    fun anUndecodableAlgorandBodyRefusesWithoutOpeningTheKeys() {
        assertRefusedBeforeAnyKeyOpens(AlgorandSigner, request.copy(header = request.header.copy(app = AlgorandSigner.manifest.id)))
    }

    /**
     * A Solana request that a rule of the check, or a header rule of the signer, refuses from the request alone is refused at decode, so no key is
     * opened for it (#2250). One request for each such rule; the sign-data builders are in SolanaSignerTest, whose table this one follows.
     */
    @Test
    fun aSolanaRequestTheRulesRefuseOpensNoKey() {
        val budget = Base58.decode("ComputeBudget111111111111111111111111111111")
        val limit = byteArrayOf(2) + le32(200_000)
        val cases = mapOf(
            "an origin Lensly cannot show" to solana(SOL_TRANSACTION, origin = "sol\nflare"),
            "a path that is not m/44'/501'/N'" to solana(SOL_TRANSACTION, path = SOL_PATH + PathStep(0, true)),
            "a transaction that cannot be read" to solana(byteArrayOf(0x7f, 1, 2)),
            "an account listed twice" to solana(byteArrayOf(1, 0, 1, 2) + SOL_SIGNER + SOL_SIGNER + ByteArray(32) + byteArrayOf(0)),
            "a compute limit set twice" to solana(solanaLegacy(listOf(SOL_SIGNER, budget), listOf(compiled(1, emptyList(), limit), compiled(1, emptyList(), limit)))),
            "a compute budget instruction Lensly cannot read" to
                solana(solanaLegacy(listOf(SOL_SIGNER, budget), listOf(compiled(1, emptyList(), limit + byteArrayOf(0))))),
            "a transfer to a lookup-table account" to solana(
                byteArrayOf(0x80.toByte(), 1, 0, 1, 2) + SOL_SIGNER + ByteArray(32) + ByteArray(32) +
                    byteArrayOf(1) + compiled(1, listOf(0, 2), le32(2) + le64(1_000)) +
                    byteArrayOf(1) + ByteArray(32) { 0x66 } + byteArrayOf(1, 0, 0),
            ),
            "a transaction sent as a message" to solana(SOL_TRANSACTION, signType = 2L),
            "a message that is not off-chain" to solana(byteArrayOf(1, 2, 3), signType = 2L),
            "a request with no requestId" to solana(SOL_TRANSACTION, requestId = null),
            "a header that names another path" to solana(SOL_TRANSACTION).let {
                it.copy(header = it.header.copy(signers = listOf(SignerRef(0x12121212, SOL_PATH.dropLast(1) + PathStep(1, true)))))
            },
        )
        for ((name, request) in cases) {
            val events = mutableListOf<String>()
            val refused = assertFailsWith<IllegalArgumentException>(name) {
                signDecodedRequest(SolanaSigner(), request, approval) { sign ->
                    events += "open"
                    sign(WalletKeyAccess(ByteArray(64)))
                }
            }

            assertEquals(CANNOT_BE_READ, refused.message, name)
            assertEquals(emptyList<String>(), events, name)
        }
    }

    /** A Solana request for account 0 of [path] with sign data [signData], its header as the parser writes it. */
    private fun solana(
        signData: ByteArray,
        path: List<PathStep> = SOL_PATH,
        origin: String = "solflare",
        signType: Long = 1L,
        requestId: ByteArray? = ByteArray(16) { 0x11 },
    ): AppRequest {
        val components = path.flatMap { listOf(Cbor.Uint(it.index.toLong()), Cbor.Bool(it.hardened)) }
        val body = Cbor.encode(
            Cbor.Dict(
                listOfNotNull(
                    requestId?.let { Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(it)) },
                    Cbor.Uint(2L) to Cbor.Bytes(signData),
                    Cbor.Uint(3L) to Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components), Cbor.Uint(2L) to Cbor.Uint(0x12121212L)))),
                    Cbor.Uint(5L) to Cbor.Text(origin),
                    Cbor.Uint(6L) to Cbor.Uint(signType),
                ),
            ),
        )
        val kind = if (signType == 1L) RequestKind.TRANSACTION else RequestKind.MESSAGE
        val header = RequestHeader(SolanaSigner().manifest.id, SolanaSigner().manifest.networks.first().chainId, kind, listOf(SignerRef(0x12121212, path)), ByteArray(16) { 0x11 })
        return AppRequest(header, body)
    }

    /** A legacy transaction with one signer, the first of [keys], the others read-only, a zero blockhash and the compiled [instructions]. */
    private fun solanaLegacy(keys: List<ByteArray>, instructions: List<ByteArray>): ByteArray =
        byteArrayOf(1, 0, (keys.size - 1).toByte(), keys.size.toByte()) + keys.reduce(ByteArray::plus) + ByteArray(32) +
            byteArrayOf(instructions.size.toByte()) + instructions.fold(ByteArray(0), ByteArray::plus)

    /** One compiled instruction: the program and the accounts by index, then the data. Every count here is below 128, so it is one byte. */
    private fun compiled(program: Int, accounts: List<Int>, data: ByteArray): ByteArray =
        byteArrayOf(program.toByte(), accounts.size.toByte()) + accounts.map { it.toByte() }.toByteArray() + byteArrayOf(data.size.toByte()) + data

    private fun le32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun le64(value: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()

    /** An Algorand request that a rule of the check refuses from the transaction alone, a rekey, is refused at decode, so no key is opened (#2887). */
    @Test
    fun anAlgorandRequestTheRulesRefuseOpensNoKey() {
        val path = listOf(PathStep(44, true), PathStep(283, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
        val components = path.flatMap { listOf(Cbor.Uint(it.index.toLong()), Cbor.Bool(it.hardened)) }
        val body = Cbor.encode(
            Cbor.Dict(
                listOf(
                    Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x11 })),
                    Cbor.Uint(2L) to Cbor.Bytes(ALGO_REKEY_TXN),
                    Cbor.Uint(3L) to Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components), Cbor.Uint(2L) to Cbor.Uint(0x12121212L)))),
                    Cbor.Uint(4L) to Cbor.Text(""),
                    Cbor.Uint(5L) to Cbor.Text("lumio"),
                    Cbor.Uint(6L) to Cbor.Uint(1L),
                ),
            ),
        )
        val header = RequestHeader(
            AlgorandSigner.manifest.id, AlgorandSigner.manifest.networks.first().chainId, RequestKind.TRANSACTION,
            listOf(SignerRef(0x12121212, path)), ByteArray(16) { 0x11 },
        )
        val events = mutableListOf<String>()

        val refused = assertFailsWith<IllegalArgumentException> {
            signDecodedRequest(AlgorandSigner, AppRequest(header, body), approval) { sign ->
                events += "open"
                sign(WalletKeyAccess(ByteArray(64)))
            }
        }

        assertEquals(emptyList<String>(), events, "the keys were opened")
        assertEquals(CANNOT_BE_READ, refused.message)
    }

    /** Solana and Algorand return a body they cannot read as a value, not a throw, so the refusal is checked on that value before any key opens. */
    private fun <D : Any> assertRefusedBeforeAnyKeyOpens(signer: SignerApp<D>, undecodable: AppRequest) {
        val events = mutableListOf<String>()
        val refused = assertFailsWith<IllegalArgumentException> {
            signDecodedRequest(signer, undecodable, approval) { sign ->
                events += "open"
                sign(WalletKeyAccess(ByteArray(64)))
            }
        }

        assertEquals(CANNOT_BE_READ, refused.message)
        assertEquals(emptyList<String>(), events)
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

    private companion object {
        val SOL_PATH = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true))

        /** The key of account 0 in these requests, the one signer of [SOL_TRANSACTION]. */
        val SOL_SIGNER = ByteArray(32) { 7 }

        /** A legacy transaction with one signer, [SOL_SIGNER], no instructions and a zero blockhash. */
        val SOL_TRANSACTION: ByteArray = byteArrayOf(1, 0, 0, 1) + SOL_SIGNER + ByteArray(32) + byteArrayOf(0)

        /** The SDK's `pay_rekey` vector: a testnet payment that rekeys its sender to another address. */
        val ALGO_REKEY_TXN: ByteArray = (
            "89a3666565cd03e8a26676ce02faf080a367656eac746573746e65742d76312e30a26768c4204863b518a4b3c84ec810f22d" +
                "4f1081cb0f71f059a7ac20dec62f7f70e5093a22a26c76ce02faf468a3726376c4207491ae7345271b581e36e46aba59dd01" +
                "79b9bd1467c72e3c660fc8c2bd2c6538a572656b6579c4208d3ed18cb82bd72eab9a1bc21a77eeb097b7fd68f973f706036d" +
                "219a165d006da3736e64c4207491ae7345271b581e36e46aba59dd0179b9bd1467c72e3c660fc8c2bd2c6538a474797065a3" +
                "706179"
            ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
