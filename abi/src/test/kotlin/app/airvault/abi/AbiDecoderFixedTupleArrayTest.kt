package app.airvault.abi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A whitelisted call with a fixed array of static tuples is decoded field by field, not refused (#2330). */
class AbiDecoderFixedTupleArrayTest {

    @Test
    fun aCallWithAFixedArrayOfStaticTuplesIsDecoded() {
        val params = listOf(
            WhitelistParam("to", "address"),
            WhitelistParam("pairs", "(uint256,uint256)[2]"),
            WhitelistParam("data", "bytes"),
        )
        // f(address,(uint256,uint256)[2],bytes): the address, the four words of the array in place, the offset of the bytes (6 words),
        // then the bytes' length and its padded data.
        val calldata = hex("12345678") + word("1111111111111111111111111111111111111111") + word("1") + word("2") + word("3") +
            word("4") + word("c0") + word("3") + hex("abcdef" + "00".repeat(29))
        val decoded = assertIs<CallDecode.Ok>(AbiDecoder.decode(calldata, params))
        val values = decoded.params.map { it.value }
        assertEquals(AbiValue.Word("1111111111111111111111111111111111111111".padStart(64, '0')), values[0])
        assertEquals(
            AbiValue.Items(
                listOf(
                    AbiValue.Items(listOf(AbiValue.Word("1".padStart(64, '0')), AbiValue.Word("2".padStart(64, '0')))),
                    AbiValue.Items(listOf(AbiValue.Word("3".padStart(64, '0')), AbiValue.Word("4".padStart(64, '0')))),
                ),
            ),
            values[1],
        )
        assertEquals(AbiValue.Dynamic("abcdef"), values[2])
    }

    private fun word(hex: String): ByteArray = hex(hex.padStart(64, '0'))

    private fun hex(hex: String): ByteArray = hexBytesOrNull(hex)!!
}
