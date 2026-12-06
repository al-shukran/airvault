package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.abi.AbiValue
import app.airvault.abi.DecodedParam
import app.airvault.abi.WhitelistParam
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class CheckedArgumentsTest {
    @Test
    fun aCallerChangingItsListAfterOfDoesNotChangeTheArguments() {
        val amount = DecodedParam(WhitelistParam("amount", "uint256"), AbiValue.Word(word(7)))
        val arguments = mutableListOf(amount)
        val checked = assertNotNull(CheckedArguments.of(arguments, calldataOf(listOf(amount))))
        arguments.clear()
        assertEquals(listOf(amount), checked.arguments)
    }

    @Test
    fun aCallerChangingANestedItemListAfterOfDoesNotChangeTheArguments() {
        val items = mutableListOf<AbiValue>(AbiValue.Word(word(1)), AbiValue.Word(word(2)))
        val amounts = DecodedParam(WhitelistParam("amounts", "uint256[]"), AbiValue.Items(items))
        val checked = assertNotNull(CheckedArguments.of(listOf(amounts), calldataOf(listOf(amounts))))
        items.removeAt(0)
        items.add(AbiValue.Word(word(3)))
        assertEquals(listOf(AbiValue.Word(word(1)), AbiValue.Word(word(2))), (checked.arguments[0].value as AbiValue.Items).items)
    }

    @Test
    fun aCallerChangingTheCalldataAfterOfDoesNotChangeTheArguments() {
        val amount = DecodedParam(WhitelistParam("amount", "uint256"), AbiValue.Word(word(7)))
        val calldata = calldataOf(listOf(amount))
        val checked = assertNotNull(CheckedArguments.of(listOf(amount), calldata))
        calldata[calldata.size - 1] = 1
        assertContentEquals(calldataOf(listOf(amount)), checked.calldata)
    }

    /** The calldata of [params]: a four-byte selector, then the arguments that encode to [params]. */
    private fun calldataOf(params: List<DecodedParam>): ByteArray = byteArrayOf(9, 9, 9, 9) + checkNotNull(AbiDecoder.encode(params))

    private fun word(value: Int): String = value.toString(16).padStart(64, '0')
}
