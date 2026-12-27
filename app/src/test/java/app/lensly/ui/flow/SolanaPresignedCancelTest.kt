package app.lensly.ui.flow

import android.content.Context
import app.airvault.chains.solana.lumioNonceAccountOf
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolanaCancelShape
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestParser
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.Approval
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.checkLabels
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.WalletStore
import app.lensly.app.installAll
import app.lensly.app.sign.AppPrepared
import app.lensly.app.testVaultGate
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.flow.SolanaRequestFixtures.advance
import app.lensly.ui.flow.SolanaRequestFixtures.message
import app.lensly.ui.flow.SolanaRequestFixtures.nonceCancel
import app.lensly.ui.flow.SolanaRequestFixtures.nonceSend
import app.lensly.ui.flow.SolanaRequestFixtures.price
import app.lensly.ui.flow.SolanaRequestFixtures.transfer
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
 * A Solana send that carries its cancel (#2806), as Lumio sends it, through the real ports and signer: Lensly shows and signs the cancel only when it
 * advances the send's own durable nonce first, with the same nonce account and value, then sets only compute budget values, then sends 0 SOL from
 * the signing account to itself, which pays the fee and is its only signer, with no other account; any other cancel refuses the whole request
 * with the reader's fallback sentence.
 */
@RunWith(RobolectricTestRunner::class)
class SolanaPresignedCancelTest {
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
        account = SolanaAccount.publicKey(Mnemonic.of(words).use { it.deriveSeed("") }, 0)
    }

    @After
    fun closeVault() {
        session.close()
    }

    @Test
    fun theReviewShowsTheCancelBesideTheSendInTheApprovedWords() {
        val ready = ready(request(send(), nonceCancel(account, NONCE_VALUE)))

        assertTrue(ready.signsCancel)
        assertEquals(
            "Lensly also signs a cancel for this send: 0 SOL to this same account, same nonce, max fee 105000 lamports. Whoever holds the signed " +
                "cancel can send it. It moves no funds away from you, and it can stop this send only if it lands first.",
            ready.review.warnings.last().message,
        )
        assertNull(ready.review.warnings.last().acknowledge, "The cancel sentence has no check to tick")
        val section = ready.review.sections.last()
        assertEquals("Also Signed: Its Cancel", section.heading)
        assertEquals(
            listOf(
                "To" to "Your account · ${ready.signer.name}",
                "Value" to "0 SOL",
                "Nonce Account" to "Same as this send",
                "Priority Fee" to "up to 100000 lamports",
                "Max Fee" to "up to 105000 lamports",
            ),
            section.rows.map { it.label to it.value.text() },
        )
    }

    /** The cancel section is added after the send's review, so it follows the origin row, which follows the send's own recipient and amount. */
    @Test
    fun theCancelSectionFollowsTheOriginRowOfTheSend() {
        val ready = ready(request(send(), nonceCancel(account, NONCE_VALUE)))

        assertEquals(
            listOf("SOL Transfer", "To", "Claimed by Request (Not Verified)", "To", "Value"),
            ready.review.sections.flatMap { it.rows }.map { it.label }.filter { it in setOf("SOL Transfer", "To", "Claimed by Request (Not Verified)", "Value") },
        )
        assertEquals(SolanaCancelShape.HEADING, ready.review.sections.last().heading)
    }

    /**
     * The cancel's own review warns of its durable nonce and of its cancel shape (#3233 review: a second transaction's own warnings are shown too).
     * The send shows the first, word for word, and the banner sentence takes the place of the second.
     */
    @Test
    fun everyWarningOfTheCancelsOwnReviewIsShown() {
        val ready = ready(request(send(), nonceCancel(account, NONCE_VALUE)))
        val sol = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(ready.request.body)).request
        val cancelRequest = assertNotNull(SolanaCancelShape.requestOf(sol))
        val own = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(cancelRequest, listOf(account))).review.toReview().warnings

        assertEquals(listOf("solana.durable-nonce", "solana.cancel"), own.map { it.code })
        val shown = ready.review.warnings.map { it.code to it.message }
        assertTrue(own.first().let { it.code to it.message } in shown, "The durable nonce warning is shown")
        assertEquals(1, ready.review.warnings.count { it.code == SolanaCancelShape.WARNING_CODE })
    }

    /** One approval signs the send and its cancel with the account's key, in one answer: both signatures verify against their own messages. */
    @Test
    fun aValidPairIsSignedByOneApprovalAndBothVerify() {
        val send = send()
        val cancel = nonceCancel(account, NONCE_VALUE)
        val ready = ready(request(send, cancel))

        val fields = SolanaRequestFixtures.signatureFieldsOf(runBlocking { ports.appSign(ready, approvalOf(ready)) })

        assertTrue(Ed25519Signer.verify(account, send, fields.getValue(2L)), "The send verifies")
        assertTrue(Ed25519Signer.verify(account, cancel, fields.getValue(3L)), "The cancel verifies")
    }

    @Test
    fun aSendWithoutACancelIsReviewedAndAnsweredAsBefore() {
        val ready = ready(request(send(), cancel = null))

        assertFalse(ready.signsCancel)
        assertTrue(ready.review.sections.none { it.heading == SolanaCancelShape.HEADING })
        assertTrue(ready.review.warnings.none { it.code == SolanaCancelShape.WARNING_CODE })
        val fields = SolanaRequestFixtures.signatureFieldsOf(runBlocking { ports.appSign(ready, approvalOf(ready)) })
        assertEquals(setOf(2L), fields.keys, "The answer carries the send's signature alone")
    }

    @Test
    fun aCancelOfAnotherNonceValueRefusesTheWholeRequest() {
        assertRefused(request(send(), nonceCancel(account, ByteArray(32) { 0x44 })))
    }

    @Test
    fun aSendOfAnotherNonceAccountThanItsCancelRefusesTheWholeRequest() {
        val other = ByteArray(32) { 0x31 }
        val send = message(
            listOf(account),
            listOf(other, RECIPIENT),
            NONCE_VALUE,
            listOf(advance(other, account), price(SolanaRequestFixtures.LUMIO_PRICE), transfer(account, RECIPIENT, LAMPORTS)),
        )
        assertRefused(request(send, nonceCancel(account, NONCE_VALUE)))
    }

    @Test
    fun aCancelThatDoesNotAdvanceTheNonceFirstRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel(listOf(price(PRICE), advance(nonce, account), transfer(account, account, 0L)))))
    }

    @Test
    fun aCancelThatSendsALamportRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel(listOf(advance(nonce, account), price(PRICE), transfer(account, account, 1L)))))
    }

    @Test
    fun aCancelToAnotherAccountRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel(listOf(advance(nonce, account), price(PRICE), transfer(account, RECIPIENT, 0L)), listOf(nonce, RECIPIENT))))
    }

    @Test
    fun aCancelWithTwoTransfersRefusesTheWholeRequest() {
        val instructions = listOf(advance(nonce, account), price(PRICE), transfer(account, account, 0L), transfer(account, account, 0L))
        assertRefused(request(send(), cancel(instructions)))
    }

    @Test
    fun aCancelWithNoTransferRefusesTheWholeRequest() {
        assertRefused(request(send(), cancel(listOf(advance(nonce, account), price(PRICE)))))
    }

    @Test
    fun aCancelPaidByAnotherAccountRefusesTheWholeRequest() {
        val payer = ByteArray(32) { 0x52 }
        val cancel = message(
            listOf(payer, account),
            listOf(nonce),
            NONCE_VALUE,
            listOf(advance(nonce, account), price(PRICE), transfer(account, account, 0L)),
        )
        assertRefused(request(send(), cancel))
    }

    @Test
    fun aCancelThatListsAnotherAccountRefusesTheWholeRequest() {
        val cancel = message(
            listOf(account),
            listOf(nonce),
            NONCE_VALUE,
            listOf(advance(nonce, account), price(PRICE), transfer(account, account, 0L)),
            readonly = listOf(ByteArray(32) { 0x63 }),
        )
        assertRefused(request(send(), cancel))
    }

    @Test
    fun aCancelOfASendWithoutADurableNonceRefusesTheWholeRequest() {
        val send = message(listOf(account), listOf(RECIPIENT), NONCE_VALUE, listOf(price(SolanaRequestFixtures.LUMIO_PRICE), transfer(account, RECIPIENT, LAMPORTS)))
        assertRefused(request(send, nonceCancel(account, NONCE_VALUE)))
    }

    @Test
    fun aCancelThatDoesNotReadRefusesTheWholeRequest() {
        assertRefused(request(send(), byteArrayOf(1, 2, 3)))
    }

    /** An approval of a review that does not show the cancel signs nothing (#2806); the signer's own check is SolanaPresignedCancelSignerTest's. */
    @Test
    fun anApprovalOfAReviewThatDoesNotShowTheCancelSignsNothing() {
        val ready = ready(request(send(), nonceCancel(account, NONCE_VALUE)))
        val hidden = ready.review.copy(
            warnings = ready.review.warnings.filterNot { it.code == SolanaCancelShape.WARNING_CODE },
            sections = ready.review.sections.filterNot { it.heading == SolanaCancelShape.HEADING },
        )
        val approval = assertNotNull(Approval.of(hidden, hidden.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

        val refused = assertFailsWith<IllegalArgumentException> { runBlocking { ports.appSign(ready, approval) } }

        assertEquals(REVIEW_CHANGED, refused.message)
    }

    /**
     * The fees the review shows come from the registry, which a package can change after the review. An approval whose cancel fees are not the
     * ones Lensly computes for the request at sign time signs nothing (PR #3262 review, lane a).
     */
    @Test
    fun anApprovalOfOtherCancelFeesSignsNothing() {
        val ready = ready(request(send(), nonceCancel(account, NONCE_VALUE)))
        val shown = ready.review.copy(
            sections = ready.review.sections.map { section ->
                if (section.heading != SolanaCancelShape.HEADING) section else section.copy(rows = section.rows.map(::oneLamport))
            },
        )

        assertSignsNothing(ready, shown)
    }

    /** The same holds for the send's own fee rows, with or without a cancel (master, before #2806). */
    @Test
    fun anApprovalOfOtherSendFeesSignsNothing() {
        val ready = ready(request(send(), cancel = null))
        val shown = ready.review.copy(facts = ready.review.facts.map(::oneLamport), sections = ready.review.sections.map { it.copy(rows = it.rows.map(::oneLamport)) })

        assertSignsNothing(ready, shown)
    }

    /** [row] showing a fee of 1 lamport when it is a fee row. */
    private fun oneLamport(row: ReviewRow): ReviewRow =
        if (row.label == "Max Fee" || row.label == "Priority Fee") row.copy(value = DisplayValue.Text("1 lamports", mono = true)) else row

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

    /** The account's own nonce account, which Lumio's sends advance. */
    private val nonce: ByteArray get() = lumioNonceAccountOf(account)

    /** Lumio's send of [LAMPORTS] to [RECIPIENT] at [NONCE_VALUE]. */
    private fun send(): ByteArray = SolanaRequestFixtures.nonceSend(account, RECIPIENT, LAMPORTS, NONCE_VALUE)

    /** A cancel at [NONCE_VALUE] signed by the account alone, with [writable] accounts and [instructions]. */
    private fun cancel(instructions: List<SolanaRequestFixtures.Instruction>, writable: List<ByteArray> = listOf(nonce)): ByteArray =
        message(listOf(account), writable, NONCE_VALUE, instructions)

    /** The request for [send] on account 0 of this wallet, carrying [cancel] as key 8 when it is set, parsed as the Parser Sandbox parses it. */
    private fun request(send: ByteArray, cancel: ByteArray?): AppRequest {
        val fingerprint = checkNotNull(runBlocking { ports.wallets() }.single().masterFingerprint)
        val cbor = SolanaRequestFixtures.requestCbor(send, fingerprint).let { if (cancel == null) it else SolanaRequestFixtures.withCancel(it, cancel) }
        return assertIs<ParseOutcome.Parsed>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, cbor, ParserLimits())).request
    }

    private companion object {
        val RECIPIENT = ByteArray(32) { 0x21 }
        val NONCE_VALUE = ByteArray(32) { 0x17 }
        const val LAMPORTS = 1_000_000L
        const val PRICE = SolanaRequestFixtures.CANCEL_PRICE
        const val REVIEW_CHANGED = "What Lensly shows for this request changed after you approved it. Nothing was signed."
    }
}
