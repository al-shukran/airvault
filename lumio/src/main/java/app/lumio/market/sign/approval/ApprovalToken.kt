package app.lumio.market.sign.approval

import app.lumio.data.provider.ProviderError
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.RpcFailure
import app.lumio.tokens.Abi
import app.lumio.tokens.CustomTokenLookup
import java.math.BigInteger

/**
 * The token of an approval as its own contract gives it, not checked against a token list. Both reads throw [RpcFailure] when the endpoint fails,
 * so a failed read is never taken for a fact about the contract. Only an error that the node reports as the contract's revert counts as one.
 */
sealed interface ApprovalToken {
    data class Named(val symbol: String, val decimals: Int) : ApprovalToken

    /** The contract gives no decimals() or symbol() Lumio accepts: amounts are whole base units. */
    data object BaseUnits : ApprovalToken

    companion object {
        /** supportsInterface(0x80ac58cd), the ERC-165 question whether a contract is ERC-721. */
        private const val IS_ERC721 = "0x01ffc9a780ac58cd00000000000000000000000000000000000000000000000000000000"

        /** The selector of ownerOf(uint256), which ERC-721 contracts older than ERC-165 answer too. */
        private const val OWNER_OF = "0x6352211e"

        private const val EMPTY_REPLY = 2

        /** The token of a permit. Its layout names an amount, so the contract is read as a token. */
        suspend fun ofPermit(reads: ContractReads, chain: EvmChain, contract: String): ApprovalToken = try {
            val token = CustomTokenLookup.lookup(ContractAnswers(reads), chain, contract)
            Named(token.symbol, token.decimals)
        } catch (e: IllegalArgumentException) {
            BaseUnits
        }

        /**
         * The token of an approve(address,uint256) call that names [number], or null when the contract holds NFTs or is not shown to be a token (no decimals(), and no ERC-165 or ownerOf answer that rules out an NFT is no token either). ERC-721 has the same call, with
         * a token ID where a token has an amount, so such a call is no spending approval and its number is never edited.
         */
        suspend fun ofApprove(reads: ContractReads, chain: EvmChain, contract: String, number: BigInteger): ApprovalToken? {
            val token = ofPermit(reads, chain, contract)
            // A contract with decimals() above 0 is a token. One with 0 decimals may be an NFT that has a decimals() too, so it is asked as well.
            if (token is Named && token.decimals > 0) return token
            val answers = ContractAnswers(reads)
            val erc721 = reply(answers, chain, contract, IS_ERC721)?.let { it.length > EMPTY_REPLY && it.drop(EMPTY_REPLY).any { c -> c != '0' } }
            if (erc721 == true) return null
            val owner = reply(answers, chain, contract, OWNER_OF + Abi.hex(Abi.word(number)).removePrefix("0x"))
            if (owner != null && owner.length > EMPTY_REPLY) return null
            // Warn unless shown clean: with no decimals() and no answer that shows an NFT or a token, nothing says the number is an amount.
            return token.takeIf { it is Named }
        }

        /** The reply of a read, or null when the contract reverts on it. */
        private suspend fun reply(reads: ContractReads, chain: EvmChain, contract: String, data: String): String? = try {
            reads.call(chain, contract, data)
        } catch (e: RpcFailure) {
            if (e.reason != RpcFailure.Reason.ERROR) throw e
            null
        }
    }

    /**
     * [reads] whose [RpcFailure.Reason.ERROR] means that the contract failed the call. A rejected key, another HTTP error, an answer that cannot be
     * read and another JSON-RPC error have that reason too in [EvmReads][app.lumio.evm.EvmReads], and say nothing about the contract.
     */
    private class ContractAnswers(private val reads: ContractReads) : ContractReads {
        override suspend fun call(chain: EvmChain, to: String, data: String): String = try {
            reads.call(chain, to, data)
        } catch (e: RpcFailure) {
            if (e.reason != RpcFailure.Reason.ERROR || (e.cause as? ProviderError.JsonRpcError)?.reverted == true) throw e
            throw RpcFailure(RpcFailure.Reason.UNREACHABLE, e.message.orEmpty(), e)
        }
    }
}
