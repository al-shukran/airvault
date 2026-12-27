package app.lumio.market.sign.transaction

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.core.model.text
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.evm.ChainRpcs
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.EvmSettings
import app.lumio.evm.RpcFailure
import app.lumio.evm.rpcInUse
import app.lumio.evm.testReads
import java.io.File
import java.math.BigInteger
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

/** A site's Ethereum transaction: what is refused, what is built, and what its sheet is given (#3871). */
@RunWith(RobolectricTestRunner::class)
class EvmTransactionRequestTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val answers = HashMap<String, String>()
    private val failing = HashSet<String>()
    private val unavailable = HashSet<String>()
    private val bodies = CopyOnWriteArrayList<String>()

    private val ethereum = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val base = EvmChain(8453L, "Base", "ETH", 18, testnet = false, explorerUrl = null)
    private val monad = EvmChain(10143L, "Monad Testnet", "MON", 18, testnet = true, explorerUrl = null)

    private val key = ECKeyPair.create(BigInteger.valueOf(12345))
    private val from = Keys.toChecksumAddress(Keys.getAddress(key))
    private val to = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"
    private val usdc = Keys.toChecksumAddress("0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48")
    private val pool = Keys.toChecksumAddress("0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2")
    private val router = Keys.toChecksumAddress("0x66a9893cc07d91d95644aedd05d03f95e1dba8af")
    private val swapRouter = Keys.toChecksumAddress("0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45")
    private val ether = BigInteger.TEN.pow(18)
    private val gwei = BigInteger.TEN.pow(9)
    private val tenthEther = BigInteger.TEN.pow(17)

    private val shipped: Registry = registry(null)
    private val approving: Registry = registry(AAVE_SUPPLY)

    private val unknownData = Numeric.hexStringToByteArray("0x3593564c" + "00".repeat(224))

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                bodies += body
                val method = Regex("\"method\":\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                if (method in unavailable) return MockResponse.Builder().code(503).build()
                if (method in failing) {
                    return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"execution reverted"}}""").build()
                }
                // The confirmed count is answered under its own key.
                val key = if (method == "eth_getTransactionCount" && "\"latest\"" in body) "latest" else method
                val result = answers[key] ?: return MockResponse.Builder().code(400).build()
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":$result}""").build()
            }
        }
        server.start()
        answer("eth_getBalance", ether)
        answer("eth_getTransactionCount", BigInteger.valueOf(7))
        answer("latest", BigInteger.valueOf(5))
        answers["eth_feeHistory"] = "{\"baseFeePerGas\":[\"0x3b9aca00\",\"0x3b9aca00\"]}"
        answers["eth_maxPriorityFeePerGas"] = "\"0x3b9aca00\""
        answer("eth_estimateGas", BigInteger.valueOf(100_000))
        answers["eth_chainId"] = "\"0x1\""
    }

    @After
    fun stop() {
        server.close()
    }

    // Refusals.

    @Test
    fun aRawHashIsRefused() {
        assertRefused(TransactionRefusal.RawHash, parse("""["$from","0x1111111111111111111111111111111111111111111111111111111111111111"]""", method = "eth_sign"))
    }

    @Test
    fun aTransactionWithNoTargetIsANewContractAndNeverBuilt() {
        assertRefused(TransactionRefusal.NewContract, parse("""[{"data":"0x60"}]"""))
        assertRefused(TransactionRefusal.NewContract, parse("""[{"to":null,"data":"0x60"}]"""))
    }

    @Test
    fun whatDoesNotParseIsRefused() {
        val cases = listOf(
            "[]",
            """["0x01"]""",
            """[{"to":"$to"},{"to":"$to"}]""",
            """[{"to":""}]""",
            """[{"to":"0x1234"}]""",
            """[{"to":5}]""",
            // The capitals do not match the checksum.
            """[{"to":"0x70997970c51812dc3A010C7d01b50e0d17dc79C8"}]""",
            """[{"to":"$to","value":1}]""",
            """[{"to":"$to","value":"1"}]""",
            """[{"to":"$to","value":"0x"}]""",
            """[{"to":"$to","value":"0x10000000000000000000000000000000000000000000000000000000000000000"}]""",
            """[{"to":"$to","data":"0x1"}]""",
            """[{"to":"$to","data":"ab"}]""",
            """[{"to":"$to","data":7}]""",
            """[{"to":"$to","input":"0xzz"}]""",
            """[{"to":"$to","data":"0x01","input":"0x02"}]""",
            """[{"to":"$to","type":"0x3"}]""",
            """[{"to":"$to","type":4}]""",
            """[{"to":"$to","type":"two"}]""",
            """[{"to":"$to","chainId":"one"}]""",
            """[{"to":"$to","chainId":-1}]""",
            """[{"to":"$to","authorizationList":[{}]}]""",
            """[{"to":"$to","blobVersionedHashes":["0x01"]}]""",
            """[{"to":"$to","blobs":["0x01"]}]""",
            """[{"to":"$to","maxFeePerBlobGas":"0x1"}]""",
        )
        val notRefused = cases.filter { case ->
            (runCatching { parse(case) }.getOrNull() as? SiteTransactionParams.Refused)?.refusal != TransactionRefusal.Unreadable
        }
        assertEquals(emptyList<String>(), notRefused)
        assertRefused(TransactionRefusal.Unreadable, parse("""[{"to":"$to"}]""", method = "eth_signTypedData_v4"))
    }

    @Test
    fun aTransactionForAnotherChainIsRefused() {
        val other = TransactionRefusal.Check("The transaction and the request are for different chains.")
        assertRefused(other, parse("""[{"to":"$to","chainId":"0xa"}]"""))
        assertRefused(other, parse("""[{"to":"$to","chainId":10}]"""))
    }

    @Test
    fun theRefusalSheetsReadAsTheIssueWritesThem() {
        val host = "app.aave.com"
        assertEquals(
            "app.aave.com asked for a signature on a raw hash. Lumio cannot show what a hash stands for, so it did not pass it to Lensly.",
            TransactionRefusal.RawHash.reason(host),
        )
        assertNull(TransactionRefusal.RawHash.note)
        assertEquals(
            "app.aave.com asked to create a new contract. Lensly does not sign that, so Lumio did not pass it to Lensly.",
            TransactionRefusal.NewContract.reason(host),
        )
        assertEquals("Nothing was signed.", TransactionRefusal.NewContract.note)
        assertEquals(
            "Lumio could not read what app.aave.com asked you to sign, so it did not pass it to Lensly.",
            TransactionRefusal.Unreadable.reason(host),
        )
        assertEquals("Nothing was signed.", TransactionRefusal.Unreadable.note)
        assertEquals("why", TransactionRefusal.Check("why").reason(host))
    }

    @Test
    fun theFieldsASiteMaySendAreRead() {
        val call = assertCall(
            parse(
                """[{"to":"${to.lowercase()}","from":"0x${from.substring(2).uppercase()}","value":"0x10","data":"0xABcd","input":"0xabcd",
                    "type":"0x2","chainId":"0x1","accessList":[],"blobs":[],"authorizationList":null,"gas":"0x1","nonce":"0x99"}]""",
            ),
        )
        assertEquals(to, call.to)
        assertEquals(BigInteger.valueOf(16), call.value)
        assertArrayEquals(byteArrayOf(0xab.toByte(), 0xcd.toByte()), call.data)
        val input = assertCall(parse("""[{"to":"$to","input":"0x01","type":0,"chainId":1}]""", method = "eth_sendTransaction"))
        assertArrayEquals(byteArrayOf(1), input.data)
        assertEquals(BigInteger.ZERO, input.value)
        assertEquals(0, assertCall(parse("""[{"to":"$to"}]""")).data.size)
    }

    // What is built.

    @Test
    fun theSignedBytesCarryExactlyTheSitesTargetValueAndDataWithLumiosNonceAndFee() {
        val data = "0x" + unknownData.toHex()
        val transaction = ready(
            parse("""[{"to":"$router","value":"0x10","data":"$data","nonce":"0x99","gas":"0x1","gasPrice":"0x1","maxFeePerGas":"0x1","maxPriorityFeePerGas":"0x1"}]"""),
        )
        val tx = (UnsignedTx.decode(transaction.payload, DataType.TYPED_TRANSACTION) as UnsignedTx.Result.Ok).tx
        assertEquals(TxType.EIP1559, tx.type)
        assertEquals(BigInteger.ONE, tx.chainId)
        assertEquals(router, tx.to)
        assertEquals(BigInteger.valueOf(16), tx.value)
        assertEquals(data, tx.data)
        assertEquals(BigInteger.valueOf(7), tx.nonce)
        assertEquals(BigInteger.valueOf(150_000), tx.gasLimit)
        assertEquals(gwei * BigInteger.valueOf(3), tx.maxFeePerGas)
        assertEquals(gwei, tx.maxPriorityFeePerGas)
        assertEquals(BigInteger.valueOf(150_000) * gwei * BigInteger.valueOf(3), transaction.maxFeeWei)
        assertEquals(from, transaction.from)
        assertTrue(bodies.any { "eth_estimateGas" in it && data in it && router.lowercase() in it.lowercase() })
    }

    @Test
    fun aTransactionWhoseGasCannotBeEstimatedIsNotBuilt() {
        failing += "eth_estimateGas"
        assertEquals("The gas for this transaction could not be estimated, so Lumio did not build it.", failureOf("""[{"to":"$to"}]"""))
    }

    @Test
    fun aNetworkThatCannotBeReadIsNotAGasFailure() {
        unavailable += "eth_estimateGas"
        assertThrows(RpcFailure::class.java) { prepare(parse("""[{"to":"$to"}]""")) }
    }

    @Test
    fun aGasEstimateAboveTheLimitIsNotBuilt() {
        val refusal = "The gas for this transaction could not be estimated, so Lumio did not build it."
        answer("eth_estimateGas", BigInteger.valueOf(10_000_000))
        ready(parse("""[{"to":"$router","data":"0x01"}]"""))
        // A plain send keeps the limit of Lumio's own sends.
        assertEquals(refusal, failureOf("""[{"to":"$to"}]"""))
        answer("eth_estimateGas", BigInteger.valueOf(10_000_001))
        assertEquals(refusal, failureOf("""[{"to":"$router","data":"0x01"}]"""))
        answer("eth_estimateGas", BigInteger.valueOf(1_000_000))
        ready(parse("""[{"to":"$to"}]"""))
    }

    @Test
    fun theBalanceMustCoverTheValueAndTheGas() {
        assertEquals("More than your available 1 ETH", failureOf("""[{"to":"$to","value":"${hex(ether + BigInteger.ONE)}"}]"""))
        // 150,000 gas at 3 gwei is 0.00045 ETH.
        val gas = BigInteger.valueOf(150_000) * gwei * BigInteger.valueOf(3)
        ready(parse("""[{"to":"$to","value":"${hex(ether - gas)}"}]"""))
        assertEquals(
            "The balance is 1 ETH, but this transaction can cost up to 1.000000000000000001 ETH.",
            failureOf("""[{"to":"$to","value":"${hex(ether - gas + BigInteger.ONE)}"}]"""),
        )
    }

    // What the sheet is given.

    @Test
    fun aTransactionWithNoDataIsASend() {
        val transaction = ready(parse("""[{"to":"$to","value":"${hex(tenthEther)}"}]"""))
        assertEquals(to, (transaction.details as TransactionDetails.Send).to)
        assertEquals("This sends your ETH to the address below. A sent amount cannot be taken back.", transaction.warning)
        assertNull(transaction.feeWarning)
        assertNull(transaction.feeNote)
    }

    @Test
    fun aSendOnAnotherNetworkNamesItsCoin() {
        answers["eth_chainId"] = "\"0x279f\""
        val transaction = ready(parse("""[{"to":"$to","value":"0x1"}]""", chain = monad), chain = monad)
        assertEquals("This sends your MON to the address below. A sent amount cannot be taken back.", transaction.warning)
    }

    @Test
    fun aTokenTransferShowsTheReadersRowsAndTheToken() {
        val data = "0xa9059cbb" + word(to) + word(BigInteger.valueOf(100_000_000))
        val transaction = ready(parse("""[{"to":"$usdc","data":"$data"}]"""))
        val call = transaction.details as TransactionDetails.Call
        assertEquals("transfer", call.function)
        assertEquals("USDC", call.token)
        assertEquals(usdc, call.contract)
        assertEquals(listOf("to", "value"), call.sections.single().rows.map { it.label })
        assertTrue(call.sections.single().rows[1].value.text().contains("100 USDC"))
        assertEquals("Lumio cannot check what this contract does with your funds. They can be lost.", transaction.warning)
    }

    @Test
    fun aCallTheRegistryApprovesIsReadAsLenslyReadsIt() {
        val transaction = ready(parse("""[{"to":"$pool","data":"${supply()}"}]"""), registry = approving)
        val call = transaction.details as TransactionDetails.Call
        assertEquals("supply", call.function)
        assertEquals(pool, call.contract)
        assertNull(call.token)
        val lines = call.sections.flatMap { it.rows }.map { it.label }
        assertTrue(lines.toString(), lines.any { it.startsWith("Supply 100 USDC to Aave V3") })
        assertEquals("Lumio cannot check what this contract does with your funds. They can be lost.", transaction.warning)
    }

    @Test
    fun aRouterCallTheSignedPackageApprovesIsRead() {
        // WRAP_ETH (0x0b) of 0.1 ETH for the sender.
        val transaction = ready(parse("""[{"to":"$router","value":"${hex(tenthEther)}","data":"${execute("0b")}"}]"""), registry = lensly())
        val call = transaction.details as TransactionDetails.Call
        assertEquals("execute", call.function)
        assertEquals("Lumio cannot check what this contract does with your funds. They can be lost.", transaction.warning)
    }

    @Test
    fun aRouterCommandTheReaderCannotReadMakesTheCallUnread() {
        // 0x3f is no command of the Universal Router.
        val data = execute("3f")
        val transaction = ready(parse("""[{"to":"$router","data":"$data"}]"""), registry = lensly())
        assertTrue(transaction.details.toString(), transaction.details is TransactionDetails.Unread)
        assertArrayEquals(Numeric.hexStringToByteArray(data), (transaction.details as TransactionDetails.Unread).data)
        assertEquals("Lumio cannot read this request, so it cannot say what it does. It can move your funds.", transaction.warning)
    }

    @Test
    fun aCallTheListApprovesButTheReaderCannotDescribeIsUnread() {
        // The Aave supply's approval, on an address the reader has no steps for.
        val listed = registry(AAVE_SUPPLY.replace(pool.lowercase(), to.lowercase()))
        val transaction = ready(parse("""[{"to":"$to","data":"${supply()}"}]"""), registry = listed)
        assertTrue(transaction.lenslyWarnings.toString(), transaction.lenslyWarnings.any { it.startsWith("Lensly cannot read this call.") })
        // Lensly's Unknown Contract Calls setting does not refuse a call on the list.
        assertNull((transaction.details as TransactionDetails.Unread).unknownCallWarning)
    }

    @Test
    fun aBatchKeepsItsDeadlineAndNothingTheTransactionAlreadySays() {
        // multicall(deadline, [refundETH()]) on SwapRouter02.
        val data = "0x5ae401dc" + word(BigInteger.valueOf(1_900_000_000)) + word(BigInteger.valueOf(64)) + word(BigInteger.ONE) +
            word(BigInteger.valueOf(32)) + word(BigInteger.valueOf(4)) + "12210e8a".padEnd(64, '0')
        val transaction = ready(parse("""[{"to":"$swapRouter","data":"$data"}]"""), registry = lensly())
        val call = transaction.details as TransactionDetails.Call
        val labels = call.sections.flatMap { it.rows }.map { it.label }
        assertTrue(labels.toString(), "deadline (uint256)" in labels)
        assertEquals(emptyList<String>(), labels.filter { it in listOf("From", "Function", "Transaction Type", "Nonce") })
        // The sheet states the site itself, so the review's row of it is left out wherever the review puts it.
        assertEquals(emptyList<String>(), labels.filter { it == "Claimed by Request (Not Verified)" })
    }

    /** The catalog files alone approve no contract: the approvals are in the signed package that [lenslyRegistry] applies. */
    @Test
    fun theSameCallWithTheCatalogsInTheApkIsNotRead() {
        val transaction = ready(parse("""[{"to":"$pool","data":"${supply()}"}]"""))
        assertTrue(transaction.details is TransactionDetails.Unread)
    }

    @Test
    fun aCallTheReaderDoesNotReadShowsAllItsData() {
        val transaction = ready(parse("""[{"to":"$router","data":"0x${unknownData.toHex()}"}]"""))
        val unread = transaction.details as TransactionDetails.Unread
        assertEquals(router, unread.contract)
        assertArrayEquals(unknownData, unread.data)
        assertEquals(228, unread.data.size)
        assertEquals("Lumio cannot read this request, so it cannot say what it does. It can move your funds.", transaction.warning)
        assertTrue(transaction.lenslyWarnings.any { it.startsWith("Unknown contract call.") })
        // Data is what makes it a call, not the value it sends.
        assertTrue(ready(parse("""[{"to":"$router","value":"0x1","data":"0x01020304"}]""")).details is TransactionDetails.Unread)
    }

    @Test
    fun aCheckOfTheReaderRefusesTheTransaction() {
        val data = "0xa9059cbb" + word(to) + word(BigInteger.ONE)
        assertRefused(
            TransactionRefusal.Check("Token calls must not send native currency"),
            prepare(parse("""[{"to":"$usdc","value":"0x1","data":"$data"}]""")),
        )
    }

    @Test
    fun aTransactionLenslyWouldNotReadIsRefused() {
        fun refusalOf(bytes: Int) = (prepare(parse("""[{"to":"$router","data":"0x${"00".repeat(bytes)}"}]""")) as SiteTransactionResult.Refused).refusal
        assertEquals(TransactionRefusal.Check("calldata is larger than 16384 bytes"), refusalOf(20_000))
        val tooLarge = refusalOf(200_000)
        assertTrue(tooLarge.toString(), tooLarge.reason("x").startsWith("Lensly would refuse this request: "))
    }

    @Test
    fun aReaderThatFailsOrATransactionThatDoesNotEncodeIsUnreadable() {
        val supply = Numeric.hexStringToByteArray(supply())
        val tx = UnsignedTx(
            TxType.EIP1559, BigInteger.ONE, BigInteger.ZERO, pool, BigInteger.ZERO, "0x" + supply.toHex(), BigInteger.valueOf(100_000),
            null, gwei, gwei,
        )
        fun read(tx: UnsignedTx, decode: (ByteArray, List<WhitelistParam>) -> CallDecode) =
            SiteTransactions.read(approving, ethereum, from, "app.aave.com", 0, 1L, tx, 0L, ether, decode)
        assertTrue(read(tx, AbiDecoder::decode) is SiteTransactionResult.Ready)
        assertRefused(TransactionRefusal.Unreadable, read(tx) { _, _ -> throw IllegalStateException("broken") })
        assertRefused(TransactionRefusal.Unreadable, read(tx.copy(to = pool.lowercase()), AbiDecoder::decode))
    }

    @Test
    fun aLargeFeeIsNamed() {
        // 0.00045 ETH of gas against a send of 1 wei.
        val send = ready(parse("""[{"to":"$to","value":"0x1"}]"""))
        assertEquals("The fee can be up to 0.00045 ETH. That is more than the 0.000000000000000001 ETH you send.", send.feeWarning)
        answer("eth_getBalance", BigInteger.TEN.pow(15))
        val call = ready(parse("""[{"to":"$router","data":"0x01"}]"""))
        assertEquals("The fee can be up to 0.00045 ETH. That is 45% of your ETH balance.", call.feeWarning)
    }

    @Test
    fun aRollupKeepsTheReadersFeeNote() {
        answers["eth_chainId"] = "\"0x2105\""
        val transaction = ready(parse("""[{"to":"$to","value":"${hex(tenthEther)}"}]""", chain = base), chain = base)
        assertTrue(transaction.feeNote.orEmpty().isNotEmpty())
    }

    @Test
    fun onlyTheAccountsSignatureMakesTheSignedTransaction() {
        val transaction = ready(parse("""[{"to":"$to","value":"0x1"}]"""))
        val signature = sign(transaction.payload, key)
        assertArrayEquals(transaction.tx.encodeSigned(signature), transaction.signedTransaction(signature))
        assertThrows(IllegalArgumentException::class.java) { transaction.signedTransaction(sign(transaction.payload, ECKeyPair.create(BigInteger.TEN))) }
        assertThrows(IllegalArgumentException::class.java) { transaction.signedTransaction(signature.copyOf(64)) }
    }

    @Test
    fun aNonceAnOwnPendingSendHoldsIsNamed() {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 5 + 1).toByte() })
        val transaction = ready(parse("""[{"to":"$to","value":"0x1"}]"""))
        assertNull(transaction.ownPendingWarning(session))
        // Only a nonce below the confirmed count, 5, is used up.
        EvmSentNonces.add(session, "wallet", 1L, from, 4L)
        EvmSentNonces.add(session, "wallet", 1L, from, 6L)
        assertNull(transaction.ownPendingWarning(session))
        assertEquals(false, EvmSentNonces.holds(session, 1L, from, 4L))
        assertEquals(true, EvmSentNonces.holds(session, 1L, from, 6L))
        EvmSentNonces.add(session, "wallet", 1L, from, 7L)
        assertEquals(
            "This send uses nonce 7, the same as a send you made that is still pending. It can replace that send.",
            transaction.ownPendingWarning(session),
        )
        session.putVaultRecord(EvmSentNonces.RECORD, byteArrayOf(1))
        assertTrue(transaction.ownPendingWarning(session).orEmpty().startsWith("Lumio could not read the record"))
    }

    // Helpers.

    private fun lensly(): Registry = lenslyRegistry(RuntimeEnvironment.getApplication().assets)

    /** execute(commands, inputs, deadline) of the Universal Router with one command, and the sender and 0.1 ETH as its input. */
    private fun execute(command: String): String = "0x3593564c" + word(BigInteger.valueOf(96)) + word(BigInteger.valueOf(160)) +
        word(BigInteger.valueOf(1_900_000_000)) + word(BigInteger.ONE) + command.padEnd(64, '0') + word(BigInteger.ONE) +
        word(BigInteger.valueOf(32)) + word(BigInteger.valueOf(64)) + word(BigInteger.ONE) + word(tenthEther)

    private fun parse(params: String, method: String = "eth_signTransaction", chain: EvmChain = ethereum): SiteTransactionParams =
        SiteTransactionParams.parse(method, Json.parseToJsonElement(params).jsonArray as JsonArray, chain.chainId)

    private fun reads(chain: EvmChain): EvmReads =
        testReads(EvmSettings(rpc = mapOf(chain.chainId to rpcInUse(server.url("/").toString()))))

    private fun prepare(
        params: SiteTransactionParams,
        registry: Registry = shipped,
        chain: EvmChain = ethereum,
    ): SiteTransactionResult = runBlocking {
        SiteTransactions.prepare(reads(chain), registry, chain, from, "app.aave.com", 0, 1L, assertCall(params))
    }

    private fun ready(params: SiteTransactionParams, registry: Registry = shipped, chain: EvmChain = ethereum): SiteTransaction =
        when (val result = prepare(params, registry, chain)) {
            is SiteTransactionResult.Ready -> result.transaction
            is SiteTransactionResult.Refused -> throw AssertionError(result.refusal.toString())
        }

    private fun failureOf(params: String): String? =
        assertThrows(IllegalArgumentException::class.java) { prepare(parse(params)) }.message

    private fun assertCall(params: SiteTransactionParams): SiteTransactionParams.Call {
        assertTrue((params as? SiteTransactionParams.Refused)?.refusal.toString(), params is SiteTransactionParams.Call)
        return params as SiteTransactionParams.Call
    }

    private fun assertRefused(refusal: TransactionRefusal, params: SiteTransactionParams) {
        assertEquals(refusal, (params as? SiteTransactionParams.Refused)?.refusal)
    }

    private fun assertRefused(refusal: TransactionRefusal, result: SiteTransactionResult) {
        assertEquals(refusal, (result as? SiteTransactionResult.Refused)?.refusal)
    }

    private fun answer(method: String, value: BigInteger) {
        answers[method] = "\"${hex(value)}\""
    }

    private fun hex(value: BigInteger) = "0x" + value.toString(16)

    private fun word(value: BigInteger) = value.toString(16).padStart(64, '0')

    private fun word(address: String) = address.substring(2).lowercase().padStart(64, '0')

    private fun supply(): String = "0x617ba037" + word(usdc) + word(BigInteger.valueOf(100_000_000)) + word(from) + word(BigInteger.ZERO)

    private fun sign(payload: ByteArray, pair: ECKeyPair): ByteArray {
        val signature = Sign.signMessage(Hash.sha3(payload), pair, false)
        return signature.r + signature.s + byteArrayOf((signature.v[0] - 27).toByte())
    }

    /** The catalogs in the APK, with [approved] as the only approved call. */
    private fun registry(approved: String?): Registry = RegistryLoader.load { path ->
        if (path == RegistryLoader.WHITELIST_PATH && approved != null) {
            """{"sequence":1,"whitelist":[$approved]}"""
        } else {
            File("../shared/src/main/assets/$path").takeIf { it.isFile }?.readText()
        }
    }

    private companion object {
        const val AAVE_SUPPLY = """{"chainId":1,"contract":"0x87870bca3f3fd6335c3f4ce8392d69350b4fa4e2","selector":"0x617ba037",
            "signature":"supply(address,uint256,address,uint16)","meaning":"Aave V3: deposit an asset.",
            "proxy":{"implementationAddress":"0x4295fe69b3e978eb511e4558b4407ad871612fcb"},
            "params":[{"name":"asset","type":"address"},{"name":"amount","type":"uint256"},{"name":"onBehalfOf","type":"address"},
            {"name":"referralCode","type":"uint16"}],"upgradeable":true}"""
    }
}
