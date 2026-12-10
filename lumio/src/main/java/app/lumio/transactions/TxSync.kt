package app.lumio.transactions

import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.btc.BtcAccountRef
import app.lumio.btc.networkId
import app.lumio.btc.scanAccount
import app.lumio.data.net.NetworkId
import app.lumio.data.sched.Priority
import kotlinx.coroutines.CancellationException

/** One address to read the history of, on one network. */
data class HistoryRead(val net: NetworkId, val address: String)

/**
 * The reads of the Transactions tab for one side. [networks] are the networks the feed shows. [reads] is each address whose history is read: each
 * address of each paired wallet on each enabled EVM chain of the side, or an Algorand address. [btc] is each Bitcoin account of the side.
 */
data class TxSyncPlan(val networks: Set<NetworkId>, val reads: List<HistoryRead>, val btc: List<BtcAccountRef>)

/** The reads that fill a store from a plan: each history read, then each Bitcoin scan. */
object TxSync {
    /**
     * Reads [plan] into the store of [vault], one read after another, so that the scheduler's rate limits hold. [onStored] runs after each read, so the
     * feed shows what has landed. A read that fails is skipped, and the store keeps what it held. Returns the networks of the history reads that
     * failed, so a screen can say that it does not know the activity there rather than show none. Each Bitcoin account is scanned in detail, which reads
     * the transactions of every address it uses. [onAddress] names each Bitcoin address that a scan turns up, as the scan reads it. Call it off the
     * main thread.
     */
    suspend fun run(app: LumioApp, vault: LumioVault, plan: TxSyncPlan, onStored: () -> Unit, onAddress: (String) -> Unit = {}): Set<NetworkId> {
        val history = app.txHistory(vault)
        val electrumFor = app.publicElectrumOf(vault)
        val failed = HashSet<NetworkId>()
        for (read in plan.reads) {
            if (!attempt { history.refresh(read.net, read.address) }) failed += read.net
            onStored()
        }
        for (ref in plan.btc) {
            val net = ref.account.network.networkId()
            attempt {
                val scanned = scanAccount(
                    ref = ref,
                    scheduler = app.scheduler,
                    priority = Priority.VISIBLE,
                    nowMs = System.currentTimeMillis(),
                    memo = vault.addressStats.forNetwork(net),
                    detail = true,
                    electrum = electrumFor(ref.account.network),
                    onTxs = { address, txs, tipHeight ->
                        onAddress(address)
                        history.storeBitcoin(net, address, txs, tipHeight)
                        onStored()
                    },
                )
                // The addresses this scan turned up are recognised from now on, as a balance scan's are (see BtcStore.save).
                vault.usedIndexes.raise(ref.key, scanned.highestUsed)
            }
            onStored()
        }
        return failed
    }

    /**
     * Runs [block], and says whether it answered. A failure is a read that did not answer, so it is skipped; a cancellation is passed on, so a screen that
     * leaves stops its reads.
     */
    private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The read did not answer. The store keeps what it held, and the next read goes on.
        false
    }
}
