package app.airvault.abi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * [AbiTypes] refuses a fixed array of a dynamic type, which web3j's encoder lays out unlike the Solidity ABI spec, and keeps every shape
 * Lensly uses (FS-656). A fixed array of a static tuple parses: web3j lays it out as the spec does ([AbiEncodingDifferentialTest]).
 */
class AbiTypesWeb3jShapesTest {

    @Test
    fun aFixedArrayOfADynamicTypeIsRefused() {
        for (type in listOf("string[2]", "bytes[1]", "uint256[][2]", "(uint256,bytes)[2]", "(address,bytes[])[3]", "((uint256,string),address)[2]")) {
            assertNull(AbiTypes.parse(type), type)
        }
    }

    @Test
    fun aFixedArrayOfStaticTuplesParses() {
        for (type in listOf("(uint256,uint256)[2]", "(address)[1]", "((uint256,bool),address)[2]", "(uint256,uint256)[2][]")) {
            assertEquals(type, AbiTypes.parse(type)?.canonical, type)
        }
    }

    @Test
    fun aFixedArrayOrAStaticTupleOfMoreThan32ItemsIsRefused() {
        assertNull(AbiTypes.parse("uint256[33]"))
        assertNull(AbiTypes.parse(List(33) { "uint256" }.joinToString(",", "(", ")")))
        assertEquals("uint256[32]", AbiTypes.parse("uint256[32]")?.canonical)
        val wide = List(32) { "uint256" }.joinToString(",", "(", ")")
        assertEquals(wide, AbiTypes.parse(wide)?.canonical)
        val dynamic = (List(32) { "uint256" } + "bytes").joinToString(",", "(", ")")
        assertEquals(dynamic, AbiTypes.parse(dynamic)?.canonical, "a dynamic tuple has no field limit")
    }

    @Test
    fun aSignatureWithARefusedShapeIsRefused() {
        assertNull(AbiTypes.signature("f(string[2])"))
        assertNull(AbiTypes.signature("f(address,(uint256,bytes)[2],bytes)"))
    }

    @Test
    fun aSignatureWithAFixedArrayOfStaticTuplesParses() {
        val (name, types) = assertNotNull(AbiTypes.signature("f(address,(uint256,uint256)[2],bytes)"))
        assertEquals("f", name)
        assertEquals(listOf("address", "(uint256,uint256)[2]", "bytes"), types.map { it.canonical })
    }

    @Test
    fun everyShapeLenslyUsesStillParses() {
        val inUse = listOf(
            "address", "bool", "bytes", "string", "bytes32", "bytes32[]", "bytes[]", "address[]", "uint8", "uint16", "uint24", "uint48",
            "uint128", "uint160", "uint256", "int24", "uint256[]", "(bytes,address,uint256,uint256)", "(address,bytes)[]",
            "(address,bool,bytes)[]", "(address,bool,uint256,bytes)[]", "(address,address,uint160,address)[]",
            "(address,address,uint24,address,uint256,uint256,uint160)", "((address,uint160,uint48,uint48)[],address,uint256)",
            "((address,uint160,uint48,uint48),address,uint256)", "(address,(address,uint24,int24,address,bytes)[],uint128,uint128)",
            "((address,address,uint24,int24,address),bool,uint128,uint128,bytes)",
            // Fixed arrays of static words and of static fixed arrays: web3j lays these out as the spec does.
            "bytes32[2]", "address[2]", "uint256[2][2]", "uint256[2][]", "(uint256[2],bytes)",
        )
        for (type in inUse) assertEquals(type, AbiTypes.parse(type)?.canonical, type)
    }
}
