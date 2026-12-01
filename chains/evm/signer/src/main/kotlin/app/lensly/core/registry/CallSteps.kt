package app.lensly.core.registry

import app.airvault.abi.DecodedParam
import java.math.BigInteger

/** The line a call shows when Lensly recognises it but cannot read its arguments, so the raw arguments stay the only account of it. */
internal const val UNREADABLE_CALL = "Lensly cannot read this call. Its raw arguments are shown under Details."

/**
 * The human-readable steps of an approved call that Lensly describes, and the warnings its steps raise. [lines] are the steps in the
 * order the contract or router runs them, one plain sentence each. [warnings] go to the review's warning list, so a step Lensly cannot
 * read is never shown without a warning. [addresses] are the other accounts the steps pay, which the review shows as address rows.
 * [leavesInRouter] is set when a router step leaves ETH or tokens in the router that no later step takes out, so the review warns of it as a DANGER.
 */
data class CallSteps(
    val lines: List<String>,
    val warnings: List<String>,
    val addresses: List<String> = emptyList(),
    val leavesInRouter: Boolean = false,
    /**
     * Whether a describer produced these steps, the island accepted them, and they have a line, so the call is shown as described. Steps
     * that are warnings only keep the review's "cannot read" caution and its tick.
     */
    val described: Boolean = false,
    /** The caution rows of the values these steps leave unshown, in signed order (see [StepLedger.unshownRows]). */
    val unshown: List<String> = emptyList(),
    /**
     * The commands of a router call that Lensly does not read, each as its 0x hex. The review shows each one as its own caution with a check
     * the owner ticks, so that caution is not one of [warnings].
     */
    val unreadCommands: List<String> = emptyList(),
) {
    companion object {
        /**
         * The steps of the approved call with [selector] and [signature] to [contract] on [chainId], whose decoded arguments are [params]
         * as the sandbox read them. [from] is the signing address, [caller] the address the contract sees as its message sender (the batch
         * contract inside a batch), and [value] the native amount the call sends. The steps are shown only when the island (FS-660) finds
         * that they have a line, read or exempt every decoded value, and keep the amounts they leave in the router within the island's
         * limits (FS-660 POST-5 and POST-6). Otherwise, and when no describer or network applies, the call is shown as [UNREADABLE_CALL]
         * with its raw arguments.
         */
        fun describe(
            registry: Registry,
            chainId: Long,
            contract: String,
            selector: String,
            signature: String,
            from: String,
            value: BigInteger,
            params: List<DecodedParam>,
            caller: String = from,
        ): CallSteps {
            val ledger = StepLedger()
            val router = RouterLog()
            val steps = registry.network(chainId)?.let { network ->
                try {
                    val call = StepCall(
                        registry,
                        network,
                        contract.lowercase(),
                        from.lowercase(),
                        value,
                        params,
                        caller.lowercase(),
                        router = router,
                        ledger = ledger,
                    )
                    UniversalRouterSteps.describe(call, selector.lowercase(), signature)
                        ?: SwapRouterSteps.describe(call, selector.lowercase(), signature)
                        ?: ProtocolSteps.describe(call, selector.lowercase(), signature)
                        ?: BulkerSteps.describe(call, selector.lowercase(), signature)
                        ?: CowSteps.describe(call, selector.lowercase(), signature)
                } catch (e: RuntimeException) {
                    // An approved call whose arguments do not have the shape its entry names is unreadable, not a crash in the sign flow.
                    null
                }
            }
            val verdict = ledger.verdict(
                described = steps != null,
                lineCount = steps?.lines?.size ?: 0,
                // An unread command is one warning for the island, even though the review shows it apart from [CallSteps.warnings].
                warningCount = steps?.let { it.warnings.size + it.unreadCommands.size } ?: 0,
            )
            // The island refuses a router log that needs more tokens than it holds, a sum beyond 320 bits, or a malformed log (FS-660).
            val refused = (router.report(NATIVE_COIN) and (RouterLog.OVERFLOW or RouterLog.MALFORMED)) != 0
            return steps?.takeIf { verdict == 0 && !refused }
                ?.let { it.copy(described = it.lines.isNotEmpty(), unshown = ledger.unshownRows()) }
                ?: CallSteps(listOf(UNREADABLE_CALL), emptyList())
        }
    }
}
