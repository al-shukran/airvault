package app.lumio.btc

import app.lumio.data.config.ProviderConfig
import app.lumio.data.provider.Http
import app.lumio.data.provider.fetchText
import app.lumio.data.provider.noRedirects
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** The provider-settings id that keeps the owner's Ordinals indexer. The router never reads it, because it is not a provider. */
const val ORD_INDEXER_ID = "ord-indexer"

/** How long the lookups of one send may take. An output not answered by then is unchecked, so a send never waits on the indexer longer. */
const val INDEXER_BUDGET_MS = 5_000L

/** A transaction id: 64 hex digits. An output whose id is not one is never asked about, and is unchecked. */
private val TXID = Regex("[0-9a-fA-F]{64}")

/**
 * What Lumio knows about the inscriptions and runes of one confirmed output. [UNCHECKED] is never handled as [PLAIN] (issue #1898).
 */
enum class OrdState {
    /** The indexer gave a well-formed answer that says the output is indexed and names no inscription and no rune on it. */
    PLAIN,

    /** The indexer's answer names an inscription or a rune on the output. */
    MARKED,

    /** The lookup failed, timed out, was not asked, or its answer could not be read. */
    UNCHECKED,
}

/**
 * The owner's Ordinals indexer: an `ord` server that the owner set in Lumio's Bitcoin settings. Lumio asks it about each confirmed output of the
 * account, not only the outputs a send spends, because the marks steer which coins a send picks. Each is asked with
 * `GET <base>/output/<txid>:<vout>`, and each output gets one [OrdState]: marked when the answer names an inscription or a rune (spec 5.5), plain
 * only when a well-formed answer says the output is indexed and names neither, and unchecked when the lookup fails, times out, does not parse or
 * does not say the output is indexed. Nothing is asked without a server, so the owner's outputs reach no server by default.
 *
 * Trust: a plain answer is trusted as it stands, so an indexer that answers wrongly, saying an inscribed or rune output holds neither, makes that
 * output a plain coin. A failed lookup gives no answer and leaves its output unchecked, never plain. Nothing checks the indexer's answers against a
 * second source; the owner's choice of indexer is the trust (issue #1898).
 */
class OrdIndexer(http: Http, private val base: HttpUrl, private val budgetMs: Long = INDEXER_BUDGET_MS) {
    // No redirect is followed: an answer that moves the lookup to another host would send the owner's outputs there.
    private val client: OkHttpClient = http.noRedirects()

    /**
     * The state of each output in [outputs], each a transaction id and an output index. The lookups run in parallel, and the batch stops after
     * [budgetMs]: an output not answered by then is unchecked, and so is an output whose id is not a transaction id. A failed lookup never throws.
     */
    suspend fun states(outputs: List<Pair<String, Int>>): Map<Pair<String, Int>, OrdState> {
        val answered = ConcurrentHashMap<Pair<String, Int>, OrdState>()
        withTimeoutOrNull(budgetMs) {
            for (output in outputs) {
                if (TXID.matches(output.first)) launch { answered[output] = stateOf(output) }
            }
        }
        return outputs.associateWith { answered[it] ?: OrdState.UNCHECKED }
    }

    private suspend fun stateOf(output: Pair<String, Int>): OrdState = try {
        answerState(fetchText(client, request(output), banMs = null))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        OrdState.UNCHECKED
    }

    private fun request(output: Pair<String, Int>): Request = Request.Builder()
        .url(base.newBuilder().addPathSegment("output").addPathSegment("${output.first}:${output.second}").build())
        .header("Accept", "application/json")
        .build()
}

/** The deepest nesting of arrays and objects an `ord` answer may have. A real answer is a few levels deep; a deeper one is never parsed. */
private const val MAX_ANSWER_DEPTH = 32

/**
 * The state an `ord` answer gives its output. Marked: a non-empty `inscriptions` array, or a non-empty `runes` map or array; each field is judged
 * on its own, so a field of another shape does not hide a mark in the other. Plain: an empty `inscriptions` array and an empty `runes` map or
 * array, both present, in an answer that says `"indexed":true`. Unchecked: anything else, such as `"indexed":false` or no `indexed` field (the
 * indexer may not have read the output yet, so its empty fields say nothing), a missing, null or odd-shaped field, text that is not a JSON object,
 * or an answer nested deeper than [MAX_ANSWER_DEPTH], which is refused before parsing since a parser that deep can overflow the stack.
 */
internal fun answerState(text: String): OrdState {
    if (nestedTooDeep(text)) return OrdState.UNCHECKED
    val root = try {
        Json.parseToJsonElement(text)
    } catch (e: SerializationException) {
        return OrdState.UNCHECKED
    } catch (e: IllegalArgumentException) {
        return OrdState.UNCHECKED
    }
    val answer = root as? JsonObject ?: return OrdState.UNCHECKED
    val inscriptions = answer["inscriptions"] as? JsonArray
    val runes = (answer["runes"] as? JsonObject)?.values ?: (answer["runes"] as? JsonArray)
    return when {
        inscriptions?.isNotEmpty() == true || runes?.isNotEmpty() == true -> OrdState.MARKED
        inscriptions != null && runes != null && answer["indexed"] == JsonPrimitive(true) -> OrdState.PLAIN
        else -> OrdState.UNCHECKED
    }
}

/** True when [text] nests arrays or objects deeper than [MAX_ANSWER_DEPTH]. A bracket inside a string does not count. */
private fun nestedTooDeep(text: String): Boolean {
    var depth = 0
    var inString = false
    var escaped = false
    for (c in text) {
        when {
            inString -> when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
            c == '"' -> inString = true
            c == '[' || c == '{' -> if (++depth > MAX_ANSWER_DEPTH) return true
            c == ']' || c == '}' -> depth--
        }
    }
    return false
}

/**
 * The indexer that [configs] keep, on [http], or null when the owner set none or its address is not https: a send then asks no server about its
 * outputs.
 */
fun indexerOf(configs: Map<String, ProviderConfig>, http: Http): OrdIndexer? =
    indexerUrlOf(configs)?.toHttpUrlOrNull()?.takeIf { it.scheme == "https" }?.let { OrdIndexer(http, it) }

/** The indexer's base URL that [configs] keep, or null when the owner set none. */
fun indexerUrlOf(configs: Map<String, ProviderConfig>): String? = configs[ORD_INDEXER_ID]?.baseUrl

/** [configs] with the indexer set to [url], or with no indexer when [url] is null. Every other setting is kept. */
fun withIndexerUrl(configs: Map<String, ProviderConfig>, url: String?): Map<String, ProviderConfig> =
    if (url == null) configs - ORD_INDEXER_ID else configs + (ORD_INDEXER_ID to ProviderConfig(baseUrl = url))
