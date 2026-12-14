package app.lumio.data.rpc

import app.lensly.core.wallet.toHex
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.provider.ApprovalLogs
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.BlockTimeAt
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.ChainAnswer
import app.lumio.data.provider.ChainRead
import app.lumio.data.provider.ContractCall
import app.lumio.data.provider.EstimateGas
import app.lumio.data.provider.EvmLog
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.GasFees
import app.lumio.data.provider.GasQuote
import app.lumio.data.provider.HeadBlock
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.Nonce
import app.lumio.data.provider.NonceCounts
import app.lumio.data.provider.PendingNonce
import app.lumio.data.provider.Permit2Logs
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Request
import app.lumio.data.provider.TxByHash
import app.lumio.data.provider.TxReceipt
import app.lumio.tokens.Erc20
import app.lumio.tokens.Permit2
import java.math.BigInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.web3j.crypto.Hash

/**
 * The JSON-RPC calls behind each request on an EVM network, named as Ethereum's JSON-RPC names them. A call holds public data only: an address,
 * an amount, or a signed transaction that anyone can broadcast. Blocking, so run it off the main thread.
 */
internal object EvmCalls {
    private const val LATEST = "latest"
    private const val PENDING = "pending"
    private const val RADIX = 16
    private const val MAX_LONG_BITS = 63
    private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
    private val HASH = Regex("0x[0-9a-f]{64}")
    private val HEX_DATA = Regex("0x([0-9a-fA-F]{2})*")
    private val NO_PARAMS = JsonArray(emptyList())
    private const val APPROVAL_TOPICS = 3
    private const val PERMIT2_TOPICS = 4
    private const val REVERTED_CODE = 3
    private val PERMIT2_EVENTS = setOf(Permit2.APPROVAL_TOPIC, Permit2.PERMIT_TOPIC)

    /** The start of a 32-byte word that holds an address: 0x and 12 zero bytes. */
    private const val ADDRESS_WORD = "0x000000000000000000000000"

    /**
     * The answer to [req] from the endpoint at [url]. Throws [ProviderError] for a failure of the endpoint, and IllegalArgumentException for an
     * address that is not an EVM address, before any call is made.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> execute(client: OkHttpClient, url: String, allowLocalHttp: Boolean, req: Request<T>): T {
        fun call(method: String, params: JsonArray, nullIsAnswer: Boolean = false): JsonElement =
            JsonRpc.call(client, url, method, params, allowLocalHttp, nullIsAnswer)
        val result: Any? = when (req) {
            is NativeBalance -> quantity(call("eth_getBalance", strings(address(req.address), LATEST)))
            is Nonce -> nonce(address(req.address), req.pending) { method, params -> call(method, params) }
            is PendingNonce -> counts(address(req.address)) { method, params -> call(method, params) }
            is TxReceipt -> receipt(call("eth_getTransactionReceipt", strings(req.hash), nullIsAnswer = true))
            is TxByHash -> transaction(req.hash, call("eth_getTransactionByHash", strings(req.hash), nullIsAnswer = true))
            is HeadBlock -> count(call("eth_blockNumber", NO_PARAMS))
            is ApprovalLogs -> held(req.toBlock, { method, params -> call(method, params) }) { approvalLogs(req, call("eth_getLogs", JsonArray(listOf(approvalFilter(req))))) }
            is Permit2Logs -> held(req.toBlock, { method, params -> call(method, params) }) { permit2Logs(req, call("eth_getLogs", JsonArray(listOf(permit2Filter(req))))) }
            is BlockTimeAt -> held(req.height, { method, params -> call(method, params) }) {
                blockTime(call("eth_getBlockByNumber", JsonArray(listOf(JsonPrimitive("0x" + req.height.toString(RADIX)), JsonPrimitive(false))), nullIsAnswer = true))
            }
            is BlockHashAt -> blockHash(call("eth_getBlockByNumber", JsonArray(listOf(JsonPrimitive("0x" + req.height.toString(RADIX)), JsonPrimitive(false))), nullIsAnswer = true))
            is EstimateGas -> {
                address(req.from)
                address(req.to)
                require(req.valueWei.signum() >= 0) { "The amount must not be negative." }
                val transfer = JsonObject(
                    mapOf(
                        "from" to JsonPrimitive(req.from),
                        "to" to JsonPrimitive(req.to),
                        "value" to JsonPrimitive("0x" + req.valueWei.toString(RADIX)),
                        "data" to JsonPrimitive(req.data),
                    ),
                )
                quantity(call("eth_estimateGas", JsonArray(listOf(transfer))))
            }
            is GasFees -> gasFees { method, params -> call(method, params) }
            is Broadcast -> try {
                hash(call("eth_sendRawTransaction", strings("0x" + req.raw.toHex())))
            } catch (e: ProviderError.AlreadyKnown) {
                // The node holds this exact transaction, so the broadcast succeeded: its hash is the hash of the signed bytes.
                "0x" + Hash.sha3(req.raw).toHex()
            }
            is ContractCall -> {
                val transaction = JsonObject(mapOf("to" to JsonPrimitive(req.to), "data" to JsonPrimitive(req.data)))
                val read = { hexData(call("eth_call", JsonArray(listOf(transaction, JsonPrimitive(LATEST))))) }
                val minBlock = req.minBlock
                if (minBlock == null) read() else held(minBlock, { method, params -> call(method, params) }, read)
            }
            is ChainRead -> try {
                ChainAnswer.Result(call(req.method, req.params, nullIsAnswer = true))
            } catch (e: ProviderError.JsonRpcError) {
                // A revert is the contract's answer: another endpoint gives the same one, and this endpoint did not fail.
                if (e.code != REVERTED_CODE) throw e
                ChainAnswer.Reverted(e.data)
            }
            else -> throw ProviderError.Unsupported()
        }
        return result as T
    }

    /** The chain ID that the endpoint at [url] reports. The settings check compares it with the chain the owner named. */
    fun chainId(client: OkHttpClient, url: String, allowLocalHttp: Boolean): Long {
        val id = quantity(JsonRpc.call(client, url, "eth_chainId", NO_PARAMS, allowLocalHttp))
        if (id.bitLength() > MAX_LONG_BITS) throw ProviderError.Fatal("The endpoint reports a chain ID that is too large.")
        return id.toLong()
    }

    /**
     * The next block's base fee, from the newest entry of eth_feeHistory, and the suggested priority fee. A fee cap of twice the base fee stays
     * valid through several full blocks, as the base fee rises by at most 12.5% a block. A fee that does not fit in 63 bits is a malformed answer:
     * no network reports one, and a fee cap built from it could not be read.
     */
    private fun gasFees(call: (String, JsonArray) -> JsonElement): GasQuote {
        val history = call("eth_feeHistory", JsonArray(listOf(JsonPrimitive("0x1"), JsonPrimitive(LATEST), JsonArray(emptyList()))))
        val base = ((history as? JsonObject)?.get("baseFeePerGas") as? JsonArray)?.lastOrNull()
            ?: throw ProviderError.Fatal("The endpoint gave no base fee.")
        val baseFee = quantity(base)
        val priorityFee = quantity(call("eth_maxPriorityFeePerGas", NO_PARAMS))
        if (baseFee.bitLength() > MAX_LONG_BITS || priorityFee.bitLength() > MAX_LONG_BITS) {
            throw ProviderError.Fatal("The endpoint reports a fee that is too large.")
        }
        return GasQuote(baseFee = baseFee, priorityFee = priorityFee)
    }

    private fun address(text: String): String {
        require(ADDRESS.matches(text)) { "Not an EVM address." }
        return text
    }

    /**
     * The receipt, or null for a `null` answer: the network has not included the transaction. A receipt without a status, or with one other than 0x0 or 0x1, is a malformed answer. Its fee
     * (gas used times effective gas price), block number, block hash and logs are read when the receipt holds them, and are left out, not guessed, when
     * it does not: a log without a contract address, hash-shaped topics or hex data, or one marked removed, is dropped.
     */
    private fun receipt(element: JsonElement): EvmReceipt? {
        if (element is JsonNull) return null
        val fields = element as? JsonObject
        val status = fields?.get("status") ?: throw ProviderError.Fatal("The endpoint sent no receipt status.")
        val gasUsed = optionalQuantity(fields["gasUsed"])
        val price = optionalQuantity(fields["effectiveGasPrice"])
        val success = when (quantity(status)) {
            BigInteger.ONE -> true
            BigInteger.ZERO -> false
            else -> throw ProviderError.Fatal("The endpoint sent a receipt status that is neither success nor revert.")
        }
        val block = optionalQuantity(fields["blockNumber"])?.takeIf { it.bitLength() <= MAX_LONG_BITS }?.toLong()
        return EvmReceipt(
            success = success,
            feeWei = if (gasUsed != null && price != null) gasUsed * price else null,
            blockNumber = block,
            blockHash = optionalText(fields["blockHash"])?.lowercase()?.takeIf { HASH.matches(it) },
            logs = (fields["logs"] as? JsonArray).orEmpty().mapNotNull { log(it) },
            contractAddress = optionalText(fields["contractAddress"])?.lowercase()?.takeIf { ADDRESS.matches(it) },
        )
    }

    /**
     * The transaction [hash] in lower case, or null for a `null` answer: the endpoint does not know it. An answer for another hash, or one whose `from`
     * is not an address, whose `to` is neither an address nor null, or whose `value` is not a quantity, is a malformed answer.
     */
    private fun transaction(hash: String, element: JsonElement): EvmTx? {
        if (element is JsonNull) return null
        val fields = element as? JsonObject ?: throw ProviderError.Fatal("The endpoint sent no transaction.")
        if (!optionalText(fields["hash"]).equals(hash, ignoreCase = true)) throw ProviderError.Fatal("The endpoint sent another transaction.")
        val from = optionalText(fields["from"])?.takeIf { ADDRESS.matches(it) } ?: throw ProviderError.Fatal("The endpoint sent no sender.")
        val to = when (val field = fields["to"]) {
            null, JsonNull -> null
            else -> optionalText(field)?.takeIf { ADDRESS.matches(it) } ?: throw ProviderError.Fatal("The endpoint sent a recipient that is not an address.")
        }
        val value = fields["value"]?.let { parseQuantity(stringOf(it)) } ?: throw ProviderError.Fatal("The endpoint sent no value.")
        return EvmTx(from = from.lowercase(), to = to?.lowercase(), valueWei = value)
    }

    /**
     * The eth_getLogs filter of [req]: the token contracts as the address list, topic 0 the Approval event, topic 1 the owners as an OR-list of address
     * words, and the block range as quantities. Addresses in lower case.
     */
    private fun approvalFilter(req: ApprovalLogs): JsonObject = JsonObject(
        mapOf(
            "fromBlock" to JsonPrimitive("0x" + req.fromBlock.toString(RADIX)),
            "toBlock" to JsonPrimitive("0x" + req.toBlock.toString(RADIX)),
            "address" to JsonArray(req.tokens.map { it.lowercase() }.distinct().map { JsonPrimitive(it) }),
            "topics" to JsonArray(
                listOf(JsonPrimitive(Erc20.APPROVAL_TOPIC), JsonArray(req.owners.map { it.lowercase() }.distinct().map { JsonPrimitive(ADDRESS_WORD + it.removePrefix("0x")) })),
            ),
        ),
    )

    /**
     * The eth_getLogs filter of [req]: Permit2's address, topic 0 its Approval or its Permit event, topic 1 the owners as an OR-list of address words,
     * and the block range as quantities. Every token is asked; the scan keeps the tokens it checks.
     */
    private fun permit2Filter(req: Permit2Logs): JsonObject = JsonObject(
        mapOf(
            "fromBlock" to JsonPrimitive("0x" + req.fromBlock.toString(RADIX)),
            "toBlock" to JsonPrimitive("0x" + req.toBlock.toString(RADIX)),
            "address" to JsonPrimitive(Permit2.ADDRESS.lowercase()),
            "topics" to JsonArray(
                listOf(
                    JsonArray(PERMIT2_EVENTS.map { JsonPrimitive(it) }),
                    JsonArray(req.owners.map { it.lowercase() }.distinct().map { JsonPrimitive(ADDRESS_WORD + it.removePrefix("0x")) }),
                ),
            ),
        ),
    )

    /**
     * [read] from an endpoint that holds block [minBlock]: the Approval events up to [ApprovalLogs.toBlock] (#3168), or an allowance at the approvals
     * scan's head (#3179). The endpoint's own head is read before and after [read]. A head below [minBlock] means the endpoint answers only from older
     * blocks, so an event read can lack the events of the blocks it does not hold, and an allowance read can answer from before an approval; a head
     * that went back between the two reads means another node answered behind the same address. Either way the read fails, so another endpoint is
     * asked, and a lagging node never reads as fewer approvals.
     */
    private fun <T> held(minBlock: Long, call: (String, JsonArray) -> JsonElement, read: () -> T): T {
        val before = count(call("eth_blockNumber", NO_PARAMS))
        if (before < minBlock) throw ProviderError.Fatal("The endpoint is behind the asked blocks.")
        val value = read()
        val after = count(call("eth_blockNumber", NO_PARAMS))
        if (after < before) throw ProviderError.Fatal("The endpoint went back to an earlier block while it was read.")
        return value
    }

    /**
     * The Approval events of an eth_getLogs answer to [req], in its order. A log marked removed (dropped by a reorganisation) is left out. Anything else
     * that is not an Approval event of an asked token and an asked owner in the asked blocks makes the whole answer malformed: a log of another contract,
     * with another topic 0, with other than 3 topics, with an owner or spender that is not an address word, or with a block outside the range or none.
     * So a wrong answer never reads as fewer approvals.
     */
    private fun approvalLogs(req: ApprovalLogs, element: JsonElement): List<ApprovalLog> {
        val tokens = req.tokens.map { it.lowercase() }.toSet()
        val owners = req.owners.map { it.lowercase() }.toSet()
        val logs = element as? JsonArray ?: throw ProviderError.Fatal("The endpoint sent no list of events.")
        return logs.mapNotNull { log ->
            val fields = log as? JsonObject ?: throw ProviderError.Fatal("The endpoint sent an event that does not read.")
            when (val removed = fields["removed"]) {
                null, JsonNull -> Unit
                else -> {
                    val flag = (removed as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
                        ?: throw ProviderError.Fatal("The endpoint sent an event whose removed mark does not read.")
                    if (flag) return@mapNotNull null
                }
            }
            val token = optionalText(fields["address"])?.lowercase()?.takeIf { it in tokens }
                ?: throw ProviderError.Fatal("The endpoint sent an event of a contract that was not asked for.")
            val topics = (fields["topics"] as? JsonArray)?.map { optionalText(it)?.lowercase()?.takeIf { topic -> HASH.matches(topic) } }
            if (topics == null || topics.size != APPROVAL_TOPICS || topics.any { it == null }) throw ProviderError.Fatal("The endpoint sent an event that is not an Approval.")
            if (topics[0] != Erc20.APPROVAL_TOPIC) throw ProviderError.Fatal("The endpoint sent an event that is not an Approval.")
            val owner = addressOfWord(topics[1]!!)?.takeIf { it in owners } ?: throw ProviderError.Fatal("The endpoint sent an Approval of an owner that was not asked for.")
            val spender = addressOfWord(topics[2]!!) ?: throw ProviderError.Fatal("The endpoint sent an Approval whose spender is not an address.")
            val block = optionalQuantity(fields["blockNumber"])?.takeIf { it.bitLength() <= MAX_LONG_BITS }?.toLong()?.takeIf { it in req.fromBlock..req.toBlock }
                ?: throw ProviderError.Fatal("The endpoint sent an event outside the asked blocks.")
            ApprovalLog(token = token, owner = owner, spender = spender, blockNumber = block)
        }
    }

    /**
     * The Permit2 events of an eth_getLogs answer to [req], in its order, as [approvalLogs] reads ERC-20 ones: a log marked removed is left out, and
     * anything else that is not an Approval or Permit event of Permit2 of an asked owner in the asked blocks, with 4 topics whose owner, token and
     * spender are address words, makes the whole answer malformed. So a wrong answer never reads as fewer approvals.
     */
    private fun permit2Logs(req: Permit2Logs, element: JsonElement): List<ApprovalLog> {
        val owners = req.owners.map { it.lowercase() }.toSet()
        val logs = element as? JsonArray ?: throw ProviderError.Fatal("The endpoint sent no list of events.")
        return logs.mapNotNull { log ->
            val fields = log as? JsonObject ?: throw ProviderError.Fatal("The endpoint sent an event that does not read.")
            when (val removed = fields["removed"]) {
                null, JsonNull -> Unit
                else -> {
                    val flag = (removed as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
                        ?: throw ProviderError.Fatal("The endpoint sent an event whose removed mark does not read.")
                    if (flag) return@mapNotNull null
                }
            }
            if (!optionalText(fields["address"]).equals(Permit2.ADDRESS, ignoreCase = true)) throw ProviderError.Fatal("The endpoint sent an event of a contract that was not asked for.")
            val topics = (fields["topics"] as? JsonArray)?.map { optionalText(it)?.lowercase()?.takeIf { topic -> HASH.matches(topic) } }
            if (topics == null || topics.size != PERMIT2_TOPICS || topics.any { it == null } || topics[0] !in PERMIT2_EVENTS) {
                throw ProviderError.Fatal("The endpoint sent an event that is not a Permit2 approval.")
            }
            val owner = addressOfWord(topics[1]!!)?.takeIf { it in owners } ?: throw ProviderError.Fatal("The endpoint sent an Approval of an owner that was not asked for.")
            val token = addressOfWord(topics[2]!!) ?: throw ProviderError.Fatal("The endpoint sent a Permit2 approval whose token is not an address.")
            val spender = addressOfWord(topics[3]!!) ?: throw ProviderError.Fatal("The endpoint sent an Approval whose spender is not an address.")
            val block = optionalQuantity(fields["blockNumber"])?.takeIf { it.bitLength() <= MAX_LONG_BITS }?.toLong()?.takeIf { it in req.fromBlock..req.toBlock }
                ?: throw ProviderError.Fatal("The endpoint sent an event outside the asked blocks.")
            ApprovalLog(token = token, owner = owner, spender = spender, blockNumber = block, permit2 = true)
        }
    }

    /** The address an indexed address topic holds (12 zero bytes, then 20 address bytes), or null when [word] is not one. */
    private fun addressOfWord(word: String): String? = if (word.startsWith(ADDRESS_WORD)) "0x" + word.removePrefix(ADDRESS_WORD) else null

    /** One log of a receipt in lower case, or null when it does not read as a log. */
    private fun log(element: JsonElement): EvmLog? {
        val fields = element as? JsonObject ?: return null
        if ((fields["removed"] as? JsonPrimitive)?.content == "true") return null
        val address = optionalText(fields["address"])?.lowercase()?.takeIf { ADDRESS.matches(it) } ?: return null
        val topics = (fields["topics"] as? JsonArray)?.map { topic -> optionalText(topic)?.lowercase()?.takeIf { HASH.matches(it) } ?: return null } ?: return null
        val data = optionalText(fields["data"])?.lowercase()?.takeIf { HEX_DATA.matches(it) } ?: return null
        return EvmLog(address, topics, data)
    }

    /** The text [element] holds, or null when it is missing or not a string. */
    private fun optionalText(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The hash of a block from eth_getBlockByNumber. A `null` answer (no block at that number yet) is not found; a block without a hash is malformed. */
    private fun blockHash(element: JsonElement): String {
        if (element is JsonNull) throw ProviderError.NotFound()
        val field = (element as? JsonObject)?.get("hash") ?: throw ProviderError.Fatal("The endpoint sent no block hash.")
        val hash = stringOf(field).lowercase()
        if (!HASH.matches(hash)) throw ProviderError.Fatal("The endpoint sent a value that is not a block hash.")
        return hash
    }

    /**
     * The time of a block from eth_getBlockByNumber, in seconds, asked of an endpoint whose head holds that block ([held]). A `null` answer then comes
     * from another node behind the same address, so it is malformed, as is a block without a time: the scheduler asks another endpoint, where a not
     * found answer would end the read.
     */
    private fun blockTime(element: JsonElement): Long {
        if (element is JsonNull) throw ProviderError.Fatal("The endpoint sent no block at a height it holds.")
        val field = (element as? JsonObject)?.get("timestamp") ?: throw ProviderError.Fatal("The endpoint sent no block time.")
        return count(field)
    }

    /** The quantity [element] holds, or null when it is missing or not a quantity. */
    private fun optionalQuantity(element: JsonElement?): BigInteger? = element?.let { runCatching { quantity(it) }.getOrNull() }

    /**
     * The transaction count of [address] from one endpoint. A pending count is refused when it is below the latest count that the same endpoint
     * reports: a send built on it would replace a transaction the owner already sent. The latest count is read first, so a block mined between the
     * two reads cannot make a healthy endpoint look impossible.
     */
    private fun nonce(address: String, pending: Boolean, call: (String, JsonArray) -> JsonElement): Long =
        if (pending) counts(address, call).pending else count(call("eth_getTransactionCount", strings(address, LATEST)))

    /** The latest and the pending transaction counts of [address] from one endpoint, checked as [nonce] checks them. */
    private fun counts(address: String, call: (String, JsonArray) -> JsonElement): NonceCounts {
        val latest = count(call("eth_getTransactionCount", strings(address, LATEST)))
        val next = count(call("eth_getTransactionCount", strings(address, PENDING)))
        if (next < latest) throw ProviderError.Fatal("The network gave an account count lower than its confirmed one. Try again or switch provider.")
        return NonceCounts(confirmed = latest, pending = next)
    }

    private fun count(element: JsonElement): Long {
        val value = quantity(element)
        if (value.bitLength() > MAX_LONG_BITS) throw ProviderError.Fatal("The endpoint reports a count that is too large.")
        return value.toLong()
    }

    /** The return data of a call: hex with a 0x prefix, `0x` for an empty answer. Any other value is a malformed answer. */
    private fun hexData(element: JsonElement): String {
        val text = stringOf(element)
        if (!HEX_DATA.matches(text)) throw ProviderError.Fatal("The endpoint sent a value that is not hex data.")
        return text
    }

    private fun hash(element: JsonElement): String {
        val hash = stringOf(element).lowercase()
        if (!HASH.matches(hash)) throw ProviderError.Unreadable("The endpoint sent a value that is not a transaction hash.")
        return hash
    }

    private fun quantity(element: JsonElement): BigInteger = parseQuantity(stringOf(element))

    private fun stringOf(element: JsonElement): String {
        val primitive = element as? JsonPrimitive
        if (primitive == null || !primitive.isString) throw ProviderError.Unreadable("The endpoint sent no result.")
        return primitive.content
    }

    private fun strings(vararg values: String): JsonArray = JsonArray(values.map { JsonPrimitive(it) })
}

private val QUANTITY = Regex("0x[0-9a-fA-F]+")

/** The integer of a JSON-RPC quantity: 0x followed by hexadecimal digits. Any other text is a malformed answer. */
internal fun parseQuantity(text: String): BigInteger {
    if (!QUANTITY.matches(text)) throw ProviderError.Fatal("The endpoint sent a value that is not a hexadecimal quantity.")
    return BigInteger(text.substring(2), 16)
}
