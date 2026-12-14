package app.lumio.market.positions

import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.tokens.Abi
import app.lumio.tokens.Multicall3
import app.lumio.tokens.Reply

/** One inner call of a Multicall3 request: the contract and the call data, both lowercase. */
internal data class Inner(val to: String, val data: String)

/** One recorded answer: whether the call succeeded, and its return data as hex without 0x. */
internal data class Answer(val success: Boolean, val data: String)

/** The calls of an aggregate3 request, read back from its call data. */
internal fun innerCalls(request: String): List<Inner> {
    val bytes = Abi.bytes("0x" + request.removePrefix(Multicall3.AGGREGATE3))
    val base = Abi.index(bytes, 0)
    val count = Abi.index(bytes, base)
    val items = base + Abi.WORD
    return (0 until count).map { i ->
        val tuple = items + Abi.index(bytes, items + i * Abi.WORD)
        val at = tuple + Abi.index(bytes, tuple + 2 * Abi.WORD)
        val data = bytes.copyOfRange(at + Abi.WORD, at + Abi.WORD + Abi.index(bytes, at))
        val to = Abi.hex(bytes.copyOfRange(tuple + 12, tuple + Abi.WORD))
        Inner(to, Abi.hex(data))
    }
}

/** A chain that gives the answers recorded on Ethereum mainnet. A call that was not recorded fails the test. */
internal class RecordedChain(private val answers: Map<Inner, Answer>) : ContractReads {
    override suspend fun call(chain: EvmChain, to: String, data: String): String {
        check(chain.chainId == 1L && to == Multicall3.ADDRESS) { "An unexpected call: $to on chain ${chain.chainId}." }
        return Reply.aggregate(innerCalls(data).map { val answer = checkNotNull(answers[it]) { "Not recorded: $it" }; answer.success to answer.data })
    }

    companion object {
        /** The recording `lending/<name>.tsv`: the contract, the call data, 1 for success, and the return data, tab separated. */
        fun load(name: String): Map<Inner, Answer> = checkNotNull(RecordedChain::class.java.getResourceAsStream("/lending/$name.tsv"))
            .bufferedReader().readLines().filterNot { it.startsWith("#") }.associate { line ->
                val (to, data, success, result) = line.split("\t")
                Inner(to, data) to Answer(success == "1", result)
            }
    }
}
