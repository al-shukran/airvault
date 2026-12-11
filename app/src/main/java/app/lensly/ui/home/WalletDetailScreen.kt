package app.lensly.ui.home

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lensly.app.VisualIdentity
import app.lensly.app.WalletApp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.WalletProfile
import app.lensly.app.visualIdentity
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.IslandDivider
import app.lensly.ui.components.LenslyIcons
import app.lensly.ui.components.LumioIsland
import app.lensly.ui.components.LumioRow
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.profile.ProfileAvatar
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.wallet.WALLET_GUTTER
import app.lensly.ui.wallet.WalletPill
import app.lensly.ui.wallet.WalletPillStyle
import app.lensly.ui.wallet.WalletScaffold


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
 * [onShowSecret] behind a warning, and [onDeleteWallet]. Generating, selecting, pairing and signing are on each App.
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
) {
    val haptic = LocalHapticFeedback.current
    var optionsOpen by remember { mutableStateOf(false) }
    val identity: VisualIdentity = visualIdentity(walletProfile.colour, walletProfile.icon, walletPosition)

    WalletScaffold(
        modifier = modifier,
        scrollable = false,
        topBar = {
            DetailTopBar(
                title = "Wallet",
                onBack = onBack,
                onOptions = { optionsOpen = true },
                optionsLabel = "Wallet options",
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
                        },
                ) {
                    Spacer(Modifier.height(LenslySpacing.lg))
                    Text(
                        text = if (wallet.deviceGenerated) "Device-Generated Wallet" else "Wallet",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(LenslySpacing.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProfileAvatar(identity = identity, size = 56.dp)
                        Spacer(Modifier.width(LenslySpacing.md))
                        Text(
                            text = wallet.name,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(LenslySpacing.sm))
                    Text(
                        text = if (wallet.kind == WalletKind.SINGLE_KEY) {
                            "Single Key"
                        } else {
                            "Master ${wallet.masterFingerprintHex.orEmpty().uppercase()}"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val tags = listOfNotNull(walletProfile.label) + walletProfile.groups
                    if (tags.isNotEmpty()) {
                        Spacer(Modifier.height(LenslySpacing.xxs))
                        Text(
                            text = tags.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "apps-header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(LenslySpacing.lg))
                    Text(
                        text = "Apps",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(LenslySpacing.xs))
                }
            }
            item(key = "apps") {
                // An App whose record cannot be read keeps its row and its place, so it can be set up again (#3045).
                val installed = WalletApp.entries.filter { (accounts[it] ?: 0) > 0 || it in wallet.unreadableApps }
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (installed.isEmpty()) {
                        InlineBanner(title = "No Apps Installed", message = "Install an app to add accounts.", tone = BannerTone.Info)
                        Spacer(Modifier.height(LenslySpacing.xs))
                    }
                    LumioIsland {
                        installed.forEachIndexed { index, app ->
                            if (index > 0) IslandDivider()
                            if (app in wallet.unreadableApps) {
                                UnreadableAppRow(app = app, onClick = { onOpenApp(app) })
                            } else {
                                AppRow(app = app, count = accounts.getValue(app), onClick = { onOpenApp(app) })
                            }
                        }
                        // A Single Key wallet has only its Ethereum account, so its Apps cannot change.
                        if (wallet.kind != WalletKind.SINGLE_KEY) {
                            if (installed.isNotEmpty()) IslandDivider()
                            ManageAppsRow(onClick = onManageApps)
                        }
                    }
                }
            }
            item(key = "tip") {
                Text(
                    text = "Tip: press and hold the wallet name for its options",
                    modifier = Modifier.padding(top = LenslySpacing.md, bottom = LenslySpacing.xs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** One App of the wallet: its logo, its name, and how many accounts it holds. A tap on the row calls [onClick]. */
@Composable
private fun AppRow(app: WalletApp, count: Int, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    LumioRow(
        title = app.label,
        description = accountCountLabel(count),
        leading = { AppIcon(app = app, size = 32.dp) },
        onClick = onClick,
        modifier = Modifier.tapHaptic(haptics),
    )
}

/** An App whose record cannot be read: its logo and its name, and a caution line in place of its account count. A tap calls [onClick]. */
@Composable
private fun UnreadableAppRow(app: WalletApp, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    LumioRow(
        title = app.label,
        leading = { AppIcon(app = app, size = 32.dp) },
        onClick = onClick,
        modifier = Modifier.tapHaptic(haptics),
        supporting = { UnreadableAppLine(text = UNREADABLE_APP_ROW, gap = 5.dp) },
    )
}

/** The row that opens the Apps screen, where the wallet's Apps are installed and uninstalled. */
@Composable
private fun ManageAppsRow(onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    LumioRow(title = "Manage Apps", onClick = onClick, modifier = Modifier.tapHaptic(haptics))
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
    val secretLabel = if (singleKey) "Show Private Key" else "Show Secret Phrase"
    var confirmingSecret by remember { mutableStateOf(false) }
    OptionsSheet(onDismiss = onDismiss) {
        SheetHeader(name = name, identity = identity, address = null)
        if (confirmingSecret) {
            SecretWarning(
                title = secretLabel,
                message = if (singleKey) PRIVATE_KEY_WARNING else PHRASE_WARNING,
                onCancel = { confirmingSecret = false },
                onReveal = onShowSecret,
            )
        } else {
            SheetOption(icon = Icons.Filled.Edit, label = "Edit Wallet Profile", onClick = onEdit)
            SheetOption(icon = LenslyIcons.History, label = "History", onClick = onHistory)
            SheetOption(
                icon = Icons.Filled.Warning,
                label = secretLabel,
                onClick = { confirmingSecret = true },
                destructive = true,
            )
            SheetOption(icon = Icons.Filled.Delete, label = "Delete Wallet", onClick = onDelete, destructive = true)
        }
    }
}

/** The warning before a secret. Cancel goes back to the options. Reveal opens the secret route, which asks for the App Password. */
@Composable
private fun SecretWarning(title: String, message: String, onCancel: () -> Unit, onReveal: () -> Unit) {
    Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(LenslySpacing.sm))
    InlineBanner(title = "Keep It Private", message = message, tone = BannerTone.Warning)
    Spacer(Modifier.height(LenslySpacing.md))
    Row(horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xs)) {
        WalletPill(
            text = "Cancel",
            onClick = onCancel,
            modifier = Modifier.weight(1f),
            style = WalletPillStyle.Outline,
        )
        WalletPill(
            text = "Reveal",
            onClick = onReveal,
            modifier = Modifier.weight(1f),
            style = WalletPillStyle.Accent,
        )
    }
}

/**
 * A Lensly-styled sheet of options. It closes on a swipe down, a tap outside it, or Back. The content goes in the gutter, with
 * the sheet's own bottom padding. With [scrollable] the content scrolls when it is taller than the sheet, and it does not stretch past
 * either end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OptionsSheet(onDismiss: () -> Unit, scrollable: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        // A sheet's content does not stretch past its end. The stretch read as a bounce when a swipe went up past the last row.
        CompositionLocalProvider(LocalOverscrollFactory provides null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = WALLET_GUTTER)
                    .padding(bottom = LenslySpacing.lg)
                    .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                content = content,
            )
        }
    }
}

/** The look and the name of what the sheet is about. An account also shows its full address, in groups of four. */
@Composable
internal fun SheetHeader(name: String, identity: VisualIdentity, address: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = LenslySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileAvatar(identity = identity, size = 40.dp)
        Spacer(Modifier.width(LenslySpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (address != null) {
                Spacer(Modifier.height(LenslySpacing.xxs))
                AddressText(
                    address = address,
                    icon = false,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(bottom = LenslySpacing.xs),
    )
}

/** One option in a sheet: its icon and its label, in a row that takes a tap. [destructive] puts both in the error colour. */
@Composable
internal fun SheetOption(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val haptics = rememberKeyHaptics()
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .tapHaptic(haptics)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(LenslySpacing.md))
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}
