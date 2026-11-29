package app.lensly.core.registry

import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.abi.hexBytesOrNull
import app.airvault.core.islands.Islands
import java.math.BigInteger

/** The [StepValue.id] of an array or tuple, which is not a ledger value. */
private const val NOT_A_VALUE = -1

/**
 * The values a call decodes into, and which of them its steps read (FS-660). Each word or bytes value is a ledger value, numbered in decode
 * order. A step that reads it through [StepValue] marks it read, and a value that no step reads is exempt only with a stated reason. An array
 * or tuple is not a value of its own: a step reads it through [StepValue.items], and the values in it count as they are read. [verdict]
 * asks the island whether the steps of the call may be shown.
 *
 * One ledger belongs to one approved call and is shared by the calls inside it, as the shared held map of [StepCall] is.
 */
internal class StepLedger {
    private val leaves = ArrayList<StepValue>()

    /** [params] as step values, each word or bytes value below them registered as a ledger value. */
    fun register(params: List<DecodedParam>): List<StepValue> = params.map { wrap(it.value) }

    private fun wrap(value: AbiValue): StepValue = if (value is AbiValue.Items) {
        StepValue(value, value.items.map { wrap(it) }, id = NOT_A_VALUE)
    } else {
        StepValue(value, emptyList(), id = leaves.size).also { leaves += it }
    }

    /**
     * [describe], with the values it registers rolled back when it returns null. A step that cannot be read shows its own line, and its
     * values are then not counted, so the rest of the call is still checked.
     */
    fun <T : Any> nested(describe: () -> T?): T? {
        val mark = leaves.size
        return describe() ?: run {
            leaves.subList(mark, leaves.size).clear()
            null
        }
    }

    /**
     * The island's answer for the steps of a call: 0 when they may be shown. [described] says whether a describer produced them, and
     * [lineCount] and [warningCount] are the numbers of their lines and warnings. See islands/src/steps.rs for the rule.
     */
    fun verdict(described: Boolean, lineCount: Int, warningCount: Int): Int = Islands.stepsCheck(
        decoded = leaves.map { it.id }.toIntArray(),
        consumed = leaves.filter { it.isRead }.map { it.id }.toIntArray(),
        exempt = leaves.filter { it.exemption != null }.map { it.id }.toIntArray(),
        lineCount = lineCount,
        warningCount = warningCount,
        described = described,
    )

}

/**
 * One decoded value that a step reads, from a [StepLedger]. A word or bytes value is read through [word], [address], [bool], [hex] or
 * [bytes], and each marks it read. An array or tuple is read through [items], which marks nothing: each value in it is read on its own.
 */
internal class StepValue(
    private val value: AbiValue,
    private val items: List<StepValue>,
    /** The ledger id of a word or bytes value, its position in decode order, or -1 for an array or tuple. */
    val id: Int,
) {
    /** Whether a step has read this value. */
    var isRead: Boolean = false
        private set

    /** Why this value is left unshown with no read, or null when it is not exempt. */
    var exemption: String? = null
        private set

    fun word(): BigInteger = BigInteger(hex(), 16)

    /** A word read as an address, in lowercase 0x form. */
    fun address(): String = "0x" + hex().takeLast(ADDRESS_HEX)

    /** A word as its 64 hex digits. */
    fun hex(): String = (value as AbiValue.Word).hex.also { isRead = true }

    fun bool(): Boolean = word() == BigInteger.ONE

    /** The bytes of a bytes value. */
    fun bytes(): ByteArray = checkNotNull(hexBytesOrNull((value as AbiValue.Dynamic).hex)) { "not bytes" }.also { isRead = true }

    /** The fields of a tuple, or the items of an array. Reading them marks nothing: each value they hold is read on its own. */
    fun items(): List<StepValue> {
        check(value is AbiValue.Items) { "not a list" }
        return items
    }

    /**
     * Leaves this value unshown, with [reason] the step states for not reading it (for example, a field the router checks but does not
     * show). An array or tuple exempts every value in it.
     */
    fun exempt(reason: String) {
        require(reason.isNotBlank()) { "an exemption states its reason" }
        if (id == NOT_A_VALUE) items.forEach { it.exempt(reason) } else exemption = reason
    }

    private companion object {
        const val ADDRESS_HEX = 40
    }
}
