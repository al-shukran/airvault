package app.lumio.market.sign

import app.lumio.market.sign.message.SignBytes
import com.sparrowwallet.hummingbird.UR

/**
 * A request whose sheet can change its bytes before the code is drawn, as an edited amount does: [chosen] is the one that Lensly is shown and that
 * its reply is checked against. It changes only while the sheet is on screen.
 */
class EditableRequest(var chosen: LenslyRequest) : LenslyRequest {
    override fun parts(requestId: ByteArray): List<String> = chosen.parts(requestId)

    override fun signature(requestId: ByteArray, reply: UR): ByteArray = chosen.signature(requestId, reply)
}

/** A message or typed data as a request of the hand-off. */
class BytesRequest(private val bytes: SignBytes) : LenslyRequest {
    override fun parts(requestId: ByteArray): List<String> = bytes.parts(requestId)

    override fun signature(requestId: ByteArray, reply: UR): ByteArray = bytes.signature(requestId, reply)
}
