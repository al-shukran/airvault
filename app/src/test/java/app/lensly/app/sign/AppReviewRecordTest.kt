package app.lensly.app.sign

import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignRequestEncoder
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.algorandManifest
import app.airvault.chains.algorand.bytesToSign
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.toReview
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.core.model.ChainId
import app.airvault.core.model.Danger
import app.airvault.core.model.RecordRow
import app.airvault.core.model.SummaryPart
import app.airvault.core.model.Warning
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignerRef
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.app.SigningAccount
import app.lensly.app.export.partsOf
import app.lensly.core.parse.InProcessParser
import app.lensly.core.ur.PathStep
import app.lensly.core.ur.UrScanner
import app.lensly.core.wallet.toHex
import app.lensly.ui.home.activitySummary
import app.lensly.ui.shippedRegistry
import java.math.BigInteger
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** The Review Record of an Algorand request, built from the review the owner saw: the account that signs, its rows, its network and the checks ticked. */
class AppReviewRecordTest {

    @Test
    fun aSignedPaymentRecordsItsAccountRowsNetworkChecksAndHash() {
        val review = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.check(PAY_BASIC, PATH, REQUEST_ID, listOf(SENDER_KEY))).review
        val reviewed = AppPrepared.Ready(
            walletId = WALLET,
            request = appRequest(),
            review = review.toReview(),
            accountIndex = review.accountIndex,
            signer = SigningAccount(name = "Test 0", walletName = "Test", address = SENDER_ADDRESS),
            addressChain = algorandManifest.networks.first { !it.testnet }.chainId,
            counterparties = emptyList(),
            addressNotes = emptyMap(),
            acceptance = acceptedRequest(),
        )

        val record = appReviewRecordOf(
            AppReviewEntry(WALLET, ReviewOutcome.SIGNED, appRequest(), reviewed, acknowledged = listOf("Check A"), refusal = null),
            atMs = 1L,
            origin = "lumio",
            dataHash = sha256Hex(PAY_BASIC),
            displayName = "Algorand",
        )

        assertEquals(ReviewOutcome.SIGNED, record.outcome)
        assertEquals(ReviewKind.TRANSACTION, record.kind)
        assertEquals("Algorand Testnet", record.networkName)
        assertEquals(0, record.accountIndex)
        assertEquals(SENDER_ADDRESS, record.address)
        assertEquals("lumio", record.origin)
        assertNull(record.refusal)
        assertEquals(
            listOf(
                RecordRow("Sender", SENDER_ADDRESS, isAddress = true),
                RecordRow("Receiver", RECEIVER_ADDRESS, isAddress = true),
                RecordRow("Amount", "1.500000 ALGO", isAddress = false),
                RecordRow("Fee", "0.001000 ALGO", isAddress = false),
                RecordRow("Valid from Round", "50000000", isAddress = false),
                RecordRow("Valid until Round", "50001000", isAddress = false),
            ),
            record.params,
        )
        assertEquals(listOf("Check A"), record.acknowledged)
        assertEquals(sha256Hex(PAY_BASIC), record.dataHash)
    }

    @Test
    fun aRecordKeepsTheWarningsTheReviewShowed() {
        val review = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.check(PAY_BASIC, PATH, REQUEST_ID, listOf(SENDER_KEY))).review
        val reviewed = AppPrepared.Ready(
            walletId = WALLET,
            request = appRequest(),
            review = review.toReview().copy(warnings = listOf(Warning(Danger.CAUTION, "test.note", "Unknown asset", acknowledge = "Check A"))),
            accountIndex = review.accountIndex,
            signer = SigningAccount(name = "Test 0", walletName = "Test", address = SENDER_ADDRESS),
            addressChain = algorandManifest.networks.first { !it.testnet }.chainId,
            counterparties = emptyList(),
            addressNotes = emptyMap(),
            acceptance = acceptedRequest(),
        )

        val record = appReviewRecordOf(
            AppReviewEntry(WALLET, ReviewOutcome.SIGNED, appRequest(), reviewed, acknowledged = listOf("Check A"), refusal = null),
            atMs = 1L,
            origin = "lumio",
            dataHash = sha256Hex(PAY_BASIC),
            displayName = "Algorand",
        )

        assertEquals(listOf(Danger.CAUTION to "Unknown asset"), record.warnings)
    }

    /**
     * A typed message with an empty array at the top level, in a struct and in an array item: the record keeps one "(none)" row for each, under
     * the label of its own heading and where the review showed it.
     */
    @Test
    fun aTypedMessageWithAnEmptyArrayRecordsIt() {
        val request = EthSignRequest(
            requestId = REQUEST_ID,
            signData = EMPTY_ARRAYS_ORDER.toByteArray(Charsets.UTF_8),
            dataType = DataType.TYPED_DATA,
            chainId = 1,
            derivationPath = EVM_PATH,
            sourceFingerprint = 0x1234_5678,
            address = null,
            origin = null,
        )
        val review = assertIs<EvmReviewResult.Ok>(
            EvmReviewBuilder(shippedRegistry(), InProcessParser::decodeCall).review(EvmRequestParser.parsedOf(request), EVM_OWNER),
        ).review
        val appRequest = appRequestOf(request)
        val reviewed = AppPrepared.Ready(
            walletId = WALLET,
            request = appRequest,
            review = review,
            accountIndex = 0,
            signer = SigningAccount(name = "Test 0", walletName = "Test", address = EVM_OWNER),
            addressChain = ChainId("eip155:1"),
            counterparties = emptyList(),
            addressNotes = emptyMap(),
            acceptance = acceptedRequest(),
        )

        val record = appReviewRecordOf(
            AppReviewEntry(WALLET, ReviewOutcome.SIGNED, appRequest, reviewed, acknowledged = emptyList(), refusal = null),
            atMs = 1L,
            origin = null,
            dataHash = "00",
            displayName = "Ethereum",
        )

        assertEquals(
            listOf("items (uint256[])", "tags (string[])", "ids (uint256[])").map { RecordRow(it, "(none)", isAddress = false) },
            record.params.filter { it.text == "(none)" },
        )
        assertEquals(RecordRow("items (uint256[])", "(none)", isAddress = false), record.params[record.params.indexOfFirst { it.label == "owner (address)" } + 1])
        // The headings of the struct, the array and its item show no value, so the record still leaves them out.
        assertTrue(record.params.none { it.label == "detail (Detail)" || it.label == "groups (Group[])" || it.label == "[0] (Group)" })
    }

    /** A signed EVM call keeps the function its review named, and History names it; a review that named no function stays a "Request" (#3523). */
    @Test
    fun aSignedEvmCallRecordsTheFunctionItsReviewNamed() {
        val transfer = evmCallRecord(TRANSFER_CALLDATA)

        assertEquals("transfer(address,uint256)", transfer.function)
        assertTrue(transfer.params.none { it.label == "Function" }, "the function is kept once, as its own field: ${transfer.params}")
        // The token is not in the registry, so the review's send, and the record's amount, are in base units (#3536).
        assertEquals("Signed · transfer(address,uint256) · 1000000 base units", activitySummary(transfer))
        // Exactly the Function row leaves the rows, and every other row stays where the review showed it.
        val allRows = evmCallRecord(TRANSFER_CALLDATA, ReviewOutcome.REFUSED, refusal = "The request is not the approved request").params
        assertEquals(allRows - RecordRow("Function", "transfer(address,uint256)", isAddress = false), transfer.params)

        val native = evmCallRecord("")

        assertNull(native.function)
        assertEquals("Signed · Request · 0 ETH", activitySummary(native))
    }

    /**
     * A refusal after a review (the App Password vault cannot be checked, the key scope refuses the path, the wallet cannot be read) names no
     * function, so the History row keeps its reason, and the Function row stays in the record's rows (#3535).
     */
    @Test
    fun aRefusalAfterAReviewKeepsItsReasonAsTheHistoryTitle() {
        val reason = "The request is not the approved request"
        val refused = evmCallRecord(TRANSFER_CALLDATA, ReviewOutcome.REFUSED, refusal = reason)

        assertNull(refused.function)
        assertEquals(reason, refused.function ?: refused.refusal, "the History row title (WalletHistoryScreen) is the reason")
        assertEquals("Refused", activitySummary(refused))
        assertTrue(refused.params.contains(RecordRow("Function", "transfer(address,uint256)", isAddress = false)), "${refused.params}")
    }

    /**
     * Under the Warn policy (the default) a call Lensly cannot read is reviewed and may be signed. Its review names no function, only a
     * selector, so its signed record keeps "Request" (ruling #3523: unreadable calls keep "Request") and its selector stays a row.
     */
    @Test
    fun aSignedUnreadableCallUnderTheWarnPolicyStaysARequest() {
        val unreadable = evmCallRecord("deadbeef" + "01".repeat(32), unknownCalls = UnknownCallPolicy.WARN)

        assertNull(unreadable.function)
        assertEquals("Signed · Request", activitySummary(unreadable))
        assertTrue(unreadable.params.any { it.label == "Selector" && it.text.contains("deadbeef") }, "${unreadable.params}")
    }

    /**
     * The Review Record of a legacy EVM transaction with [calldata] in hex, as the real review builder reviews it under [unknownCalls], recorded
     * with [outcome] and [refusal].
     */
    private fun evmCallRecord(
        calldata: String,
        outcome: ReviewOutcome = ReviewOutcome.SIGNED,
        refusal: String? = null,
        unknownCalls: UnknownCallPolicy = UnknownCallPolicy.REFUSE,
    ): ReviewRecord {
        val tx = UnsignedTx(
            type = TxType.LEGACY_EIP155,
            chainId = BigInteger.ONE,
            nonce = BigInteger.valueOf(7),
            to = EVM_TOKEN,
            value = BigInteger.ZERO,
            data = "0x$calldata",
            gasLimit = BigInteger.valueOf(60_000),
            gasPrice = BigInteger.valueOf(2_000_000_000),
            maxPriorityFeePerGas = null,
            maxFeePerGas = null,
        )
        val request = EthSignRequest(
            requestId = REQUEST_ID,
            signData = checkNotNull(tx.encode()),
            dataType = DataType.TRANSACTION,
            chainId = 1,
            derivationPath = EVM_PATH,
            sourceFingerprint = 0x1234_5678,
            address = null,
            origin = null,
        )
        val review = assertIs<EvmReviewResult.Ok>(
            EvmReviewBuilder(shippedRegistry(), InProcessParser::decodeCall, unknownCalls = unknownCalls)
                .review(EvmRequestParser.parsedOf(request), EVM_OWNER),
        ).review
        val appRequest = appRequestOf(request)
        val reviewed = AppPrepared.Ready(
            walletId = WALLET,
            request = appRequest,
            review = review,
            accountIndex = 0,
            signer = SigningAccount(name = "Test 0", walletName = "Test", address = EVM_OWNER),
            addressChain = ChainId("eip155:1"),
            counterparties = emptyList(),
            addressNotes = emptyMap(),
            acceptance = acceptedRequest(),
        )
        return appReviewRecordOf(
            AppReviewEntry(WALLET, outcome, appRequest, reviewed, acknowledged = emptyList(), refusal = refusal),
            atMs = 1L,
            origin = null,
            dataHash = "00",
            displayName = "Ethereum",
        )
    }

/** A signed native EVM send keeps the amount and the recipient its review's summary stated, and History shows them (#3536). */
    @Test
    fun aSignedEvmNativeSendRecordsItsAmountAndRecipient() {
        val record = evmSendRecord(to = SEND_EVM_RECIPIENT, value = BigInteger.TEN.pow(16))

        assertEquals("0.01 ETH", record.amount)
        assertEquals(SEND_EVM_RECIPIENT, record.to)
        assertEquals("Signed · Request · 0.01 ETH", activitySummary(record))
    }

    /** A signed ERC-20 transfer keeps the token amount and the recipient of the transfer, not the token contract it calls (#3536). */
    @Test
    fun aSignedEvmTokenTransferRecordsItsAmountAndRecipient() {
        val record = evmSendRecord(to = SEND_EVM_USDC, value = BigInteger.ZERO, calldata = transferCalldata(1_500_000))

        assertEquals("1.5 USDC", record.amount)
        assertEquals(SEND_EVM_RECIPIENT, record.to)
        assertEquals("Signed · transfer(address,uint256) · 1.5 USDC", activitySummary(record))
    }

    /** A signed Algorand payment keeps its amount and receiver (#3536). */
    @Test
    fun aSignedAlgorandPaymentRecordsItsAmountAndReceiver() {
        val record = algorandPaymentRecord()

        assertEquals("1.5 ALGO", record.amount)
        assertEquals(SEND_ALGORAND_RECEIVER, record.to)
        assertEquals("Signed · Request · 1.5 ALGO", activitySummary(record))
    }

    /** A signed SOL transfer keeps its amount and recipient (#3536). */
    @Test
    fun aSignedSolTransferRecordsItsAmountAndRecipient() {
        val record = solTransferRecord(lamports = 1_500_000_000L)

        assertEquals("1.5 SOL", record.amount)
        assertEquals(solanaAddressOf(9), record.to)
        assertEquals("Signed · Request · 1.5 SOL", activitySummary(record))
    }

    /** A send that was refused or cancelled after its review moved nothing, so its record keeps no amount and no recipient on any chain. */
    @Test
    fun aSendThatWasNotSignedRecordsNoAmountOrRecipient() {
        val records = listOf(ReviewOutcome.REFUSED, ReviewOutcome.CANCELLED).flatMap { outcome ->
            listOf(
                evmSendRecord(to = SEND_EVM_RECIPIENT, value = BigInteger.TEN.pow(16), outcome = outcome, refusal = "Refused".takeIf { outcome == ReviewOutcome.REFUSED }),
                algorandPaymentRecord(outcome),
                solTransferRecord(lamports = 1_500_000_000L, outcome = outcome),
            )
        }

        records.forEach { record ->
            assertNull(record.amount, "${record.outcome} ${record.networkName}")
            assertNull(record.to, "${record.outcome} ${record.networkName}")
        }
    }

    /** A signed call whose review states no single send, such as an approval, keeps no amount and no recipient: none is worked out of its rows. */
    @Test
    fun aSignedCallThatIsNoSendRecordsNoAmountOrRecipient() {
        val approve = "095ea7b3" + transferCalldata(1_500_000).removePrefix("a9059cbb")
        val record = evmSendRecord(to = SEND_EVM_USDC, value = BigInteger.ZERO, calldata = approve)

        assertEquals("approve(address,uint256)", record.function)
        assertNull(record.amount)
        assertNull(record.to)
    }

    /**
     * A send whose recipient the review showed as text, not as an address (a Solana account from a lookup table), keeps its amount and no
     * recipient, since the review never named one.
     */
    @Test
    fun aSendWhoseRecipientTheReviewShowedAsTextKeepsNoRecipient() {
        val lookup = "lookup table CUDp5gcuAm64fAXUdWviywAdmrnTbrMbFPmP5u7tUL8q, index 0 (can't be checked offline)"
        val record = algorandPaymentRecord { review ->
            review.copy(summary = listOf(SummaryPart.Send("1.5", "ALGO", SENDER_ADDRESS, lookup)))
        }

        assertEquals("1.5 ALGO", record.amount)
        assertNull(record.to)
    }

    @Test
    fun aRefusalBeforeAReviewRecordsTheReasonWithoutAnAccount() {
        val record = appReviewRecordOf(
            AppReviewEntry(WALLET, ReviewOutcome.REFUSED, appRequest(), reviewed = null, acknowledged = emptyList(), refusal = AlgorandRequestCheck.UNKNOWN_ACCOUNT),
            atMs = 1L,
            origin = "lumio",
            dataHash = sha256Hex(PAY_BASIC),
            displayName = "Algorand",
        )

        assertEquals(ReviewOutcome.REFUSED, record.outcome)
        assertEquals("Algorand", record.networkName)
        assertNull(record.accountIndex)
        assertNull(record.address)
        assertEquals(emptyList(), record.params)
        assertEquals(AlgorandRequestCheck.UNKNOWN_ACCOUNT, record.refusal)
    }

    @Test
    fun aMessageRecordsAsAMessage() {
        val message = AppRequest(header(RequestKind.MESSAGE), PAY_BASIC)

        val record = appReviewRecordOf(
            AppReviewEntry(WALLET, ReviewOutcome.REFUSED, message, reviewed = null, acknowledged = emptyList(), refusal = AlgorandRequestCheck.NOT_A_TRANSACTION),
            atMs = 1L,
            origin = "lumio",
            dataHash = sha256Hex(PAY_BASIC),
            displayName = "Algorand",
        )

        assertEquals(ReviewKind.MESSAGE, record.kind)
    }

    private fun header(kind: RequestKind): RequestHeader = RequestHeader(
        app = algorandManifest.id,
        chain = algorandManifest.networks.first { it.testnet }.chainId,
        kind = kind,
        signers = listOf(SignerRef(null, PATH)),
        requestId = REQUEST_ID,
    )

    private fun appRequest(): AppRequest = AppRequest(header(RequestKind.TRANSACTION), PAY_BASIC)

    @Test
    fun anAlgorandRecordHashesTheTransactionTheOwnerSawNotTheTaggedBytesTheSignatureCovers() {
        val scanner = UrScanner()
        partsOf(
            AlgoSignRequestEncoder.encode(
                AlgoSignRequest(
                    requestId = REQUEST_ID,
                    signData = PAY_BASIC,
                    derivationPath = PATH,
                    sourceFingerprint = 0x1234_5678,
                    address = AlgoAddress.encode(SENDER_KEY),
                    origin = "test-origin",
                    signType = AlgoSignType.TRANSACTION,
                ),
            ),
        ).forEach { assertTrue(scanner.receive(it)) }
        val body = checkNotNull(scanner.result()).cborBytes

        val (origin, dataHash) = appRequestFactsOf(AppRequest(header(RequestKind.TRANSACTION), body))

        assertEquals("test-origin", origin)
        assertEquals(sha256Hex(PAY_BASIC), dataHash)
        assertNotEquals(sha256Hex(bytesToSign(PAY_BASIC)), dataHash)
    }

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private companion object {
        const val WALLET = "algorand-wallet"
        const val SENDER_ADDRESS = "OSI2442FE4NVQHRW4RVLUWO5AF43TPIUM7DS4PDGB7EMFPJMMU4KNIN3GQ"
        const val RECEIVER_ADDRESS = "YEO767URJECB5BKVVIH4ZOBCN5EHGHLU5RCQPRBSCPQ3OBPVMFOYGSM47U"
        val REQUEST_ID = ByteArray(16) { 0x11 }
        val PATH = listOf(PathStep(44, true), PathStep(283, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))
        const val EVM_OWNER = "0x0bf93ea5a1fa4ce3dd22c7ffd314462d3869777f"
        const val EVM_TOKEN = "0x1111111111111111111111111111111111111111"
        const val EVM_RECIPIENT = "0x2222222222222222222222222222222222222222"
        val TRANSFER_CALLDATA = "a9059cbb" + "00".repeat(12) + EVM_RECIPIENT.removePrefix("0x") + "%064x".format(1_000_000)
        val EVM_PATH = listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))

        /** A typed Order with an empty array at the top level (items), in a struct (detail.tags) and in an array item (groups[0].ids). */
        const val EMPTY_ARRAYS_ORDER =
            """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"}],""" +
                """"Order":[{"name":"owner","type":"address"},{"name":"items","type":"uint256[]"},{"name":"detail","type":"Detail"},""" +
                """{"name":"groups","type":"Group[]"}],"Detail":[{"name":"tags","type":"string[]"}],""" +
                """"Group":[{"name":"ids","type":"uint256[]"}]},"primaryType":"Order","domain":{"name":"Sample Order","chainId":1},""" +
                """"message":{"owner":"$EVM_OWNER","items":[],"detail":{"tags":[]},"groups":[{"ids":[]}]}}"""

        val SENDER_KEY = hex("7491ae7345271b581e36e46aba59dd0179b9bd1467c72e3c660fc8c2bd2c6538")

        /** The `pay_basic` vector of the SDK: 1.5 ALGO from [SENDER_KEY] to [RECEIVER_ADDRESS] on testnet-v1.0. */
        val PAY_BASIC = hex(
            "89a3616d74ce0016e360a3666565cd03e8a26676ce02faf080a367656eac746573746e65742d76312e30a26768c4204863b5" +
                "18a4b3c84ec810f22d4f1081cb0f71f059a7ac20dec62f7f70e5093a22a26c76ce02faf468a3726376c420c11dff7e914904" +
                "1e8555aa0fccb8226f48731d74ec4507c43213e1b705f5615da3736e64c4207491ae7345271b581e36e46aba59dd0179b9bd" +
                "1467c72e3c660fc8c2bd2c6538a474797065a3706179",
        )

        fun hex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
}
