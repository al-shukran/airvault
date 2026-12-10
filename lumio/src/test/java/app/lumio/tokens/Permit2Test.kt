package app.lumio.tokens

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The Permit2 calls of #3341, byte for byte as `cast calldata` (Foundry) writes them, and the allowance reply of Permit2's Ethereum deployment
 * (0x000000000022D473030F116dDEE9F6B43aC78BA3, read on 2026-12-11): a Universal Router allowance of the largest amount until the largest expiration.
 */
class Permit2Test {
    private val owner = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val usdc = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
    private val spender = "0x1111111111111111111111111111111111111111"

    @Test
    fun theAllowanceReadIsAllowanceOfOwnerTokenAndSpender() {
        assertEquals(
            "0x927da105" + "0000000000000000000000009858effd232b4033e47d90003d41ec34ecaeda94" +
                "000000000000000000000000a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" + "0000000000000000000000001111111111111111111111111111111111111111",
            Permit2.allowance(owner, usdc, spender).lowercase(),
        )
    }

    @Test
    fun theRevokeIsApproveOfTokenSpenderZeroAndZero() {
        assertEquals(
            "0x87517c45" + "000000000000000000000000a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48" +
                "0000000000000000000000001111111111111111111111111111111111111111" + "0".repeat(128),
            Permit2.revoke(usdc, spender).lowercase(),
        )
    }

    @Test
    fun anAllowanceReplyReadsItsAmountAndExpiration() {
        val reply = "0x000000000000000000000000ffffffffffffffffffffffffffffffffffffffff" +
            "0000000000000000000000000000000000000000000000000000ffffffffffff" +
            "0000000000000000000000000000000000000000000000000000000000000001"
        assertEquals(Permit2.Allowance(BigInteger.TWO.pow(160) - BigInteger.ONE, (1L shl 48) - 1), Permit2.allowanceOf(reply))
    }

    @Test
    fun anAllowanceReplyOfAnotherSizeOrOutOfRangeIsRefused() {
        val word = { value: BigInteger -> "%064x".format(value) }
        val ok = word(BigInteger.ONE)
        val refused = listOf(
            "0x",
            "0x" + ok + ok,
            "0x" + ok + ok + ok + ok,
            // An amount of 2^160, an expiration of 2^48 and a nonce of 2^48 do not fit their types.
            "0x" + word(BigInteger.TWO.pow(160)) + ok + ok,
            "0x" + ok + word(BigInteger.TWO.pow(48)) + ok,
            "0x" + ok + ok + word(BigInteger.TWO.pow(48)),
        )
        for (reply in refused) assertThrows(reply, AbiException::class.java) { Permit2.allowanceOf(reply) }
    }
}
