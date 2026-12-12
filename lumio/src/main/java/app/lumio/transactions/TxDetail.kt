package app.lumio.transactions

import app.lensly.core.btc.BtcNetwork
import app.lensly.core.registry.Amounts
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.btc.BtcPortfolio
import app.lumio.data.net.NetworkId
import app.lumio.data.price.Price
import app.lumio.data.tx.ALGO_ASSET
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptOfTx
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SpamReason
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxSpam
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.evm.EvmSend
import app.lumio.send.algorand.AlgorandSend
import java.math.BigDecimal

/**
 * Everything the detail screen shows about one transaction: the transaction itself, its value in dollars, its comment, its chain, its fee as text, its
 * explorer link when one is on file, the reasons that the spam heuristic gives for hiding it, as words, and, while an EVM or Bitcoin transaction is pending,
 * the stored attempt that broadcast it. [unverified] is true for an EVM token that the registry does not list and the owner did not add
 * ([TxSpam.isUnverified]): the page says UNVERIFIED and shows the token's full contract address.
 */
data class TxDetail(
    val tx: LumioTx,
    val usd: Double?,
    val comment: String?,
    val chain: String,
    val feeText: String?,
    val explorerUrl: String?,
    val flags: List<String>,
    val attempt: PendingAttempt? = null,
    val unverified: Boolean = false,
)

/**
 * The attempt of a pending transaction as the detail screen shows it: its number among its send's attempts, the attempts its send has, its max fee as text such
 * as "0.0000504 ETH", and its max fee per gas in gwei, such as "2.4", when the attempt holds it. [sendId] is its send's ID, which the cancel opens with,
 * and [account] the account the attempt was sent from, as the store holds it (a Bitcoin account's first receive address).
 */
data class PendingAttempt(val number: Int, val attempts: Int, val maxFee: String, val gwei: String?, val sendId: String? = null, val account: String? = null)

/**
 * The detail of the transaction [txId] of [account] in [vault], or null when the store does not hold it. It reads only the vault, never the network: the
 * row that opens the page awaits it before the page is pushed.
 *
 * The history judged the stored row with the Algorand assets that the account has opted in to (#3711), and the page reads the opt-in from that verdict: a
 * stored Algorand asset row that is not flagged counts as added, so the page lists no value or name reason that the history did not flag. A flagged one
 * counts as not added, as when the opt-ins could not be read, so its page lists the reasons (warn unless shown clean).
 */
internal suspend fun txDetailOf(app: LumioApp, vault: LumioVault, account: String, txId: String): TxDetail? {
    val tx = vault.txs.tx(account, txId) ?: return null
    val chains = vaultChains(app, vault)
    val chain = chains[tx.network]
    val asset = assetIdOf(tx)
    val price = app.prices.assetPrices(listOf(asset))[asset]
    val spam = app.txSpam(vault.session)
    val optedIn = tx.asset.contract?.takeIf { tx.network.isAlgo && !tx.spam }?.let { setOf(tx.network to it) }.orEmpty()
    val reasons = spam.reasons(tx, vault.txs.counterparties(account), optedIn)
    val attempt = if (tx.status == TxStatus.PENDING) vault.attempts.attemptOf(tx.hash)?.let { pageAttemptOf(tx, chain, it) } else null
    return TxDetail(
        tx = tx,
        usd = pageUsdOf(tx, price),
        comment = vault.txs.comment(txId)?.text,
        chain = chainLabel(tx.network, chains),
        feeText = feeText(tx, chain),
        explorerUrl = explorerUrl(tx, chain),
        flags = reasons.map { flagLabel(it) }.sorted(),
        attempt = attempt,
        unverified = spam.isUnverified(tx),
    )
}

/**
 * The value in dollars of [tx] at [price], or null. A send that was never confirmed moved nothing, and a transaction that moved nothing, such as an
 * opt-in, has no value either: its page shows no "$0.00" (the approved t-optin frame draws none).
 */
internal fun pageUsdOf(tx: LumioTx, price: Price?): Double? =
    price?.takeIf { !ActivityText.isNotSent(tx) && tx.amount.signum() != 0 }?.let { BigDecimal(tx.amount).movePointLeft(tx.asset.decimals).toDouble() * it.usd }

/** The fee of [tx] with its symbol, such as "0.00021 ETH", or null when the account paid no fee. */
internal fun feeText(tx: LumioTx, chain: EvmChain?): String? {
    val fee = tx.fee ?: return null
    val symbol = when {
        tx.network.isBtc -> "BTC"
        tx.network.isAlgo -> ALGO_ASSET.symbol
        else -> chain?.symbol.orEmpty()
    }
    return "${Amounts.format(fee, TxStore.feeDecimals(tx.network))} $symbol".trim()
}

/**
 * The attempt that the page of [tx] shows with its Pending Send card, from the stored attempt [found] of the same txid, on [chain] when [tx] is on an EVM
 * chain. Null when the page shows none: [tx] is not pending; it is on a chain other than EVM, Bitcoin and Algorand; it is received, so the send is another
 * account's, which may be of another wallet; it is a cancel, which leaves nothing to cancel; or it is an Algorand opt-in.
 */
internal fun pageAttemptOf(tx: LumioTx, chain: EvmChain?, found: AttemptOfTx): PendingAttempt? {
    if (tx.status != TxStatus.PENDING || tx.direction == TxDirection.IN || found.attempt.kind == AttemptKind.CANCEL) return null
    // An opt-in moves nothing to anyone, so its page has no Pending Send card to cancel from.
    if (ActivityText.isOptIn(tx)) return null
    val symbol = when {
        tx.network.isBtc -> "BTC"
        tx.network.isAlgo -> ALGO_ASSET.symbol
        else -> chain?.symbol
    } ?: return null
    return pendingAttemptOf(found, tx.network, symbol)
}

/**
 * The pending attempt [found] names, on [network], whose fee coin is [symbol]. Its max fee is the planned fee: on an EVM chain the gas limit times the max
 * fee per gas, and on Bitcoin the fee the attempt pays.
 */
internal fun pendingAttemptOf(found: AttemptOfTx, network: NetworkId, symbol: String): PendingAttempt = PendingAttempt(
    number = found.attempt.index + 1,
    attempts = found.attempts,
    maxFee = EvmFormat.amount(found.attempt.plannedFee, TxStore.feeDecimals(network), symbol),
    gwei = found.attempt.maxFeePerGas?.let { EvmAdvanced.gwei(it) },
    sendId = found.attempt.sendId,
    account = found.attempt.account,
)

/**
 * The explorer page of [tx], or null when no explorer is on file for its chain. An Algorand send that was never confirmed has none: the explorer holds
 * nothing of it.
 */
internal fun explorerUrl(tx: LumioTx, chain: EvmChain?): String? = when {
    tx.network.isBtc -> BtcPortfolio.explorerTxUrl(if (tx.network.testnet) BtcNetwork.TESTNET4 else BtcNetwork.MAINNET, tx.hash)
    tx.network.isAlgo -> if (ActivityText.isNotSent(tx)) null else AlgorandSend.explorerUrl(tx.network, tx.hash)
    else -> chain?.let { EvmSend.explorerLink(it, tx.hash) }
}

/** The reason of a spam flag, as the detail screen says it. */
internal fun flagLabel(reason: SpamReason): String = when (reason) {
    SpamReason.ZERO_VALUE -> "Moves no value"
    SpamReason.DUST -> "A dust amount of a token that Lumio does not know"
    SpamReason.LOOKALIKE -> "Sent from an address that looks like one you use"
    SpamReason.NAME -> "Its name or symbol points to a link or a call to action"
}
