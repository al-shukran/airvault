package app.lumio.evm

import app.lensly.core.ur.UrScanner
import com.sparrowwallet.hummingbird.UR

/** What one scanned text did to a scan of Lensly's signature. */
sealed interface SignatureStep {
    /** A frame of an animated code was read. [fraction] is how much of the code is in, from 0 to 1, and [received] of [expected] parts are in. */
    data class Reading(val fraction: Float, val received: Int, val expected: Int) : SignatureStep

    /** The code is whole. What it says is checked when the signature is applied to the send. */
    class Complete(val ur: UR) : SignatureStep

    /** A part's checksum failed, so the code cannot be read. The scan takes no more text: the caller starts a new scan. */
    data object Refused : SignatureStep

    /**
     * An animated code is partly read, and the text is not one of its frames: another code, or a single-part one. The scan goes on with the code
     * it is reading, and the owner can start a new [SignatureScan] (issue #3695).
     */
    data object NotPart : SignatureStep

    /** The text changes nothing: no animated code is partly read, or the code is already whole. */
    data object Ignored : SignatureStep
}

/**
 * Reads one signature code from the camera's text: a single QR code, or the frames of an animated one, in any order. The frames go through
 * the shared [UrScanner]. Once the code is whole, later text is ignored.
 */
class SignatureScan {
    private val scanner = UrScanner()
    private var finished = false

    fun onText(text: String): SignatureStep {
        if (finished) return SignatureStep.Ignored
        if (!scanner.receive(text)) return if (scanner.expectedParts > 0) SignatureStep.NotPart else SignatureStep.Ignored
        if (scanner.failed) {
            finished = true
            return SignatureStep.Refused
        }
        val ur = scanner.result() ?: return SignatureStep.Reading(scanner.progress.toFloat(), scanner.receivedParts, scanner.expectedParts)
        finished = true
        return SignatureStep.Complete(ur)
    }
}
