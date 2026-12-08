package app.airvault.chains.evm.signer

import app.airvault.core.model.ChainId
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.lensly.core.registry.Registry
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.WireException
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import java.math.BigInteger
import org.web3j.rlp.RlpEncoder
import org.web3j.rlp.RlpList
import org.web3j.rlp.RlpString
import org.web3j.rlp.RlpType
import org.web3j.utils.Numeric

class EvmRequestParserTest {
    private val request = EthSignRequest(
        requestId = null,
        signData = "hello".toByteArray(),
        dataType = DataType.PERSONAL_MESSAGE,
        chainId = null,
        derivationPath = listOf(PathStep(44, true), PathStep(60, true)),
        sourceFingerprint = 0x12345678,
        address = null,
        origin = "sample.example",
    )

    @Test
    fun aParsedRequestReadsBackFromItsBodyWithEveryField() {
        val decoded = EvmRequestBody.decode(EvmRequestBody.encode(ParsedRequest(request, tx = null, call = null)))

        assertEquals(request.signData.toList(), decoded.request.signData.toList())
        assertEquals(DataType.PERSONAL_MESSAGE, decoded.request.dataType)
        assertEquals(request.derivationPath, decoded.request.derivationPath)
        assertEquals(request.sourceFingerprint, decoded.request.sourceFingerprint)
        assertEquals("sample.example", decoded.request.origin)
        assertEquals(null, decoded.tx)
    }

    @Test
    fun aBodyCutShortIsRefusedNotRead() {
        val body = EvmRequestBody.encode(ParsedRequest(request, tx = null, call = null))

        assertFailsWith<WireException> { EvmRequestBody.decode(body.copyOf(body.size - 1)) }
    }

    @Test
    fun aRequestIdOfOtherThanSixteenBytesIsRefusedWhenItIsWritten() {
        val withShortId = EthSignRequest(
            requestId = ByteArray(5),
            signData = request.signData,
            dataType = request.dataType,
            chainId = null,
            derivationPath = request.derivationPath,
            sourceFingerprint = request.sourceFingerprint,
            address = null,
            origin = request.origin,
        )

        assertFailsWith<WireException> { EvmRequestBody.encode(ParsedRequest(withShortId, tx = null, call = null)) }
    }

    @Test
    fun aUrOfAnotherTypeIsRefused() {
        val outcome = EvmRequestParser.parse("crypto-psbt", ByteArray(1), ParserLimits())

        assertEquals("This QR code is not an Ethereum signing request.", assertIs<ParseOutcome.Refused>(outcome).reason)
    }

    @Test
    fun aPayloadOverTheRequestLimitIsRefusedBeforeItIsRead() {
        val payload = ByteArray(EthSignRequest.MAX_PAYLOAD_BYTES + 1)

        val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, payload, ParserLimits())

        assertIs<ParseOutcome.Refused>(outcome)
    }

    // The refusal names the rule only: the scanned signing type never reaches the text the owner reads (#2021).
    @Test
    fun anUnknownSigningTypeIsRefusedThroughTheParserWithNoScannedValue() {
        val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, messageRequest(1L, dataType = 987_654_321L), ParserLimits())

        val reason = assertIs<ParseOutcome.Refused>(outcome).reason
        assertEquals("This request names a signing type Lensly does not read.", reason)
        assertFalse(reason.contains("987654321"), reason)
    }

    @Test
    fun theLargestChainIdARequestCanCarryIsReadNotRefused() {
        for (chainId in listOf(0L, 1L, Long.MAX_VALUE)) {
            val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, messageRequest(chainId), ParserLimits())

            assertIs<ParseOutcome.Parsed>(outcome, "chain id $chainId: $outcome")
        }
    }

    // #1950: key 4 is optional in ERC-4527. A transaction that omits it names its chain in its own signed bytes.
    @Test
    fun aTransactionWithoutTheChainFieldIsOnTheChainItsBytesName() {
        val parsed = parsedOf(txRequest(legacyTx(MONAD), DataType.TRANSACTION))

        assertEquals(ChainId("eip155:$MONAD"), parsed.header.chain)
        assertEquals(MONAD, reviewChainId(EvmRequestBody.decode(parsed.body)))
        assertEquals(ChainId("eip155:$MONAD"), assertIs<EvmReviewResult.Ok>(reviewOf(parsed)).review.chain)
    }

    @Test
    fun aTypedTransactionWithoutTheChainFieldIsOnTheChainItsBytesName() {
        for ((name, tx) in listOf("EIP-2930" to typedTx(TxType.EIP2930, MONAD), "EIP-1559" to typedTx(TxType.EIP1559, MONAD))) {
            val parsed = parsedOf(txRequest(tx, DataType.TYPED_TRANSACTION))

            assertEquals(ChainId("eip155:$MONAD"), parsed.header.chain, name)
            assertEquals(MONAD, reviewChainId(EvmRequestBody.decode(parsed.body)), name)
            assertEquals(ChainId("eip155:$MONAD"), assertIs<EvmReviewResult.Ok>(reviewOf(parsed), name).review.chain, name)
        }
    }

    // Decision (2026-12-07): a legacy transaction with no chain anywhere stays refused; no chain is guessed for it.
    @Test
    fun aTransactionThatNamesNoChainAnywhereIsRefused() {
        val preEip155 = RlpEncoder.encode(RlpList(legacyFields(chainTrailer = emptyList())))
        val parsed = parsedOf(txRequest(preEip155, DataType.TRANSACTION))

        assertEquals(null, reviewChainId(EvmRequestBody.decode(parsed.body)))
        // The reader does not decode a transaction without the EIP-155 fields, so its reason is shown, as with the chain field (#2933).
        val reason = "This request holds data that is not valid, or that is in a form Lensly does not read."
        assertEquals(reason, assertIs<EvmReviewResult.Refused>(reviewOf(parsed)).reason)
        assertEquals(reason, assertIs<EvmReviewResult.Refused>(reviewOf(parsedOf(txRequest(preEip155, DataType.TRANSACTION, 1L)))).reason)
    }

    // #2933: a transaction that does not decode is refused with the reader's reason, with or without the chain field, never as naming
    // no network.
    @Test
    fun aTransactionThatDoesNotDecodeIsRefusedWithTheReadersReasonWithOrWithoutTheChainField() {
        val type3 = typedTx(TxType.EIP1559, 1L).also { it[0] = 0x03 }
        val shortTo = legacyFields(listOf(RlpString.create(BigInteger.ONE), RlpString.create(ByteArray(0)), RlpString.create(ByteArray(0))))
            .toMutableList().also { it[3] = RlpString.create(Numeric.hexStringToByteArray(TO).copyOf(19)) }
        val cases = listOf(
            Triple("type 0x03 on chain 1", txRequest(type3, DataType.TYPED_TRANSACTION), txRequest(type3, DataType.TYPED_TRANSACTION, 1L)) to
                "only EIP-2930 (type 0x01) and EIP-1559 (type 0x02) typed transactions are supported",
            Triple(
                "legacy on chain 1 with a 19-byte to",
                txRequest(RlpEncoder.encode(RlpList(shortTo)), DataType.TRANSACTION),
                txRequest(RlpEncoder.encode(RlpList(shortTo)), DataType.TRANSACTION, 1L),
            ) to "to must be 20 bytes, or empty for contract creation",
        )
        for ((case, reason) in cases) {
            val (name, withoutField, withField) = case
            assertEquals(reason, assertIs<EvmReviewResult.Refused>(reviewOf(parsedOf(withoutField)), name).reason, name)
            assertEquals(reason, assertIs<EvmReviewResult.Refused>(reviewOf(parsedOf(withField)), name).reason, name)
        }
    }

    @Test
    fun aTransactionWhoseOwnChainIsNotValidIsRefused() {
        val cases = listOf(
            "legacy, chain 0" to (txRequest(legacyTx(BigInteger.ZERO), DataType.TRANSACTION)),
            "EIP-1559, chain 0" to txRequest(typedTx(TxType.EIP1559, BigInteger.ZERO), DataType.TYPED_TRANSACTION),
            "legacy, chain 2^63" to txRequest(legacyTx(BigInteger.ONE.shiftLeft(63)), DataType.TRANSACTION),
            "EIP-1559, chain 2^256-1" to
                txRequest(typedTx(TxType.EIP1559, BigInteger.ONE.shiftLeft(256) - BigInteger.ONE), DataType.TYPED_TRANSACTION),
        )
        for ((name, request) in cases) {
            val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, request, ParserLimits())

            val refused = assertIs<ParseOutcome.Refused>(outcome, name)
            assertEquals(EvmRequestParser.INVALID_CHAIN_ID, refused.reason, name)
            // The refusal names the request it read, so the sign flow records it under the wallet, as it did when the review refused it.
            assertNotNull(refused.request, name)
        }
    }

    // Decision (2026-12-07): a header chain that differs from the transaction's keeps master's result, which this test records.
    @Test
    fun aChainFieldThatDiffersFromTheTransactionIsHandledAsBefore() {
        val parsed = parsedOf(txRequest(legacyTx(MONAD), DataType.TRANSACTION, chainId = 1L))

        assertEquals(ChainId("eip155:1"), parsed.header.chain)
        assertEquals(CHAIN_MISMATCH, assertIs<EvmReviewResult.Refused>(reviewOf(parsed)).reason)
    }

    /** A document may declare the most types the parser reads and leave EIP712Domain to the domain: it is read, not refused as too large (#2935). */
    @Test
    fun theMostTypedDataTypesWithoutTheDomainTypeAreReadNotRefused() {
        val typed = typedDataOf(ParserLimits.MAX_TYPED_TYPES, declareDomain = false)

        assertEquals(ParserLimits.MAX_TYPED_TYPES + 1, typed.types.size)
        assertEquals(listOf(TypedField("chainId", "uint256")), typed.types[EIP712_DOMAIN])
    }

    /** The same count of types with EIP712Domain among them is read as well. */
    @Test
    fun theMostTypedDataTypesWithTheDomainTypeAreReadNotRefused() {
        val typed = typedDataOf(ParserLimits.MAX_TYPED_TYPES, declareDomain = true)

        assertEquals(ParserLimits.MAX_TYPED_TYPES, typed.types.size)
    }

    /**
     * The typed data that an eth-sign-request of a document with [count] declared types reads to, through the parser and its body.
     * The types are T0, T1, ... and, when [declareDomain], EIP712Domain in place of the last one.
     */
    private fun typedDataOf(count: Int, declareDomain: Boolean): TypedData {
        val structs = (0 until if (declareDomain) count - 1 else count).map { """"T$it":[{"name":"a","type":"uint256"}]""" }
        val domainType = if (declareDomain) listOf(""""EIP712Domain":[{"name":"chainId","type":"uint256"}]""") else emptyList()
        val json = """{"types":{${(domainType + structs).joinToString(",")}},"primaryType":"T0",""" +
            """"domain":{"chainId":1},"message":{"a":"1"}}"""
        val body = parsedOf(txRequest(json.toByteArray(Charsets.UTF_8), DataType.TYPED_DATA, chainId = 1)).body
        return assertIs<TypedDataParser.Result.Ok>(EvmRequestBody.decode(body).typed).data
    }

    private fun parsedOf(cbor: ByteArray) =
        assertIs<ParseOutcome.Parsed>(EvmRequestParser.parse(EthSignRequest.UR_TYPE, cbor, ParserLimits())).request

    private fun reviewOf(request: AppRequest): EvmReviewResult =
        REVIEWS.review(EvmRequestBody.decode(request.body), SENDER)

    /** An eth-sign-request of [signData] with no request ID, and with the chain field (key 4) only when [chainId] is given. */
    private fun txRequest(signData: ByteArray, dataType: DataType, chainId: Long? = null): ByteArray = Cbor.encode(
        Cbor.Dict(
            listOfNotNull(
                Cbor.Uint(2) to Cbor.Bytes(signData),
                Cbor.Uint(3) to Cbor.Uint(dataType.wire.toLong()),
                chainId?.let { Cbor.Uint(4) to Cbor.Uint(it) },
                Cbor.Uint(5) to PATH,
            ),
        ),
    )

    /** The fields of a legacy transfer of 0 to [TO], then [chainTrailer]: the EIP-155 chain, 0 and 0, or nothing before EIP-155. */
    private fun legacyFields(chainTrailer: List<RlpType>): List<RlpType> = listOf<RlpType>(
        RlpString.create(BigInteger.valueOf(3)),
        RlpString.create(BigInteger.valueOf(20_000_000_000L)),
        RlpString.create(BigInteger.valueOf(60_000)),
        RlpString.create(Numeric.hexStringToByteArray(TO)),
        RlpString.create(BigInteger.ZERO),
        RlpString.create(ByteArray(0)),
    ) + chainTrailer

    private fun legacyTx(chain: Long): ByteArray = legacyTx(BigInteger.valueOf(chain))

    private fun legacyTx(chain: BigInteger): ByteArray = RlpEncoder.encode(
        RlpList(legacyFields(listOf(RlpString.create(chain), RlpString.create(ByteArray(0)), RlpString.create(ByteArray(0))))),
    )

    private fun typedTx(type: TxType, chain: Long): ByteArray = typedTx(type, BigInteger.valueOf(chain))

    /** An EIP-2930 or EIP-1559 transfer of 0 to [TO] on [chain], with an empty access list. */
    private fun typedTx(type: TxType, chain: BigInteger): ByteArray {
        val fees = if (type == TxType.EIP1559) {
            listOf(RlpString.create(BigInteger.ONE), RlpString.create(BigInteger.valueOf(20_000_000_000L)))
        } else {
            listOf(RlpString.create(BigInteger.valueOf(20_000_000_000L)))
        }
        val fields = listOf<RlpType>(RlpString.create(chain), RlpString.create(BigInteger.valueOf(3))) + fees + listOf(
            RlpString.create(BigInteger.valueOf(60_000)),
            RlpString.create(Numeric.hexStringToByteArray(TO)),
            RlpString.create(BigInteger.ZERO),
            RlpString.create(ByteArray(0)),
            RlpList(),
        )
        val prefix = if (type == TxType.EIP1559) 0x02 else 0x01
        return byteArrayOf(prefix.toByte()) + RlpEncoder.encode(RlpList(fields))
    }

    private fun messageRequest(chainId: Long, dataType: Long = DataType.PERSONAL_MESSAGE.wire.toLong()): ByteArray {
        val path = Cbor.Tagged(
            304,
            Cbor.Dict(
                listOf(
                    Cbor.Uint(1) to Cbor.Arr(listOf(Cbor.Uint(44), Cbor.Bool(true), Cbor.Uint(60), Cbor.Bool(true))),
                    Cbor.Uint(2) to Cbor.Uint(0x12345678),
                ),
            ),
        )
        return Cbor.encode(
            Cbor.Dict(
                listOf(
                    Cbor.Uint(2) to Cbor.Bytes("hello".toByteArray()),
                    Cbor.Uint(3) to Cbor.Uint(dataType),
                    Cbor.Uint(4) to Cbor.Uint(chainId),
                    Cbor.Uint(5) to path,
                ),
            ),
        )
    }

    private companion object {
        const val MONAD = 10143L
        const val TO = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        const val SENDER = "0x7E5F4552091A69125d5DfCb7b8C2659029395Bdf"
        val PATH = Cbor.Tagged(
            304,
            Cbor.Dict(
                listOf(
                    Cbor.Uint(1) to Cbor.Arr(
                        listOf(
                            Cbor.Uint(44), Cbor.Bool(true), Cbor.Uint(60), Cbor.Bool(true), Cbor.Uint(0), Cbor.Bool(true),
                            Cbor.Uint(0), Cbor.Bool(false), Cbor.Uint(0), Cbor.Bool(false),
                        ),
                    ),
                    Cbor.Uint(2) to Cbor.Uint(0x12345678),
                ),
            ),
        )

        /** The review with no registry entry and no call to decode: the transfers here carry no calldata. */
        val REVIEWS = EvmReviewBuilder(Registry(networks = emptyList(), tokens = emptyList()), { _, _ -> error("a transfer decodes no call") })
    }
}
