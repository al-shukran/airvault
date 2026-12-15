package app.lumio.market.sign

import com.sparrowwallet.hummingbird.UR

/**
 * A request whose sheet can change its bytes before the code is drawn, as an edited amount does: [chosen] is the one that Lensly is shown and that
 * its reply is checked against. It changes only while the sheet is on screen.
 */
class EditableRequest(var chosen: LenslyRequest) : LenslyRequest {
    override fun parts(requestId: ByteArray): List<String> = chosen.parts(requestId)

    override fun signature(requestId: ByteArray, reply: UR): ByteArray = chosen.signature(requestId, reply)
}
