package app.lumio.market

import app.airvault.chains.solana.wallet.SolanaWallet
import app.lensly.app.autoAccountName
import app.lumio.data.net.Networks
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteWallet
import app.lumio.pair.PairedWallet

/** The wallet as sites can use it: its Ethereum accounts, each with its name or its Auto-Name. An account of another chain family is not offered. */
fun PairedWallet.siteWallet(): SiteWallet =
    SiteWallet(id, evmAccounts.map { SiteAccount(it.name ?: autoAccountName(autoNameBase, it.index), it.address) })

/** What the requests of one account of a wallet are signed with. [solanaKeys] are the public keys of the wallet's Solana accounts. */
class SiteSigner(val name: String, val accountIndex: Int, val fingerprint: Long, val solanaKeys: List<ByteArray> = emptyList())

/** The signer of the account of [family] with [address], or null when the wallet has no such account. */
fun PairedWallet.siteSigner(family: MarketChainFamily, address: String): SiteSigner? = if (family == MarketChainFamily.SOLANA) {
    val accounts = solanaSiteWallet().accounts
    val index = accounts.indexOfFirst { it.address == address }
    if (index < 0) null else SiteSigner(accounts[index].name, index, fingerprint, solana)
} else {
    val index = evmAccounts.indexOfFirst { it.address.equals(address, ignoreCase = true) }
    if (index < 0) null else SiteSigner(siteWallet().accounts[index].name, evmAccounts[index].index, fingerprint)
}

/** The wallet as Solana sites can use it: its Solana accounts in account order, each with its name or its Auto-Name. */
fun PairedWallet.solanaSiteWallet(): SiteWallet = SiteWallet(
    id,
    solana.mapIndexed { index, key ->
        SiteAccount(solanaNameAt(index) ?: autoAccountName(autoNameBase, index), SolanaWallet.addresses.fromPublicKey(Networks.SOL_MAINNET, key))
    },
)
