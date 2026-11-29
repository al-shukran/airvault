package app.airvault.core.signer

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * The one encoding of this request that an approval is bound to (#656): its header field by field, then its body. A text or byte field is
 * preceded by its length, a list by its count, and an optional value by a presence flag. Two requests therefore share an encoding only when
 * every field of the header and the body is the same.
 */
fun AppRequest.canonicalBytes(): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        out.writeBlock(header.app.value.toByteArray(Charsets.UTF_8))
        out.writeBlock(header.chain.caip2.toByteArray(Charsets.UTF_8))
        out.writeInt(header.kind.wire)
        out.writeInt(header.signers.size)
        for (signer in header.signers) {
            out.writeOptionalInt(signer.fingerprint)
            out.writeInt(signer.path.size)
            for (step in signer.path) {
                out.writeInt(step.index)
                out.writeBoolean(step.hardened)
            }
        }
        out.writeOptionalBlock(header.requestId)
        out.writeBlock(body)
    }
    return bytes.toByteArray()
}

private fun DataOutputStream.writeBlock(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

private fun DataOutputStream.writeOptionalBlock(bytes: ByteArray?) {
    writeBoolean(bytes != null)
    if (bytes != null) writeBlock(bytes)
}

private fun DataOutputStream.writeOptionalInt(value: Int?) {
    writeBoolean(value != null)
    if (value != null) writeInt(value)
}
