package app.lumio

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignRequestEncoder
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.wallet.AlgorandWallet
import app.lensly.app.export.partsOf
import app.lensly.ui.qr.AnimatedQr
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Requests whose codes ZXing's default search misses (#3840). Every frame of their Show page must read, and the request must come out of it. The seeds
 * fix the request ID and the payloads, so the codes are the same on every run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w411dp-h2000dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShownRequestTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun framesWhoseCodesTheDefaultSearchMissesStillRead() {
        val parts = mutableStateOf(listOf("UR:X/1-1/AA"))
        compose.setContent { LumenTheme { ClearAirTheme { AnimatedQr(parts = parts.value, modifier = Modifier.size(204.dp)) } } }
        for (seed in listOf(12, 49, 53)) {
            val random = Random(seed)
            val requestId = ByteArray(16).also { random.nextBytes(it) }
            val request = AlgoSignRequest(
                requestId = requestId,
                signData = ByteArray(215).also { random.nextBytes(it) },
                derivationPath = AlgorandWallet.pathOf(0),
                sourceFingerprint = 0x1234abcd,
                address = AlgoAddress.encode(ByteArray(32) { 0x2a }),
                origin = "Lumio",
                signType = AlgoSignType.TRANSACTION,
                cancelSignData = ByteArray(215).also { random.nextBytes(it) },
            )
            compose.runOnUiThread { parts.value = partsOf(AlgoSignRequestEncoder.encode(request)) }
            compose.waitForIdle()
            val shown = try {
                compose.shownRequest()
            } catch (failure: AssertionError) {
                throw AssertionError("seed $seed: ${failure.message}", failure)
            }
            val read = assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(shown)).request
            assertContentEquals(requestId, read.requestId, "seed $seed")
        }
    }
}
