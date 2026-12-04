package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

/**
 * Lensly's own verdicts for the router calls in router-verdict-cases.tsv: each case must show the verdict the file records.
 * A regression test of Lensly's code; no claim rests on it.
 */
class RouterVerdictCasesTest {
    private class Case(val name: String, val router: String, val value: BigInteger, val lensly: String, val calldata: String)

    private val cases = checkNotNull(javaClass.getResource("/router-verdict-cases.tsv")).readText().lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }
        .map { Case(it[0], it[1], BigInteger(it[2]), it[3], it[5]) }

    /** The router entry points the cases call, with the arguments their approved entries name. */
    private val entries = mapOf(
        "0xac9650d8" to ("multicall(bytes[])" to listOf(WhitelistParam("data", "bytes[]"))),
        "0x3593564c" to (
            "execute(bytes,bytes[],uint256)" to
                listOf(WhitelistParam("commands", "bytes"), WhitelistParam("inputs", "bytes[]"), WhitelistParam("deadline", "uint256"))
            ),
    )

    /** What Lensly shows for the leftover of [case], decoded as the sandbox decodes an approved call. */
    private fun shown(case: Case): String {
        val selector = case.calldata.take(SELECTOR_CHARS)
        val (signature, params) = entries.getValue(selector)
        val decoded = (AbiDecoder.decode(Numeric.hexStringToByteArray(case.calldata), params) as CallDecode.Ok).params
        val steps = CallSteps.describe(STEP_REGISTRY, 1, case.router, selector, signature, SIGNER, case.value, decoded)
        return when {
            !steps.described -> "unreadable"
            steps.leavesInRouter -> "danger"
            steps.mayStayInRouter -> "caution"
            else -> "clean"
        }
    }

    @Test
    fun lenslyShowsWhatTheFileSaysForEachCase() {
        assertTrue(cases.size >= MINIMUM_CASES, "the case file was not read: ${cases.size} cases")
        for (case in cases) assertEquals(case.lensly, shown(case), case.name)
    }

    private companion object {
        const val SELECTOR_CHARS = 10
        const val MINIMUM_CASES = 45
    }
}