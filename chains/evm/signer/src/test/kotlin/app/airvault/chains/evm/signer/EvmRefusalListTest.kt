package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.core.signer.ParseOutcome
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.parse.DecodeClock
import app.lensly.core.parse.ParserLimits
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.Registry
import app.lensly.core.registry.TokenEntry
import app.lensly.core.ur.Cbor
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The sentence a reader refusal shows when its own text is not a fixed sentence of the closed list (#2021). */
private const val FALLBACK = "This request holds data that is not valid, or that is in a form Lensly does not read."

private const val SENDER = "0x3333333333333333333333333333333333333333"

private val REGISTRY = Registry(
    networks = listOf(
        NetworkEntry(1, "Ethereum", "ETH", 18, FeeModel.L1, "Etherscan", testnet = false, featured = false, kind = NetworkKind.LAYER_1, parentChainId = null),
    ),
    tokens = listOf(TokenEntry(1, EvmTxFixtures.USDC.lowercase(), "USDC", "USD Coin", 6)),
)

private val BUILDER = EvmReviewBuilder(REGISTRY, { calldata, params -> AbiDecoder.decode(calldata, params) })

/** An eth-sign-request for [signData] of [dataType] on account 0 of m/44'/60'/0'/0/0, as a wallet encodes it. */
internal fun ethRequestCbor(signData: ByteArray, dataType: DataType, chainId: Long? = 1L): ByteArray {
    val components = listOf(44L to true, 60L to true, 0L to true, 0L to false, 0L to false)
        .flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }
    val path = Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1) to Cbor.Arr(components), Cbor.Uint(2) to Cbor.Uint(0x12345678))))
    val fields = mutableListOf<Pair<Cbor, Cbor>>(
        Cbor.Uint(2) to Cbor.Bytes(signData),
        Cbor.Uint(3) to Cbor.Uint(dataType.wire.toLong()),
    )
    if (chainId != null) fields += Cbor.Uint(4) to Cbor.Uint(chainId)
    fields += Cbor.Uint(5) to path
    fields += Cbor.Uint(7) to Cbor.Text("dapp.example")
    return Cbor.encode(Cbor.Dict(fields))
}

/**
 * The reason Lensly shows for [payload] read through the real path: the parser, the body the app reads back, and the review. Null when the
 * review accepts the request.
 */
internal fun evmRefusalOf(payload: ByteArray): String? {
    val parsed = when (val outcome = EvmRequestParser.parse(EthSignRequest.UR_TYPE, payload, ParserLimits())) {
        is ParseOutcome.Refused -> return outcome.reason
        is ParseOutcome.Parsed -> EvmRequestBody.decode(outcome.request.body)
    }
    return (BUILDER.review(parsed, SENDER) as? EvmReviewResult.Refused)?.reason
}

/**
 * [base] changed by seed [seed]: a byte flipped, a byte set, the bytes cut short, or random bytes added. The changes stand for a damaged or
 * crafted scan, so each refusal they lead to must be a member of the closed list.
 */
internal fun mutated(base: ByteArray, seed: Int): ByteArray {
    val random = Random(seed.toLong())
    if (base.isEmpty()) return ByteArray(1 + random.nextInt(8)).also(random::nextBytes)
    return when (seed % 4) {
        0 -> base.copyOf().also { val at = random.nextInt(it.size); it[at] = (it[at].toInt() xor (1 shl random.nextInt(8))).toByte() }
        1 -> base.copyOf().also { it[random.nextInt(it.size)] = random.nextInt(256).toByte() }
        2 -> base.copyOf(random.nextInt(base.size))
        else -> base + ByteArray(1 + random.nextInt(16)).also(random::nextBytes)
    }
}

/** Runs [block] with the decode clock moving 2 s at each read, so every decode runs past its time budget, then gives the clock back. */
internal fun <T> withMovingClock(block: () -> T): T {
    val saved = DecodeClock.nanoTime
    var t = 0L
    DecodeClock.nanoTime = { t += 2_000_000_000L; t }
    try {
        return block()
    } finally {
        DecodeClock.nanoTime = saved
    }
}

/** Runs [block] with the decode clock still, so no decode runs past its time budget on a loaded runner, then gives the clock back. */
internal fun <T> withStillClock(block: () -> T): T {
    val saved = DecodeClock.nanoTime
    DecodeClock.nanoTime = { 0L }
    try {
        return block()
    } finally {
        DecodeClock.nanoTime = saved
    }
}

private const val MAIL = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"chainId","type":"uint256"}],""" +
    """"Mail":[{"name":"contents","type":"string"}]},"primaryType":"Mail","domain":{"name":"Example","chainId":1},"message":{"contents":"hello"}}"""

class EvmRefusalListTest {
    /** The transaction reader's own text names the field count the sender wrote, so the fallback sentence is shown (#2021). */
    @Test
    fun aLegacyTransactionOfThreeItemsIsRefusedWithTheFallbackSentence() {
        val signData = Rlp.encodeList(listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)).map { Rlp.encodeString(it) })

        val reason = assertNotNull(withStillClock { evmRefusalOf(ethRequestCbor(signData, DataType.TRANSACTION)) })

        assertEquals(FALLBACK, reason)
        assertFalse(reason.contains("found"), reason)
        assertFalse(reason.any { it.isDigit() }, reason)
    }

    /** The control: a well-formed transfer is accepted, so the fallback is not a refusal of every transaction. */
    @Test
    fun aWellFormedTransferIsNotRefused() {
        val tx = EvmTxFixtures.transaction(to = EvmTxFixtures.SPENDER, value = EvmTxFixtures.TEN_MILLI_ETHER)

        assertEquals(null, withStillClock { evmRefusalOf(ethRequestCbor(tx.encode()!!, DataType.TRANSACTION)) })
    }

    /** A valid request whose reading runs past the time budget is refused with the time sentence: the fallback would call valid data invalid. */
    @Test
    fun aRequestWhoseReadingRunsOutOfTimeIsRefusedWithTheTimeSentence() {
        val tx = EvmTxFixtures.transaction(to = EvmTxFixtures.SPENDER, value = EvmTxFixtures.TEN_MILLI_ETHER)
        val payload = ethRequestCbor(tx.encode()!!, DataType.TRANSACTION)

        val outcome = withMovingClock { EvmRequestParser.parse(EthSignRequest.UR_TYPE, payload, ParserLimits()) }

        assertEquals(DECODE_TIME_UP, assertIs<ParseOutcome.Refused>(outcome).reason)
        assertNotEquals(FALLBACK, outcome.reason)
    }

    /** The transaction's RLP decode runs past the time budget; the review shows the time sentence it carries in the body. */
    @Test
    fun aTransactionWhoseReadingRunsOutOfTimeIsRefusedWithTheTimeSentence() {
        val tx = EvmTxFixtures.transaction(to = EvmTxFixtures.SPENDER, value = EvmTxFixtures.TEN_MILLI_ETHER)
        val request = assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(ethRequestCbor(tx.encode()!!, DataType.TRANSACTION))).request

        val parsed = withMovingClock { EvmRequestParser.parsedOf(request) }
        val result = withStillClock { BUILDER.review(EvmRequestBody.decode(EvmRequestBody.encode(parsed)), SENDER) }

        assertEquals(DECODE_TIME_UP, assertIs<EvmReviewResult.Refused>(result).reason)
    }

    /** The time sentence is a member of the list, so a path that maps a reason twice shows it unchanged. */
    @Test
    fun theTimeSentenceIsShownUnchanged() {
        assertEquals(DECODE_TIME_UP, EvmRefusals.shown(DECODE_TIME_UP))
    }

    /** The typed-data reader would name a member the document chose; the refusal is a member of the list, and the name is absent (#2021). */
    @Test
    fun aRepeatedMemberNamedByTheDocumentIsRefusedWithoutItsName() {
        val marker = "CALLSUPPORTNOW"
        val document = """{"types":{"EIP712Domain":[{"name":"name","type":"string"}],"Mail":[{"name":"$marker","type":"string"},""" +
            """{"name":"$marker","type":"string"}]},"primaryType":"Mail","domain":{"name":"x"},"message":{"$marker":"a"}}"""

        val reason = assertNotNull(evmRefusalOf(ethRequestCbor(document.toByteArray(), DataType.TYPED_DATA)))

        assertTrue(reason in EvmRefusals.LIST, reason)
        assertFalse(reason.contains(marker), reason)
    }

    /** Seeded changes to well-formed requests, through the parser, the body and the review: every refusal is a member of the list. */
    @Test
    fun everyRefusalOfAChangedRequestIsAMemberOfTheList() {
        val transfer = EvmTxFixtures.transaction(to = EvmTxFixtures.SPENDER, value = EvmTxFixtures.TEN_MILLI_ETHER).encode()!!
        val token = EvmTxFixtures.all().single { it.first == "an ERC-20 transfer" }.second.encode()!!
        val bases = listOf(
            transfer to DataType.TRANSACTION,
            token to DataType.TRANSACTION,
            EvmTxFixtures.transaction(type = TxType.EIP1559, to = EvmTxFixtures.SPENDER).encode()!! to DataType.TYPED_TRANSACTION,
            MAIL.toByteArray() to DataType.TYPED_DATA,
        )
        var refused = 0
        var cases = 0
        // The clock is still for the whole run, so no reason is a time-up of a loaded runner.
        withStillClock {
            for (seed in 0 until 400) {
                val (signData, type) = bases[seed % bases.size]
                // Half the cases change the data to sign, the other half the whole request.
                val payload = if (seed % 8 < 4) ethRequestCbor(mutated(signData, seed), type) else mutated(ethRequestCbor(signData, type), seed)
                val reason = try {
                    evmRefusalOf(payload)
                } catch (e: RuntimeException) {
                    // The app answers a throw with its own fixed sentence; no reader text reaches it.
                    continue
                }
                cases++
                if (reason != null) {
                    refused++
                    assertTrue(reason in EvmRefusals.LIST, "seed $seed: $reason")
                    assertNotEquals(DECODE_TIME_UP, reason, "seed $seed")
                }
            }
        }
        println("EVM seeded changes: $cases cases, $refused refused")
        assertTrue(cases >= 200 && refused >= 100, "$cases cases, $refused refused")
    }
}
