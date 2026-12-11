package app.lensly.ui.home

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import app.lensly.app.VisualIdentity
import app.lensly.app.WalletApp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.WalletProfile
import app.lensly.app.visualIdentity
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KitIcons
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.lumioPress
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.profile.ProfileAvatar
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.lenslyClearPalette

/** Why a Single Key wallet offers no add or generate action. The sentence is the spec's wording. */
internal const val SINGLE_KEY_ONE_ACCOUNT =
    "A Wallet built on a Single Key has exactly one Account and cannot generate more."

/** The warnings read before a secret is shown. Each names only the secret its wallet holds (#3502). */
private const val PHRASE_WARNING =
    "This reveals your secret recovery phrase. Anyone who sees it can take all funds. " +
        "Make sure no one and no camera can see your screen."
private const val PRIVATE_KEY_WARNING =
    "This reveals your private key. Anyone who sees it can take all funds. " +
        "Make sure no one and no camera can see your screen."

/**
 * One wallet: its name in the display face, its Visual Identity, its label and groups, its Apps, and its options. Each installed App is a
 * row with its logo and its account count, and a tap on the row calls [onOpenApp], which opens that App's accounts. [accounts] holds the
 * number of accounts of every App; an App with none is not installed. An App of [WalletMeta.unreadableApps] keeps its row with a caution line,
 * and a tap on it calls [onOpenApp] too (#3045). [onManageApps] opens the Apps screen, where Apps are installed and
 * uninstalled. A wallet with no installed App says so and offers that screen.
 *
 * The wallet's options open from the overflow icon or a long press on the header. They hold [onEditWallet], [onHistory],
 * [onShowSecret] behind a warning, and [onDeleteWallet]. Generating, selecting, pairing and signing are on each App. The page is drawn in
 * [LenslyClearTheme], the 2026-12-11 look, whatever theme surrounds it.
 */
@Composable
fun WalletDetailScreen(
    wallet: WalletMeta,
    walletProfile: WalletProfile,
    walletPosition: Int,
    accounts: Map<WalletApp, Int>,
    onBack: () -> Unit,
    onOpenApp: (WalletApp) -> Unit,
    onManageApps: () -> Unit,
    onShowSecret: () -> Unit,
    onHistory: () -> Unit,
    onEditWallet: () -> Unit,
    onDeleteWallet: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    val haptic = LocalHapticFeedback.current
    val palette = lenslyClearPalette()
    var optionsOpen by remember { mutableStateOf(false) }
    val identity: VisualIdentity = visualIdentity(walletProfile.colour, walletProfile.icon, walletPosition)

    ClearScreen(
        modifier = modifier,
        topBar = {
            DetailTopBar(
                title = "Wallet",
                onBack = onBack,
                onOptions = { optionsOpen = true },
                optionsLabel = "Wallet options",
                optionsIcon = HomeIcons.More,
            )
        },
    ) {
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            item(key = "wallet") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    optionsOpen = true
                                },
                            )
                        }
                        .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.md),
                ) {
                    Text(
                        text = (if (wallet.deviceGenerated) "Device-Generated Wallet" else "Wallet").uppercase(),
                        style = ClearText.eyebrow,
                        color = palette.ink2,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProfileAvatar(identity = identity, size = 56.dp)
                        Text(text = wallet.name, modifier = Modifier.weight(1f), style = ClearText.titleXL, color = palette.ink)
                    }
                    Text(
                        text = if (wallet.kind == WalletKind.SINGLE_KEY) {
                            "Single Key"
                        } else {
                            "Master ${wallet.masterFingerprintHex.orEmpty().uppercase()}"
                        },
                        modifier = Modifier.padding(top = ClearAirSpacing.sm),
                        style = ClearText.caption,
                        color = palette.ink2,
                    )
                    val tags = listOfNotNull(walletProfile.label) + walletProfile.groups
                    if (tags.isNotEmpty()) {
                        Text(
                            text = tags.joinToString(" · "),
                            modifier = Modifier.padding(top = 2.dp),
                            style = ClearText.caption,
                            color = palette.ink2,
                        )
                    }
                }
            }
            item(key = "apps-header") { ClearSection(title = "Apps") }
            item(key = "apps") {
                // An App whose record cannot be read keeps its row and its place, so it can be set up again (#3045).
                val installed = WalletApp.entries.filter { (accounts[it] ?: 0) > 0 || it in wallet.unreadableApps }
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (installed.isEmpty()) {
                        InlineBanner(
                            title = "No Apps Installed",
                            message = "Install an app to add accounts.",
                            tone = BannerTone.Info,
                            modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs),
                        )
                    }
                    installed.forEachIndexed { index, app ->
                        if (app in wallet.unreadableApps) {
                            UnreadableAppRow(app = app, first = index == 0, onClick = { onOpenApp(app) })
                        } else {
                            AppRow(app = app, count = accounts.getValue(app), first = index == 0, onClick = { onOpenApp(app) })
                        }
                    }
                    // A Single Key wallet has only its Ethereum account, so its Apps cannot change.
                    if (wallet.kind != WalletKind.SINGLE_KEY) {
                        ManageAppsRow(first = installed.isEmpty(), onClick = onManageApps)
                    }
                }
            }
            item(key = "tip") {
                Text(
                    text = "Tip: press and hold the wallet name for its options",
                    modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, bottom = ClearAirSpacing.md),
                    style = ClearText.caption,
                    color = palette.ink2,
                )
            }
        }
    }

    if (optionsOpen) {
        WalletOptionsSheet(
            name = wallet.name,
            identity = identity,
            singleKey = wallet.kind == WalletKind.SINGLE_KEY,
            onDismiss = { optionsOpen = false },
            onEdit = {
                optionsOpen = false
                onEditWallet()
            },
            onHistory = {
                optionsOpen = false
                onHistory()
            },
            onShowSecret = {
                optionsOpen = false
                onShowSecret()
            },
            onDelete = {
                optionsOpen = false
                onDeleteWallet()
            },
        )
    }
}

/** The 36 dp column the logo of an App sits in, centred, at the lead of a row. */
@Composable
private fun AppLead(app: WalletApp) {
    Box(modifier = Modifier.width(36.dp), contentAlignment = Alignment.Center) { AppIcon(app = app, size = 28.dp) }
}

/** One App of the wallet: its logo, its name, and how many accounts it holds. A tap on the row calls [onClick]. */
@Composable
private fun AppRow(app: WalletApp, count: Int, first: Boolean, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    val palette = lenslyClearPalette()
    ClearRow(modifier = Modifier.tapHaptic(haptics), first = first, hairlineInset = LEAD_ROW_HAIRLINE_INSET, onClick = onClick) {
        AppLead(app)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = app.label, style = ClearText.rowTitle, color = palette.ink)
            Text(text = accountCountLabel(count), style = ClearText.caption, color = palette.ink2)
        }
        ClearChevron()
    }
}

/** An App whose record cannot be read: its logo and its name, and a caution line in place of its account count. A tap calls [onClick]. */
@Composable
private fun UnreadableAppRow(app: WalletApp, first: Boolean, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    val palette = lenslyClearPalette()
    ClearRow(modifier = Modifier.tapHaptic(haptics), first = first, hairlineInset = LEAD_ROW_HAIRLINE_INSET, onClick = onClick) {
        AppLead(app)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = app.label, style = ClearText.rowTitle, color = palette.ink)
            UnreadableAppLine(text = UNREADABLE_APP_ROW, gap = 6.dp)
        }
        ClearChevron()
    }
}

/** The row that opens the Apps screen, where the wallet's Apps are installed and uninstalled. */
@Composable
private fun ManageAppsRow(first: Boolean, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    ClearRow(modifier = Modifier.tapHaptic(haptics), first = first, onClick = onClick) {
        Text(text = "Manage Apps", modifier = Modifier.weight(1f), style = ClearText.rowTitle, color = lenslyClearPalette().ink)
        ClearChevron()
    }
}

/**
 * The options of the wallet. A Single Key wallet's secret is its private key. The secret is one step behind a warning: the first
 * page only asks for the confirmation, and [onShowSecret] runs after it.
 */
@Composable
private fun WalletOptionsSheet(
    name: String,
    identity: VisualIdentity,
    singleKey: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onHistory: () -> Unit,
    onShowSecret: () -> Unit,
    onDelete: () -> Unit,
) {
    var confirmingSecret by remember { mutableStateOf(false) }
    ClearSheet(onDismiss = onDismiss) {
        WalletOptionsContent(
            name = name,
            identity = identity,
            singleKey = singleKey,
            confirmingSecret = confirmingSecret,
            onEdit = onEdit,
            onHistory = onHistory,
            onAskSecret = { confirmingSecret = true },
            onCancelSecret = { confirmingSecret = false },
            onShowSecret = onShowSecret,
            onDelete = onDelete,
        )
    }
}

/**
 * What the wallet options sheet holds under its handle: the wallet's name over the four options, or, once Show Secret is chosen, the warning that
 * comes before the secret. A screenshot draws it in place of the sheet window.
 */
@Composable
internal fun ColumnScope.WalletOptionsContent(
    name: String,
    identity: VisualIdentity,
    singleKey: Boolean,
    confirmingSecret: Boolean,
    onEdit: () -> Unit = {},
    onHistory: () -> Unit = {},
    onAskSecret: () -> Unit = {},
    onCancelSecret: () -> Unit = {},
    onShowSecret: () -> Unit = {},
    onDelete: () -> Unit = {},
) {
    val secretLabel = if (singleKey) "Show Private Key" else "Show Secret Phrase"
    SheetHeader(name = name, lead = { ProfileAvatar(identity = identity, size = 36.dp) })
    if (confirmingSecret) {
        SecretWarning(
            title = secretLabel,
            message = if (singleKey) PRIVATE_KEY_WARNING else PHRASE_WARNING,
            onCancel = onCancelSecret,
            onReveal = onShowSecret,
        )
    } else {
        SheetOption(icon = HomeIcons.Pencil, label = "Edit Wallet Profile", onClick = onEdit, divider = false)
        SheetOption(icon = HomeIcons.History, label = "History", onClick = onHistory)
        SheetOption(icon = KitIcons.Warning, label = secretLabel, onClick = onAskSecret, destructive = true)
        SheetOption(icon = HomeIcons.Trash, label = "Delete Wallet", onClick = onDelete, destructive = true)
    }
    Spacer(Modifier.height(12.dp))
}

/**
 * The warning before a secret. Cancel goes back to the options. Reveal opens the secret route, which asks for the App Password. At large text the
 * two buttons stack, with Reveal first.
 */
@Composable
private fun SecretWarning(title: String, message: String, onCancel: () -> Unit, onReveal: () -> Unit) {
    Column(modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, bottom = ClearAirSpacing.md)) {
        Text(text = title, style = ClearText.titleL, color = lenslyClearPalette().ink)
        InlineBanner(
            title = "Keep It Private",
            message = message,
            tone = BannerTone.Warning,
            modifier = Modifier.padding(top = ClearAirSpacing.sm),
        )
        val cancel: @Composable (Modifier) -> Unit = { OutlineCapsule(text = "Cancel", onClick = onCancel, modifier = it) }
        val reveal: @Composable (Modifier) -> Unit = { PillButton(text = "Reveal", onClick = onReveal, modifier = it, accent = true) }
        if (isLargeText()) {
            Column(modifier = Modifier.padding(top = ClearAirSpacing.md), verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs)) {
                reveal(Modifier.fillMaxWidth())
                cancel(Modifier.fillMaxWidth())
            }
        } else {
            Row(modifier = Modifier.padding(top = ClearAirSpacing.md), horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs)) {
                cancel(Modifier.weight(1f))
                reveal(Modifier.weight(1f))
            }
        }
    }
}

/** The outlined capsule of a pair of buttons: at least 52 dp high, a 1 dp edge in the glyph colour, and the button role in the ink colour. */
@Composable
private fun OutlineCapsule(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    val haptics = rememberKeyHaptics()
    Box(
        modifier = modifier
            .heightIn(min = 52.dp)
            .border(1.dp, palette.ink3, ClearAirCapsule)
            .tapHaptic(haptics)
            .lumioPress(scale = 0.97f, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = ClearAirType.button, color = palette.ink)
    }
}
