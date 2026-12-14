package app.lumio.market

import app.lensly.app.autoAccountName
import app.lumio.market.provider.SiteAccount
import app.lumio.market.provider.SiteWallet
import app.lumio.pair.PairedWallet

/** The wallet as sites can use it: its Ethereum accounts, each with its name or its Auto-Name. An account of another chain family is not offered. */
fun PairedWallet.siteWallet(): SiteWallet =
    SiteWallet(id, evmAccounts.map { SiteAccount(it.name ?: autoAccountName(autoNameBase, it.index), it.address) })
