package app.lumio.market.provider

import app.lumio.data.provider.ChainAnswer
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.evm.RpcFailure
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** The chain reads of a connected page. */
fun interface SiteReads {
    /** The answer to the read [method] with [params] on [chainId]. @throws ProviderFailure when the read fails. */
    suspend fun read(chainId: Long, method: String, params: JsonArray): JsonElement

    companion object {
        /** The methods that are passed to the chain. None of them signs, sends or changes anything. */
        val METHODS: Set<String> = setOf(
            "eth_blockNumber", "eth_call", "eth_estimateGas", "eth_feeHistory", "eth_gasPrice", "eth_getBalance", "eth_getBlockByHash",
            "eth_getBlockByNumber", "eth_getCode", "eth_getLogs", "eth_getStorageAt", "eth_getTransactionByHash", "eth_getTransactionCount",
            "eth_getTransactionReceipt", "eth_maxPriorityFeePerGas",
        )
    }
}

/** [SiteReads] through the Ethereum providers that are set in Lumio. */
class EvmSiteReads(private val reads: EvmReads, private val chainOf: (Long) -> EvmChain?) : SiteReads {
    override suspend fun read(chainId: Long, method: String, params: JsonArray): JsonElement {
        val chain = chainOf(chainId) ?: throw ProviderFailure(CHAIN_DISCONNECTED, "Lumio does not have this network.")
        val answer = try {
            reads.pass(chain, method, params)
        } catch (e: RpcFailure) {
            throw ProviderFailure(PageProvider.INTERNAL, "The request failed.")
        }
        return when (answer) {
            is ChainAnswer.Result -> answer.value
            is ChainAnswer.Reverted -> throw ProviderFailure(REVERTED, "execution reverted", answer.data)
        }
    }

    private companion object {
        const val CHAIN_DISCONNECTED = 4901

        /** The JSON-RPC code of a call that the contract reverted, with the revert data. */
        const val REVERTED = 3
    }
}
