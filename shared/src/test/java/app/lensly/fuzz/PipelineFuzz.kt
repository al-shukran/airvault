package app.lensly.fuzz

import app.airvault.core.model.Approval
import app.airvault.core.model.Review
import app.airvault.core.model.checkLabels
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.ScopedKeyAccess
import app.airvault.core.signer.SignerApp
import app.airvault.core.signer.canonicalBytes
import app.lensly.app.export.partsOf
import app.lensly.chains.signerRegistry
import app.lensly.core.btc.BitcoinVectors
import app.lensly.core.parse.InProcessParser
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.ParserWire
import app.lensly.core.parse.ScanReply
import app.lensly.core.ur.DEFAULT_MAX_FRAGMENT
import app.lensly.core.ur.framesOf
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.WalletKeyAccess
import com.sparrowwallet.hummingbird.UR
import kotlin.test.assertContentEquals

/** How far a sign-flow target took an input. Each target has a test that its seeds reach [SIGNED], so a seed that goes stale is seen. */
internal enum class Reach { REFUSED, PARSED, REVIEWED, SIGNED }

/**
 * The front and the back of the sign-flow targets: a scan as the Parser Sandbox reads it, and the approval and key access of the signing
 * path. The wallet is the public "abandon ... about" BIP39 test vector, so no key here holds funds.
 */
internal object PipelineFuzz {
    val seed: ByteArray = BitcoinVectors.seed()
    const val ACCOUNTS = 1
    val masterFingerprint: Int = HdWallet(seed).masterFingerprint

    /** A scanned request is a few kilobytes. A larger input only spends the time budget on UR framing. */
    private const val MAX_INPUT_BYTES = 16 * 1024

    /**
     * What the sandbox says about a scan of [cbor] as a UR of [urType], or null for an input that makes no scan. The chain app's parser is
     * called on its own first: the sandbox turns a parser that throws into a refusal, and the parser's contract is that it never throws.
     * The reply must also cross the sandbox wire unchanged.
     */
    fun scan(urType: String, cbor: ByteArray): ScanReply? {
        if (cbor.isEmpty() || cbor.size > MAX_INPUT_BYTES) return null
        signerRegistry.byRequestType(urType)?.parser?.parse(urType, cbor, ParserLimits())
        val reply = InProcessParser.scan(partsOf(framesOf(UR(urType, cbor), DEFAULT_MAX_FRAGMENT)))
        val wire = ParserWire.encodeScanReply(reply)
        assertContentEquals(wire, ParserWire.encodeScanReply(ParserWire.decodeScanReply(wire)))
        return reply
    }

    /** The request the app takes from that scan, or null when it is refused. */
    fun request(urType: String, cbor: ByteArray): AppRequest? = (scan(urType, cbor) as? ScanReply.App)?.request

    /** The approval of [review] with every check ticked, bound to the bytes of [request], or null when a warning stops signing. */
    fun approve(review: Review, request: AppRequest, account: Int?): Approval? =
        Approval.of(review, review.checkLabels().toSet(), "wallet", account, request.canonicalBytes())

    /** The wallet's keys, scoped to the paths of [app] as the sign flow scopes them. */
    fun keys(app: SignerApp<*>): KeyAccess = ScopedKeyAccess(app.manifest.keys, WalletKeyAccess(seed, ACCOUNTS))
}
