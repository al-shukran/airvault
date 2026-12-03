package app.airvault.chains.evm.signer

import kotlin.test.Test
import kotlin.test.assertIs

/** A typed message with one string member; [contents] goes into the JSON as it is, a plain character or an escape. */
private fun document(contents: String): ByteArray {
    val json = """{"types":{"Mail":[{"name":"contents","type":"string"}]},"primaryType":"Mail","domain":{"chainId":1},""" +
        """"message":{"contents":"$contents"}}"""
    return json.toByteArray(Charsets.UTF_8)
}

/** [document] with its placeholder replaced by the raw bytes of one lone surrogate, which strict UTF-8 never writes. */
private fun withRawBytes(surrogate: ByteArray): ByteArray {
    val plain = document("XQX")
    val at = String(plain, Charsets.ISO_8859_1).indexOf("XQX")
    return plain.copyOfRange(0, at) + surrogate + plain.copyOfRange(at + 3, plain.size)
}

class TypedDataParserSurrogateTest {
    @Test
    fun aLoneSurrogateIsRefusedWhetherItIsWrittenRawOrEscaped() {
        assertIs<TypedDataParser.Result.Ok>(TypedDataParser.parse(document("XQX")))

        val highSurrogate = byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte())
        val lowSurrogate = byteArrayOf(0xED.toByte(), 0xB0.toByte(), 0x80.toByte())
        assertIs<TypedDataParser.Result.Rejected>(TypedDataParser.parse(withRawBytes(highSurrogate)))
        assertIs<TypedDataParser.Result.Rejected>(TypedDataParser.parse(withRawBytes(lowSurrogate)))

        // The escaped low surrogate. The escaped high one is aLoneSurrogateEscapeIsRefused in
        // shared/src/test/java/app/lensly/core/evm/TypedDataParserTest.kt.
        assertIs<TypedDataParser.Result.Rejected>(TypedDataParser.parse(document("""\uDC00""")))
    }
}
