package app.lumio.tokens

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** A reply that does not decode: a word that is missing, an offset past the end, or text that is not UTF-8. */
internal class AbiException(message: String) : Exception(message)

/**
 * The ABI encoding that Lumio's token reads need, written out: 32-byte words, addresses, unsigned integers, and the dynamic bytes and text of a
 * reply. Hex text has a 0x prefix and lowercase or uppercase digits.
 */
internal object Abi {
    const val WORD = 32
    private val HEX = Regex("0x([0-9a-fA-F]{2})*")
    private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
    private val TWO_POW_256 = BigInteger.ONE.shiftLeft(256)

    /** The bytes of the hex [text]. Throws [AbiException] when [text] is not hex data. */
    fun bytes(text: String): ByteArray {
        if (!HEX.matches(text)) throw AbiException("The reply is not hex data.")
        return ByteArray((text.length - 2) / 2) { i -> text.substring(2 + 2 * i, 4 + 2 * i).toInt(16).toByte() }
    }

    /** [bytes] as hex text with a 0x prefix. */
    fun hex(bytes: ByteArray): String = "0x" + bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** [value] as one 32-byte word, big-endian. Throws IllegalArgumentException outside 0 until 2^256. */
    fun word(value: BigInteger): ByteArray {
        require(value.signum() >= 0 && value < TWO_POW_256) { "A word holds 0 to 2^256 - 1." }
        val raw = value.toByteArray()
        val out = ByteArray(WORD)
        val count = minOf(raw.size, WORD)
        System.arraycopy(raw, raw.size - count, out, WORD - count, count)
        return out
    }

    fun word(value: Int): ByteArray = word(BigInteger.valueOf(value.toLong()))

    /** The address [address] (0x and 40 hex digits) as a word, left-padded with zeros. Throws IllegalArgumentException for other text. */
    fun addressWord(address: String): ByteArray {
        require(ADDRESS.matches(address)) { "Not an EVM address." }
        return bytes("0x" + "00".repeat(12) + address.substring(2))
    }

    /** The unsigned integer in the word at [at]. */
    fun uint(bytes: ByteArray, at: Int = 0): BigInteger {
        if (at < 0 || at + WORD > bytes.size) throw AbiException("A word is missing from the reply.")
        return BigInteger(1, bytes.copyOfRange(at, at + WORD))
    }

    /** The word at [at] read as a byte offset or a length within [bytes]. Throws [AbiException] when it points past the end. */
    fun index(bytes: ByteArray, at: Int): Int {
        val value = uint(bytes, at)
        if (value > BigInteger.valueOf(bytes.size.toLong())) throw AbiException("An offset points past the reply.")
        return value.toInt()
    }

    /** The size of [size] bytes padded to whole words. */
    fun padded(size: Int): Int = (size + WORD - 1) / WORD * WORD

    /** UTF-8 text of [bytes], or null when they are not UTF-8. */
    fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }
}

/**
 * The ERC-20 reads Lumio makes, and the calls a send or a revoke signs. A read is a selector and, for a balance or an allowance, the addresses as
 * words.
 */
internal object Erc20 {
    const val BALANCE_OF = "0x70a08231"
    const val SYMBOL = "0x95d89b41"
    const val NAME = "0x06fdde03"
    const val DECIMALS = "0x313ce567"

    /** The selector of transfer(address,uint256), the first four bytes of its Keccak-256 hash. */
    const val TRANSFER = "0xa9059cbb"

    /** The selector of allowance(address,address): how much a spender may still take from an owner. */
    const val ALLOWANCE = "0xdd62ed3e"

    /** The selector of approve(address,uint256): the call that sets what a spender may take. */
    const val APPROVE = "0x095ea7b3"

    /** Topic 0 of the Approval(address,address,uint256) event: the full Keccak-256 hash of its signature. */
    const val APPROVAL_TOPIC = "0x8c5be1e5ebec7d5bd14f71427d1e84f3dd0314c0f7b2291e5b200ac8c7c3b925"

    /** The call data of balanceOf(owner). */
    fun balanceOf(owner: String): String = BALANCE_OF + Abi.hex(Abi.addressWord(owner)).removePrefix("0x")

    /**
     * The call data of transfer(to, amount): the selector, the recipient as one word, then [amount] in the token's base units as one word.
     * Throws IllegalArgumentException when [to] is not an address or [amount] does not fit in a word.
     */
    fun transfer(to: String, amount: BigInteger): String =
        TRANSFER + Abi.hex(Abi.addressWord(to)).removePrefix("0x") + Abi.hex(Abi.word(amount)).removePrefix("0x")

    /** The call data of allowance(owner, spender). Throws IllegalArgumentException when either is not an address. */
    fun allowance(owner: String, spender: String): String =
        ALLOWANCE + Abi.hex(Abi.addressWord(owner)).removePrefix("0x") + Abi.hex(Abi.addressWord(spender)).removePrefix("0x")

    /**
     * The call data of approve(spender, amount): the selector, the spender as one word, then [amount] in the token's base units as one word.
     * Throws IllegalArgumentException when [spender] is not an address or [amount] does not fit in a word.
     */
    fun approve(spender: String, amount: BigInteger): String =
        APPROVE + Abi.hex(Abi.addressWord(spender)).removePrefix("0x") + Abi.hex(Abi.word(amount)).removePrefix("0x")

    /**
     * The amount an allowance read answered. The answer is exactly one 32-byte word; anything else (empty, shorter, longer, not hex) throws
     * [AbiException], so a malformed answer never reads as an amount.
     */
    fun allowanceOf(reply: String): BigInteger {
        val bytes = Abi.bytes(reply)
        if (bytes.size != Abi.WORD) throw AbiException("An allowance answer is one word, not ${bytes.size} bytes.")
        return Abi.uint(bytes)
    }

    /**
     * The text a read returns. A name or symbol is a dynamic string. Some older tokens return a bytes32 with the text left-aligned and zero-padded,
     * and that is read too. Null when the reply is neither, or is empty.
     */
    fun text(reply: ByteArray): String? {
        val dynamic = dynamicText(reply)
        val text = if (dynamic != null) dynamic else if (reply.size == Abi.WORD) Abi.utf8(reply.takeWhile { it != 0.toByte() }.toByteArray()) else null
        return text?.takeIf { it.isNotEmpty() }
    }

    private fun dynamicText(reply: ByteArray): String? {
        if (reply.size < 2 * Abi.WORD) return null
        return try {
            val offset = Abi.index(reply, 0)
            val length = Abi.index(reply, offset)
            val start = offset + Abi.WORD
            if (start + length > reply.size) null else Abi.utf8(reply.copyOfRange(start, start + length))
        } catch (e: AbiException) {
            null
        }
    }
}

/**
 * Uniswap Permit2 (github.com/Uniswap/permit2, `src/interfaces/IAllowanceTransfer.sol`), which holds allowances of its own on top of the ERC-20
 * allowance an owner gives it (#3341): what each spender may move of each token of each owner through it, and until when. Its address is the same on
 * every chain it is deployed to; the bundled spender list names it there, and its code is checked each night (`tools/spender-names`). The selectors,
 * topics, the reply of [allowance] and the gas of [approve] were checked on its Ethereum deployment on 2026-12-11.
 */
object Permit2 {
    /** Its address, in EIP-55 form. */
    const val ADDRESS = "0x000000000022D473030F116dDEE9F6B43aC78BA3"

    /** The selector of allowance(address owner, address token, address spender), which returns (uint160 amount, uint48 expiration, uint48 nonce). */
    const val ALLOWANCE = "0x927da105"

    /** The selector of approve(address token, address spender, uint160 amount, uint48 expiration). */
    const val APPROVE = "0x87517c45"

    /** Topic 0 of Approval(address indexed owner, address indexed token, address indexed spender, uint160 amount, uint48 expiration). */
    const val APPROVAL_TOPIC = "0xda9fa7c1b00402c17d0161b249b1ab8bbec047c5a52207b9c112deffd817036b"

    /** Topic 0 of Permit(address indexed owner, address indexed token, address indexed spender, uint160 amount, uint48 expiration, uint48 nonce). */
    const val PERMIT_TOPIC = "0xc6a377bfc4eb120024a8ac08eef205be16b817020812c73223e81d1bdb9708ec"

    private val MAX_AMOUNT = BigInteger.ONE.shiftLeft(160)
    private val MAX_EXPIRATION = BigInteger.ONE.shiftLeft(48)

    /** What [Permit2] lets a spender move: up to [amount] of the token, while the block time is at or before [expiration] (seconds). */
    data class Allowance(val amount: BigInteger, val expiration: Long)

    /** The call data of allowance(owner, token, spender). Throws IllegalArgumentException when one is not an address. */
    fun allowance(owner: String, token: String, spender: String): String =
        ALLOWANCE + listOf(owner, token, spender).joinToString("") { Abi.hex(Abi.addressWord(it)).removePrefix("0x") }

    /**
     * The amount and expiration of an allowance read. The answer is exactly three words, the amount below 2^160 and the expiration and nonce below
     * 2^48; anything else throws [AbiException], so a malformed answer never reads as an allowance.
     */
    fun allowanceOf(reply: String): Allowance {
        val bytes = Abi.bytes(reply)
        if (bytes.size != 3 * Abi.WORD) throw AbiException("A Permit2 allowance answer is three words, not ${bytes.size} bytes.")
        val amount = Abi.uint(bytes, 0)
        val expiration = Abi.uint(bytes, Abi.WORD)
        val nonce = Abi.uint(bytes, 2 * Abi.WORD)
        if (amount >= MAX_AMOUNT || expiration >= MAX_EXPIRATION || nonce >= MAX_EXPIRATION) throw AbiException("A Permit2 allowance answer is out of range.")
        return Allowance(amount, expiration.toLong())
    }

    /**
     * The call data of approve(token, spender, 0, 0): the revoke of what [spender] may move of [token] through Permit2. Permit2 stores the amount 0,
     * and an expiration of 0 stands for the block time of the revoke. Throws IllegalArgumentException when [token] or [spender] is not an address.
     */
    fun revoke(token: String, spender: String): String =
        APPROVE + Abi.hex(Abi.addressWord(token)).removePrefix("0x") + Abi.hex(Abi.addressWord(spender)).removePrefix("0x") +
            Abi.hex(Abi.word(0)).removePrefix("0x") + Abi.hex(Abi.word(0)).removePrefix("0x")
}

/**
 * Multicall3 (https://www.multicall3.com), the contract that runs many calls in one call. Its address is the same on every chain it is deployed to.
 * A chain without it answers a call to that address with no data, so the caller reads each token on its own then.
 */
internal object Multicall3 {
    const val ADDRESS = "0xcA11bde05977b3631167028862bE2a173976CA11"
    const val AGGREGATE3 = "0x82ad56cb"
    const val GET_ETH_BALANCE = "0x4d2301cc"

    /** One call of the batch: [target] runs [data], and [allowFailure] lets the batch go on when that call reverts. */
    class Call(val target: String, val allowFailure: Boolean, val data: String)

    /** One answer of the batch: whether its call succeeded, and the bytes it returned. */
    class Result(val success: Boolean, val data: ByteArray)

    /** The call data of getEthBalance(address): the native balance of [address] in wei. Multicall3 answers it on its own address. */
    fun getEthBalance(address: String): String = GET_ETH_BALANCE + Abi.hex(Abi.addressWord(address)).removePrefix("0x")

    /**
     * The call data of aggregate3((address target, bool allowFailure, bytes callData)[]). The one argument is a dynamic array of dynamic tuples, so it
     * is encoded as an offset, a length, an offset for each tuple, and then the tuples.
     */
    fun aggregate3(calls: List<Call>): String {
        val tuples = calls.map { encodeTuple(it) }
        val out = ByteArrayOutputStream()
        out.write(Abi.word(Abi.WORD))
        out.write(Abi.word(calls.size))
        var offset = calls.size * Abi.WORD
        for (tuple in tuples) {
            out.write(Abi.word(offset))
            offset += tuple.size
        }
        tuples.forEach { out.write(it) }
        return AGGREGATE3 + Abi.hex(out.toByteArray()).removePrefix("0x")
    }

    private fun encodeTuple(call: Call): ByteArray {
        val data = Abi.bytes(call.data)
        val out = ByteArrayOutputStream()
        out.write(Abi.addressWord(call.target))
        out.write(Abi.word(if (call.allowFailure) 1 else 0))
        // The bytes follow the tuple's three head words, so the offset is 3 words.
        out.write(Abi.word(3 * Abi.WORD))
        out.write(Abi.word(data.size))
        out.write(data)
        out.write(ByteArray(Abi.padded(data.size) - data.size))
        return out.toByteArray()
    }

    /**
     * The answers of an aggregate3 reply for [expected] calls, in order. Throws [AbiException] when the reply does not hold that many answers or
     * an answer points outside the reply.
     */
    fun decodeAggregate3(text: String, expected: Int): List<Result> {
        val reply = Abi.bytes(text)
        val base = Abi.index(reply, 0)
        val count = Abi.index(reply, base)
        if (count != expected) throw AbiException("The batch answered $count calls, not $expected.")
        val items = base + Abi.WORD
        return (0 until count).map { i ->
            val at = items + Abi.index(reply, items + i * Abi.WORD)
            val success = Abi.uint(reply, at).signum() != 0
            val dataAt = at + Abi.index(reply, at + Abi.WORD)
            val length = Abi.index(reply, dataAt)
            val start = dataAt + Abi.WORD
            if (start + length > reply.size) throw AbiException("An answer points past the reply.")
            Result(success, reply.copyOfRange(start, start + length))
        }
    }
}
