package app.lumio.data.tx

import app.lumio.btc.EsploraTx
import app.lumio.data.net.NetworkId
import java.math.BigInteger

/** Bitcoin's native coin, whose base unit is the satoshi: 8 decimals. */
val BTC_ASSET = TxAsset(contract = null, symbol = "BTC", name = "Bitcoin", decimals = 8)

/**
 * One Bitcoin transaction as the account [account] sees it, read from the transaction that an Esplora server lists for the address. [tipHeight] is the
 * chain tip, which gives the confirmations. [observedAtMs] is the time to use for a transaction that is not in a block yet.
 *
 * [inItsBlock] says that the provider reported the block the listing names as the block at its height. Only then is the transaction confirmed: a height
 * that was not checked so leaves it pending, with no block and no confirmations, as an unconfirmed one (#2931).
 *
 * The direction follows the account's inputs and outputs:
 * - when no input spends from the account, the transaction is IN, and the amount is what the account's outputs receive;
 * - when every input and every output belongs to the account, it is SELF, and the fee is the inputs less the outputs;
 * - otherwise it is OUT, and the amount is the value of the outputs that go to other addresses. The fee is known only when every input is the account's.
 */
fun EsploraTx.toLumioTx(account: String, net: NetworkId, tipHeight: Long, observedAtMs: Long, inItsBlock: Boolean): LumioTx {
    val fromAccount = inputs.sumExact { input -> input.prevout?.takeIf { it.address == account }?.valueSats ?: 0L }
    val toAccount = outputs.sumExact { output -> output.takeIf { it.address == account }?.valueSats ?: 0L }
    val toOthers = outputs.filter { it.address != account }
    val allInputsMine = inputs.isNotEmpty() && inputs.all { it.prevout?.address == account }
    val totalIn = inputs.sumExact { input -> input.prevout?.valueSats ?: 0L }
    val totalOut = outputs.sumExact { it.valueSats }
    val direction = when {
        fromAccount == 0L -> TxDirection.IN
        allInputsMine && toOthers.all { it.valueSats == 0L } -> TxDirection.SELF
        else -> TxDirection.OUT
    }
    // An answer whose outputs exceed its inputs is inconsistent: its fee is unknown, not negative.
    val feeSats = (totalIn - totalOut).takeIf { it >= 0L }
    val fee = when {
        direction == TxDirection.IN -> null
        direction == TxDirection.SELF || allInputsMine -> feeSats?.let { BigInteger.valueOf(it) }
        else -> null
    }
    val counterparty = when (direction) {
        TxDirection.IN -> inputs.firstNotNullOfOrNull { it.prevout?.address }
        TxDirection.OUT -> toOthers.firstNotNullOfOrNull { it.address }
        TxDirection.SELF -> null
    }
    val amount = when (direction) {
        TxDirection.IN, TxDirection.SELF -> toAccount
        TxDirection.OUT -> toOthers.sumExact { it.valueSats }
    }
    val height = blockHeight?.takeIf { inItsBlock }
    return LumioTx(
        id = "${net.idPrefix}:${net.name}:$txid",
        network = net,
        account = account,
        hash = txid,
        timestampMs = blockTimeSec?.takeIf { height != null }?.let { it * MILLIS } ?: observedAtMs,
        asset = BTC_ASSET,
        amount = BigInteger.valueOf(amount),
        direction = direction,
        fee = fee,
        counterparty = counterparty,
        status = if (height != null) TxStatus.CONFIRMED else TxStatus.PENDING,
        confirmations = height?.let { maxOf(0L, tipHeight - it + 1) } ?: 0L,
        blockNumber = height,
        inputData = null,
        memo = null,
    )
}

private const val MILLIS = 1_000L

/** The sum of [value] over this list. [Math.addExact] throws on overflow instead of wrapping, so a sum is never silently wrong. */
private inline fun <T> List<T>.sumExact(value: (T) -> Long): Long = fold(0L) { total, item -> Math.addExact(total, value(item)) }
