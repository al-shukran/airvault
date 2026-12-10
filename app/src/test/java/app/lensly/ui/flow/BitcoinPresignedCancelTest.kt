package app.lensly.ui.flow

import android.content.Context
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.bitcoin.signer.BitcoinSigner
import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcRefusedException
import app.airvault.core.model.Approval
import app.airvault.core.model.checkLabels
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignerRef
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.WalletStore
import app.lensly.app.export.partsOf
import app.lensly.app.installAll
import app.lensly.app.sign.AppPrepared
import app.lensly.app.testVaultGate
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.DEFAULT_MAX_FRAGMENT
import app.lensly.core.ur.framesOf
import app.lensly.core.ur.PathStep
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.Mnemonic
import app.lensly.core.wallet.WalletKeyAccess
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.DataEntry
import fr.acinq.bitcoin.psbt.Psbt
import com.sparrowwallet.hummingbird.UR
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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
 * A Bitcoin send that carries its cancel (#2806), as Lumio sends it, through the real ports and signer: Lensly shows and signs the cancel only when it
 * has exactly one output, to a change address of the signing account that Lensly derives itself, spends every input of the send, and pays a fee above
 * the send's; any other cancel refuses the whole request with the reader's fallback sentence.
 */
@RunWith(RobolectricTestRunner::class)
class BitcoinPresignedCancelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val words = List(23) { "abandon" } + "art"
    private lateinit var session: VaultSession
    private lateinit var walletId: String
    private lateinit var ports: VaultSignPorts
    private lateinit var account: BtcAccount
    private lateinit var spends: List<BtcFixtures.Spend>

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() })
        val store = WalletStore(session)
        walletId = store.create(name = "MAIN", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(walletId)
        store.addBitcoinAccounts(walletId, ScriptType.NATIVE_SEGWIT, BtcNetwork.TESTNET4, 1, BulkCap.DEFAULT.accounts)
        val gate = testVaultGate(Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1)))
        gate.adopt(session, gate.unlockEpoch())
        ports = VaultSignPorts(context, gate)
        account = BtcAccount.fromSeed(seed(), BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
        spends = listOf(
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L, salt = 1), account, 0, 0),
            BtcFixtures.Spend(BtcFixtures.funding(account, 0, 1, 50_000L, salt = 2), account, 0, 1),
        )
    }

    @After
    fun closeVault() {
        session.close()
    }

    @Test
    fun theReviewShowsTheCancelBesideTheSendInTheApprovedWords() {
        val ready = ready(request(cancel(CHANGE_0 to 130_000L)))

        assertTrue(ready.signsCancel)
        assertEquals(
            "Lensly also signs a cancel for this send: the same 2 coins back to this same account, fee 0.00020000 BTC. Whoever holds the signed " +
                "cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first.",
            ready.review.warnings.last().message,
        )
        assertEquals(null, ready.review.warnings.last().acknowledge, "The cancel sentence has no check to tick")
        val section = ready.review.sections.last()
        assertEquals("Also Signed: Its Cancel", section.heading)
        assertEquals(
            listOf(
                "Spends" to "Same 2 coins as this send",
                "To" to "Your account · ${ready.signer.name}",
                "Amount" to "0.00130000 BTC",
                "Fee Rate" to "112.4 sat/vB",
                "Network Fee" to "0.00020000 BTC",
            ),
            section.rows.map { it.label to it.value.text() },
        )
    }

    /** One approval signs the send and its cancel with the account's keys, in one answer: both verify against the coins they spend. */
    @Test
    fun aValidPairIsSignedByOneApprovalAndBothVerify() {
        val ready = ready(request(cancel(CHANGE_0 to 130_000L)))
        val approval = approvalOf(ready)

        val frames = runBlocking { ports.appSign(ready, approval) }
        val answer = answerOf(ready, approval)

        assertEquals(partsOf(framesOf(UR(answer.urType, answer.cbor), DEFAULT_MAX_FRAGMENT)), frames)
        val psbt = BtcPsbt.parse((Cbor.decode(answer.cbor) as Cbor.Bytes).value)
        assertTrue(BtcFixtures.verifies(BtcFixtures.finalize(psbt, spends), BtcFixtures.prevouts(spends)), "The send verifies")
        val signedCancel = Transaction.read(psbt.global.unknown.single { it.key == BtcCancelShape.KEY }.value.toByteArray())
        assertEquals(listOf(TxOut(Satoshi(130_000L), CHANGE_0)), signedCancel.txOut)
        assertTrue(BtcFixtures.verifies(signedCancel, BtcFixtures.prevouts(spends)), "The cancel verifies")
    }

    @Test
    fun aSendWithoutACancelIsReviewedAndAnsweredAsBefore() {
        val ready = ready(request(send()))

        assertFalse(ready.signsCancel)
        assertTrue(ready.review.sections.none { it.heading == BtcCancelShape.HEADING })
        assertTrue(ready.review.warnings.none { it.code == BtcCancelShape.WARNING_CODE })
        val psbt = BtcPsbt.parse((Cbor.decode(answerOf(ready, approvalOf(ready)).cbor) as Cbor.Bytes).value)
        assertTrue(psbt.global.unknown.none { it.key == BtcCancelShape.KEY })
    }

    @Test
    fun aCancelWithAnotherOutputRefusesTheWholeRequest() {
        assertRefused(request(cancel(OUTSIDE to 130_000L)))
    }

    @Test
    fun aCancelWithTwoOutputsRefusesTheWholeRequest() {
        assertRefused(request(cancel(CHANGE_0 to 65_000L, CHANGE_1 to 65_000L)))
    }

    @Test
    fun aCancelThatMissesAnInputOfTheSendRefusesTheWholeRequest() {
        assertRefused(request(cancel(CHANGE_0 to 80_000L, inputs = 1)))
    }

    @Test
    fun aCancelWhoseFeeIsNotHigherRefusesTheWholeRequest() {
        assertRefused(request(cancel(CHANGE_0 to 140_000L)), "the same fee")
        assertRefused(request(cancel(CHANGE_0 to 145_000L)), "a lower fee")
    }

    /** A send that spends a coin of another wallet too: its cancel would pay that coin to this account, so the whole request is refused. */
    @Test
    fun aCancelOfASendWithACoinOfAnotherWalletRefusesTheWholeRequest() {
        val outside = BtcAccount.fromSeed(ByteArray(16) { 9 }, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0)
        spends = spends.take(1) + BtcFixtures.Spend(BtcFixtures.funding(outside, 0, 0, 50_000L, salt = 3), outside, 0, 0)

        ready(request(send()))
        assertRefused(request(cancel(CHANGE_0 to 130_000L)))
    }

    @Test
    fun aCancelThatDoesNotReadRefusesTheWholeRequest() {
        assertRefused(request(send().withCancelBytes(byteArrayOf(1, 2, 3))))
    }

    /** The signer checks the cancel again: an approval whose review does not show it signs nothing, neither the send nor the cancel. */
    @Test
    fun theSignerRefusesACancelTheApprovedReviewDoesNotShow() {
        val ready = ready(request(cancel(CHANGE_0 to 130_000L)))
        val hidden = ready.review.copy(
            sections = ready.review.sections.filterNot { it.heading == BtcCancelShape.HEADING },
            warnings = ready.review.warnings.filterNot { it.code == BtcCancelShape.WARNING_CODE },
        )
        val approval = assertNotNull(Approval.of(hidden, hidden.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

        val refused = assertFailsWith<BtcRefusedException> { answerOf(ready, approval) }

        assertEquals(READER_FALLBACK, refused.message)
    }

    private fun assertRefused(request: AppRequest, case: String = "") {
        val prepared = runBlocking { ports.appPrepare(walletId, request) }
        assertEquals(READER_FALLBACK, assertIs<AppPrepared.Refused>(prepared, case).reason, case)
    }

    private fun ready(request: AppRequest): AppPrepared.Ready = assertIs<AppPrepared.Ready>(runBlocking { ports.appPrepare(walletId, request) })

    private fun approvalOf(ready: AppPrepared.Ready): Approval =
        assertNotNull(Approval.of(ready.review, ready.review.checkLabels().toSet(), ready.walletId, ready.accountIndex, ready.request.canonicalBytes()))

    private fun answerOf(ready: AppPrepared.Ready, approval: Approval) =
        BitcoinSigner().sign(BitcoinSigner().decode(ready.request), approval, WalletKeyAccess(seed()))

    /** The send: 30,000 sats to receive address 5 and 110,000 back to change address 0, from both coins, so its fee is 10,000 sats. */
    private fun send(): Psbt = BtcFixtures.psbt(spends, BtcFixtures.paying(account, paid = 30_000L, change = 110_000L))

    /** The send carrying, under the cancel's key, the unsigned transaction that spends its first [inputs] coins and pays [outputs]. */
    private fun cancel(vararg outputs: Pair<ByteVector, Long>, inputs: Int = spends.size): Psbt {
        val tx = Transaction(
            version = 2,
            txIn = spends.take(inputs).map { TxIn(OutPoint(it.funding.hash, 0L), ByteVector.empty, 0xFFFFFFFDL) },
            txOut = outputs.map { (script, sats) -> TxOut(Satoshi(sats), script) },
            lockTime = 0L,
        )
        return send().withCancelBytes(Transaction.write(tx))
    }

    private fun Psbt.withCancelBytes(bytes: ByteArray): Psbt =
        copy(global = global.copy(unknown = global.unknown + DataEntry(BtcCancelShape.KEY, ByteVector(bytes))))

    private fun request(psbt: Psbt): AppRequest = AppRequest(
        RequestHeader(
            app = bitcoinManifest.id,
            chain = bitcoinManifest.networks.single { it.testnet }.chainId,
            kind = RequestKind.TRANSACTION,
            signers = listOf(SignerRef(account.masterFingerprint.toInt(), listOf(PathStep(84, true), PathStep(1, true), PathStep(0, true)))),
            requestId = null,
        ),
        BtcPsbt.requestBody("crypto-psbt", Psbt.write(psbt).toByteArray()),
    )

    private fun seed(): ByteArray = Mnemonic.of(words).use { it.deriveSeed("") }

    /** The script of [account]'s address at [branch]/[index]. */
    private fun scriptOf(account: BtcAccount, branch: Int, index: Int): ByteVector = BtcFixtures.funding(account, branch, index, 1L).txOut[0].publicKeyScript

    private val CHANGE_0: ByteVector get() = scriptOf(account, 1, 0)

    private val CHANGE_1: ByteVector get() = scriptOf(account, 1, 1)

    /** Change address 0 of an account of another wallet. */
    private val OUTSIDE: ByteVector
        get() = scriptOf(BtcAccount.fromSeed(ByteArray(16) { 9 }, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, 0), 1, 0)
}
