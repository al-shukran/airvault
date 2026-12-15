package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.chains.evm.signer.ContractCall
import app.lensly.core.registry.RegistryLoader
import app.lumio.market.BrowserVisit
import app.lumio.market.sign.approval.ApprovalFixture
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.tokenIcon
import app.lumio.ui.market.APPROVAL_AMOUNT_FIELD_TAG
import app.lumio.ui.market.ApprovalSheet
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.markOf
import java.math.BigInteger
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val HOST = "app.aave.com"
private val HUNDRED = BigInteger.valueOf(100_000_000)
private const val SETTLE_MS = 500L

/** What the person does on the sheet before the frame is taken. */
private enum class Steps { NONE, CHOOSE, SET_FIELD, SET }

/** The approval and permit sheets and their amount choice over the browser, at 100% and 200% font. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApprovalScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun unlimited() = compose.frame("approval_unlimited")

    @Test fun unlimitedLarge() = compose.frame("approval_unlimited_large", large = true)

    @Test fun amount() = compose.frame("approval_amount", steps = Steps.CHOOSE)

    @Test fun amountLarge() = compose.frame("approval_amount_large", large = true, steps = Steps.CHOOSE)

    @Test fun amountSet() = compose.frame("approval_amount_set", steps = Steps.SET_FIELD)

    @Test fun amountSetLarge() = compose.frame("approval_amount_set_large", large = true, steps = Steps.SET_FIELD)

    @Test fun set() = compose.frame("approval_set", asked = HUNDRED)

    @Test fun setLarge() = compose.frame("approval_set_large", large = true, asked = HUNDRED)

    @Test fun less() = compose.frame("approval_less", steps = Steps.SET)

    @Test fun lessLarge() = compose.frame("approval_less_large", large = true, steps = Steps.SET)

    @Test fun permit() = compose.frame("approval_permit", permit = true)

    @Test fun permitLarge() = compose.frame("approval_permit_large", large = true, permit = true)

    @Test fun permitLess() = compose.frame("approval_permit_less", permit = true, steps = Steps.SET)

    @Test fun permitLessLarge() = compose.frame("approval_permit_less_large", large = true, permit = true, steps = Steps.SET)
}

/** The frames of [ApprovalScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApprovalLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun unlimited() = compose.frame("approval_unlimited_light")

    @Test fun unlimitedLarge() = compose.frame("approval_unlimited_large_light", large = true)

    @Test fun amount() = compose.frame("approval_amount_light", steps = Steps.CHOOSE)

    @Test fun amountLarge() = compose.frame("approval_amount_large_light", large = true, steps = Steps.CHOOSE)

    @Test fun amountSet() = compose.frame("approval_amount_set_light", steps = Steps.SET_FIELD)

    @Test fun amountSetLarge() = compose.frame("approval_amount_set_large_light", large = true, steps = Steps.SET_FIELD)

    @Test fun set() = compose.frame("approval_set_light", asked = HUNDRED)

    @Test fun setLarge() = compose.frame("approval_set_large_light", large = true, asked = HUNDRED)

    @Test fun less() = compose.frame("approval_less_light", steps = Steps.SET)

    @Test fun lessLarge() = compose.frame("approval_less_large_light", large = true, steps = Steps.SET)

    @Test fun permit() = compose.frame("approval_permit_light", permit = true)

    @Test fun permitLarge() = compose.frame("approval_permit_large_light", large = true, permit = true)

    @Test fun permitLess() = compose.frame("approval_permit_less_light", permit = true, steps = Steps.SET)

    @Test fun permitLessLarge() = compose.frame("approval_permit_less_large_light", large = true, permit = true, steps = Steps.SET)
}

/** Presses [text] and lets the next page draw: the harness holds the clock. */
private fun ComposeContentTestRule.press(text: String) {
    onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
    settle()
}

private fun ComposeContentTestRule.settle() {
    waitForIdle()
    mainClock.advanceTimeBy(SETTLE_MS)
    waitForIdle()
}

private fun ComposeContentTestRule.frame(
    name: String,
    large: Boolean = false,
    asked: BigInteger = ContractCall.MAX_UINT256,
    permit: Boolean = false,
    steps: Steps = Steps.NONE,
) {
    val draft = ApprovalFixture.draft(asked, permit)
    lumioSnapshot(
        name = name,
        frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp),
        fontScale = if (large) 2f else 1f,
        beforeCapture = {
            if (steps != Steps.NONE) {
                press("Change")
                if (steps != Steps.CHOOSE) {
                    press("Set an Amount")
                    onNodeWithTag(APPROVAL_AMOUNT_FIELD_TAG).performTextReplacement("100")
                    settle()
                }
                if (steps == Steps.SET) press("Done")
            }
        },
    ) {
        val assets = LocalContext.current.assets
        val token = RegistryLoader.fromAssets(assets).token(1L, draft.approval.tokenContract)
        val icon: AssetIconSpec = tokenIcon(token, null, "USDC")
        BrowserScreen(
            visit = BrowserVisit("https://$HOST/") { it == HOST },
            network = "Ethereum",
            networkIcon = AssetIconSpec.Chain(RegistryLoader.fromAssets(assets).network(1L)),
            onClose = {},
            onLock = {},
            onOpenLink = {},
            account = "Demo 0",
            sheet = { ApprovalSheet(draft, ApprovalFixture.facts(draft.approval, icon), {}, {}, markOf(HOST)) },
        ) { Box(it) }
    }
}
