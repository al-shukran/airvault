package app.lumio.market.sign

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignResponse
import app.airvault.chains.solana.signer.SolanaRequestCheck
import app.airvault.chains.solana.signer.SolanaRequestParser
import app.airvault.chains.solana.signer.SolanaSigner
import app.airvault.chains.solana.signer.SolanaTokenList
import app.airvault.chains.solana.signer.toReview
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.Approval
import app.airvault.core.model.Curve
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.canonicalBytes
import app.lensly.core.parse.ParserLimits
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.ur.SolSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.Ed25519Signer
import app.lumio.CborRobolectricRunner
import app.lumio.LumioVault
import app.lumio.chains.ChainHoldings
import app.lumio.data.db.LumioDatabase
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.rpc.JsonRpc
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.market.BrowserVisit
import app.lumio.market.ConnectionStore
import app.lumio.market.MarketApps
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.tradingkey.TradingKeyRefusal
import app.lumio.market.provider.PageChannel
import app.lumio.market.provider.PageMessage
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SolanaProvider
import app.lumio.market.provider.SolanaProviderScript
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairedWallet
import app.lumio.send.SubmitState
import app.lumio.ui.market.SheetRequestHandler
import app.lumio.ui.market.SolanaSignOverlay
import app.lumio.ui.market.SolanaSiteSigning
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.URDecoder
import fr.acinq.bitcoin.Base58
import java.io.File
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

/**
 * A site's Solana transaction from the page's call to the page's answer. The request Lumio builds is read and signed by Lensly's own parser and
 * signer, with the key of the public BIP39 test phrase.
 */
@RunWith(CborRobolectricRunner::class)
class SolanaRequestTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()


    @get:Rule
    val tmp = TemporaryFolder()

    private val privateKey = SolanaAccount.node(SEED, 0).use { it.privateKey() }
    private val key = Ed25519Signer.publicKeyOf(privateKey)
    private val address = Base58.encode(key)
    private val other = ByteArray(32) { 0x21 }
    private val blockhash = ByteArray(32) { 0x42 }
    private val wallet = PairedWallet(id = "w1", name = "Demo", fingerprint = 1, createdAtMs = 0, bitcoin = emptyList(), solana = listOf(key))
    private val host = "jup.ag"
    private val origin = SiteOrigin.of("https://$host")!!

    private val transfer = message(keys = listOf(key, other, SYSTEM), accounts = listOf(0, 1), data = transferData(2_000_000))
    private val memo = timingMessage(key, NORMAL_TRANSACTION_BYTES)

    private var valid = true
    private var walletRead = CompletableDeferred(Unit)
    private val flow = SiteSignFlow { valid }
    private val broadcasts = mutableListOf<ByteArray>()
    private var network: (ByteArray) -> String = { Base58.encode(it.copyOfRange(1, 65)) }
    private var held: CompletableDeferred<Unit>? = null
    private val sent = mutableListOf<JsonObject>()

    private lateinit var database: LumioDatabase
    private lateinit var connections: ConnectionStore

    @Before
    fun open() {
        database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "solana.db"))
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { it.toByte() })
        connections = ConnectionStore(LumioVault(session, database).cache)
        runBlocking { connections.connect("w1", origin, address) }
    }

    @After
    fun close() = database.close()

    /** One page of [host] with the providers, the handler and the hand-off that the browser wires, served in [scope]. */
    private inner class Page(private val scope: CoroutineScope) {
        val solana = SolanaSiteSigning(
            flow,
            scope,
            {
                walletRead.await()
                wallet
            },
        ) {
            broadcasts += it
            held?.await()
            network(it)
        }
        val requests = SheetRequestHandler(flow, solana = solana)
        private val provider = SolanaProvider(connections, { wallet.solanaSiteWallet() }, { "https://$host/" }, requests)

        fun call(transaction: ByteArray, method: String = "signTransaction", extra: String = "", account: String = address) = scope.launch {
            val input = """{"account":"$account","transaction":"${Base64.getEncoder().encodeToString(transaction)}"$extra}"""
            provider.onMessage(
                PageMessage("""{"id":"1","method":"$method","params":{"inputs":[$input]}}""", origin.value, true),
                PageChannel { sent.add(Json.parseToJsonElement(it).jsonObject) },
            )
        }
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(5) }

    private fun errorCode() = sent.last().getValue("error").jsonObject.getValue("code").jsonPrimitive.int

    private fun output(name: String): ByteArray = Base64.getDecoder().decode(
        sent.last().getValue("result").jsonObject.getValue("outputs").jsonArray.single().jsonObject.getValue(name).jsonPrimitive.content,
    )

    /** The sol-sign-request that the code Lensly scans carries. */
    private fun requestOf(parts: List<String>): ByteArray {
        val decoder = URDecoder()
        parts.forEach { decoder.receivePart(it) }
        return assertNotNull(decoder.result).ur.cborBytes
    }

    private fun scanned(frame: String): UR {
        val scanner = UrScanner()
        assertTrue(scanner.receive(frame))
        return assertNotNull(scanner.result())
    }

    /** Lensly's answer to [parts]: its parser, its review as the approval, and its signer. */
    private fun lenslyAnswer(parts: List<String>): UR {
        val request = assertIs<ParseOutcome.Parsed>(SolanaRequestParser.parse(SolSignRequest.UR_TYPE, requestOf(parts), ParserLimits())).request
        val response = SolanaSigner().sign(SolanaSigner().decode(request), approvalOf(request), Keys())
        return UR(SolSignResponse.UR_TYPE, response.cbor)
    }

    private fun approvalOf(request: AppRequest): Approval {
        val parsed = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(request.body)).request
        val review = assertIs<SolanaRequestCheck.Result.Ok>(SolanaRequestCheck.check(parsed, listOf(key))).review.toReview()
        return assertNotNull(Approval.of(review, emptySet(), "wallet", 0, request.canonicalBytes()))
    }

    private inner class Keys : KeyAccess {
        override fun publicKey(curve: Curve, path: Path): PublicKey = PublicKey(curve, key)

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray = Ed25519Signer.sign(privateKey, message)

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature = error("not used by Solana")

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by Solana")
    }

    /** Shows the sheet to Lensly and scans its signed reply. */
    private suspend fun signOnLensly() {
        until { flow.open != null }
        flow.show()
        flow.scan()
        flow.reply(lenslyAnswer(flow.open!!.parts))
    }

    @Test
    fun lenslySignsTheTransactionAndTheSiteGetsItWithTheBytesUnchanged() = runBlocking {
        for (message in listOf(transfer, byteArrayOf(0x80.toByte()) + transfer + byteArrayOf(0))) {
            val transaction = transactionOf(message)
            val call = Page(this).call(transaction)
            until { flow.open != null }
            val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(requestOf(flow.open!!.parts))).request
            assertContentEquals(message, request.signData)

            signOnLensly()
            call.join()

            val signed = output("signedTransaction")
            assertContentEquals(message, signed.copyOfRange(65, signed.size))
            assertEquals(1, signed[0].toInt())
            assertTrue(Ed25519Signer.verify(key, message, signed.copyOfRange(1, 65)))
            assertEquals(host, flow.signedFor)
            assertTrue(broadcasts.isEmpty())
        }
    }

    @Test
    fun aSignatureAlreadyOnTheTransactionIsKept() = runBlocking {
        val message = message(keys = listOf(other, key, SYSTEM), accounts = listOf(1, 0), data = transferData(5), signers = 2)
        val theirs = ByteArray(64) { 9 }
        val call = Page(this).call(byteArrayOf(2) + theirs + ByteArray(64) + message)

        signOnLensly()
        call.join()

        val signed = output("signedTransaction")
        assertContentEquals(theirs, signed.copyOfRange(1, 65))
        assertTrue(Ed25519Signer.verify(key, message, signed.copyOfRange(65, 129)))
        assertContentEquals(message, signed.copyOfRange(129, signed.size))
    }

    @Test
    fun aVersionLumioDoesNotReadShowsTheUnreadableRefusalAndNoCode() = runBlocking {
        val page = Page(this)
        val call = page.call(transactionOf(byteArrayOf(0x81.toByte()) + transfer + byteArrayOf(0)))
        until { page.solana.refused != null }

        assertEquals("Lumio could not read what $host asked you to sign, so it did not pass it to Lensly.", page.solana.refused!!.refusal.reason)
        assertNull(flow.open)
        assertTrue(sent.isEmpty(), "the site is answered when the sheet is closed")
        page.solana.closeRefusal()
        call.join()

        assertEquals(PageProvider.INVALID_PARAMS, errorCode())
        assertNull(page.solana.refused)
        assertFalse(page.solana.busy)
        assertTrue("var VERSIONS = Object.freeze(['legacy', 0]);" in SolanaProviderScript.source)
    }

    @Test
    fun aTransferToALookupTableAccountNeverReachesLensly() = runBlocking {
        val lookup = byteArrayOf(0x80.toByte()) + message(keys = listOf(key, SYSTEM), accounts = listOf(0, 2), data = transferData(5), program = 1) +
            byteArrayOf(1) + ByteArray(32) { 5 } + byteArrayOf(1, 0, 0)
        val page = Page(this)
        val call = page.call(transactionOf(lookup))
        until { page.solana.refused != null }

        assertEquals(
            "This transaction moves funds or control using an account from an address lookup table. Lensly cannot check that account offline " +
                "and refuses it, so Lumio did not pass it to Lensly.",
            page.solana.refused!!.refusal.reason,
        )
        assertNull(flow.open)
        page.solana.closeRefusal()
        call.join()
    }

    @Test
    fun aTransactionThatLenslyRefusesSaysWhy() {
        val notMine = message(keys = listOf(other, key, SYSTEM), accounts = listOf(0, 1), data = transferData(5))

        val refused = assertIs<SolanaReading.Refused>(readSolanaTransaction(host, transactionOf(notMine), listOf(key), 0, 1L))

        assertEquals(
            "Lensly refuses this transaction, so Lumio did not pass it to Lensly. ${SolanaRequestCheck.NOT_A_SIGNER}",
            refused.refusal.reason,
        )
    }

    @Test
    fun aProgramLumioDoesNotReadAlwaysWarnsAndShowsNoAmount() {
        val sheet = sheetOf(memo)

        assertEquals("Neither Lumio nor Lensly can confirm the amounts. This request can move funds from this account.", sheet.warnings.first())
        val block = sheet.blocks.single()
        assertEquals("Program Lumio does not read", block.title)
        assertIs<SolanaLine.Address>(block.lines.single())
        assertEquals("Amounts shown on $host are the site's own claim.", sheet.notes.first())
    }

    @Test
    fun aKnownProgramInstructionLumioDoesNotReadWarnsItIsUnreadWithoutNamingLensly() {
        // A transfer Lumio reads, then a System Allocate (tag 8): an instruction of a program Lumio reads that it does not read.
        val allocate = byteArrayOf(2, 1, 0, 12) + byteArrayOf(8, 0, 0, 0) + ByteArray(8)
        val message = byteArrayOf(1, 0, 1, 3) + listOf(key, other, SYSTEM).fold(ByteArray(0), ByteArray::plus) + blockhash +
            byteArrayOf(2) + byteArrayOf(2, 2, 0, 1, 12) + transferData(2_000_000) + allocate
        val sheet = sheetOf(message)

        assertEquals(listOf("Lumio could not read this instruction, so it cannot confirm what it moves."), sheet.warnings)
        assertEquals(listOf(null, "Instruction Lumio does not read"), sheet.blocks.map { it.title })
        assertEquals(SolanaLine.Value("Amount", "0.002 SOL"), sheet.blocks.first().lines.first())
        assertEquals(Base58.encode(SYSTEM), (sheet.blocks.last().lines.single() as SolanaLine.Address).address)
        assertEquals(listOf("Amounts shown on $host are the site's own claim.", "Lensly can show warnings and raw data instead of amounts."), sheet.notes)
    }

    @Test
    fun aLoneAllocateIsUnreadWithTruthfulTextAndNoMoveClaim() {
        val message = byteArrayOf(1, 0, 1, 2) + listOf(key, SYSTEM).fold(ByteArray(0), ByteArray::plus) + blockhash +
            byteArrayOf(1) + byteArrayOf(1, 1, 0, 12) + byteArrayOf(8, 0, 0, 0) + ByteArray(8)
        val sheet = sheetOf(message)

        assertEquals(listOf("Lumio could not read this instruction, so it cannot confirm what it moves."), sheet.warnings)
        assertEquals(listOf("Instruction Lumio does not read"), sheet.blocks.map { it.title })
    }

    @Test
    fun aToken2022TransferCheckedWithAHookAccountStillWarnsItsAmountIsUnread() {
        val token2022 = Base58.decode("TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb")
        val source = ByteArray(32) { 3 }
        val mint = ByteArray(32) { 4 }
        val hook = ByteArray(32) { 6 }
        val data = byteArrayOf(12) + ByteArray(8) { 1 } + byteArrayOf(6)
        // keys: signer, source, mint, other (destination), hook, Token-2022; five accounts, so the decoder leaves it Raw.
        val message = byteArrayOf(1, 0, 1, 6) + listOf(key, source, mint, other, hook, token2022).fold(ByteArray(0), ByteArray::plus) + blockhash +
            byteArrayOf(1) + byteArrayOf(5, 5, 1, 2, 3, 0, 4, data.size.toByte()) + data
        val sheet = sheetOf(message)

        assertEquals(listOf("Lumio could not read this instruction, so it cannot confirm what it moves."), sheet.warnings)
        assertEquals("Instruction Lumio does not read", sheet.blocks.single().title)
        assertEquals(listOf("Amounts shown on $host are the site's own claim.", "Lensly can show warnings and raw data instead of amounts."), sheet.notes)
    }

    @Test
    fun aSendShowsItsAmountAndAddress() {
        val sheet = sheetOf(transfer)

        assertEquals(listOf("This sends your SOL to the address below. A sent amount cannot be taken back."), sheet.warnings)
        assertEquals(listOf(SolanaLine.Value("Amount", "0.002 SOL"), SolanaLine.Address("To", Base58.encode(other))), sheet.blocks.single().lines)
        assertEquals("0.000005 SOL", sheet.fee)
    }

    @Test
    fun aDurableNonceTransactionKeepsItsWarning() {
        val sheet = sheetOf(SolanaNonce.cancelMessage(key, ByteArray(32) { 9 }))

        assertTrue(sheet.warnings.any { "nonce" in it }, "${sheet.warnings}")
    }

    @Test
    fun anExpiredBlockhashNeverReachesTheSite() = runBlocking {
        valid = false
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")

        signOnLensly()
        call.join()

        assertEquals(PageProvider.INTERNAL, errorCode())
        assertFalse("result" in sent.last())
        assertEquals(host, flow.expiredFor)
        assertTrue(broadcasts.isEmpty())
    }

    @Test
    fun aSignatureOfAnotherKeyIsRejected() = runBlocking {
        val call = Page(this).call(transactionOf(transfer))
        until { flow.open != null }
        flow.show()
        flow.scan()

        val wrong = Ed25519Signer.sign(SolanaAccount.node(SEED, 1).use { it.privateKey() }, transfer)
        flow.reply(scanned(SolSignatureEncoder.encode(flow.open!!.requestId, wrong).first()))

        assertTrue("does not match the account" in flow.notice.orEmpty())
        assertTrue(sent.isEmpty())
        flow.cancel()
        call.join()
        assertEquals(PageProvider.REJECTED, errorCode())
    }

    @Test
    fun anAcceptedSendGivesTheSiteTheSignature() = runBlocking {
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")

        signOnLensly()
        call.join()

        assertContentEquals(broadcasts.single().copyOfRange(1, 65), output("signature"))
        assertEquals(host, page.solana.sentFor)
        assertNull(flow.signedFor)
        assertNull(page.solana.sending)
    }

    @Test
    fun aSendTheNetworkDidNotTakeThatTryAgainGetsAcceptedGivesTheSiteTheSignature() = runBlocking {
        network = { throw ProviderError.Fatal(JsonRpc.INSUFFICIENT_FUNDS_MESSAGE) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")

        signOnLensly()
        until { page.solana.sending?.machine?.state?.value is SubmitState.Failed }
        delay(50)

        // Try Again can still send these bytes, so the site is not answered.
        assertTrue(sent.isEmpty())
        val failed = assertIs<SubmitState.Failed>(page.solana.sending!!.machine.state.value)
        assertFalse(failed.unknown)
        assertEquals(JsonRpc.INSUFFICIENT_FUNDS_MESSAGE, failed.message)
        assertTrue(page.solana.busy)

        network = { Base58.encode(it.copyOfRange(1, 65)) }
        page.solana.tryAgain()
        call.join()

        assertContentEquals(broadcasts[0], broadcasts[1])
        assertContentEquals(broadcasts[0].copyOfRange(1, 65), output("signature"))
        assertEquals(host, page.solana.sentFor)
        assertNull(page.solana.sending)
        assertEquals(1, sent.size)
    }

    @Test
    fun leavingASendTheNetworkDidNotTakeTellsTheSiteAndARetryNotYetStartedSendsNothing() = runBlocking {
        network = { throw ProviderError.Fatal(JsonRpc.INSUFFICIENT_FUNDS_MESSAGE) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { page.solana.sending?.machine?.state?.value is SubmitState.Failed }
        delay(50)
        assertTrue(sent.isEmpty())
        val machine = page.solana.sending!!.machine

        network = { Base58.encode(it.copyOfRange(1, 65)) }
        page.solana.tryAgain()
        page.solana.leaveSend()
        call.join()
        yield()

        assertEquals(1, broadcasts.size)
        assertTrue(machine.state.value is SubmitState.Failed)
        assertEquals(PageProvider.INTERNAL, errorCode())
        assertEquals("Solana did not take the transaction.", sent.single().getValue("error").jsonObject.getValue("message").jsonPrimitive.content)
    }

    @Test
    fun closingTheSendingPageAnswersTheSiteNotConfirmed() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        held = gate
        network = { Base58.encode(it.copyOfRange(1, 65)) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { broadcasts.size == 1 }

        page.solana.closeSending()
        call.join()

        assertNull(page.solana.sending)
        assertEquals(PageProvider.INTERNAL, errorCode())
        assertEquals(
            "Lumio could not confirm that the transaction was sent. It may have reached Solana.",
            sent.single().getValue("error").jsonObject.getValue("message").jsonPrimitive.content,
        )
        gate.complete(Unit)
    }

    /** The view starts another document while the page of a Solana send that may have reached the network is open: the send is closed as Back closes it. */
    @Test
    fun aDocumentChangeClosesTheSolanaSendAsBackDoes() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        held = gate
        network = { Base58.encode(it.copyOfRange(1, 65)) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { broadcasts.size == 1 }

        page.requests.documentLeft()
        withTimeout(5_000) { call.join() }

        assertNull(page.solana.sending)
        assertEquals(PageProvider.INTERNAL, errorCode())
        assertEquals(
            "Lumio could not confirm that the transaction was sent. It may have reached Solana.",
            sent.single().getValue("error").jsonObject.getValue("message").jsonPrimitive.content,
        )
        gate.complete(Unit)
    }

    private fun closedOnTheOverlay(close: () -> Unit) = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        held = gate
        network = { Base58.encode(it.copyOfRange(1, 65)) }
        val page = Page(this)
        compose.setContent { ClearAirTheme { SolanaSignOverlay(page.solana, BrowserVisit("https://$host/") { false }, onLock = {}) } }
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { broadcasts.size == 1 && page.solana.sending != null }
        compose.waitForIdle()

        close()
        withTimeout(5_000) { call.join() }

        assertNull(page.solana.sending)
        assertEquals(
            "Lumio could not confirm that the transaction was sent. It may have reached Solana.",
            sent.single().getValue("error").jsonObject.getValue("message").jsonPrimitive.content,
        )
        gate.complete(Unit)
    }

    @Test
    fun closeOnTheSolanaSendingOverlayAnswersTheSiteNotConfirmed() = closedOnTheOverlay { compose.onNodeWithContentDescription("Close").performClick() }

    @Test
    fun systemBackOnTheSolanaSendingOverlayAnswersTheSiteNotConfirmed() =
        closedOnTheOverlay { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } }

    @Test
    fun closingTheSendingPageOfAFailedSendAnswersAsLeavingDoes() = runBlocking<Unit> {
        network = { throw ProviderError.Fatal(JsonRpc.INSUFFICIENT_FUNDS_MESSAGE) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { page.solana.sending?.machine?.state?.value is SubmitState.Failed }

        page.solana.closeSending()
        call.join()

        assertNull(page.solana.sending)
        assertEquals("Solana did not take the transaction.", sent.single().getValue("error").jsonObject.getValue("message").jsonPrimitive.content)
    }

    @Test
    fun aSecondSendWaitsWhileTheBytesOfAClosedSendAreOnTheirWay() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        held = gate
        network = { Base58.encode(it.copyOfRange(1, 65)) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { broadcasts.size == 1 }
        page.solana.closeSending()
        call.join()
        assertTrue(page.solana.busy)

        val request = SiteRequest.SignSolanaTransaction(origin, address, transactionOf(transfer), send = true)
        val second = runCatching { page.requests.handle(request) }

        assertEquals(PageProvider.alreadyOpen().message, (second.exceptionOrNull() as ProviderFailure).message)
        assertEquals(1, broadcasts.size)
        gate.complete(Unit)
        until { page.solana.sentFor != null }
        assertFalse(page.solana.busy)
    }

    @Test
    fun leavingWhileARetryIsOnItsWayDoesNotAnswerTheSite() = runBlocking {
        network = { throw ProviderError.Fatal(JsonRpc.INSUFFICIENT_FUNDS_MESSAGE) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { page.solana.sending?.machine?.state?.value is SubmitState.Failed }

        val gate = CompletableDeferred<Unit>()
        held = gate
        network = { Base58.encode(it.copyOfRange(1, 65)) }
        page.solana.tryAgain()
        until { broadcasts.size == 2 }
        page.solana.leaveSend()

        // The retry is on its way: Back neither answers the site nor closes the page.
        assertNotNull(page.solana.sending)
        assertTrue(sent.isEmpty())
        gate.complete(Unit)
        call.join()

        assertEquals(host, page.solana.sentFor)
        assertNull(page.solana.sending)
        assertEquals(1, sent.size)
        assertContentEquals(broadcasts[0].copyOfRange(1, 65), output("signature"))
    }

    @Test
    fun aSendThatMayHaveLeftIsAnsweredOnlyWhenThePersonLeaves() = runBlocking {
        network = { throw ProviderError.Transient() }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")

        signOnLensly()
        until { page.solana.sending?.machine?.state?.value is SubmitState.Failed }

        // A later failure that never left does not show that the first try did not land.
        network = { throw ProviderError.Transient(NotSent("no network")) }
        page.solana.tryAgain()
        until { broadcasts.size == 2 && page.solana.sending?.machine?.state?.value is SubmitState.Failed }
        assertTrue(assertIs<SubmitState.Failed>(page.solana.sending!!.machine.state.value).unknown)
        assertTrue(sent.isEmpty())
        page.solana.leaveSend()
        call.join()

        val error = sent.single().getValue("error").jsonObject.getValue("message").jsonPrimitive.content
        assertTrue("could not confirm" in error, error)
        assertNull(page.solana.sending)
    }

    @Test
    fun aRequestForATestNetworkOrForSeveralTransactionsNeverReachesLensly() = runBlocking {
        Page(this).call(transactionOf(transfer), extra = ""","chain":"solana:devnet"""").join()
        assertEquals(PageProvider.UNSUPPORTED, errorCode())

        Page(this).call(transactionOf(transfer), extra = """},{"account":"$address"""").join()
        assertEquals(PageProvider.UNSUPPORTED, errorCode())
        assertNull(flow.open)
    }

    @Test
    fun aRequestForAnotherAccountOrFromASiteThatIsNotConnectedNeverReachesLensly() = runBlocking {
        for (method in listOf("signTransaction", "signAndSendTransaction")) {
            val call = Page(this).call(transactionOf(transfer), method, account = Base58.encode(other))
            withTimeout(5_000) { call.join() }
            assertEquals(PageProvider.UNAUTHORIZED, errorCode())
        }
        connections.disconnect("w1", origin)
        for (method in listOf("signTransaction", "signAndSendTransaction")) {
            val call = Page(this).call(transactionOf(transfer), method)
            withTimeout(5_000) { call.join() }
            assertEquals(PageProvider.UNAUTHORIZED, errorCode())
        }
        assertEquals(4, sent.size)
        assertNull(flow.open)
    }

    @Test
    fun aRequestWhoseDocumentIsLeftWhileItIsReadOrRefusedOpensNoSheet() = runBlocking {
        val page = Page(this)
        walletRead = CompletableDeferred()
        val read = page.call(transactionOf(transfer), "signAndSendTransaction")
        delay(50)
        page.requests.drop()
        walletRead.complete(Unit)
        withTimeout(5_000) { read.join() }
        assertEquals(PageProvider.REJECTED, errorCode())
        assertNull(flow.open)

        val refused = page.call(transactionOf(byteArrayOf(0x81.toByte()) + transfer + byteArrayOf(0)))
        until { page.solana.refused != null }
        page.requests.drop()
        withTimeout(5_000) { refused.join() }
        assertEquals(PageProvider.REJECTED, errorCode())
        assertNull(page.solana.refused)
        assertFalse(page.solana.busy)
    }

    @Test
    fun aBlockhashTheNetworkDoesNotKnowOffersNoSecondTry() = runBlocking {
        network = { throw ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE) }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")

        signOnLensly()
        call.join()

        val failed = assertIs<SubmitState.Failed>(page.solana.sending!!.machine.state.value)
        assertFalse(failed.unknown)
        assertFalse(failed.retryable)
        page.solana.tryAgain()
        delay(50)
        assertEquals(1, broadcasts.size)
        page.solana.leaveSend()
    }

    /** #4172: a lookup-table account is shown with the table's whole address and the account's index in it. */
    @Test
    fun aLookupTableAccountIsShownByItsTableAndIndex() {
        val table = ByteArray(32) { 5 }
        // A TransferChecked whose mint is slot 7 of a lookup table: the mint is no recipient, so Lensly accepts the request.
        val message = byteArrayOf(0x80.toByte(), 1, 0, 1, 4) +
            listOf(key, ByteArray(32) { 0x11 }, other, Base58.decode(TOKEN_PROGRAM)).fold(ByteArray(0), ByteArray::plus) +
            blockhash + byteArrayOf(1, 3, 4, 1, 4, 2, 0, 10, 12) + ByteArray(8) { (2_500_000L ushr (8 * it)).toByte() } + byteArrayOf(6) +
            byteArrayOf(1) + table + byteArrayOf(0, 1, 7)

        val lines = sheetOf(message).blocks.single().lines

        assertTrue(SolanaLine.Lookup("Token Mint", Base58.encode(table), 7) in lines, "$lines")
    }

    /** A lookup-table slot that no instruction uses gives the sheet the lookup-table warning, as it gives Lensly's review. */
    @Test
    fun anUnusedLookupTableAccountIsWarnedAbout() {
        val unusedSlot = byteArrayOf(0x80.toByte()) + transfer + byteArrayOf(1) + ByteArray(32) { 5 } + byteArrayOf(1, 7, 0)
        val warning = "Some accounts come from address lookup tables. Lensly cannot check those addresses offline."

        assertFalse(warning in sheetOf(transfer).warnings)
        assertTrue(warning in sheetOf(unusedSlot).warnings, "${sheetOf(unusedSlot).warnings}")
    }

    /** #4173: with no Try Again left after an unknown outcome, the site is told that the send is not confirmed. */
    @Test
    fun anUnknownSendThatIsThenRefusedForGoodIsAnsweredNotConfirmed() = runBlocking {
        network = { throw ProviderError.Transient() }
        val page = Page(this)
        val call = page.call(transactionOf(transfer), "signAndSendTransaction")
        signOnLensly()
        until { page.solana.sending?.machine?.state?.value is SubmitState.Failed }

        network = { throw ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE) }
        page.solana.tryAgain()
        withTimeout(5_000) { call.join() }

        assertEquals(
            "Lumio could not confirm that the transaction was sent. It may have reached Solana.",
            sent.single().getValue("error").jsonObject.getValue("message").jsonPrimitive.content,
        )
        page.solana.leaveSend()
        assertFalse(page.solana.busy)
    }

    @Test
    fun aTokenInTheBundledListIsNamedAndOnlyAnUnlistedOneIsWarnedAbout() {
        val tokens = ChainHoldings.solanaNames(RuntimeEnvironment.getApplication())
        val warning = "Lumio cannot name this token. Check its mint address on Lensly."

        val listed = sheetOf(tokenTransfer(Base58.decode(USDC_MINT)), tokens)
        val lines = listed.blocks.single().lines
        assertEquals(SolanaLine.Value("Amount", "2.5"), lines[0])
        assertEquals(SolanaLine.Value("Token", "USDC"), lines[1])
        assertEquals(SolanaLine.Address("Token Mint", USDC_MINT), lines[2])
        assertFalse(warning in listed.warnings, "${listed.warnings}")

        val unlisted = sheetOf(tokenTransfer(ByteArray(32) { 3 }), tokens)
        assertTrue(warning in unlisted.warnings, "${unlisted.warnings}")
        assertTrue(unlisted.blocks.single().lines.none { it is SolanaLine.Value && it.key == "Token" })
    }

    /** #4083: a sheet whose instructions only remove says so, with no warning that funds can move. An approval above 0 keeps that warning. */
    @Test
    fun aRemovalOnlyRequestIsNotWordedAsMovingFunds() {
        val move = "This request can move funds from this account."
        fun tokenSheet(accounts: List<Int>, data: ByteArray) =
            sheetOf(message(listOf(key, ByteArray(32) { 0x11 }, other, Base58.decode(TOKEN_PROGRAM)), accounts, data))
        fun approve(amount: Byte) = tokenSheet(listOf(1, 2, 0), byteArrayOf(4, amount, 0, 0, 0, 0, 0, 0, 0))

        val zero = approve(0)
        assertEquals(
            listOf("Approval of 0. It gives its delegate no amount to spend, and it takes the place of any earlier approval on the same token account."),
            zero.warnings,
        )
        assertEquals("Approval of 0", zero.blocks.single().title)

        val removed = tokenSheet(listOf(1, 0), byteArrayOf(6, 3, 0))
        assertFalse(move in removed.warnings, "${removed.warnings}")
        assertTrue(removed.warnings.single().startsWith("Authority removal."), "${removed.warnings}")

        val granted = approve(1)
        assertEquals(move, granted.warnings.first())
        assertEquals("Approve a Spender", granted.blocks.single().title)
    }

    /** A TransferChecked of 2.5 of a 6-decimal [mint] from this account. */
    private fun tokenTransfer(mint: ByteArray) = message(
        keys = listOf(key, ByteArray(32) { 0x11 }, other, mint, Base58.decode(TOKEN_PROGRAM)),
        accounts = listOf(1, 3, 2, 0),
        data = byteArrayOf(12) + ByteArray(8) { (2_500_000L ushr (8 * it)).toByte() } + byteArrayOf(6),
    )

    @Test
    fun theTransactionRequestNamesTheSiteHostNotLumio() {
        val reading = assertIs<SolanaReading.Ready>(readSolanaTransaction(host, transactionOf(transfer), listOf(key), 0, 1L))
        val request = assertIs<SolSignRequest.Result.Ok>(SolSignRequest.decode(requestOf(reading.request.parts(ByteArray(16))))).request
        assertEquals(host, request.origin)
    }

    private val driftProgram = Base58.decode("dRiftyHA39MWEi3m9aunc5MzRF1JYuBsbn6VPcn33UH")

    /** Drift's update_user_delegate: the Anchor tag, a u16 sub account and the new delegate. */
    private val driftGrant = message(
        keys = listOf(key, ByteArray(32) { 7 }, driftProgram),
        accounts = listOf(1, 0),
        data = byteArrayOf(0x8b.toByte(), 0xcd.toByte(), 0x8d.toByte(), 0x8d.toByte(), 0x71, 0x24, 0x5e, 0xbb.toByte(), 0, 0) + ByteArray(32) { 7 },
    )

    private fun driftRequest(site: String, message: ByteArray = driftGrant) =
        SiteRequest.SignSolanaTransaction(SiteOrigin.of("https://$site")!!, address, transactionOf(message), send = false)

    @Test
    fun aDriftDelegateOnItsSiteIsReadWithTheKeyWarning() = runBlocking {
        val solana = SolanaSiteSigning(flow, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }

        val read = solana.read(driftRequest("app.drift.trade"))

        assertEquals(Base58.encode(ByteArray(32) { 7 }), read.keyWarning!!.key)
        assertEquals("app.drift.trade", read.keyWarning!!.host)
    }

    @Test
    fun theKeySheetOfAGrantShowsTheWarningsOfTheTransaction() = runBlocking<Unit> {
        val solana = SolanaSiteSigning(flow, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }
        val request = driftRequest("app.drift.trade")
        val read = solana.read(request)
        val call = async { solana.handOff(request, read) }
        until { flow.open != null }

        compose.setContent { ClearAirTheme { assertNotNull(flow.open?.job?.sheet).invoke({}, {}) } }

        compose.onNodeWithText("Allow Trading Without Lensly?").assertExists()
        compose.onNodeWithText("Neither Lumio nor Lensly can confirm the amounts. This request can move funds from this account.").assertExists()
        flow.cancel()
        call.await()
    }

    @Test
    fun theKeySheetOfAGrantShowsTheNetworkFee() = onTheKeySheetOfACosignedGrant {
        compose.onNodeWithText("Network Fee").assertExists()
        compose.onNodeWithText("0.000015 SOL").assertExists()
    }

    @Test
    fun theKeySheetOfAGrantShowsWhoPaysTheFee() = onTheKeySheetOfACosignedGrant {
        compose.onNodeWithText("Fee Paid By").assertExists()
        compose.onNodeWithText(AddressGroups.group(Base58.encode(feePayer))).assertExists()
    }

    @Test
    fun theKeySheetOfAGrantShowsWhoElseSigns() = onTheKeySheetOfACosignedGrant {
        compose.onNodeWithText("Also Signed By").assertExists()
        compose.onNodeWithText(AddressGroups.group(Base58.encode(coSigner))).assertExists()
    }

    private val feePayer = ByteArray(32) { 0x31 }
    private val coSigner = ByteArray(32) { 0x33 }

    /** Runs [check] on the key sheet of a Drift grant that another account pays for and a third one signs too: three signatures. */
    private fun onTheKeySheetOfACosignedGrant(check: () -> Unit) = runBlocking<Unit> {
        val grant = message(
            keys = listOf(feePayer, key, coSigner, ByteArray(32) { 7 }, driftProgram),
            accounts = listOf(3, 1),
            data = driftGrant.copyOfRange(driftGrant.size - 42, driftGrant.size),
            signers = 3,
        )
        val solana = SolanaSiteSigning(flow, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }
        val request = SiteRequest.SignSolanaTransaction(SiteOrigin.of("https://app.drift.trade")!!, address, byteArrayOf(3) + ByteArray(3 * 64) + grant, send = false)
        val read = solana.read(request)
        val call = async { solana.handOff(request, read) }
        until { flow.open != null }

        compose.setContent { ClearAirTheme { assertNotNull(flow.open?.job?.sheet).invoke({}, {}) } }

        compose.onNodeWithText("Allow Trading Without Lensly?").assertExists()
        check()
        flow.cancel()
        call.await()
    }

    @Test
    fun aTradingKeyGrantThatIsNotAllowedIsRefusedWithTheKeySheetAndNoCode() = runBlocking {
        val grant = driftGrant.copyOfRange(driftGrant.size - 42, driftGrant.size)
        val keys = listOf(key, ByteArray(32) { 7 }, SYSTEM, driftProgram)
        val withTransfer = byteArrayOf(1, 0, 2, keys.size.toByte()) + keys.fold(ByteArray(0), ByteArray::plus) + blockhash + byteArrayOf(2) +
            byteArrayOf(3, 2, 1, 0, 42) + grant + byteArrayOf(2, 2, 0, 1, 12) + transferData(5)
        // The same grant from an unlisted site, from another listed site, and with a payment beside it on its own site.
        val cases = listOf(
            "beefy.finance" to (driftGrant to TradingKeyRefusal("beefy.finance", listed = false)),
            "jup.ag" to (driftGrant to TradingKeyRefusal("jup.ag", listed = true)),
            "app.drift.trade" to (withTransfer to TradingKeyRefusal("app.drift.trade", listed = true)),
        )
        cases.forEach { (site, case) ->
            val solana = SolanaSiteSigning(flow, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }
            val call = async { runCatching { solana.read(driftRequest(site, case.first)) } }
            until { solana.refused != null }

            assertEquals(case.second, solana.refused!!.key, site)
            assertNull(flow.open)
            solana.closeRefusal()
            assertTrue(call.await().exceptionOrNull() is ProviderFailure)
        }
    }

    @Test
    fun aPermissionGrantOnItsOwnSiteNeverReachesLensly() = runBlocking {
        val drift = message(
            keys = listOf(key, ByteArray(32) { 7 }, driftProgram),
            accounts = listOf(1, 0),
            data = bytesOf("fccafcdbb31b548a") + ByteArray(32) { 7 } + byteArrayOf(1),
        )
        val phoenix = message(
            keys = listOf(key, ByteArray(32) { 7 }, Base58.decode("EtrnLzgbS7nMMy5fbD42kXiUzGg8XQzJ972Xtk1cjWih")),
            accounts = listOf(1, 0),
            data = bytesOf("467e29c2f5bd8008") + byteArrayOf(0, 32) + ByteArray(8),
        )
        listOf("app.drift.trade" to drift, "www.phoenix.trade" to phoenix).forEach { (site, grant) ->
            val solana = SolanaSiteSigning(flow, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }
            val call = async { runCatching { solana.read(driftRequest(site, grant)) } }
            until { solana.refused != null }

            assertEquals(TradingKeyRefusal(site, listed = true), solana.refused!!.key, site)
            assertNull(flow.open)
            solana.closeRefusal()
            assertTrue(call.await().exceptionOrNull() is ProviderFailure)
        }
    }

    private fun bytesOf(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun aDriftGrantLoadedFromALookupTableNeverReachesLensly() = runBlocking {
        val lookup = byteArrayOf(0x80.toByte(), 1, 0, 1, 2) + key + ByteArray(32) { 7 } + blockhash + byteArrayOf(1, 2, 2, 1, 0, 42) + driftGrant.copyOfRange(driftGrant.size - 42, driftGrant.size) +
            byteArrayOf(1) + ByteArray(32) { 5 } + byteArrayOf(0, 1, 0)
        listOf("beefy.finance" to false, "app.drift.trade" to true).forEach { (site, listed) ->
            val solana = SolanaSiteSigning(flow, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }
            val call = async { runCatching { solana.read(driftRequest(site, lookup)) } }
            until { solana.refused != null }

            assertEquals(TradingKeyRefusal(site, listed), solana.refused!!.key, site)
            assertNull(flow.open)
            solana.closeRefusal()
            assertTrue(call.await().exceptionOrNull() is ProviderFailure)
        }
    }

    private fun sheetOf(message: ByteArray, tokens: SolanaTokenList = SolanaTokenList.EMPTY): SolanaSheet =
        assertIs<SolanaReading.Ready>(readSolanaTransaction(host, transactionOf(message), listOf(key), 0, 1L, tokens)).sheet

    private fun transactionOf(message: ByteArray) = byteArrayOf(1) + ByteArray(64) + message

    /** A legacy message of one instruction of the program at [program], the last key unless given. */
    private fun message(
        keys: List<ByteArray>,
        accounts: List<Int>,
        data: ByteArray,
        signers: Int = 1,
        program: Int = keys.lastIndex,
    ): ByteArray = byteArrayOf(signers.toByte(), 0, 1, keys.size.toByte()) + keys.fold(ByteArray(0), ByteArray::plus) + blockhash +
        byteArrayOf(1, program.toByte(), accounts.size.toByte()) + ByteArray(accounts.size) { accounts[it].toByte() } +
        byteArrayOf(data.size.toByte()) + data

    private fun transferData(lamports: Long) = byteArrayOf(2, 0, 0, 0) + ByteArray(8) { (lamports ushr (8 * it)).toByte() }

    private companion object {
        val SYSTEM = ByteArray(32)
        const val TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

        /** The 64-byte BIP39 seed of the public 12-word test phrase, with no passphrase. */
        val SEED: ByteArray = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
            .generateSecret(
                PBEKeySpec(
                    "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".toCharArray(),
                    "mnemonic".toByteArray(Charsets.UTF_8),
                    2048,
                    512,
                ),
            ).encoded
    }
}
