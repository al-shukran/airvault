package app.lumio.evm

import app.lumio.DebugDemoData
import app.lensly.core.vault.VaultSession
import app.lumio.data.MonotonicClock
import app.lumio.data.config.PreferRpcStore
import app.lumio.data.config.ProviderConfig
import app.lumio.data.config.ProviderConfigStore
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ApprovalLog
import app.lumio.data.provider.ApprovalLogs
import app.lumio.data.provider.BlockTimeAt
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.ChainAnswer
import app.lumio.data.provider.ChainRead
import app.lumio.data.provider.ContractCall
import app.lumio.data.provider.DataPlugins
import app.lumio.data.provider.EstimateGas
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.provider.EvmTx
import app.lumio.data.provider.GasFees
import app.lumio.data.provider.GasQuote
import app.lumio.data.provider.HeadBlock
import app.lumio.data.provider.Http
import app.lumio.data.provider.IndexedApprovalLogs
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.Nonce
import app.lumio.data.provider.NonceCounts
import app.lumio.data.provider.PendingNonce
import app.lumio.data.provider.Permit2Logs
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Request
import app.lumio.data.provider.TxByHash
import app.lumio.data.provider.TxReceipt
import app.lumio.data.rpc.CustomRpc
import app.lumio.data.rpc.RpcPlugins
import app.lumio.data.sched.Priority
import app.lumio.data.sched.ProviderHealth
import app.lumio.data.sched.Scheduler
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray

/** A read-only call of a contract on a chain, as the chain answers it. [to] is the contract and [data] the encoded call; the answer is the return data in hex. */
interface ContractReads {
    suspend fun call(chain: EvmChain, to: String, data: String): String
}

/**
 * The EVM chain reads and broadcasts, routed by the scheduler. A chain whose RPC address the owner set reads only from that address, so the
 * owner's addresses never reach a public provider. Every other chain reads from the public pool: its DATA providers first, then its RPC providers.
 * A failure reaches the caller as [RpcFailure]. The scheduler sets the deadlines: a read waits in its queue as long as it takes, and each request's
 * clock starts when it is sent.
 */
class EvmReads(
    private val pool: Scheduler,
    /** Makes the scheduler for one chain's custom address. Each chain gets its own, so a failing address cannot trip the circuit of another chain's. */
    private val newOwner: () -> Scheduler,
    private val settings: () -> EvmSettings,
    /** The pool that balance reads use while [preferRpc] holds. It has no explorers. Without it, [pool] serves every read. */
    private val rpcOnly: Scheduler = pool,
    private val preferRpc: () -> Boolean = { false },
) : ContractReads {
    /** Per chain, the address in use and the scheduler made for it, replaced when the owner changes the address, so a new address starts with no failures. */
    private val owners = ConcurrentHashMap<Long, Pair<String?, Scheduler>>()

    private fun ownerOf(chainId: Long, url: String? = settings().activeRpc(chainId)): Scheduler =
        owners.compute(chainId) { _, held -> if (held?.first == url) held else url to newOwner() }!!.second

    suspend fun balance(chain: EvmChain, address: String, priority: Priority = Priority.VISIBLE): BigInteger =
        run(chain, priority, NativeBalance(net(chain), address), if (preferRpc()) rpcOnly else pool)

    suspend fun nonce(chain: EvmChain, address: String, pending: Boolean, priority: Priority = Priority.VISIBLE): Long =
        run(chain, priority, Nonce(net(chain), address, pending))

    /** The confirmed and the pending transaction counts of [address] on [chain], read from one endpoint. */
    suspend fun pendingNonce(chain: EvmChain, address: String, priority: Priority = Priority.VISIBLE): NonceCounts =
        run(chain, priority, PendingNonce(net(chain), address))

    /** The receipt of [hash] on [chain], or null while the network has not included it. */
    suspend fun receipt(chain: EvmChain, hash: String, priority: Priority = Priority.BACKGROUND): EvmReceipt? =
        run(chain, priority, TxReceipt(net(chain), hash))

    /** The transaction [hash] on [chain] as the endpoint holds it, or null when the endpoint does not know it. */
    suspend fun transaction(chain: EvmChain, hash: String, priority: Priority = Priority.BACKGROUND): EvmTx? =
        run(chain, priority, TxByHash(net(chain), hash))

    /** The number of the newest block that the endpoint answering on [chain] holds. */
    suspend fun head(chain: EvmChain, priority: Priority = Priority.VISIBLE): Long = run(chain, priority, HeadBlock(net(chain)))

    /** The Approval events of [owners] on the token contracts [tokens] of [chain], from [fromBlock] to [toBlock] (both included). See [ApprovalLogs]. */
    suspend fun approvalLogs(
        chain: EvmChain,
        tokens: List<String>,
        owners: List<String>,
        fromBlock: Long,
        toBlock: Long,
        priority: Priority = Priority.VISIBLE,
    ): List<ApprovalLog> = run(chain, priority, ApprovalLogs(net(chain), tokens, owners, fromBlock, toBlock))

    /** The Permit2 Approval and Permit events of [owners] on [chain], from [fromBlock] to [toBlock] (both included). See [Permit2Logs]. */
    suspend fun permit2Logs(chain: EvmChain, owners: List<String>, fromBlock: Long, toBlock: Long, priority: Priority = Priority.VISIBLE): List<ApprovalLog> =
        run(chain, priority, Permit2Logs(net(chain), owners, fromBlock, toBlock))

    /** The time of block [height] on [chain], in seconds. See [BlockTimeAt]. */
    suspend fun blockTime(chain: EvmChain, height: Long, priority: Priority = Priority.VISIBLE): Long = run(chain, priority, BlockTimeAt(net(chain), height))

    /**
     * The Approval events of [owner] on [chain] up to [toBlock] as an explorer indexes them (#2762 D1). See [IndexedApprovalLogs]. While the owner
     * prefers RPC it asks no explorer, and on a chain with the owner's own RPC address it asks only that address, so either way it fails as unsupported.
     */
    suspend fun indexedApprovalLogs(chain: EvmChain, owner: String, toBlock: Long, priority: Priority = Priority.VISIBLE): List<ApprovalLog> =
        run(chain, priority, IndexedApprovalLogs(net(chain), owner, toBlock), if (preferRpc()) rpcOnly else pool)

    suspend fun fees(chain: EvmChain, priority: Priority = Priority.VISIBLE): GasQuote = run(chain, priority, GasFees(net(chain)))

    suspend fun estimateGas(
        chain: EvmChain,
        from: String,
        to: String,
        valueWei: BigInteger,
        data: String = "0x",
        priority: Priority = Priority.VISIBLE,
    ): BigInteger = run(chain, priority, EstimateGas(net(chain), from, to, valueWei, data))

    suspend fun broadcast(chain: EvmChain, raw: ByteArray): String = run(chain, Priority.FOREGROUND, Broadcast(net(chain), raw))

    /**
     * Sends [raw] through every enabled provider of [chain] at once (#3379, "Send Again"): only the owner's address on a chain that has one. Returns
     * each provider's outcome: the hash it reported, or why it failed.
     */
    suspend fun broadcastToEach(chain: EvmChain, raw: ByteArray): List<Result<String>> = runOnEach(chain, Priority.FOREGROUND, Broadcast(net(chain), raw))

    /**
     * The transaction [hash] on [chain] as each enabled provider holds it (#3379): null from a provider that answered that it does not know it, or why
     * the read failed. Only the owner's address on a chain that has one.
     */
    suspend fun transactionOnEach(chain: EvmChain, hash: String, priority: Priority = Priority.VISIBLE): List<Result<EvmTx?>> =
        runOnEach(chain, priority, TxByHash(net(chain), hash))

    /** The answer to the read [method] with [params] that a connected site sent for [chain]. See [ChainRead]. */
    suspend fun pass(chain: EvmChain, method: String, params: JsonArray): ChainAnswer = run(chain, Priority.VISIBLE, ChainRead(net(chain), method, params))

    /** The return data of a read-only call of [to] with [data] on [chain], in hex. Token balances and metadata are read this way. */
    override suspend fun call(chain: EvmChain, to: String, data: String): String =
        run(chain, Priority.VISIBLE, ContractCall(net(chain), to, data))

    /** The return data of a read-only call of [to] with [data] on [chain], in hex, from an endpoint that holds block [minBlock] (#3179). */
    suspend fun heldCall(chain: EvmChain, to: String, data: String, minBlock: Long): String =
        run(chain, Priority.VISIBLE, ContractCall(net(chain), to, data, minBlock))

    /**
     * What the pool knows about [providerId] now, or null when it does not hold that provider. The owner's own RPC is not in the pool: its status is
     * the worst of its addresses' ([customStatusOf]) on the chains that are on, and null while none of them has an address.
     */
    suspend fun statusOf(providerId: String): ProviderHealth? {
        if (providerId != CustomRpc.ID) return pool.statusOf(providerId)
        val settings = settings()
        val all = settings.activeRpcUrls().keys.map { it.toLong() }.filter { it in settings.enabled }.mapNotNull { customStatusOf(it) }
        if (all.isEmpty()) return null
        return ProviderHealth(
            score = all.mapNotNull { it.score }.maxOrNull(),
            coolingMs = all.maxOf { it.coolingMs },
            circuitOpenMs = all.maxOf { it.circuitOpenMs },
        )
    }

    /** What the scheduler of the owner's address on [chainId] knows about it now. A chain with no reads yet is ready. */
    suspend fun customStatusOf(chainId: Long): ProviderHealth? = ownerOf(chainId).statusOf(CustomRpc.ID)

    /**
     * A read that finishes after the owner changed the chain's address is dropped and sent again to the new address's scheduler: its outcome was
     * recorded on the old scheduler, so it would leave the new address looking untried (Ready) while it fails. A [Broadcast] is never sent again:
     * the first address may have accepted it, and the second would answer "already known", so the owner would see a failure for a sent transaction.
     */
    private suspend fun <T> run(chain: EvmChain, priority: Priority, req: Request<T>, publicPool: Scheduler = pool): T {
        while (true) {
            val url = settings().activeRpc(chain.chainId)
            val scheduler = if (url != null) ownerOf(chain.chainId, url) else publicPool
            try {
                val result = scheduler.run(req, priority)
                if (req is Broadcast || settings().activeRpc(chain.chainId) == url) return result
            } catch (e: ProviderError) {
                if (req is Broadcast || settings().activeRpc(chain.chainId) == url) throw e.toRpcFailure()
            }
        }
    }

    /** [req] on each provider of [chain]'s scheduler ([Scheduler.runOnEach]): the owner's address when the chain has one, else the public pool. */
    private suspend fun <T> runOnEach(chain: EvmChain, priority: Priority, req: Request<T>): List<Result<T>> {
        val url = settings().activeRpc(chain.chainId)
        return (if (url != null) ownerOf(chain.chainId, url) else pool).runOnEach(req, priority)
    }

    companion object {
        /**
         * The reads of the open vault [session]. The pool and each chain's owner address are separate schedulers over one HTTP stack, so each keeps its
         * own health and rates. The owner's addresses come from the vault's EVM settings, read on each call, so a change takes effect at once.
         */
        fun open(session: VaultSession, http: Http, scope: CoroutineScope, allowLocalHttp: Boolean): EvmReads {
            val settings = { EvmSettingsStore.read(session) }
            val configs = {
                val saved = ProviderConfigStore(session).load()
                val owner = settings().activeRpcUrls()
                saved + (CustomRpc.ID to (saved[CustomRpc.ID] ?: ProviderConfig()).copy(chainUrls = owner))
            }
            return EvmReads(
                pool = Scheduler(DebugDemoData.providers(DataPlugins.evm() + RpcPlugins.pool()), configs, http, MonotonicClock, Random.Default, scope),
                newOwner = { Scheduler(listOf(CustomRpc(allowLocalHttp)), configs, http, MonotonicClock, Random.Default, scope) },
                settings = settings,
                rpcOnly = Scheduler(
                    DebugDemoData.providers(DataPlugins.evm(preferRpc = true) + RpcPlugins.pool()), configs, http, MonotonicClock, Random.Default, scope,
                ),
                preferRpc = { PreferRpcStore.read(session) },
            )
        }

        private fun net(chain: EvmChain) = NetworkId(Networks.evm(chain.chainId), chain.testnet)
    }
}
