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
 * Lensly's side of the router oracle (FS-660, EXECUTED evidence). The file router-oracle-cases.tsv holds real calldata and, for each,
 * what the real router does (`real`, checked against mainnet bytecode by scripts/ci/router-oracle.py) and what Lensly shows (`lensly`,
 * checked here). A case shows the leftover DANGER exactly when the call leaves coin in the real router.
 */
class RouterOracleCasesTest {
    private class Case(val name: String, val router: String, val value: BigInteger, val real: String, val lensly: String, val calldata: String)

    private val cases = checkNotNull(javaClass.getResource("/router-oracle-cases.tsv")).readText().lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }
        .map { Case(it[0], it[1], BigInteger(it[2]), it[3], it[4], it[6]) }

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

    @Test
    fun aCaseShowsTheDangerExactlyWhenTheRealRouterKeepsCoin() {
        for (case in cases) {
            assertTrue(case.real == "stays" || case.real == "empty", "${case.name}: real is '${case.real}'")
            assertTrue(case.lensly in READ, "${case.name}: lensly is '${case.lensly}', which says nothing about the leftover warning")
            assertEquals(case.real == "stays", case.lensly == "danger", "${case.name}: real ${case.real}, lensly ${case.lensly}")
        }
    }

    private companion object {
        const val SELECTOR_CHARS = 10
        const val MINIMUM_CASES = 18
        val READ = setOf("danger", "caution", "clean")
    }
}
