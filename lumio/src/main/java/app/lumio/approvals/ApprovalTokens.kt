package app.lumio.approvals

import app.lensly.core.registry.Registry
import app.lumio.tokens.Token

/**
 * The token contracts whose approvals Lumio checks on one chain (#2762): the registry's tokens, the bundled default tokens and the owner's added
 * tokens of that chain, each once, in lower case and sorted, so the same set always reads the same.
 */
object ApprovalTokens {
    fun onChain(registry: Registry, defaults: List<Token>, custom: List<Token>, chainId: Long): List<String> =
        (registry.tokens().filter { it.chainId == chainId }.map { it.contract } + (defaults + custom).filter { it.chainId == chainId }.map { it.contract })
            .map { it.lowercase() }
            .distinct()
            .sorted()
}
