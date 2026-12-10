package app.lumio.wallets

import app.lumio.btc.BtcAccountRef
import app.lumio.btc.networkId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.evm.EvmChain
import app.lumio.transactions.HistoryRead
import app.lumio.transactions.TxSyncPlan
import app.lumio.transactions.evmNetwork

/**
 * What an account's activity reads from the providers. An Ethereum account reads its address on each network it is given, a Bitcoin account reads
 * its own scan, and an Algorand account reads its address's history on its network. Solana has no history provider yet, so it reads nothing.
 */
internal object AccountActivity {
    /**
     * The reads of [account]: its address on each of [chains], the enabled networks of the side, its Bitcoin account [bitcoin] when it is one, or its
     * address on [algorand], the side's Algorand network.
     */
    fun plan(account: WalletAccount, chains: List<EvmChain>, bitcoin: BtcAccountRef?, algorand: NetworkId? = null): TxSyncPlan = when (account.namespace) {
        Networks.EIP155 -> TxSyncPlan(
            networks = chains.mapTo(HashSet()) { evmNetwork(it) },
            reads = chains.map { HistoryRead(evmNetwork(it), account.address) },
            btc = emptyList(),
        )
        Networks.BIP122 -> TxSyncPlan(
            networks = bitcoin?.let { setOf(it.account.network.networkId()) }.orEmpty(),
            reads = emptyList(),
            btc = listOfNotNull(bitcoin),
        )
        Networks.ALGORAND -> TxSyncPlan(
            networks = setOfNotNull(algorand),
            reads = listOfNotNull(algorand?.let { HistoryRead(it, account.address) }),
            btc = emptyList(),
        )
        else -> TxSyncPlan(networks = emptySet(), reads = emptyList(), btc = emptyList())
    }

    /** Whether a read whose unread networks are [failedNets] failed as the activity tab says it: an Algorand history read that did not answer. */
    fun failed(failedNets: Set<NetworkId>): Boolean = failedNets.any { it.isAlgo }

    /**
     * Whether the activity of [account] shows its loading row in place of [rows], the rows a page shows (null until the first page is read) while its
     * reads are [reading]. An Algorand account's empty list waits for its read to answer: "No activity yet" is said only after a read that answered.
     */
    fun loading(account: WalletAccount, rows: List<*>?, reading: Boolean): Boolean =
        rows == null || (account.namespace == Networks.ALGORAND && reading && rows.isEmpty())
}
