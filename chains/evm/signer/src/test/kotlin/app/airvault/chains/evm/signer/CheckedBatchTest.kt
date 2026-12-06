package app.airvault.chains.evm.signer

import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class CheckedBatchTest {
    @Test
    fun aCallerChangingItsListAfterOfDoesNotChangeTheBatch() {
        val transfer = checkNotNull(ContractCall.Transfer(SPENDER, BigInteger.TEN).encode())
        val calls = mutableListOf(InnerCall(TARGET, true, BigInteger.ZERO, transfer, null, null))
        val calldata = checkNotNull(encodeMulticall(MulticallShape.AGGREGATE3_VALUE, null, calls))
        val checked = assertNotNull(CheckedBatch.of(Multicall(null, calls), calldata))
        val before = checked.batch.calls.toList()
        calls.add(InnerCall(TARGET, false, BigInteger.ONE, transfer, null, null))
        calls.removeAt(0)
        assertEquals(before, checked.batch.calls)
    }

    private companion object {
        const val SPENDER = "0x1111111111111111111111111111111111111111"
        const val TARGET = "0x2222222222222222222222222222222222222222"
    }
}
