package app.airvault.abi

import app.airvault.core.model.isSingleLinePrintable
import app.lensly.core.parse.DecodeBudget
import app.lensly.core.parse.ParserLimits
import app.lensly.core.wallet.toHex
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import org.web3j.abi.FunctionEncoder
import org.web3j.abi.datatypes.Address
import org.web3j.abi.datatypes.Bool
import org.web3j.abi.datatypes.Bytes
import org.web3j.abi.datatypes.DynamicArray
import org.web3j.abi.datatypes.DynamicStruct
import org.web3j.abi.datatypes.Int as Web3jInt
import org.web3j.abi.datatypes.StaticArray
import org.web3j.abi.datatypes.StaticStruct
import org.web3j.abi.datatypes.Type
import org.web3j.abi.datatypes.Uint
import org.web3j.abi.datatypes.Utf8String
import org.web3j.utils.Numeric

/** One decoded argument of a whitelisted call: the param it belongs to and its value, shaped the way the param's type is. */
data class DecodedParam(val param: WhitelistParam, val value: AbiValue)

/**
 * The value of one argument. Hex has no 0x prefix and is lowercase. An address, bool, uintN, intN or bytesN is a [Word], a bytes or
 * string is a [Dynamic], and an array or a tuple is [Items], in order.
 */
sealed interface AbiValue {
    /** One static value, as its 32-byte word. */
    data class Word(val hex: String) : AbiValue

    /** The bytes of a bytes or string value. */
    data class Dynamic(val hex: String) : AbiValue

    /** The items of an array, or the fields of a tuple, in order. */
    data class Items(val items: List<AbiValue>) : AbiValue
}

/** The decoded params of a whitelisted call, or the reason its calldata is refused. */
sealed interface CallDecode {
    data class Ok(val params: List<DecodedParam>) : CallDecode

    data class Refused(val reason: String) : CallDecode
}

/**
 * Decodes the calldata of a whitelisted call from the types its entry declares, and encodes decoded values back into calldata. The
 * layout is the Solidity ABI's: a static type sits in place, and a dynamic one sits behind an offset that counts from the start of the
 * sequence it belongs to. Every offset, length and count is checked against the calldata before anything is read, every word is
 * checked against its type, and the number of values is bounded. web3j's `FunctionEncoder` then encodes the values again, and a call is
 * refused unless that encoding is the calldata exactly. So no byte is signed without being shown, and no value is shown that is not
 * signed.
 */
object AbiDecoder {
    private const val SELECTOR_BYTES = 4
    private const val WORD_BYTES = 32
    private const val STRING = "string"

    const val LENGTH_REFUSAL = "The calldata does not match the approved signature"
    const val SHORT_REFUSAL = "The calldata is shorter than its arguments"
    const val OFFSET_REFUSAL = "An argument's offset points outside the calldata"
    const val LENGTH_RUN_REFUSAL = "An argument's length runs past the calldata"
    const val RANGE_REFUSAL = "An argument is out of range for its type"
    const val BOOL_REFUSAL = "A bool argument is not 0 or 1"
    const val PADDING_REFUSAL = "An argument has padding that is not zero"
    const val TEXT_REFUSAL = "A string argument holds characters Lensly cannot show"
    const val CANONICAL_REFUSAL = "The calldata is not the canonical encoding of the approved signature"

    /** The params decoded from [calldata], which is the four-byte selector followed by the arguments. */
    fun decode(calldata: ByteArray, params: List<WhitelistParam>): CallDecode {
        if (calldata.size < SELECTOR_BYTES) return CallDecode.Refused(LENGTH_REFUSAL)
        val types = params.map { checkNotNull(AbiTypes.parse(it.type)) { "param type ${it.type} is not canonical" } }
        val arguments = calldata.copyOfRange(SELECTOR_BYTES, calldata.size)
        // Arguments of static types have one exact length. Dynamic ones are measured by their offsets and lengths instead.
        if (types.none { it.dynamic } && arguments.size.toLong() != types.sumOf { it.headBytes }) {
            return CallDecode.Refused(LENGTH_REFUSAL)
        }
        return try {
            val values = Reader(arguments).sequence(types, base = 0)
            if (encodeSequence(types, values)?.contentEquals(arguments) != true) {
                CallDecode.Refused(CANONICAL_REFUSAL)
            } else {
                CallDecode.Ok(params.zip(values) { param, value -> DecodedParam(param, value) })
            }
        } catch (refusal: Refusal) {
            CallDecode.Refused(refusal.reason)
        }
    }

    /** The arguments that [decoded] encodes to, in canonical form, or null when a value does not fit the type of its param. */
    fun encode(decoded: List<DecodedParam>): ByteArray? {
        val types = decoded.map { AbiTypes.parse(it.param.type) ?: return null }
        return encodeSequence(types, decoded.map { it.value })
    }

    /** Raised while a value is read. It never leaves [decode], which turns it into a refusal. */
    private class Refusal(val reason: String) : RuntimeException(reason, null, false, false)

    /** Reads the values of one calldata. Every position is a byte offset into the arguments. */
    private class Reader(private val args: ByteArray) {
        private val budget = DecodeBudget("ABI", ParserLimits.MAX_ABI_VALUES)

        /** The values of [types], laid out as a head and then a tail, from [base]. Offsets in the head count from [base]. */
        fun sequence(types: List<AbiType>, base: Long): List<AbiValue> {
            var head = base
            return types.map { type ->
                if (type.dynamic) {
                    val offset = wordAt(head)
                    head += WORD_BYTES
                    if (offset.bitLength() > MAX_OFFSET_BITS || base + offset.toLong() + WORD_BYTES > args.size) {
                        throw Refusal(OFFSET_REFUSAL)
                    }
                    value(type, base + offset.toLong())
                } else {
                    val at = head
                    head += type.headBytes
                    value(type, at)
                }
            }
        }

        private fun value(type: AbiType, at: Long): AbiValue {
            budget.charge()?.let { throw Refusal(it) }
            return when (type) {
                is AtomicType -> {
                    val word = slice(at, WORD_BYTES)
                    wordRefusal(type.canonical, word)?.let { throw Refusal(it) }
                    AbiValue.Word(word.toHex())
                }
                is DynamicBytes -> dynamicValue(type, at)
                is ArrayType -> {
                    val length = type.length
                    if (length != null) {
                        AbiValue.Items(sequence(List(length) { type.element }, at))
                    } else {
                        // Every item takes at least one word, so a count larger than the words that follow cannot be read.
                        val count = wordAt(at)
                        val wordsLeft = (args.size - at - WORD_BYTES) / WORD_BYTES
                        if (count > BigInteger.valueOf(wordsLeft)) throw Refusal(LENGTH_RUN_REFUSAL)
                        AbiValue.Items(sequence(List(count.toInt()) { type.element }, at + WORD_BYTES))
                    }
                }
                is TupleType -> AbiValue.Items(sequence(type.components, at))
            }
        }

        private fun dynamicValue(type: DynamicBytes, at: Long): AbiValue {
            val length = wordAt(at)
            if (length > BigInteger.valueOf(args.size.toLong())) throw Refusal(LENGTH_RUN_REFUSAL)
            val size = length.toInt()
            val start = at + WORD_BYTES
            val padded = (size + WORD_BYTES - 1) / WORD_BYTES * WORD_BYTES
            if (start + padded > args.size) throw Refusal(LENGTH_RUN_REFUSAL)
            for (i in size until padded) {
                if (args[(start + i).toInt()] != 0.toByte()) throw Refusal(PADDING_REFUSAL)
            }
            val data = args.copyOfRange(start.toInt(), start.toInt() + size)
            if (type.canonical == STRING && utf8TextOf(data) == null) throw Refusal(TEXT_REFUSAL)
            return AbiValue.Dynamic(data.toHex())
        }

        private fun wordAt(at: Long): BigInteger = BigInteger(1, slice(at, WORD_BYTES))

        private fun slice(at: Long, size: Int): ByteArray {
            if (at < 0 || at + size > args.size) throw Refusal(SHORT_REFUSAL)
            return args.copyOfRange(at.toInt(), at.toInt() + size)
        }
    }

    /** The reason [word] is not a valid value of the atomic [type], or null when it is. */
    private fun wordRefusal(type: String, word: ByteArray): String? = when {
        type == "address" -> if (word.copyOfRange(0, WORD_BYTES - ADDRESS_BYTES).any { it != 0.toByte() }) PADDING_REFUSAL else null
        type == "bool" -> if (BigInteger(1, word).let { it == BigInteger.ZERO || it == BigInteger.ONE }) null else BOOL_REFUSAL
        type.startsWith("uint") -> if (BigInteger(1, word).bitLength() <= widthOf(type)) null else RANGE_REFUSAL
        type.startsWith("int") -> {
            val limit = BigInteger.ONE.shiftLeft(widthOf(type) - 1)
            val value = BigInteger(word)
            if (value >= limit.negate() && value < limit) null else RANGE_REFUSAL
        }
        else -> if (word.copyOfRange(widthOf(type), WORD_BYTES).any { it != 0.toByte() }) PADDING_REFUSAL else null
    }

    /**
     * The canonical encoding of [values] under [types], written by web3j's `FunctionEncoder`, or null when a value does not fit its type.
     * [AbiTypes] accepts only the shapes web3j lays out as the Solidity ABI spec does.
     */
    private fun encodeSequence(types: List<AbiType>, values: List<AbiValue>): ByteArray? {
        if (types.size != values.size) return null
        val arguments = types.zip(values) { type, value -> web3jValue(type, value) ?: return null }
        return Numeric.hexStringToByteArray(FunctionEncoder.encodeConstructor(arguments))
    }

    /** [value] as web3j's value of [type], or null when it does not fit [type]. A word is checked as [decode] checks it. */
    private fun web3jValue(type: AbiType, value: AbiValue): Type<*>? = when (type) {
        is AtomicType -> (value as? AbiValue.Word)?.let { hexBytesOrNull(it.hex) }?.takeIf {
            it.size == WORD_BYTES && wordRefusal(type.canonical, it) == null
        }?.let { wordValue(type.canonical, it) }
        is DynamicBytes -> (value as? AbiValue.Dynamic)?.let { hexBytesOrNull(it.hex) }?.let { data ->
            if (type.canonical == STRING) utf8TextOf(data)?.let(::Utf8String) else org.web3j.abi.datatypes.DynamicBytes(data)
        }
        is ArrayType -> (value as? AbiValue.Items)?.items?.let { items ->
            val elements = items.map { web3jValue(type.element, it) ?: return null }
            when (type.length) {
                null -> DynamicArray(Type::class.java, elements)
                elements.size -> FixedArray(elements)
                else -> null
            }
        }
        is TupleType -> (value as? AbiValue.Items)?.items?.takeIf { it.size == type.components.size }?.let { items ->
            val fields = type.components.zip(items) { component, item -> web3jValue(component, item) ?: return null }
            if (type.dynamic) DynamicStruct(fields) else StaticStruct(fields)
        }
    }

    /** The valid [word] of the atomic [type] as web3j's value of that type. */
    private fun wordValue(type: String, word: ByteArray): Type<*> = when {
        type == "address" -> Address(BigInteger(1, word))
        type == "bool" -> Bool(word[WORD_BYTES - 1] == 1.toByte())
        type.startsWith("uint") -> UintN(widthOf(type), BigInteger(1, word))
        type.startsWith("int") -> IntN(widthOf(type), BigInteger(word))
        else -> BytesN(widthOf(type), word.copyOf(widthOf(type)))
    }

    // web3j's generated Uint8..Uint256, Int8..Int256, Bytes1..Bytes32 and StaticArray1..StaticArray32 are each one such constructor
    // call. These name them directly, so no web3j class is looked up by name, which R8 could strip from a release build.
    private class UintN(bits: Int, value: BigInteger) : Uint(bits, value)

    private class IntN(bits: Int, value: BigInteger) : Web3jInt(bits, value)

    private class BytesN(size: Int, value: ByteArray) : Bytes(size, value)

    private class FixedArray(items: List<Type<*>>) : StaticArray<Type<*>>(Type::class.java, items.size, items)

    /** The width of an integer type, or the size of a bytesN type, which is the number after its name. */
    private fun widthOf(type: String): Int = type.takeLastWhile { it in '0'..'9' }.toInt()

    private const val ADDRESS_BYTES = 20
    private const val MAX_OFFSET_BITS = 62
}

/**
 * The text of [bytes] when they are valid UTF-8 whose every code point is printable on one line (see [isSingleLinePrintable]), so no spoofing
 * mark can hide in a string the owner reads. An empty string is text. Null when the bytes are not text Lensly shows.
 */
fun utf8TextOf(bytes: ByteArray): String? = try {
    StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
        .takeIf(::isSingleLinePrintable)
} catch (e: CharacterCodingException) {
    null
}

/** The bytes [hex] spells, or null when it is not hex with a whole number of digits per byte. Either case is accepted. */
fun hexBytesOrNull(hex: String): ByteArray? {
    if (hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
