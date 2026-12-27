package app.lumio.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.R
import app.lumio.data.config.AutoLock
import app.lumio.data.config.LockSettings
import app.lumio.data.config.TransactionSettings
import app.lumio.ui.explore.LearnArticles
import app.lumio.ui.home.LumioMark
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirGlyphDisc
import app.lumio.ui.kit.ClearAirNote
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirStopSlider
import app.lumio.ui.kit.ClearAirSwitch
import app.lumio.ui.kit.ClearAirSwitchRow
import app.lumio.ui.kit.Gap
import app.lumio.ui.kit.LocalPageScroll
import app.lumio.ui.kit.NoteCard
import app.lumio.ui.kit.PageScroll
import app.lumio.ui.kit.RestoreScroll
import app.lumio.ui.kit.RowStack
import app.lumio.ui.shell.LumioPageScreen
import app.lumio.ui.wallets.ROW_DIVIDER_INDENT
import app.lumio.ui.wallets.RowDivider

/**
 * The frame of a settings screen: a Clear Air page under [title], with its back arrow to the list, the offline band when [offline] is set, and the lock.
 * The page's controls apply as the owner changes them. The content scrolls as one stack of rows, each placed at its designed height.
 */
@Composable
fun SettingsFrame(
    title: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    backLabel: String = SETTINGS_BACK,
    sheet: @Composable () -> Unit = {},
    footer: (@Composable () -> Unit)? = null,
    overlayOpen: Boolean = false,
    content: @Composable () -> Unit,
) {
    LumioPageScreen(title = title, backLabel = backLabel, offline = offline, onBack = onBack, onLock = onLock, sheet = sheet, overlayOpen = overlayOpen) {
        val scroll = rememberScrollState()
        RestoreScroll(scroll)
        val page = remember(scroll) { PageScroll(scroll) }
        CompositionLocalProvider(LocalPageScroll provides page) {
            RowStack(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { page.viewport = it.boundsInWindow() }
                    .verticalScroll(page.state)
                    .then(if (footer == null) Modifier else Modifier.weight(1f)),
                content = content,
            )
        }
        // A footer is pinned under the scrolling content, and only a page that passes one has its content share the height with it.
        footer?.invoke()
    }
}

/** The frame of one settings page: [SettingsFrame] under the page's own title, and its back arrow to [backLabel]. */
@Composable
fun SettingsPageScreen(
    page: SettingsPage,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    backLabel: String = SETTINGS_BACK,
    sheet: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    SettingsFrame(title = page.title, offline = offline, onBack = onBack, onLock = onLock, backLabel = backLabel, sheet = sheet, content = content)
}

/** A group of a settings page: its eyebrow, then its rows. */
@Composable
fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    RowStack(modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.lg)) {
        ClearAirEyebrow(text = title, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
        content()
    }
}


/** The Wallets page: each paired wallet, and the pairing of one more from Lensly. [wallets] draws them. */
@Composable
fun WalletsSettingsPage(offline: String?, onBack: () -> Unit, onLock: () -> Unit, wallets: @Composable () -> Unit) {
    SettingsPageScreen(SettingsPage.WALLETS, offline, onBack, onLock) { wallets() }
}

/** The Biometric Unlock switch of the Security page: whether it is [on], and whether the phone has a strong biometric to enable it. */
data class BiometricSwitch(val on: Boolean, val canEnable: Boolean)

/** Why Biometric Unlock cannot be turned on: the phone has no strong biometric enrolled. I9 says the same. */
const val BIOMETRIC_UNAVAILABLE_REASON = "Set up a fingerprint or face unlock on this phone first."


/**
 * The Security page: the App Password, whose row opens its change, the Duress Password, whose row opens its set and reads "Set" once it is set, and Device Protection, whose switch turns Biometric Unlock off, or on after the App
 * Password step, the Hidden Entry Gesture, whose row opens the choice of another gesture, and Auto-Lock, whose row opens the choice of when Lumio locks
 * itself. Every change except turning off Device Protection asks for the App Password first: [checkPassword] checks it, [triesLeft] reads the tries left before the erase for its warning, [waitRemainingMs] the wait to show after a try made during a Failure Delay, and [onAutoLock] applies a checked choice. The switch is unavailable
 * until the phone has a strong biometric enrolled, and its row says why.
 */
@Composable
fun SecuritySettingsPage(
    lock: LockSettings,
    biometric: BiometricSwitch,
    offline: String?,
    onChangePassword: () -> Unit,
    duressSet: Boolean,
    onDuress: () -> Unit,
    onBiometric: (Boolean) -> Unit,
    onEntryGesture: () -> Unit,
    checkPassword: suspend (CharArray) -> PasswordCheck,
    triesLeft: suspend () -> Int?,
    onAutoLock: (AutoLock) -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    waitRemainingMs: suspend () -> Long = { 0L },
) {
    val enabled = biometric.on || biometric.canEnable
    // The sheet belongs to the page, not to its scrolling column: a sheet needs the page's bounds to cover it. The dialog is a window of its own.
    // The sheet and the Auto-Lock dialog survive a rotation, with the dialog's notice or wait (#4358).
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<AutoLock?>(null) }
    pending?.let { choice ->
        AutoLockPasswordDialog(
            choice = choice,
            checkPassword = checkPassword,
            triesLeft = triesLeft,
            onClose = { pending = null },
            onAccepted = {
                pending = null
                onAutoLock(choice)
            },
            // The check erased the vault: the page leaves through its Lock exit, which leaves the hidden area as after every erase.
            onErased = onLock,
            waitRemainingMs = waitRemainingMs,
        )
    }
    SettingsPageScreen(
        SettingsPage.SECURITY,
        offline,
        onBack,
        onLock,
        sheet = { AutoLockSheet(visible = sheetOpen, current = lock.autoLock, onClose = { sheetOpen = false }, onPick = { pending = it }) },
    ) {
        ClearAirRow(
            title = "Password",
            description = "Change your Lumio password",
            leading = { ClearAirGlyphDisc(ClearAirGlyph.KEY, size = 19.dp, modifier = Modifier.offset(y = (-3).dp)) },
            onClick = onChangePassword,
            titleLift = 4.dp,
            descriptionLift = 2.dp,
            chevronDrop = (-3).dp,
        )
        RowDivider(indent = ROW_DIVIDER_INDENT)
        DuressRow(set = duressSet, onClick = onDuress)
        RowDivider(indent = ROW_DIVIDER_INDENT)
        ClearAirRow(
            title = "Device Protection",
            compact = true,
            titleLift = 2.dp,
            description = when {
                biometric.on -> "Fingerprint or face"
                enabled -> "Fingerprint or face"
                else -> BIOMETRIC_UNAVAILABLE_REASON
            },
            leading = { ClearAirGlyphDisc(ClearAirGlyph.FINGERPRINT, size = 19.dp) },
            trailing = { ClearAirSwitch(checked = biometric.on, enabled = enabled) },
            modifier = Modifier.toggleable(value = biometric.on, enabled = enabled, role = Role.Switch, onValueChange = onBiometric),
        )
        RowDivider(indent = ROW_DIVIDER_INDENT)
        ClearAirRow(
            title = "Hidden Entry Gesture",
            description = "How you open Lumio",
            leading = { ClearAirGlyphDisc(ClearAirGlyph.HAND, size = 19.dp) },
            onClick = onEntryGesture,
            compact = true,
            modifier = Modifier.offset(y = (-2).dp),
            titleLift = 2.dp,
            descriptionLift = (-2).dp,
        )
        RowDivider(indent = ROW_DIVIDER_INDENT)
        AutoLockRow(
            current = lock.autoLock,
            onOpen = { sheetOpen = true },
            compact = true,
            modifier = Modifier.offset(y = (-3).dp),
            titleLift = 1.dp,
            descriptionLift = (-1).dp,
        )
        ClearAirNote(text = "Every change except turning off Device Protection asks for your current password first.", modifier = Modifier.padding(top = ClearAirSpacing.sm))
    }
}

/** The Duress Password row of the Security page. "Not Set" is in the spark's text colour, because it needs the owner, as the checklist item does. */
@Composable
private fun DuressRow(set: Boolean, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    ClearAirRow(
        title = "Duress Password",
        description = "Opens an empty Lumio if you're forced to unlock",
        leading = { ClearAirGlyphDisc(ClearAirGlyph.SHIELD, size = 19.dp) },
        trailing = { Text(text = if (set) "Set" else "Not Set", style = ClearAirType.body.copy(fontSize = 13.sp, lineHeight = 18.sp), color = if (set) palette.ink else palette.sparkText) },
        onClick = onClick,
        modifier = Modifier.offset(y = (-4).dp),
        titleLift = 1.dp,
        descriptionLift = (-4).dp,
    )
}

/** The glyph on the disc of a Security row. */
@Composable
private fun SecurityGlyph(glyph: ClearAirGlyph) = ClearAirGlyphDisc(glyph, size = 19.dp)

/**
 * The About page: the mark with the name of the app and its version, the warning that AirVault has no token, no sale and no support team, the licences of
 * what the app ships, and the sources of its data.
 */
@Composable
fun AboutSettingsPage(version: String, offline: String?, onLicences: () -> Unit, onAirGap: () -> Unit, onBack: () -> Unit, onLock: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val airGap = checkNotNull(LearnArticles.find("air-gap"))
    SettingsFrame(title = "About Lumio", offline = offline, onBack = onBack, onLock = onLock, backLabel = SETTINGS_BACK) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.xl - ClearAirSpacing.xxs),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LumioMark(size = 72.dp)
            Text(text = "Lumio", modifier = Modifier.padding(top = 19.dp), style = ClearAirType.titleL, color = palette.ink)
            Text(text = "The AirVault companion app", modifier = Modifier.padding(top = 4.dp), style = ClearAirType.body.copy(fontSize = 13.sp, lineHeight = 18.sp), color = palette.ink2)
            Text(text = "Version $version", modifier = Modifier.padding(top = 7.dp), style = ClearAirType.address, color = palette.ink)
        }
        NoteCard(
            glyph = ClearAirGlyph.ALERT,
            text = "AirVault has no token, no sale and no support team. Anyone who says otherwise is trying to take your money.",
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter).padding(top = 25.dp),
            textStyle = ClearAirType.body.copy(fontSize = 13.sp, lineHeight = 18.sp),
            vertical = 14.dp,
        )
        Gap(10.dp)
        ClearAirRow(
            title = stringResource(R.string.settings_licences_open),
            description = stringResource(R.string.settings_licences_body),
            leading = { ClearAirGlyphDisc(ClearAirGlyph.DOC, size = 19.dp) },
            onClick = onLicences,
            titleLift = 2.dp,
            descriptionLift = (-2).dp,
        )
        ClearAirRow(
            title = airGap.title,
            description = airGap.readTime,
            leading = { ClearAirGlyphDisc(ClearAirGlyph.BOOK, size = 19.dp) },
            onClick = onAirGap,
            divider = true,
            titleLift = 2.dp,
            descriptionLift = (-2).dp,
        )
        SettingsGroup(title = stringResource(R.string.settings_sources_heading)) {
            ClearAirRow(title = stringResource(R.string.settings_sources_bitcoin_title), description = stringResource(R.string.settings_sources_bitcoin_body))
            ClearAirRow(title = stringResource(R.string.settings_sources_electrum_title), description = stringResource(R.string.settings_sources_electrum_body))
            ClearAirRow(title = stringResource(R.string.settings_sources_explorers_title), description = stringResource(R.string.settings_sources_explorers_body))
            ClearAirRow(title = stringResource(R.string.settings_sources_rpc_title), description = stringResource(R.string.settings_sources_rpc_body))
            ClearAirRow(title = stringResource(R.string.settings_sources_prices_title), description = stringResource(R.string.settings_sources_prices_body))
            ClearAirRow(title = stringResource(R.string.settings_sources_trading_title), description = stringResource(R.string.settings_sources_trading_body))
            ClearAirNote(text = stringResource(R.string.settings_sources_thanks), modifier = Modifier.padding(top = ClearAirSpacing.xs))
        }
    }
}

/** The back label of a settings page opened from Settings: the list it returns to. A page opened from elsewhere names the screen it returns to. */
internal const val SETTINGS_BACK = "Settings"
