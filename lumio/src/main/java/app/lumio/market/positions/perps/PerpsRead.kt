package app.lumio.market.positions.perps

import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionRead
import java.io.IOException
import java.math.BigDecimal
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** The longest answer read. A longer one fails the read, so it is never cut short and used. */
private const val MAX_BYTES = 4L * 1024 * 1024

/** A plain decimal number as these APIs write it, with a bound on its length. */
private val DECIMAL = Regex("-?[0-9]{1,40}(\\.[0-9]{1,40})?")

/** The status and the text of one answer. */
internal class Answer(val status: Int, val text: String)

/** Sends [request] off the main thread. */
internal suspend fun OkHttpClient.answer(request: Request): Answer = runInterruptible(Dispatchers.IO) {
    newCall(request).execute().use { response ->
        val source = response.body.source()
        if (source.request(MAX_BYTES + 1)) throw IOException("The answer is too large.")
        Answer(response.code, source.readUtf8())
    }
}

/** The body of a successful answer to [request]. */
internal suspend fun OkHttpClient.body(request: Request): String = answer(request).also { check(it.status == 200) { "HTTP ${it.status}" } }.text

/**
 * One whole read of an app. Anything that goes wrong in [read] (a request that fails, an answer that is not as expected) is
 * [PositionRead.Failed], so a part of the positions is never given as all of them.
 */
internal suspend fun wholeRead(nowMs: () -> Long, read: suspend () -> List<Position>): PositionRead {
    val atMs = nowMs()
    return try {
        PositionRead.Read(read(), atMs)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        PositionRead.Failed
    }
}

internal fun json(text: String): JsonElement = Json.parseToJsonElement(text)

internal fun JsonElement?.obj(): JsonObject = requireNotNull(this as? JsonObject) { "Not an object." }

internal fun JsonElement?.array(): JsonArray = requireNotNull(this as? JsonArray) { "Not an array." }

internal fun JsonElement?.string(): String {
    val value = this as? JsonPrimitive
    require(value != null && value.isString) { "Not a string." }
    return value.content
}

/** A whole number written as a JSON number. */
internal fun JsonElement?.int(): Int {
    val value = this as? JsonPrimitive
    require(value != null && !value.isString) { "Not a number." }
    return value.content.toInt()
}

/** A decimal number written as a string. */
internal fun JsonElement?.decimal(): BigDecimal {
    val text = string()
    require(DECIMAL.matches(text)) { "Not a decimal number." }
    return BigDecimal(text)
}

internal fun BigDecimal.usd(): Double = toDouble().also { require(it.isFinite()) { "Out of range." } }

/** Refuses a field that is not in [known]: it may change what the other fields mean. */
internal fun JsonObject.only(known: Set<String>): JsonObject = also { require(known.containsAll(keys)) { "Unknown field." } }
