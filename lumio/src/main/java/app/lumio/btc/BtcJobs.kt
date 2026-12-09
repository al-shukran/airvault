package app.lumio.btc

import app.lensly.core.btc.BtcNetwork
import app.lumio.data.cache.CachePolicy
import app.lumio.data.cache.CacheUse
import app.lumio.data.cache.jsonCodec
import app.lumio.data.electrum.ElectrumPool
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.Block
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Tx
import app.lumio.data.scan.QueuedJob
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.send.Landing
import app.lumio.send.bitcoinLanding

/** A transaction is final, and cached for good, once it has this many confirmations. */
const val FINAL_CONFIRMATIONS = 6L

/**
 * Scans the account of [job] and stores its result as the account's last known balance. The account the owner has open (FOREGROUND) also reads its
 * recent transactions. A portfolio scan keeps the transactions of the stored scan. A job whose account is no longer paired has nothing to scan, so it
 * returns at once. A scan that fails part way is stored as incomplete, then fails, and the job stays queued for the next pass. Such a scan replaces the
 * stored one only when it reads no less (see [isNotWorseThan]); otherwise the stored scan is kept, marked incomplete.
 * [electrumFor] gives the Electrum pool that reads each network, or null to read it from Esplora alone (see [publicElectrumFor]).
 */
suspend fun scanJob(
    job: QueuedJob,
    refs: List<BtcAccountRef>,
    scheduler: Scheduler,
    store: BtcStore,
    memo: AddressStatsCache,
    nowMs: () -> Long,
    step: suspend (Int) -> Unit,
    electrumFor: (BtcNetwork) -> ElectrumPool? = { null },
) {
    val ref = refs.firstOrNull { it.key == job.job.accountRef } ?: return
    val detail = job.job.priority == Priority.FOREGROUND
    // The stored scan of the account, which is the hint of this one: the receive addresses below its next index were used then.
    val stored = store.snapshot(ref.key)?.takeIf { it.identity == ref.account.receiveAddress(0) }
    suspend fun save(scanned: BtcSnapshot) {
        val snapshot = if (detail) {
            scanned
        } else {
            scanned.copy(transactions = stored?.transactions.orEmpty())
        }
        store.save(snapshot)
    }
    save(
        scanAccount(
            ref = ref,
            scheduler = scheduler,
            priority = job.job.priority,
            nowMs = nowMs(),
            memo = memo.forNetwork(ref.account.network.networkId()),
            detail = detail,
            step = step,
            usedBelow = stored?.nextReceiveIndex ?: 0,
            onPartial = { partial ->
                if (stored != null && !partial.isNotWorseThan(stored)) {
                    // The stored balances and addresses stay, and the refresh is marked incomplete.
                    store.save(stored.copy(complete = false))
                } else {
                    save(partial.copy(complete = false))
                }
            },
            electrum = electrumFor(ref.account.network),
        ),
    )
}

/**
 * True when this partial scan reads no less than [stored]: it holds every address and every unspent output that [stored] holds, and its balance is
 * not lower. A scan that fails part way has not read the addresses after the failed request, so it can lack a stored address and the balance of
 * that address. A failed UTXO request leaves the balance and addresses intact, so the unspent outputs are checked too.
 */
private fun BtcSnapshot.isNotWorseThan(stored: BtcSnapshot): Boolean {
    val outputs = utxos.map { it.txid to it.vout }.toSet()
    return addresses.containsAll(stored.addresses) &&
        outputs.containsAll(stored.utxos.map { it.txid to it.vout }) &&
        confirmedSats + unconfirmedSats >= stored.confirmedSats + stored.unconfirmedSats
}

/**
 * The block [hash] of [net]. A block never changes, so the answer is cached for good, and a later read is served from the cache.
 */
suspend fun Scheduler.block(net: NetworkId, hash: String, priority: Priority = Priority.VISIBLE) =
    run(Block(net, hash), priority, CacheUse(CachePolicy.Immutable, "block/${net.chain}/$hash", jsonCodec()))

/**
 * The transaction [txid] of [net], read at chain tip [tipHeight]. Only a transaction with [FINAL_CONFIRMATIONS] confirmations, in a block that the
 * provider also reports at its height, is cached for good. Until then the status is read again, since a reorg or a fresh block can still change it.
 */
suspend fun Scheduler.transaction(net: NetworkId, txid: String, tipHeight: Long, priority: Priority = Priority.VISIBLE) =
    run(
        Tx(net, txid),
        priority,
        CacheUse(CachePolicy.Immutable, "tx/${net.chain}/$txid", jsonCodec()) { status ->
            status.confirmationsAt(tipHeight) >= FINAL_CONFIRMATIONS && isBlockAtItsHeight(net, status, priority)
        },
    )

/**
 * Where the sent transaction [txid] of [net] stands. A confirmed status lands it only when the provider also reports the block that the status names as
 * the block at its height. Until then, and when that block read fails, it stays pending, and the watch reads it again.
 */
internal suspend fun Scheduler.settlement(net: NetworkId, txid: String, priority: Priority): Landing {
    val status = run(Tx(net, txid), priority)
    return bitcoinLanding(status, blockAtHeight = status.confirmed && isBlockAtItsHeight(net, status, priority))
}

/**
 * True when the provider reports the block that [status] names as the block at the status's height. A provider that does not answer, or answers
 * another hash, leaves the status unkept by [transaction] and the payment pending in [settlement]: the status is read again next time.
 */
internal suspend fun Scheduler.isBlockAtItsHeight(net: NetworkId, status: EsploraTxStatus, priority: Priority): Boolean =
    isBlockAt(net, status.blockHeight, status.blockHash, priority)

/**
 * True when the provider reports the block [hash] as the block at [height]. False when either is null, when the provider does not answer, or when it
 * answers another hash.
 */
internal suspend fun Scheduler.isBlockAt(net: NetworkId, height: Long?, hash: String?, priority: Priority): Boolean {
    if (height == null || hash == null) return false
    return try {
        run(BlockHashAt(net, height), priority).equals(hash, ignoreCase = true)
    } catch (e: ProviderError) {
        false
    }
}
