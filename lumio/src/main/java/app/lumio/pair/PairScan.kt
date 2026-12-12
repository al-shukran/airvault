package app.lumio.pair

import app.lensly.app.export.PairingPayload
import app.lensly.core.ur.UrScanner

/** What one scanned text did to a pairing scan. */
sealed interface ScanStep {
    /**
     * A frame of an animated code was read. [fraction] is how much of the code is in, from 0 to 1, and [received] of about [expected] parts are in.
     */
    data class Reading(val fraction: Float, val received: Int, val expected: Int) : ScanStep

    /** The code is whole, and it is a pairing. */
    data class Complete(val pairing: PairingPayload) : ScanStep

    /** The code is whole, and Lumio refuses it. The owner can scan again with a new [PairScan]. */
    data class Refused(val reason: String) : ScanStep

    /**
     * An animated code is partly read, and the text is not one of its frames: another code, or a single-part one. The scan goes on with the code
     * it is reading, and the owner can start a new [PairScan] (issue #3695).
     */
    data object NotPart : ScanStep

    /** The text changes nothing: no animated code is partly read, or the code is already whole. */
    data object Ignored : ScanStep
}

/**
 * Reads one pairing code from the camera's text: a single QR code, or the frames of an animated one, in any order. The frames go through
 * the shared [UrScanner], which refuses a frame that breaks its limits. Once the code is whole, [onText] ignores what comes next.
 */
class PairScan {
    private val scanner = UrScanner()
    private var finished = false

    fun onText(text: String): ScanStep {
        if (finished) return ScanStep.Ignored
        if (!scanner.receive(text)) return if (scanner.expectedParts > 0) ScanStep.NotPart else ScanStep.Ignored
        if (scanner.failed) {
            finished = true
            return ScanStep.Refused(PairImport.CANNOT_BE_READ)
        }
        val ur = scanner.result() ?: return ScanStep.Reading(scanner.progress.toFloat(), scanner.receivedParts, scanner.expectedParts)
        finished = true
        return try {
            ScanStep.Complete(PairImport.of(ur))
        } catch (e: IllegalArgumentException) {
            ScanStep.Refused(e.message ?: PairImport.NOT_A_PAIRING)
        } catch (e: RuntimeException) {
            // A check that is not a refusal must not escape the camera callback: the code is refused as not a pairing.
            ScanStep.Refused(PairImport.NOT_A_PAIRING)
        }
    }
}
