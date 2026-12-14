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

/** The wallet as Solana sites can use it: its Solana accounts in account order, each with its name or its Auto-Name. */
fun PairedWallet.solanaSiteWallet(): SiteWallet = SiteWallet(
    id,
    solana.mapIndexed { index, key ->
        SiteAccount(solanaNameAt(index) ?: autoAccountName(autoNameBase, index), SolanaWallet.addresses.fromPublicKey(Networks.SOL_MAINNET, key))
    },
)
