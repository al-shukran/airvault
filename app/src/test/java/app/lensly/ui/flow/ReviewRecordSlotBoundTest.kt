package app.lensly.ui.flow

import android.content.Context
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.core.model.Approval
import app.airvault.core.model.checkLabels
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.ReviewHistory
import app.lensly.app.VaultGate
import app.lensly.app.WalletStore
import app.lensly.app.installAll
import app.lensly.app.sign.AppPrepared
import app.lensly.app.sign.AppReviewEntry
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.app.testVaultGate
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.Cbor
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A Review Record keeps every row the review showed, but must fit one Review Record pool slot. A row whose text would push the record past the
 * slot is kept in the cut form ("... N more bytes"), so a request that was signed always gets its record (PR #2892 review). The review screen
 * still shows the text whole. Runs the real VaultSignPorts against a real vault session.
 */
@RunWith(RobolectricTestRunner::class)
class ReviewRecordSlotBoundTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val words = List(23) { "abandon" } + "art"

    @Test
    fun anUndeclaredRtlOverrideMemberIsSignedAndItsRecordSavedCut() =
        assertSavedCut(usdSend(",\"memo\":\"" + "\u202E".repeat(20_000) + "\""))

    @Test
    fun anUndeclaredPrivateUseMemberIsSignedAndItsRecordSavedCut() =
        assertSavedCut(usdSend(",\"memo\":\"" + "\uE000".repeat(20_000) + "\""))

    /** About 37 KB of non-printable unsigned text: shown in hex, twice as long, it no longer fits the slot. */
    @Test
    fun aNonPrintableUnsignedMemberOf37KbIsSignedAndItsRecordSavedCut() =
        assertSavedCut(usdSend(",\"memo\":\"" + "\uE000".repeat(12_400) + "\""))

    /** A declared string field takes the same bound: the class is every row the record copies. */
    @Test
    fun aDeclaredRtlOverrideFieldIsSignedAndItsRecordSavedCut() =
        assertSavedCut(mail("\u202E".repeat(20_000)))

    /** A row cut to fit the slot is kept as text: a cut address must never be listed or shown as an address. */
    @Test
    fun anAddressRowCutToFitTheSlotIsNotKeptAsAnAddress() {
        val record = signAndRecord(mailTo("\u202E".repeat(20_000), AGENT))
        assertTrue(record.params.any { "more bytes" in it.text }, "no row is kept cut")
        val cutAddresses = record.params.filter { it.isAddress && "more bytes" in it.text }
        assertTrue(cutAddresses.isEmpty(), "a cut row is kept as an address: ${cutAddresses.map { it.text }}")
    }

    /** The longest printable unsigned text fits the slot, so its record keeps the text whole. */
    @Test
    fun theLongestPrintableUnsignedTextIsKeptWhole() {
        val bare = usdSend(",\"memo\":\"\"")
        val text = "m".repeat(ParserLimits.MAX_SIGN_DATA_BYTES - bare.toByteArray(Charsets.UTF_8).size)
        val record = signAndRecord(usdSend(",\"memo\":\"$text\""))
        assertTrue(record.params.any { (_, value) -> value == text }, "the record does not keep the text whole")
        assertTrue(record.params.none { (_, value) -> "more bytes" in value })
    }

    private fun assertSavedCut(json: String) {
        val record = signAndRecord(json)
        assertTrue(record.params.any { (_, value) -> Regex("""\.\.\. \d+ more bytes$""").containsMatchIn(value) }, "no row is kept cut")
    }

    /** Signs [json] as typed data, writes its Review Record, and returns the record the History reads back. */
    private fun signAndRecord(json: String): ReviewRecord {
        val signData = json.toByteArray(Charsets.UTF_8)
        assertTrue(signData.size <= ParserLimits.MAX_SIGN_DATA_BYTES, "sign data ${signData.size}")
        val (session, id) = sessionWithWallet()
        try {
            val ports = VaultSignPorts(context, holderOf(session))
            val request = evmRequest(signData, fingerprintOf(ports))
            val prepared = runBlocking { ports.appPrepare(id, request) }
            val ready = assertIs<AppPrepared.Ready>(prepared, "prepared: $prepared")
            val approval = assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))
            val frames = runBlocking { ports.appSign(ready, approval) }
            assertTrue(frames.isNotEmpty(), "appSign returned no frames")
            runBlocking { ports.recordApp(entryOf(ready, approval)) }
            return ReviewHistory(session).list(id).single()
        } finally {
            session.close()
        }
    }

    private fun entryOf(ready: AppPrepared.Ready, approval: Approval) =
        AppReviewEntry(ready.walletId, ReviewOutcome.SIGNED, ready.request, ready, approval.acknowledged, null)

    private fun usdSend(extra: String): String =
        "{\"types\":{\"HyperliquidTransaction:UsdSend\":[$TRANSFER_FIELDS],\"EIP712Domain\":[$DOMAIN_TYPES]},\"primaryType\":\"HyperliquidTransaction:UsdSend\"," +
            "\"domain\":{\"name\":\"HyperliquidSignTransaction\",\"version\":\"1\",\"chainId\":421614,\"verifyingContract\":\"$ZERO\"}," +
            "\"message\":{\"type\":\"usdSend\",\"destination\":\"$AGENT\",\"amount\":\"1\",\"time\":1687816341423,\"signatureChainId\":\"0x66eee\",\"hyperliquidChain\":\"Testnet\"$extra}}"

    private fun mail(contents: String): String =
        "{\"types\":{\"EIP712Domain\":[$DOMAIN_TYPES],\"Mail\":[{\"name\":\"contents\",\"type\":\"string\"}]},\"primaryType\":\"Mail\"," +
            "\"domain\":{\"name\":\"Test\",\"version\":\"1\",\"chainId\":42161,\"verifyingContract\":\"0x0000000000000000000000000000000000000001\"}," +
            "\"message\":{\"contents\":\"$contents\"}}"

    /** A Mail whose declared string [contents] comes before its declared address [to], so the rows are kept in that order. */
    private fun mailTo(contents: String, to: String): String =
        "{\"types\":{\"EIP712Domain\":[$DOMAIN_TYPES],\"Mail\":[{\"name\":\"contents\",\"type\":\"string\"},{\"name\":\"to\",\"type\":\"address\"}]}," +
            "\"primaryType\":\"Mail\",\"domain\":{\"name\":\"Test\",\"version\":\"1\",\"chainId\":42161,\"verifyingContract\":\"0x0000000000000000000000000000000000000001\"}," +
            "\"message\":{\"contents\":\"$contents\",\"to\":\"$to\"}}"

    private fun sessionWithWallet(): Pair<VaultSession, String> {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() })
        val store = WalletStore(session)
        val id = store.create(name = "MAIN", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        return session to id
    }

    private fun holderOf(session: VaultSession): VaultGate {
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        val gate = testVaultGate(vault)
        gate.adopt(session, gate.unlockEpoch())
        return gate
    }

    private fun fingerprintOf(ports: VaultSignPorts): Int = checkNotNull(runBlocking { ports.wallets() }.single().masterFingerprint)

    private fun evmRequest(signData: ByteArray, fingerprint: Int): AppRequest {
        val steps = listOf(44L to true, 60L to true, 0L to true, 0L to false, 0L to false)
        val keypath = listOf(
            Cbor.Uint(1) to Cbor.Arr(steps.flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }),
            Cbor.Uint(2) to Cbor.Uint(fingerprint.toLong() and 0xFFFF_FFFFL),
        )
        val fields = listOf(
            Cbor.Uint(1) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x33 })),
            Cbor.Uint(2) to Cbor.Bytes(signData),
            Cbor.Uint(3) to Cbor.Uint(DataType.TYPED_DATA.wire.toLong()),
            Cbor.Uint(4) to Cbor.Uint(ARBITRUM),
            Cbor.Uint(5) to Cbor.Tagged(304, Cbor.Dict(keypath)),
        )
        return assertIs<ParseOutcome.Parsed>(EvmRequestParser.parse(EthSignRequest.UR_TYPE, Cbor.encode(Cbor.Dict(fields)), ParserLimits())).request
    }

    private companion object {
        const val ARBITRUM = 42161L
        const val ZERO = "0x0000000000000000000000000000000000000000"
        const val AGENT = "0x5e9ee1089755c3435139848e47e6635505d5a13a"
        const val DOMAIN_TYPES = "{\"name\":\"name\",\"type\":\"string\"},{\"name\":\"version\",\"type\":\"string\"}," +
            "{\"name\":\"chainId\",\"type\":\"uint256\"},{\"name\":\"verifyingContract\",\"type\":\"address\"}"
        const val TRANSFER_FIELDS = "{\"name\":\"hyperliquidChain\",\"type\":\"string\"},{\"name\":\"destination\",\"type\":\"string\"}," +
            "{\"name\":\"amount\",\"type\":\"string\"},{\"name\":\"time\",\"type\":\"uint64\"}"
    }
}
