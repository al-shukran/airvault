package app.airvault.chains.evm.signer

import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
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

    @Test
    fun aCallerChangingCalldataBytesAfterOfDoesNotChangeTheBatch() {
        val transfer = checkNotNull(ContractCall.Transfer(SPENDER, BigInteger.TEN).encode())
        val calls = listOf(InnerCall(TARGET, true, BigInteger.ZERO, transfer, null, null))
        val calldata = checkNotNull(encodeMulticall(MulticallShape.AGGREGATE3_VALUE, null, calls))
        val checked = assertNotNull(CheckedBatch.of(Multicall(null, calls), calldata))
        val before = checked.batch.calls[0].calldata.copyOf()
        transfer.flipLastBit()
        assertContentEquals(before, checked.batch.calls[0].calldata)
        assertContentEquals(calldata, encodedOf(checked))
    }

    @Test
    fun aCallerChangingANestedBatchAfterOfDoesNotChangeTheBatch() {
        val transfer = checkNotNull(ContractCall.Transfer(SPENDER, BigInteger.TEN).encode())
        val nestedCalls = mutableListOf(InnerCall(null, null, null, transfer, null, null))
        val nestedCalldata = checkNotNull(encodeMulticall(MulticallShape.BYTES_ARRAY, null, nestedCalls))
        val calls = listOf(InnerCall(TARGET, true, BigInteger.ZERO, nestedCalldata, null, Multicall(null, nestedCalls)))
        val calldata = checkNotNull(encodeMulticall(MulticallShape.AGGREGATE3_VALUE, null, calls))
        val checked = assertNotNull(CheckedBatch.of(Multicall(null, calls), calldata))
        val expectedNested = nestedCalldata.copyOf()
        nestedCalls.clear()
        nestedCalldata.flipLastBit()
        assertEquals(1, checked.batch.calls[0].nested!!.calls.size)
        assertContentEquals(transfer, checked.batch.calls[0].nested!!.calls[0].calldata)
        assertContentEquals(expectedNested, checked.batch.calls[0].calldata)
        assertContentEquals(calldata, encodedOf(checked))
    }

    private fun encodedOf(checked: CheckedBatch): ByteArray =
        checkNotNull(encodeMulticall(checked.shape, checked.batch.deadline, checked.batch.calls))

    private fun ByteArray.flipLastBit() {
        this[size - 1] = (this[size - 1].toInt() xor 1).toByte()
    }

    private companion object {
        const val SPENDER = "0x1111111111111111111111111111111111111111"
        const val TARGET = "0x2222222222222222222222222222222222222222"
    }
}
