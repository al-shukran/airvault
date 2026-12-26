package app.lensly.ui.flow

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.WalletStore
import app.lensly.app.addressKeyOf
import app.lensly.app.installAll
import app.lensly.app.sign.AppPrepared
import app.lensly.app.testVaultGate
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.Cbor
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.sign.ADDRESS_BOOK_UNREAD
import app.lensly.ui.theme.LumenTheme
import java.io.File
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionEncoder

/**
 * The review step of the sign route, with a request the real ports prepared (#2806): a request that carries the cancel of its send says
 * "Hold to Sign Both", and the same send alone says "Hold to Sign". The route hands the step the prepared request whole, so the label cannot be
 * left out between the ports and the screen.
 */
@RunWith(RobolectricTestRunner::class)
class AppReviewStepTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val words = List(23) { "abandon" } + "art"
    private lateinit var session: VaultSession
    private lateinit var walletId: String
    private lateinit var ports: VaultSignPorts

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() })
        val store = WalletStore(session)
        walletId = store.create(name = "MAIN", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(walletId)
        val gate = testVaultGate(Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1)))
        gate.adopt(session, gate.unlockEpoch())
        ports = VaultSignPorts(context, gate)
    }

    @After
    fun closeVault() {
        session.close()
    }

    @Test
    fun theHoldNamesBothWhenThePreparedRequestSignsItsCancel() {
        val alone = prepared(cancel = null)
        val ready = prepared(cancel = TransactionEncoder.encode(legacy(BigInteger.valueOf(22_000_000_000L), alone.signer.address, BigInteger.ZERO), MONAD))

        show(ready)

        compose.onAllNodesWithText("Hold to Sign Both").assertCountEquals(1)
        compose.onAllNodesWithText("Hold to Sign").assertCountEquals(0)
    }

    @Test
    fun theHoldKeepsItsLabelWhenThePreparedRequestSignsTheSendAlone() {
        show(prepared(cancel = null))

        compose.onAllNodesWithText("Hold to Sign").assertCountEquals(1)
        compose.onAllNodesWithText("Hold to Sign Both").assertCountEquals(0)
    }

    private fun show(ready: AppPrepared.Ready) {
        compose.setContent {
            LumenTheme {
                AppReviewStep(ready, ready.addressNotes, emptyList(), emptySet(), { _, _ -> }, {}, {}, { _, _ -> }, ready.addressBookUnread)
            }
        }
        compose.waitForIdle()
    }

    /**
     * #3533: an Address Book that cannot be read leaves the lookalike check undone, so the review the real ports prepare says so in its banner
     * and does not show the green "No warnings" line.
     */
    @Test
    fun aDamagedAddressBookIsSaidAndTheReviewIsNotShownClean() {
        session.putVaultRecord("address-book", byteArrayOf(9, 9, 9))
        val ready = prepared(cancel = null)

        assertTrue(ready.addressBookUnread)
        show(ready)

        compose.onAllNodesWithText(ADDRESS_BOOK_UNREAD).assertCountEquals(1)
        compose.onAllNodesWithText("No warnings").assertCountEquals(0)
    }

    /** A readable Address Book leaves the review as it was: no unread line, and the green line of a review with no warning (#3533). */
    @Test
    fun aReadableAddressBookKeepsTheReviewClean() {
        val ready = prepared(cancel = null)

        assertFalse(ready.addressBookUnread)
        show(ready)

        compose.onAllNodesWithText(ADDRESS_BOOK_UNREAD).assertCountEquals(0)
        compose.onAllNodesWithText("No warnings").assertCountEquals(1)
    }

    /**
     * A read of the Address Book that fails while the review is open keeps the notes the review was made with, so a lookalike an earlier read
     * found stays, and says the book could not be read (#3533).
     */
    @Test
    fun aFailedReReadKeepsTheEarlierLookalikeAndIsSaid() {
        val saved = AddressBookEntry("entry-1", "0x9858EfFD232B4033E47d90003D41EC34EcaEda95", "Mum", null)
        val ready = prepared(cancel = null).let { it.copy(addressNotes = mapOf(addressKeyOf(RECIPIENT) to AddressNotes(null, null, lookalike = saved))) }

        val shown = notesNow(ready, Result.failure(IllegalStateException("damaged")), own = emptyMap())

        assertEquals(ShownNotes(ready.addressNotes, bookUnread = true), shown)
    }

    /** A read that succeeds checks the book as it is now, so the review reads as checked (#3533). */
    @Test
    fun aSuccessfulReReadIsChecked() {
        val ready = prepared(cancel = null).copy(addressBookUnread = true)

        assertFalse(notesNow(ready, Result.success(emptyList()), own = emptyMap()).bookUnread)
        assertTrue(notesNow(ready, book = null, own = emptyMap()).bookUnread)
    }

    /** The review the real ports prepare for a legacy Monad send from account 0, with [cancel] as its key 8 when it is set. */
    private fun prepared(cancel: ByteArray?): AppPrepared.Ready {
        val fingerprint = checkNotNull(runBlocking { ports.wallets() }.single().masterFingerprint)
        val send = TransactionEncoder.encode(legacy(BigInteger.valueOf(20_000_000_000L), RECIPIENT, BigInteger.ONE), MONAD)
        return assertIs<AppPrepared.Ready>(runBlocking { ports.appPrepare(walletId, requestOf(send, fingerprint, cancel)) })
    }

    private fun legacy(gasPrice: BigInteger, to: String, value: BigInteger): RawTransaction =
        RawTransaction.createTransaction(BigInteger.valueOf(3), gasPrice, BigInteger.valueOf(60_000), to, value, "0x")

    /** The eth-sign-request a wallet sends for [signData] from account 0 of the wallet with [fingerprint], parsed as the Parser Sandbox parses it. */
    private fun requestOf(signData: ByteArray, fingerprint: Int, cancel: ByteArray?): AppRequest {
        val steps = listOf(44L to true, 60L to true, 0L to true, 0L to false, 0L to false)
        val keypath = listOf<Pair<Cbor, Cbor>>(
            Cbor.Uint(1) to Cbor.Arr(steps.flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }),
            Cbor.Uint(2) to Cbor.Uint(fingerprint.toLong() and 0xFFFF_FFFFL),
        )
        val fields = buildList<Pair<Cbor, Cbor>> {
            add(Cbor.Uint(1) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x33 })))
            add(Cbor.Uint(2) to Cbor.Bytes(signData))
            add(Cbor.Uint(3) to Cbor.Uint(DataType.TRANSACTION.wire.toLong()))
            add(Cbor.Uint(4) to Cbor.Uint(MONAD))
            add(Cbor.Uint(5) to Cbor.Tagged(304, Cbor.Dict(keypath)))
            cancel?.let { add(Cbor.Uint(8) to Cbor.Bytes(it)) }
        }
        return assertIs<ParseOutcome.Parsed>(EvmRequestParser.parse(EthSignRequest.UR_TYPE, Cbor.encode(Cbor.Dict(fields)), ParserLimits())).request
    }

    private companion object {
        const val MONAD = 10143L
        const val RECIPIENT = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    }
}
