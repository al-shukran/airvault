package app.lensly.core.registry

import app.airvault.core.islands.BatchSum
import app.airvault.core.islands.Islands
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test

/**
 * The batch sum the island decides (FS-660 P3.13, islands/src/batch_sum.rs): a Multicall3 batch is funded only when its call values sum
 * exactly to the value sent. The amounts travel to the island as 32 big-endian bytes each.
 */
class BatchSumTest {
    @Test
    fun theIslandSumsExactlyAndRefusesASumThatWraps() {
        assertEquals(BatchSum.Equal, Islands.routerBatchSum(listOf(BigInteger.ONE, BigInteger.TWO).toUint256Words(), BigInteger.valueOf(3).toUint256()))
        assertEquals(BatchSum.NotEqual, Islands.routerBatchSum(listOf(MAX_UINT256, BigInteger.TWO).toUint256Words(), BigInteger.ONE.toUint256()))
        assertEquals(BatchSum.Equal, Islands.routerBatchSum(emptyList<BigInteger>().toUint256Words(), BigInteger.ZERO.toUint256()))
    }

    @Test
    fun anAmountIsItsThirtyTwoBigEndianBytes() {
        assertContentEquals(ByteArray(32), BigInteger.ZERO.toUint256())
        assertContentEquals(ByteArray(32).also { it[31] = 1 }, BigInteger.ONE.toUint256())
        // 2^255 has 33 bytes with a sign byte first, and its word is the 32 bytes after that byte.
        assertContentEquals(ByteArray(32).also { it[0] = 0x80.toByte() }, BigInteger.ONE.shiftLeft(255).toUint256())
        assertContentEquals(ByteArray(32) { 0xFF.toByte() }, MAX_UINT256.toUint256())
    }

    @Test
    fun aNegativeAmountOrOneWiderThan256BitsHasNoWord() {
        assertFailsWith<IllegalArgumentException> { BigInteger.ONE.negate().toUint256() }
        assertFailsWith<IllegalArgumentException> { BigInteger.ONE.shiftLeft(256).toUint256() }
    }

    @Test
    fun aListOfAmountsIsTheirWordsOneAfterAnother() {
        val words = listOf(BigInteger.ONE, MAX_UINT256).toUint256Words()

        assertContentEquals(BigInteger.ONE.toUint256(), words.copyOfRange(0, 32))
        assertContentEquals(MAX_UINT256.toUint256(), words.copyOfRange(32, 64))
    }

    private companion object {
        val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
    }
}
