package app.lensly.core.registry

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

/** Real swaps Lensly does not read (#2590 to #2592): each shows the leftover DANGER or no steps at all, never clean or caution. */
class RouterUnreadCasesTest {
    private class Case(val name: String, val router: String, val value: BigInteger, val sender: String, val lensly: String, val calldata: String)

    private val cases = checkNotNull(javaClass.getResource("/router-unread-cases.tsv")).readText().lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }
        .map { Case(it[0], it[1], BigInteger(it[2]), it[3], it[4], it[5]) }

    /** The router entry points the cases call, with the arguments their approved entries name. */
    private val entries = mapOf(
        "0x3593564c" to (
            "execute(bytes,bytes[],uint256)" to
                listOf(WhitelistParam("commands", "bytes"), WhitelistParam("inputs", "bytes[]"), WhitelistParam("deadline", "uint256"))
            ),
        "0x04e45aaf" to ("exactInputSingle($SINGLE)" to listOf(WhitelistParam("params", SINGLE))),
    )

    /** What Lensly shows for the leftover of [case], signed by its real sender, decoded as the sandbox decodes an approved call. */
    private fun shown(case: Case): String {
        val selector = case.calldata.take(SELECTOR_CHARS)
        val (signature, params) = entries.getValue(selector)
        val decode = AbiDecoder.decode(Numeric.hexStringToByteArray(case.calldata), params)
        if (decode !is CallDecode.Ok) return "unreadable"
        val decoded = decode.params
        val steps = CallSteps.describe(STEP_REGISTRY, 1, case.router, selector, signature, case.sender, case.value, decoded)
        return when {
            !steps.described -> "unreadable"
            steps.leavesInRouter -> "danger"
            steps.mayStayInRouter -> "caution"
            else -> "clean"
        }
    }

    @Test
    fun aSwapLenslyDoesNotReadNeverShowsCleanOrCaution() {
        assertTrue(cases.size >= MINIMUM_CASES, "the case file was not read: ${cases.size} cases")
        for (case in cases) {
            assertTrue(case.lensly == "danger" || case.lensly == "unreadable", "${case.name}: lensly is '${case.lensly}'")
            assertEquals(case.lensly, shown(case), case.name)
        }
    }

    private companion object {
        const val SELECTOR_CHARS = 10
        const val MINIMUM_CASES = 7
        const val SINGLE = "(address,address,uint24,address,uint256,uint256,uint160)"
    }
}
