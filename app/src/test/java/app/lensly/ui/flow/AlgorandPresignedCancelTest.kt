package app.lensly.ui.flow

import android.content.Context
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.bytesToSign
import app.airvault.chains.algorand.signer.AlgorandCancelShape
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AlgorandRequestParser
import app.airvault.chains.algorand.signer.toReview
import app.airvault.core.model.Approval
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.checkLabels
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.WalletStore
import app.lensly.app.installAll
import app.lensly.app.sign.AppPrepared
import app.lensly.app.testVaultGate
import app.lensly.core.algorand.AlgoTxnEncoder
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.wallet.Mnemonic
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * An Algorand send that carries its cancel (#2806), as Lumio sends it, through the real ports and signer: Lensly shows and signs the cancel only when
 * it sends 0 ALGO from the signing account to itself, with no close-to, rekey, group or note, in the send's own lease, first and last valid rounds,
 * genesis ID and genesis hash; any other cancel refuses the whole request with the reader's fallback sentence.
 */
@RunWith(RobolectricTestRunner::class)
class AlgorandPresignedCancelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val words = List(23) { "abandon" } + "art"
    private lateinit var session: VaultSession
    private lateinit var walletId: String
    private lateinit var ports: VaultSignPorts
    private lateinit var account: ByteArray

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() })
        val store = WalletStore(session)
        walletId = store.create(name = "MAIN", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(walletId)
        val gate = testVaultGate(Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1)))
        gate.adopt(session, gate.unlockEpoch())
        ports = VaultSignPorts(context, gate)
        account = AlgorandAccount.publicKey(Mnemonic.of(words).use { it.deriveSeed("") }, 0)
    }

    @After
    fun closeVault() {
        session.close()
    }

    @Test
    fun theReviewShowsTheCancelBesideTheSendInTheApprovedWords() {
        val ready = ready(request(send(), cancel()))

        assertTrue(ready.signsCancel)
        assertEquals(
            "Lensly also signs a cancel for this send: 0 ALGO to this same account, same lease and rounds, fee 0.010000 ALGO. Whoever holds the " +
                "signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first.",
            ready.review.warnings.last().message,
        )
        assertNull(ready.review.warnings.last().acknowledge, "The cancel sentence has no check to tick")
        val section = ready.review.sections.last()
        assertEquals("Also Signed: Its Cancel", section.heading)
        assertEquals(
            listOf(
                "To" to "Your account · ${ready.signer.name}",
                "Value" to "0 ALGO",
                "Lease" to "Same as this send",
                "Valid Rounds" to "Same as this send",
                "Fee" to "0.010000 ALGO",
            ),
            section.rows.map { it.label to it.value.text() },
        )
    }

    /** The cancel section is added after the send's review, so it follows the origin row, which follows the send's own recipient and amount. */
    @Test
    fun theCancelSectionFollowsTheOriginRowOfTheSend() {
        val ready = ready(request(send(), cancel()))

        assertEquals(
            listOf("Receiver", "Amount", "Claimed by Request (Not Verified)", "To", "Value"),
            ready.review.sections.flatMap { it.rows }.map { it.label }.filter { it in setOf("Receiver", "Amount", "Claimed by Request (Not Verified)", "To", "Value") },
        )
        assertEquals(AlgorandCancelShape.HEADING, ready.review.sections.last().heading)
    }

    /**
     * The cancel's own review shows only its cancel-shape caution (#3233 review: a second transaction's own warnings are shown too), and the banner
     * sentence takes its place. The send, on Lumio's window of 1,000 rounds, shows no lease caution (#2798).
     */
    @Test
    fun everyWarningOfTheCancelsOwnReviewIsShown() {
        val ready = ready(request(send(), cancel()))
        val algo = assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(ready.request.body)).request
        val cancelRequest = assertNotNull(AlgorandCancelShape.requestOf(algo))
        val own = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.check(cancelRequest, listOf(account))).review.toReview().warnings

        assertEquals(listOf("algorand.cancel"), own.map { it.code })
        assertEquals(listOf(AlgorandCancelShape.WARNING_CODE), ready.review.warnings.map { it.code })
    }

    /** One approval signs the send and its cancel with the account's key, in one answer: both signatures verify against their own bytes. */
    @Test
    fun aValidPairIsSignedByOneApprovalAndBothVerify() {
        val send = send()
        val cancel = cancel()
        val ready = ready(request(send, cancel))

        val fields = signatureFieldsOf(runBlocking { ports.appSign(ready, approvalOf(ready)) })

        assertTrue(Ed25519Signer.verify(account, bytesToSign(send), fields.getValue(2L)), "The send verifies")
        assertTrue(Ed25519Signer.verify(account, bytesToSign(cancel), fields.getValue(4L)), "The cancel verifies")
    }

    @Test
    fun aSendWithoutACancelIsReviewedAndAnsweredAsBefore() {
        val ready = ready(request(send(), cancel = null))

        assertFalse(ready.signsCancel)
        assertTrue(ready.review.sections.none { it.heading == AlgorandCancelShape.HEADING })
        assertTrue(ready.review.warnings.none { it.code == AlgorandCancelShape.WARNING_CODE })
        val fields = signatureFieldsOf(runBlocking { ports.appSign(ready, approvalOf(ready)) })
        assertEquals(setOf(2L, 3L), fields.keys, "The answer carries the send's signature and the account's key alone")
    }

    @Test
    fun aCancelOfAnotherLeaseRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(lease = ByteArray(32) { 0x44 }) }))
    }

    @Test
    fun aCancelOfAnotherFirstValidRoundRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(firstValid = FIRST_VALID + 1UL) }))
    }

    @Test
    fun aCancelOfAnotherLastValidRoundRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(lastValid = LAST_VALID - 1UL) }))
    }

    @Test
    fun aCancelOnAnotherNetworkRefusesTheWholeRequest() {
        val testnet = AlgorandNetwork.TESTNET
        assertRefused(request(send(), cancel { copy(genesisId = testnet.genesisId, genesisHash = testnet.genesisHash) }))
    }

    /** A cancel without the genesis ID names the same network by its hash, but it is not the send's genesis: refused all the same. */
    @Test
    fun aCancelWithAnotherGenesisIdRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(genesisId = "") }))
    }

    @Test
    fun aCancelThatSendsAMicroAlgoRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(amount = 1UL) }))
    }

    @Test
    fun aCancelToAnotherAccountRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(receiver = RECIPIENT) }))
    }

    @Test
    fun aCancelThatClosesTheAccountRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(closeTo = RECIPIENT) }))
    }

    @Test
    fun aCancelThatRekeysRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(rekeyTo = RECIPIENT) }))
    }

    @Test
    fun aCancelWithANoteRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(note = byteArrayOf(1)) }))
    }

    @Test
    fun aCancelInAGroupRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(group = ByteArray(32) { 0x22 }) }))
    }

    @Test
    fun aCancelFromAnotherSenderRefusesTheWholeRequest() {
        val other = ByteArray(32) { 0x31 }
        assertRefused(request(send(), cancel { copy(sender = other, receiver = other) }))
    }

    @Test
    fun anAssetTransferOfNothingToItselfIsNotACancelAndRefusesTheWholeRequest() {
        val optIn = AssetTransfer(
            sender = account,
            fee = CANCEL_FEE,
            firstValid = FIRST_VALID,
            lastValid = LAST_VALID,
            genesisId = NETWORK.genesisId,
            genesisHash = NETWORK.genesisHash,
            note = ByteArray(0),
            lease = LEASE,
            group = null,
            rekeyTo = null,
            assetId = 31_566_704UL,
            amount = 0UL,
            receiver = account,
            closeTo = null,
            assetSender = null,
        )
        assertRefused(request(send(), AlgoTxnEncoder.encodeAssetTransfer(optIn)))
    }

    @Test
    fun aCancelOfASendWithoutALeaseRefusesTheWholeRequest() {
        assertRefused(request(send { copy(lease = null) }, cancel()))
    }

    /** A cancel whose own review warns of a fee the send's review does not show is refused, so no warning of the cancel goes unshown. */
    @Test
    fun aCancelWithAFeeWarningTheSendDoesNotShowRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel { copy(fee = 100_001UL) }))
    }

    @Test
    fun aCancelThatDoesNotReadRefusesTheWholeRequest() {
        assertRefused(request(send(), byteArrayOf(1, 2, 3)))
    }

    /** An approval of a review that does not show the cancel signs nothing (#2806); the signer's own check is AlgorandPresignedCancelSignerTest's. */
    @Test
    fun anApprovalOfAReviewThatDoesNotShowTheCancelSignsNothing() {
        val ready = ready(request(send(), cancel()))
        val hidden = ready.review.copy(
            warnings = ready.review.warnings.filterNot { it.code == AlgorandCancelShape.WARNING_CODE },
            sections = ready.review.sections.filterNot { it.heading == AlgorandCancelShape.HEADING },
        )

        assertSignsNothing(ready, hidden)
    }

    /** An approval whose cancel fee is not the one Lensly computes for the request at sign time signs nothing. */
    @Test
    fun anApprovalOfAnotherCancelFeeSignsNothing() {
        val ready = ready(request(send(), cancel()))
        val shown = ready.review.copy(
            sections = ready.review.sections.map { section ->
                if (section.heading != AlgorandCancelShape.HEADING) {
                    section
                } else {
                    section.copy(rows = section.rows.map { if (it.label == "Fee") it.copy(value = DisplayValue.Text("0.001000 ALGO", mono = true)) else it })
                }
            },
        )

        assertSignsNothing(ready, shown)
    }

    /** [shown] differs from the review of [ready], and an approval of it signs nothing. */
    private fun assertSignsNothing(ready: AppPrepared.Ready, shown: Review) {
        assertTrue(shown != ready.review, "The approved review differs from the computed one")
        val approval = assertNotNull(Approval.of(shown, shown.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

        val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(ready, approval) } }

        assertEquals(REVIEW_CHANGED, refused.message)
    }

    private fun assertRefused(request: AppRequest) {
        val prepared = runBlocking { ports.appPrepare(walletId, request) }
        assertEquals(READER_FALLBACK, assertIs<AppPrepared.Refused>(prepared).reason)
    }

    private fun ready(request: AppRequest): AppPrepared.Ready = assertIs<AppPrepared.Ready>(runBlocking { ports.appPrepare(walletId, request) })

    private fun approvalOf(ready: AppPrepared.Ready): Approval =
        assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

    /** The cancel Lumio builds (#2797): 0 ALGO from the account to itself, in the send's lease and rounds, at a fee of 0.01 ALGO; then [change]. */
    private fun cancelTxn(): Payment = Payment(
        sender = account,
        fee = CANCEL_FEE,
        firstValid = FIRST_VALID,
        lastValid = LAST_VALID,
        genesisId = NETWORK.genesisId,
        genesisHash = NETWORK.genesisHash,
        note = ByteArray(0),
        lease = LEASE,
        group = null,
        rekeyTo = null,
        receiver = account,
        amount = 0UL,
        closeTo = null,
    )

    private fun cancel(change: Payment.() -> Payment = { this }): ByteArray = AlgoTxnEncoder.encodePayment(cancelTxn().change())

    /** Lumio's leased send of 2 ALGO to [RECIPIENT] at the minimum fee; then [change]. */
    private fun send(change: Payment.() -> Payment = { this }): ByteArray =
        AlgoTxnEncoder.encodePayment(cancelTxn().copy(receiver = RECIPIENT, amount = 2_000_000UL, fee = 1_000UL).change())

    /** The request for [send] on account 0 of this wallet, carrying [cancel] as key 7 when it is set, parsed as the Parser Sandbox parses it. */
    private fun request(send: ByteArray, cancel: ByteArray?): AppRequest {
        val fingerprint = checkNotNull(runBlocking { ports.wallets() }.single().masterFingerprint)
        val path = listOf(44L to true, 283L to true, 0L to true, 0L to false, 0L to false).flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }
        val keypath = Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(path), Cbor.Uint(2L) to Cbor.Uint(fingerprint.toLong()))))
        val fields = listOfNotNull(
            Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x11 })),
            Cbor.Uint(2L) to Cbor.Bytes(send),
            Cbor.Uint(3L) to keypath,
            Cbor.Uint(4L) to Cbor.Text(""),
            Cbor.Uint(5L) to Cbor.Text("Lumio"),
            Cbor.Uint(6L) to Cbor.Uint(1L),
            cancel?.let { Cbor.Uint(7L) to Cbor.Bytes(it) },
        )
        val parsed = AlgorandRequestParser.parse(AlgoSignRequest.UR_TYPE, Cbor.encode(Cbor.Dict(fields)), ParserLimits())
        return assertIs<ParseOutcome.Parsed>(parsed).request
    }

    /** The byte-string fields of the algo-signature in the one frame of [parts], by key. */
    private fun signatureFieldsOf(parts: List<String>): Map<Long, ByteArray> {
        val scanner = UrScanner()
        assertTrue(scanner.receive(parts.single()))
        val ur = assertNotNull(scanner.result())
        assertEquals("algo-signature", ur.type)
        return (Cbor.decode(ur.cborBytes) as Cbor.Dict).entries
            .filter { (_, value) -> value is Cbor.Bytes }
            .associate { (key, value) -> (key as Cbor.Uint).value to (value as Cbor.Bytes).value }
    }

    private companion object {
        val NETWORK = AlgorandNetwork.MAINNET
        val RECIPIENT = ByteArray(32) { 0x21 }
        val LEASE = ByteArray(32) { 0x17 }
        const val FIRST_VALID = 47_811_340UL
        const val LAST_VALID = 47_812_340UL
        const val CANCEL_FEE = 10_000UL
        const val REVIEW_CHANGED = "What Lensly shows for this request changed after you approved it. Nothing was signed."
    }
}
