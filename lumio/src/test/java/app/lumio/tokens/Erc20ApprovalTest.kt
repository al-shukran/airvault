package app.lumio.tokens

import app.airvault.chains.evm.signer.ContractCall
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import org.junit.Test
import org.web3j.abi.FunctionEncoder
import org.web3j.abi.TypeReference
import org.web3j.abi.datatypes.Address
import org.web3j.abi.datatypes.Function
import org.web3j.abi.datatypes.Type
import org.web3j.abi.datatypes.generated.Uint256
import org.web3j.crypto.Hash
import org.web3j.utils.Numeric

/**
 * The allowance read and the approve call that Token Approvals (#2762) builds on. The selectors and the event topic are recomputed from their
 * signature text; each encoding is pinned to fixed words, checked against web3j's encoder, and the approve is read back by Lensly's decoder.
 */
class Erc20ApprovalTest {
    /** The EIP-55 example address, used as the owner. */
    private val owner = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"

    /** The Uniswap Permit2 address, used as the spender. */
    private val spender = "0x000000000022D473030F116dDEE9F6B43aC78BA3"

    private val ownerWord = "00".repeat(12) + "5aaeb6053f3e94c9b9a09f33669435e7ef1beaed"
    private val spenderWord = "00".repeat(12) + "000000000022d473030f116ddee9f6b43ac78ba3"
    private val max = BigInteger.ONE.shiftLeft(256) - BigInteger.ONE

    @Test
    fun theSelectorsAndTheTopicAreTheHashesOfTheirSignatures() {
        // sha3String returns 0x and 64 hex digits; a selector is the first 0x and eight of them, the topic is all of it.
        assertEquals("0xdd62ed3e", Erc20.ALLOWANCE)
        assertEquals("0x095ea7b3", Erc20.APPROVE)
        assertEquals(Erc20.ALLOWANCE, Hash.sha3String("allowance(address,address)").take(10))
        assertEquals(Erc20.APPROVE, Hash.sha3String("approve(address,uint256)").take(10))
        assertEquals(Erc20.APPROVAL_TOPIC, Hash.sha3String("Approval(address,address,uint256)"))
    }

    @Test
    fun anAllowanceReadIsTheSelectorThenTheOwnerAndTheSpenderAsWords() {
        assertEquals("0xdd62ed3e" + ownerWord + spenderWord, Erc20.allowance(owner, spender))
    }

    @Test
    fun aRevokeIsTheApproveSelectorThenTheSpenderAndAZeroWord() {
        assertEquals("0x095ea7b3" + spenderWord + "0".repeat(64), Erc20.approve(spender, BigInteger.ZERO))
    }

    @Test
    fun anApproveOf125USDCPutsTheAmountInTheSecondWord() {
        // 12.5 USDC is 12,500,000 base units at six decimals: 0xbebc20.
        assertEquals("0x095ea7b3" + spenderWord + "0".repeat(58) + "bebc20", Erc20.approve(spender, BigInteger.valueOf(12_500_000)))
    }

    @Test
    fun theCallDataAgreesWithWeb3jsAbiEncoder() {
        val read = FunctionEncoder.encode(
            Function("allowance", listOf<Type<*>>(Address(owner), Address(spender)), emptyList<TypeReference<*>>()),
        )
        assertEquals(read, Erc20.allowance(owner, spender))
        for (amount in listOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.TEN.pow(18), max)) {
            val reference = FunctionEncoder.encode(
                Function("approve", listOf<Type<*>>(Address(spender), Uint256(amount)), emptyList<TypeReference<*>>()),
            )
            assertEquals(reference, Erc20.approve(spender, amount), "amount $amount")
        }
    }

    @Test
    fun lenslyReadsTheRevokeBackAsAnApproveOfZeroToTheSameSpender() {
        val call = assertIs<ContractCall.Approve>(ContractCall.decode(Numeric.hexStringToByteArray(Erc20.approve(spender, BigInteger.ZERO))))

        assertEquals(spender.lowercase(), call.spender)
        assertEquals(BigInteger.ZERO, call.value)
    }

    @Test
    fun anAllowanceAnswerOfOneWordReadsAsItsAmount() {
        assertEquals(BigInteger.ZERO, Erc20.allowanceOf("0x" + "0".repeat(64)))
        assertEquals(BigInteger.valueOf(12_500_000), Erc20.allowanceOf("0x" + "0".repeat(58) + "bebc20"))
        assertEquals(max, Erc20.allowanceOf("0x" + "f".repeat(64)))
    }

    @Test
    fun anAllowanceAnswerThatIsNotExactlyOneWordIsRefused() {
        for (reply in listOf("0x", "0x" + "00".repeat(31), "0x" + "00".repeat(33), "0x" + "00".repeat(64), "0x" + "0".repeat(63), "0xzz")) {
            assertFailsWith<AbiException>("reply $reply") { Erc20.allowanceOf(reply) }
        }
    }

    @Test
    fun anAddressThatIsNotAnAddressIsRefused() {
        assertEquals("Not an EVM address.", runCatching { Erc20.allowance("0x1234", spender) }.exceptionOrNull()?.message)
        assertEquals("Not an EVM address.", runCatching { Erc20.allowance(owner, "0x1234") }.exceptionOrNull()?.message)
        assertEquals("Not an EVM address.", runCatching { Erc20.approve("0x1234", BigInteger.ZERO) }.exceptionOrNull()?.message)
    }
}
