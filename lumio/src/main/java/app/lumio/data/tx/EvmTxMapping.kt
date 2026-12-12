package app.lumio.data.tx

import app.lensly.app.plainNameOf
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.EvmLog
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.explorer.ExplorerTx
import app.lumio.tokens.CustomTokenLookup
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** The longest input text that is shown as a memo. A longer one is left out, since it is data and not a message. */
private const val MAX_MEMO_CHARS = 1_000

/**
 * The longest input that a row keeps: `0x` and the hex of the 4 bytes of each memo character at most. An input past it gives no memo, so it is cut here
 * before it is stored. A longer input would make the row larger than a cursor window, which then cannot be read back (#3726).
 */
internal const val MAX_INPUT_CHARS = 2 + 2 * 4 * MAX_MEMO_CHARS

/**
 * The rows of one EVM account's history as [LumioTx]. [account] is the address that the request named, [net] its network, and [native] the network's
 * native coin, as the registry names it. The direction follows the account: a row that the account sent is OUT, one that it received is IN, and one that
 * it sent to itself is SELF. The fee is the gas of a transaction the account sent. It is set on the normal transaction only, so a token transfer of that
 * transaction does not count the fee a second time. Rows must already name the account, as [involving][app.lumio.data.provider.explorer.involving] checks.
 *
 * [inclusionOf] gives what the network's RPC endpoint showed of a row (#3071): its transaction in the row's block, and for a token transfer the transfer
 * among the receipt's logs. Only then is the row confirmed (or failed, as the receipt says), with the endpoint's depth as its confirmations. A row with
 * none is pending, with no block and no confirmations, as the explorer alone does not show that it is in the chain (#3062).
 */
fun List<ExplorerTx>.toLumioTxs(account: String, net: NetworkId, native: TxAsset, observedAtMs: Long, inclusionOf: (ExplorerTx) -> Inclusion?): List<LumioTx> {
    val me = account.lowercase()
    return map { row ->
        val direction = when {
            row.from == me && row.to == me -> TxDirection.SELF
            row.from == me -> TxDirection.OUT
            else -> TxDirection.IN
        }
        val inclusion = inclusionOf(row)
        val checked = inclusion != null
        val confirmations = inclusion?.confirmations ?: 0L
        val blockNumber = row.blockNumber.takeIf { checked }
        when (row) {
            is ExplorerTx.Normal -> LumioTx(
                id = txIdOf(net, row.hash),
                network = net,
                account = account,
                hash = row.hash,
                timestampMs = millisOf(row.timestampSec, observedAtMs),
                asset = native,
                amount = row.valueWei,
                direction = direction,
                fee = if (row.from == me) row.gasUsed * row.gasPrice else null,
                counterparty = counterpartyOf(direction, row.from, row.to ?: row.createdContract),
                status = when {
                    inclusion == null -> TxStatus.PENDING
                    inclusion.failed -> TxStatus.FAILED
                    else -> TxStatus.CONFIRMED
                },
                confirmations = confirmations,
                blockNumber = blockNumber,
                inputData = row.input.takeIf { it != EMPTY_INPUT }?.take(MAX_INPUT_CHARS),
                memo = memoOf(row.input),
            )
            is ExplorerTx.Token -> LumioTx(
                id = txIdOf(net, row.hash, row),
                network = net,
                account = account,
                hash = row.hash,
                timestampMs = millisOf(row.timestampSec, observedAtMs),
                asset = tokenAssetOf(row),
                amount = row.amount,
                direction = direction,
                fee = null,
                counterparty = counterpartyOf(direction, row.from, row.to),
                status = if (checked) TxStatus.CONFIRMED else TxStatus.PENDING,
                confirmations = confirmations,
                blockNumber = blockNumber,
                inputData = null,
                memo = null,
            )
        }
    }
}

/**
 * What the network's RPC endpoint showed of an explorer row: its transaction's receipt is in the row's block, [confirmations] blocks below the endpoint's
 * head, and [failed] is true when the receipt says the transaction reverted.
 */
class Inclusion(val confirmations: Long, val failed: Boolean)

/** The topic of the ERC-20 `Transfer(address,address,uint256)` event: the Keccak-256 hash of that signature. */
internal const val TRANSFER_TOPIC = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef"

/**
 * The number of logs of this receipt that are the ERC-20 transfer of [amount] base units of [contract] from [from] to [to]: a Transfer event that
 * [contract] emitted, with both parties as its indexed topics and the amount as its data. A log in any other shape shows no transfer.
 */
internal fun EvmReceipt.transfersOf(contract: String, from: String, to: String, amount: BigInteger): Int {
    val expected = transferLog(contract, from, to, amount)
    return logs.count { log ->
        log.address.equals(expected.address, ignoreCase = true) &&
            log.topics.size == expected.topics.size &&
            log.topics.zip(expected.topics).all { (a, b) -> a.equals(b, ignoreCase = true) } &&
            log.data.equals(expected.data, ignoreCase = true)
    }
}

/** The log that an ERC-20 contract emits for a transfer of [amount] from [from] to [to], in lower case. */
internal fun transferLog(contract: String, from: String, to: String, amount: BigInteger): EvmLog =
    EvmLog(contract.lowercase(), listOf(TRANSFER_TOPIC, wordOf(from), wordOf(to)), "0x" + amount.toString(16).padStart(WORD_DIGITS, '0'))

/** An address as a 32-byte word: 12 zero bytes, then its 20 bytes, in lower-case hex. */
private fun wordOf(address: String): String = "0x" + address.lowercase().removePrefix("0x").padStart(WORD_DIGITS, '0')

/**
 * The id of an EVM transaction: `EVM:{chain}:{hash}`. An ERC-20 transfer adds its contract, parties, amount and ordinal, because the explorers name
 * no log index and one transaction may carry several transfers.
 */
internal fun txIdOf(net: NetworkId, hash: String, transfer: ExplorerTx.Token? = null): String {
    val base = "${net.idPrefix}:${net.name}:$hash"
    return if (transfer == null) {
        base
    } else {
        "$base:${transfer.contract}:${transfer.from}:${transfer.to.orEmpty()}:${transfer.amount}:${transfer.ordinal}"
    }
}

/**
 * The token that [row] moved, its symbol and name as plain text ([plainNameOf]): the token's contract chose them, so a direction mark or an invisible
 * character could reorder the row's text around them. A name with nothing visible left is the symbol.
 */
internal fun tokenAssetOf(row: ExplorerTx.Token): TxAsset {
    val symbol = plainNameOf(row.symbol)
    return TxAsset(contract = row.contract, symbol = symbol, name = plainNameOf(row.name, CustomTokenLookup.MAX_NAME).ifEmpty { symbol }, decimals = row.decimals)
}

private fun counterpartyOf(direction: TxDirection, from: String, to: String?): String? = when (direction) {
    TxDirection.IN -> from
    TxDirection.OUT -> to
    TxDirection.SELF -> null
}

/**
 * The input data as a memo: UTF-8 text with no control characters, other than a line break or a tab. Input that is a contract call, that is not text,
 * or that is longer than [MAX_MEMO_CHARS] gives no memo. `0x` gives none. An input longer than [MAX_INPUT_CHARS] is refused before it is decoded.
 */
internal fun memoOf(input: String): String? {
    if (input.length <= EMPTY_INPUT.length || input.length > MAX_INPUT_CHARS) return null
    val bytes = input.substring(2).chunked(2).map { it.toInt(radix = 16).toByte() }.toByteArray()
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        return null
    }
    val printable = text.none { c -> Character.isISOControl(c) && c != '\n' && c != '\t' } && '�' !in text
    return text.takeIf { printable && it.isNotBlank() && it.length <= MAX_MEMO_CHARS }
}

private const val EMPTY_INPUT = "0x"
private const val WORD_DIGITS = 64
