package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.airvault.abi.WhitelistParam
import app.lensly.R
import app.airvault.chains.bitcoin.signer.BtcFeeThresholds
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.SigningSourcePolicy
import app.lensly.app.HideDelay
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.NetworkKind
import app.lensly.core.registry.ProxyBinding
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.registry.WhitelistEntry
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.flow.RevealPart
import app.lensly.ui.flow.RevealStep
import app.lensly.ui.flow.RevealedSecret
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.gate.PolicyError
import app.lensly.ui.navigation.REMOVE_DURESS_COPY
import app.lensly.ui.settings.ApprovedContractsScreen
import app.lensly.ui.settings.BitcoinPolicyScreen
import app.lensly.ui.settings.Catalog
import app.lensly.ui.settings.ChangeCopy
import app.lensly.ui.settings.ChangePasswordScreen
import app.lensly.ui.settings.ChangePasswordState
import app.lensly.ui.settings.ChangeStep
import app.lensly.ui.settings.EntryGesturePracticeStep
import app.lensly.ui.settings.EntryGestureScreen
import app.lensly.ui.settings.FailureCapChoice
import app.lensly.ui.settings.FailureCapScreen
import app.lensly.ui.settings.FailureCapStep
import app.lensly.ui.settings.FeeWarningScreen
import app.lensly.ui.settings.HideDelayScreen
import app.lensly.ui.settings.NetworksScreen
import app.lensly.ui.settings.NoticeBlock
import app.lensly.ui.settings.ProxyPolicyScreen
import app.lensly.ui.settings.ProxyPolicyStep
import app.lensly.ui.settings.SettingsScreen
import app.lensly.ui.settings.ThirdPartyLicencesScreen
import app.lensly.ui.settings.TokensScreen
import app.lensly.ui.shippedRegistry
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.wallet.ShowSecretScreen
import app.lensly.ui.wallet.ShredCopy
import app.lensly.ui.wallet.ShredScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * One size and text size of a frame of the 2026-12-11 settings design: 411 dp at density 1.75, and 360 dp at density 2 with 200% text,
 * each by day and by night, as the approved frames d, n, s and sn are rendered (settings/spec.md, section 1).
 */
class SettingsFrame(val suffix: String, val frame: DpSize, val density: Float, val fontScale: Float)

private val PHONE = DpSize((720f / SCREEN_DENSITY).dp, (1600f / SCREEN_DENSITY).dp)
private val SMALL = DpSize(360.dp, 800.dp)

/**
 * The Settings screens SET-1 to SET-19 at the four frames of the approved design (#3520), one golden per screen and frame, named
 * `settings_<id>_<d|n|s|sn>`. Each subclass is one frame, so every test runs once for each. The night frames run under the night qualifier, so the Clear theme of a screen that sets its own is dark too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class SettingsFramesScreenshotTest(private val f: SettingsFrame) {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(id: String, settleMs: Long = 0L, content: @Composable () -> Unit) = compose.snapshot(
        name = "settings_${id}_${f.suffix}",
        settleMs = settleMs,
        theme = { LenslyClearTheme(content = it) },
        frame = f.frame,
        fontScale = f.fontScale,
        density = f.density,
        content = content,
    )

    @Test fun set1Settings() = shot("set1") {
        val registry = shippedRegistry()
        SettingsScreen(
            bulkCap = BulkCap.FIFTY,
            onBulkCap = {},
            onChangePassword = {},
            failureDelayCap = FailureCapChoice.DEFAULT,
            onFailureDelayCap = {},
            hideDelay = HideDelay.DEFAULT,
            catalog = Catalog(
                networks = registry.networks(),
                tokens = registry.tokens(),
                whitelist = registry.whitelistEntries(),
                denylist = registry.denylistEntries(),
                wallets = registry.walletEntries(),
            ),
            onNetworks = {},
            onTokens = {},
            proxyPolicy = ProxyPolicy.DEFAULT,
            unknownCallPolicy = UnknownCallPolicy.DEFAULT,
            bitcoinInputPolicy = InputVerificationPolicy.STRICT,
            bitcoinSigningSource = SigningSourcePolicy.ANY,
            bitcoinFeeThresholds = BtcFeeThresholds(highFeeRateSatPerVb = 200, feeSharePercent = 10),
            onUpdateCatalog = {},
            onWipe = {},
            versionName = "1.3.0",
            versionCode = 5023,
            onBack = {},
        )
    }

    @Test fun set1Loading() = shot("set1load") {
        SettingsScreen(
            bulkCap = null,
            onBulkCap = {},
            onChangePassword = {},
            failureDelayCap = null,
            onFailureDelayCap = {},
            catalog = null,
            onNetworks = {},
            onTokens = {},
            onUpdateCatalog = {},
            onWipe = {},
            versionName = "1.3.0",
            versionCode = 5023,
            onBack = {},
        )
    }

    @Test fun set2Current() = shot("set2cur") { ChangePassword(ChangePasswordState(step = ChangeStep.Current, length = 6)) }

    @Test fun set2Mismatch() = shot("set2mis") {
        ChangePassword(ChangePasswordState(step = ChangeStep.Confirm, length = 8, error = PolicyError.Mismatch))
    }

    @Test fun set2Done() = shot("set2done") { ChangePassword(ChangePasswordState(changed = true)) }

    @Test fun set3Current() = shot("set3cur") { ChangePassword(ChangePasswordState(step = ChangeStep.Current), duress = true) }

    @Test fun set4Warning() = shot("set4conf") { Shred(REMOVE_DURESS_COPY, ShredStep.Confirm(busy = false)) }

    @Test fun set4Password() = shot("set4pw") { Shred(REMOVE_DURESS_COPY, ShredStep.Password(busy = false)) }

    @Test fun set5Changed() = shot("set5chg") {
        FailureCap(FailureCapStep.Choose, saved = FailureCapChoice.DEFAULT, selected = FailureCapChoice.ONE_HOUR, selectedErase = 20)
    }

    @Test fun set5Password() = shot("set5pw") {
        FailureCap(
            FailureCapStep.Password(FailureCapChoice.FIVE_MINUTES, eraseAfter = 10, busy = false),
            saved = FailureCapChoice.DEFAULT,
            selected = FailureCapChoice.FIVE_MINUTES,
        )
    }

    @Test fun set6HideDelay() = shot("set6") {
        HideDelayScreen(
            shortest = HideDelay.DEFAULT_MIN_MS.toInt(),
            longest = HideDelay.DEFAULT_MAX_MS.toInt(),
            onShortest = {},
            onLongest = {},
            onBack = {},
        )
    }

    @Test fun set6OutOfRange() = shot("set6err") {
        HideDelayScreen(shortest = 0, longest = HideDelay.LIMIT_MS.toInt() + 1, onShortest = {}, onLongest = {}, onBack = {})
    }

    @Test fun set7Gestures() = shot("set7", settleMs = 1_000L) {
        EntryGestureScreen(current = EntryGesture.DOUBLE_TAP_HOLD, onChoose = {}, onBack = {})
    }

    @Test fun set8Practice() = shot("set8prac") {
        EntryGesturePracticeStep(gesture = EntryGesture.SWITCH_THEN_SHUTTER_HOLD, onPerformed = {}, onBack = {})
    }

    @Test fun set9Choose() = shot("set9") { ProxyPolicy(ProxyPolicyStep.Choose) }

    @Test fun set9Password() = shot("set9pw") { ProxyPolicy(ProxyPolicyStep.Password(ProxyPolicy.WARN_AND_CONFIRM, busy = false)) }

    @Test fun set10BitcoinPolicy() = shot("set10") {
        BitcoinPolicyScreen(
            inputPolicy = InputVerificationPolicy.STRICT,
            signingSource = SigningSourcePolicy.ANY,
            ready = true,
            onInputPolicy = {},
            onSigningSource = {},
            onBack = {},
        )
    }

    @Test fun set11FeeWarnings() = shot("set11") { FeeWarningScreen(rate = 200, share = 10, onRate = {}, onShare = {}, onBack = {}) }

    @Test fun set12Networks() = shot("set12", settleMs = 1_000L) {
        val registry = shippedRegistry()
        NetworksScreen(networks = registry.networks(), tokens = registry.tokens(), onBack = {})
    }

    @Test fun set13Tokens() = shot("set13", settleMs = 1_000L) {
        val registry = shippedRegistry()
        TokensScreen(networks = registry.networks(), tokens = registry.tokens(), onBack = {})
    }

    @Test fun set14ApprovedContracts() = shot("set14") {
        ApprovedContractsScreen(entries = APPROVALS, networks = listOf(ETHEREUM), onUpdateCatalog = {}, onBack = {})
    }

    @Test fun set14Empty() = shot("set14empty") {
        ApprovedContractsScreen(entries = emptyList(), networks = emptyList(), onUpdateCatalog = {}, onBack = {})
    }

    @Test fun set15Licences() = shot("set15") {
        ThirdPartyLicencesScreen(
            blocks = listOf(
                NoticeBlock("Third-Party Licences", heading = true),
                NoticeBlock("Kotlin, Jetpack Compose and Roborazzi are licensed under the Apache License, Version 2.0.", heading = false),
                NoticeBlock("The Bitcoin and Ethereum libraries are licensed under the MIT License.", heading = false),
            ),
            onBack = {},
        )
    }

    @Test fun set16WipeWarning() = shot("set16conf") { Shred(WIPE, ShredStep.Confirm(busy = false)) }

    @Test fun set16WipePassword() = shot("set16pw") { Shred(WIPE, ShredStep.Password(busy = false)) }

    @Test fun set17DeleteWarning() = shot("set17conf") { Shred(DELETE_WALLET, ShredStep.Confirm(busy = false)) }

    @Test fun set18DeletePassword() = shot("set18") { Shred(DELETE_WALLET, ShredStep.Password(busy = false)) }

    @Test fun set19Password() = shot("set19pw") { ShowSecret(RevealStep.Password(busy = false), passwordLength = 4) }

    @Test fun set19Warning() = shot("set19warn") { ShowSecret(RevealStep.Warning) }

    @Test fun set19Words() = shot("set19words") {
        ShowSecret(RevealStep.Revealed(RevealedSecret.ofMnemonic(Mnemonic.of(WORDS), null), RevealPart.WORDS, index = 2, secondsLeft = 45))
    }

    @Test fun set19Passphrase() = shot("set19pass") {
        ShowSecret(RevealStep.Revealed(RevealedSecret.ofMnemonic(Mnemonic.of(WORDS), "TREZOR"), RevealPart.PASSPHRASE, index = 0, secondsLeft = 8))
    }

    @Test fun set19Key() = shot("set19key") {
        ShowSecret(RevealStep.Revealed(RevealedSecret.ofKey(keyBytes()), RevealPart.KEY, index = 0, secondsLeft = 30))
    }
}

class SettingsFramesDayTest : SettingsFramesScreenshotTest(SettingsFrame("d", PHONE, SCREEN_DENSITY, 1f))
@Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
class SettingsFramesNightTest : SettingsFramesScreenshotTest(SettingsFrame("n", PHONE, SCREEN_DENSITY, 1f))
class SettingsFramesLargeTextTest : SettingsFramesScreenshotTest(SettingsFrame("s", SMALL, 2f, 2f))
@Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
class SettingsFramesLargeTextNightTest : SettingsFramesScreenshotTest(SettingsFrame("sn", SMALL, 2f, 2f))

@Composable
private fun ChangePassword(state: ChangePasswordState, duress: Boolean = false) {
    ChangePasswordScreen(
        copy = if (duress) ChangeCopy.DURESS_PASSWORD.copy(warning = stringResource(R.string.duress_password_warning)) else ChangeCopy.APP_PASSWORD,
        state = state,
        onKey = {},
        onBackspace = {},
        onSubmit = {},
        onBack = {},
        onDone = {},
    )
}

@Composable
private fun Shred(copy: ShredCopy, step: ShredStep) {
    ShredScreen(step = step, copy = copy, passwordLength = 0, onKey = {}, onBackspace = {}, onSubmit = {}, onConfirm = {}, onBack = {})
}

@Composable
private fun FailureCap(step: FailureCapStep, saved: FailureCapChoice?, selected: FailureCapChoice?, selectedErase: Int? = null) {
    FailureCapScreen(
        step = step,
        saved = saved,
        selected = selected,
        savedErase = 10,
        selectedErase = selectedErase,
        passwordLength = 0,
        onSelect = {},
        onSelectErase = {},
        onContinue = {},
        onKey = {},
        onBackspace = {},
        onSubmit = {},
        onBack = {},
    )
}

@Composable
private fun ProxyPolicy(step: ProxyPolicyStep) {
    ProxyPolicyScreen(
        step = step,
        saved = ProxyPolicy.DEFAULT,
        selected = ProxyPolicy.WARN_AND_CONFIRM,
        passwordLength = 0,
        onSelect = {},
        onContinue = {},
        onKey = {},
        onBackspace = {},
        onSubmit = {},
        onBack = {},
    )
}

@Composable
private fun ShowSecret(step: RevealStep, passwordLength: Int = 0) {
    ShowSecretScreen(
        step = step,
        passwordLength = passwordLength,
        onKey = {},
        onBackspace = {},
        onSubmit = {},
        onShow = {},
        onMove = {},
        onSelect = {},
        onDone = {},
    )
}

private val WORDS = List(23) { "abandon" } + "art"
/** The public Hardhat test key of the frames, as a fresh array each time: a revealed secret wipes the bytes it was given. */
private fun keyBytes(): ByteArray = "ac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private val ETHEREUM = NetworkEntry(
    chainId = 1L,
    name = "Ethereum",
    nativeSymbol = "ETH",
    feeModel = FeeModel.L1,
    explorerName = "Etherscan",
    testnet = false,
    icon = "chain_ethereum",
    featured = false, kind = NetworkKind.LAYER_1, parentChainId = null,
)

private val APPROVALS = listOf(
    WhitelistEntry(
        chainId = 1L,
        contract = "0x" + "5".repeat(40),
        selector = "0x6e17e9f6",
        signature = "swapExactTokensForTokens(uint256,uint256,address)",
        meaning = "Swap an exact amount of one token for another, along the route in the call.",
        params = listOf(WhitelistParam("amountIn", "uint256"), WhitelistParam("amountOutMin", "uint256"), WhitelistParam("to", "address")),
        upgradeable = false,
    ),
    WhitelistEntry(
        chainId = 1L,
        contract = "0x" + "6".repeat(40),
        selector = "0x7acb7757",
        signature = "stake(uint256,address)",
        meaning = "Stake an amount for a recipient in a proxy-fronted pool.",
        proxy = ProxyBinding(implementationAddress = "0x" + "7".repeat(40)),
        params = listOf(WhitelistParam("amount", "uint256"), WhitelistParam("recipient", "address")),
        upgradeable = true,
    ),
)

private val WIPE = ShredCopy(
    title = "Wipe",
    prompt = "Enter your Application Password to wipe the vault.",
    warningTitle = "Erases Everything",
    warning = "Every wallet, every account and the Application Password are erased from this device. Only the backups of " +
        "your wallets can bring them back. The application then asks for a new Application Password.",
    action = "Wipe",
)

private val DELETE_WALLET = ShredCopy(
    title = "Delete Wallet",
    prompt = "Enter your Application Password to delete this wallet.",
    warningTitle = "Cannot Be Recovered",
    warning = "This wallet and its accounts are erased from this device. It cannot be recovered without its backup: " +
        "the recovery phrase and passphrase, or the single key. Check that the backup is safe before you delete.",
    action = "Delete Wallet",
)
