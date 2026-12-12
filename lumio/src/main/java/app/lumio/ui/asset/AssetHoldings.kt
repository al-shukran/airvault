package app.lumio.ui.asset

import app.airvault.core.model.AccountId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.tokens.TokenHolding
import app.lumio.ui.kit.INCOMPLETE
import app.lumio.wallets.WalletAccount
import app.lumio.wallets.bitcoinIncomplete
import app.lumio.watchlist.WatchedAsset
import java.math.BigDecimal

/**
 * One account's share of a coin: its name, its wallet's name and index, its address (shown on its own line), and the amount it holds. [incomplete] when
 * that amount is a Bitcoin balance that may be less than the coins held.
 */
internal data class AccountHolding(
    val walletId: String,
    val accountId: AccountId,
    val chain: String,
    val name: String,
    val detail: String,
    val address: String,
    val amount: BigDecimal,
    val incomplete: Boolean = false,
)

/**
 * The accounts of one chain that hold a coin, with their total and the network that names the chain's logo. The accounts are the largest first.
 * [incomplete] when the total may be less than the coins held.
 */
internal data class ChainHolding(
    val chain: String,
    val network: NetworkId,
    val total: BigDecimal,
    val accounts: List<AccountHolding>,
    val incomplete: Boolean = false,
)

/** What one account holds of a coin, and the network and chain that amount is on. */
internal data class WalletHolding(val account: WalletAccount, val network: NetworkId, val chain: String, val amount: BigDecimal)

/**
 * What [accounts] hold of [asset], whose native coin is named [symbol]. A native coin is read from each account's balance. A token is read from the
 * token balances in [tokens] that sit on the asset's chain, scaled by the token's decimals. Accounts that hold nothing of the coin are left out.
 */
internal fun holdingsOf(
    asset: WatchedAsset,
    symbol: String,
    accounts: List<WalletAccount>,
    tokens: Map<WalletAccount, List<TokenHolding>>,
): List<WalletHolding> = if (asset.contract == null) {
    accounts.mapNotNull { account ->
        account.balance?.takeIf { it.symbol == symbol && it.balance.signum() > 0 }?.let { WalletHolding(account, it.network, account.networkName, it.balance) }
    }
} else {
    accounts.flatMap { account ->
        tokens[account].orEmpty()
            .filter { it.amount.signum() > 0 && it.token.contract.equals(asset.contract, ignoreCase = true) && Networks.evm(it.chain.chainId) == asset.network.chain }
            .map { WalletHolding(account, asset.network, it.chain.name, BigDecimal(it.amount).movePointLeft(it.token.decimals)) }
    }
}

/**
 * Whether [account] can hold [asset]: a native coin on the account's own network, or a token on an account of the token's family: an ERC-20 on any
 * Ethereum account, an SPL token on a Solana account, an Algorand asset on an Algorand account.
 */
internal fun canHold(account: WalletAccount, asset: WatchedAsset): Boolean =
    if (asset.contract == null) account.coin?.network == asset.network else account.namespace == asset.network.chain.namespace

/**
 * True when what [accounts] hold of [asset] may be less than the coins held: [bitcoinIncomplete] over the accounts that can hold it, so an account with
 * no scan yet, or a partial scan that read nothing, marks the total of the others (#3791).
 */
internal fun holdingsIncomplete(accounts: List<WalletAccount>, asset: WatchedAsset): Boolean = bitcoinIncomplete(accounts.filter { canHold(it, asset) })

/** The note under [account]'s [amount] in the Send and Receive pickers: [INCOMPLETE] when that amount is drawn and may be less than the coins held. */
internal fun pickerNote(account: WalletAccount, amount: BigDecimal?): String? = INCOMPLETE.takeIf { amount != null && account.incomplete }

/** The name of [account] as the Asset page writes it: the owner's name, else its label, else its network. */
internal fun accountName(account: WalletAccount): String = account.name ?: account.label ?: account.networkName

/** The line under an account's name: its wallet's name and its index, as `Lumio #0`, the index bound to the name so it never wraps alone. The address is a line of its own. */
internal fun accountDetail(walletName: String, account: WalletAccount): String = "$walletName\u00A0#${account.index}"

/**
 * A coin's holdings as [holdingsOf] reads them, one group per chain. Chains are in name order, as the design lists them, and each chain's accounts are
 * the largest first. [incomplete] marks each chain's total as one that may be less than the coins held, and each account keeps its own mark.
 */
internal fun chainHoldings(holdings: List<WalletHolding>, walletName: String, incomplete: Boolean = false): List<ChainHolding> = holdings
    .groupBy { it.chain }
    .map { (chain, rows) ->
        val accounts = rows.map { holding ->
            AccountHolding(
                walletId = holding.account.walletId,
                accountId = holding.account.id,
                chain = chain,
                name = accountName(holding.account),
                detail = accountDetail(walletName, holding.account),
                address = holding.account.address,
                amount = holding.amount,
                incomplete = holding.account.incomplete,
            )
        }
        ChainHolding(
            chain = chain,
            network = rows.first().network,
            total = rows.map { it.amount }.reduce(BigDecimal::add),
            accounts = accounts.sortedByDescending { it.amount },
            incomplete = incomplete,
        )
    }
    .sortedBy { it.chain }

/** An amount of a coin as the page writes it: the digits without trailing zeros, then the ticker. */
internal fun amountText(amount: BigDecimal, symbol: String): String = "${amount.stripTrailingZeros().toPlainString()} $symbol"

/** The count of accounts and chains as the asset page's holdings row reads them: `5 accounts · 3 chains`. */
internal fun holdingsSummary(accounts: Int, chains: Int): String = "${counted(accounts, "account")} · ${counted(chains, "chain")}"

private fun counted(count: Int, noun: String): String = if (count == 1) "1 $noun" else "$count ${noun}s"
