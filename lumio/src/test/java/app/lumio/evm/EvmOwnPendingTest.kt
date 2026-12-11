package app.lumio.evm

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.provider.ProviderError
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SummaryRow
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import java.io.IOException
import java.math.BigInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The review of an EVM send warns, and needs a tick, exactly when Lumio broadcast a send from the same account on the same chain with the same nonce
 * and has not seen it confirmed (#1894). Lumio records the nonce of each send it broadcasts, or whose outcome is unknown, and of no send the network
 * refused.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class EvmOwnPendingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() }) }

    private val chain = EvmChain(10143L, "Monad Testnet", "MON", 18, true, "https://testnet.monadexplorer.com")
    private val base = EvmChain(8453L, "Base", "ETH", 18, false, "https://basescan.org")
    private val from = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    private val otherAccount = "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359"
    private val wallet = "11111111-2222-4333-8444-555555555555"

    private val warning = "This send uses nonce 7, the same as a send you made that is still pending. It can replace that send."
    private val tick = "I understand it can replace my pending send."
    private val hint = "Tick the box to show this send."

    private fun send(nonce: Long = 7L, confirmed: Long = 7L, on: EvmChain = chain, account: String = from) = PreparedSend(
        chain = on,
        index = 0,
        from = account,
        to = "0xdbF03B407c01E7cD3CBea99509d93f8DDDC8C6FB",
        valueWei = BigInteger.TEN.pow(16),
        nonce = nonce,
        gasLimit = BigInteger.valueOf(21_000L),
        maxFeePerGas = BigInteger.valueOf(3_000_000_000L),
        maxPriorityFeePerGas = BigInteger.ONE,
        balanceWei = BigInteger.TEN.pow(18),
        confirmedNonce = confirmed,
    )

    /** The record the route writes for a broadcast of [sent]. */
    private fun recordOf(sent: PreparedSend): () -> Unit = { EvmSentNonces.add(session, wallet, sent.chain.chainId, sent.from, sent.nonce) }

    @Test
    fun aSendWithTheNonceOfAnOwnPendingSendNeedsTheTick() {
        EvmSentNonces.add(session, wallet, chain.chainId, from, 7L)
        val next = send(nonce = 7L, confirmed = 7L)

        assertEquals(OwnPendingCheck.PENDING, EvmOwnPending.replacesOwnPending(session, next))
        assertEquals(warning, EvmOwnPending.warningOf(OwnPendingCheck.PENDING, next.nonce))
        assertEquals(tick, EvmOwnPending.TICK)
        assertEquals(hint, EvmOwnPending.HINT)

        var shown = 0
        compose.setContent {
            ClearAirTheme {
                var ticked by remember { mutableStateOf(false) }
                SendReviewPage(
                    heading = AnnotatedString("Send 0.01 MON?"),
                    toTitle = "FelixStone",
                    toDetail = "",
                    toAddress = next.to,
                    validLine = "Address is valid on Monad Testnet",
                    firstTime = null,
                    rows = listOf(SummaryRow("Nonce", "7")),
                    warnings = emptyList(),
                    notice = null,
                    onShow = { shown++ },
                    onEdit = {},
                    backLabel = "Amount",
                    offline = null,
                    onBack = {},
                    onLock = {},
                    confirms = listOf(SendConfirm(EvmOwnPending.warning(next.nonce), EvmOwnPending.TICK, EvmOwnPending.HINT, ticked) { ticked = it }),
                )
            }
        }

        compose.onNodeWithText(warning).assertExists()
        compose.onNodeWithText(hint).assertExists()
        compose.onNodeWithText("Show to Lensly").assertIsNotEnabled()

        compose.onNodeWithText(tick).performClick()

        compose.onNodeWithText("Show to Lensly").assertIsEnabled().performClick()
        compose.onNodeWithText(hint).assertDoesNotExist()
        assertEquals(1, shown)
    }

    private val unreadable = "Lumio could not read the record of your earlier sends, so it could not check whether this send replaces one that is still pending."

    /** The review of [check] for a send with nonce 7, as SendRoutes builds it; returns the count of Show to Lensly taps. */
    private fun review(check: OwnPendingCheck): () -> Int {
        var shown = 0
        compose.setContent {
            ClearAirTheme {
                var ticked by remember { mutableStateOf(false) }
                val confirm = EvmOwnPending.warningOf(check, 7L)?.let { text -> SendConfirm(text, EvmOwnPending.TICK, EvmOwnPending.HINT, ticked) { ticked = it } }
                SendReviewPage(
                    heading = AnnotatedString("Send 0.01 MON?"),
                    toTitle = "FelixStone",
                    toDetail = "",
                    toAddress = send().to,
                    validLine = "Address is valid on Monad Testnet",
                    firstTime = null,
                    rows = listOf(SummaryRow("Nonce", "7")),
                    warnings = emptyList(),
                    notice = null,
                    onShow = { shown++ },
                    onEdit = {},
                    backLabel = "Amount",
                    offline = null,
                    onBack = {},
                    onLock = {},
                    confirms = listOfNotNull(confirm),
                    canShow = confirm?.ticked != false,
                )
            }
        }
        return { shown }
    }

    /** The unreadable-record warning shows with its tick, and Show to Lensly waits for the tick (#3576). */
    private fun assertUnreadableWarnsWithTheTick() {
        val check = EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 7L))
        assertEquals(OwnPendingCheck.UNREADABLE, check)
        assertEquals(unreadable, EvmOwnPending.warningOf(check, 7L))

        val shown = review(check)
        compose.onNodeWithText(unreadable).assertExists()
        compose.onNodeWithText(hint).assertExists()
        compose.onNodeWithText("Show to Lensly").assertIsNotEnabled()

        compose.onNodeWithText(tick).performClick()

        compose.onNodeWithText("Show to Lensly").assertIsEnabled().performClick()
        assertEquals(1, shown())
    }

    /** #3576: a record that fails authentication no longer reads as "no own pending send": the review warns that Lumio could not check. */
    @Test
    fun aRecordThatFailsAuthenticationWarnsWithTheTick() {
        EvmSentNonces.add(session, wallet, chain.chainId, from, 7L)
        val file = session.vaultRecordFileForTesting(EvmSentNonces.RECORD)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })

        assertUnreadableWarnsWithTheTick()
    }

    /** #3576: a record that does not parse warns the same way. */
    @Test
    fun aRecordThatDoesNotParseWarnsWithTheTick() {
        session.putVaultRecord(EvmSentNonces.RECORD, "not a record".encodeToByteArray())

        assertUnreadableWarnsWithTheTick()
    }

    /** A vault with no record, as Lumio 1.1.0 left it, holds no own send: no warning and no tick (#3576 decision). */
    @Test
    fun aMissingRecordShowsNoWarning() {
        assertEquals(false, session.vaultRecordFileForTesting(EvmSentNonces.RECORD).exists())
        val check = EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 7L))
        assertEquals(OwnPendingCheck.CLEAR, check)

        review(check)
        compose.onNodeWithText(unreadable).assertDoesNotExist()
        compose.onNodeWithText(tick).assertDoesNotExist()
        compose.onNodeWithText("Show to Lensly").assertIsEnabled()
    }

    @Test
    fun aRevokeNamesTheRevokeWhenTheRecordCannotBeRead() {
        assertEquals(
            "Lumio could not read the record of your earlier sends, so it could not check whether this revoke replaces one that is still pending.",
            EvmOwnPending.revokeWarningOf(OwnPendingCheck.UNREADABLE, 7L),
        )
        assertEquals(EvmOwnPending.revokeWarning(7L), EvmOwnPending.revokeWarningOf(OwnPendingCheck.PENDING, 7L))
        assertEquals(null, EvmOwnPending.revokeWarningOf(OwnPendingCheck.CLEAR, 7L))
    }

    @Test
    fun aConfirmedNonceNoLongerWarns() {
        EvmSentNonces.add(session, wallet, chain.chainId, from, 7L)

        assertEquals(OwnPendingCheck.CLEAR, EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 8L)))
        assertEquals("the used-up nonce is dropped", emptyList<EvmSentNonce>(), EvmSentNonces.read(session))
    }

    @Test
    fun withoutAnOwnPendingSendThereIsNoWarning() {
        assertEquals(OwnPendingCheck.CLEAR, EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 7L)))
        assertEquals(null, EvmOwnPending.warningOf(OwnPendingCheck.CLEAR, 7L))

        EvmSentNonces.add(session, wallet, chain.chainId, from, 6L)
        assertEquals("a pending send with another nonce does not warn", OwnPendingCheck.CLEAR, EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 6L)))
    }

    @Test
    fun aRecordOfAnotherChainOrAccountDoesNotWarn() {
        EvmSentNonces.add(session, wallet, base.chainId, from, 7L)
        EvmSentNonces.add(session, wallet, chain.chainId, otherAccount, 7L)

        assertEquals(OwnPendingCheck.CLEAR, EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 7L)))
        assertEquals(OwnPendingCheck.PENDING, EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 7L, on = base)))
        assertEquals(OwnPendingCheck.PENDING, EvmOwnPending.replacesOwnPending(session, send(nonce = 7L, confirmed = 7L, account = otherAccount)))
    }

    @Test
    fun aBroadcastSendIsRecordedWithItsNonce() {
        val sent = send(nonce = 7L)
        val hash = runBlocking { EvmOwnPending.recordingBroadcast(recordOf(sent)) { "0x" + "ab".repeat(32) } }

        assertEquals("0x" + "ab".repeat(32), hash)
        assertEquals(true, EvmSentNonces.holds(session, chain.chainId, from, 7L))

        // An answer that does not read leaves the outcome unknown: the send can be pending, so it is recorded too.
        val unknown = send(nonce = 8L)
        val failure = RpcFailure(RpcFailure.Reason.MALFORMED, "mismatch", ProviderError.Unreadable("mismatch"))
        assertThrows(RpcFailure::class.java) { runBlocking { EvmOwnPending.recordingBroadcast(recordOf(unknown)) { throw failure } } }
        assertEquals(true, EvmSentNonces.holds(session, chain.chainId, from, 8L))
    }

    @Test
    fun aRefusedBroadcastIsNotRecorded() {
        val refused = send(nonce = 7L)
        val failure = RpcFailure(RpcFailure.Reason.ERROR, "nonce too low", ProviderError.Fatal("nonce too low"))

        assertThrows(RpcFailure::class.java) { runBlocking { EvmOwnPending.recordingBroadcast(recordOf(refused)) { throw failure } } }

        assertEquals(emptyList<EvmSentNonce>(), EvmSentNonces.read(session))
    }

    /** A submit machine whose broadcast the network accepts, with [record] as the nonce record. */
    private fun acceptedSubmit(record: () -> Unit) = SubmitMachine<String, String>(
        signed = "raw",
        broadcast = { _ -> EvmOwnPending.recordingBroadcast(record = record) { "0xsent" } },
        describe = { _, _ -> SubmitFailure("The transaction could not be sent. Check the balance, then try again.") },
    )

    private fun shown(state: SubmitState<String>): String =
        (state as? SubmitState.Failed)?.let { "Failed(unknown=${it.unknown}, retryable=${it.retryable}) '${it.message}' detail=${it.detail}" } ?: state.toString()

    @Test
    fun aSentBroadcastStaysSentWhenTheVaultFolderRefusesTheWrite() = runBlocking {
        EvmSentNonces.add(session, wallet, chain.chainId, from, 6L)
        val dir = VaultLayout(tmp.root).vaultRecords
        check(dir.setWritable(false, false))
        try {
            val machine = acceptedSubmit(recordOf(send(nonce = 7L)))
            machine.submit()
            val state = machine.state.value
            assertTrue("the network accepted the send, but the machine reads " + shown(state), state is SubmitState.Sent)
        } finally {
            dir.setWritable(true, false)
        }
    }

    @Test
    fun aSentBroadcastStaysSentWhenTheRecordThrowsAnIoError() = runBlocking {
        val machine = acceptedSubmit { throw IOException("No space left on device") }
        machine.submit()
        val state = machine.state.value
        assertTrue("the network accepted the send, but the machine reads " + shown(state), state is SubmitState.Sent)
    }
}
