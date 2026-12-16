package app.lensly.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletMeta
import app.lensly.app.WalletProfile
import app.lensly.app.WalletReviewRecord
import app.lensly.ui.components.HomeTopBar
import app.lensly.ui.components.LenslyIcons
import app.lensly.ui.components.LumioTextAction
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.components.touchOutset
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslySpacing
import kotlinx.coroutines.delay


/** The test tag of the Scan to sign button. */
internal const val HOME_SCAN_TAG = "home-scan"

/** The test tag of the scrolling content under the top bar. */
internal const val HOME_SCROLL_TAG = "home-scroll"

/** The least height of the Scan to Sign button. */
private val SCAN_MIN_HEIGHT = 52.dp

/** The room above the Scan to Sign button, and between it and the backup note. */
private val SCAN_TOP = 8.dp
private val BACKUP_TOP = 16.dp

/** The gap between the dock's bar and the pairing confirmation above it. */
private val NOTICE_GAP = 32.dp

private const val ENTER_MS = 240

/** How long the pairing confirmation stays on screen. */
private const val NOTICE_MS = 2_400L

/**
 * Home: the vault's front page, from the top down. A small wordmark with the lock; the Scan to sign button; the backup panel, while a
 * wallet's seed is not backed up; the signing activity chart; Recent activity; the wallets as rows; the readiness rows; and a
 * collage of the supported logos. Home is drawn in [LenslyClearTheme], the 2026-12-11 look, whatever theme surrounds it. The action dock is a flat bar at the foot, and the content keeps clear of it. With no wallet, the
 * sections give way to the empty state with Create and Restore.
 *
 * [wallets], [recent] and [readiness] are null until each has been read. [recent] holds every Review Record, which the chart and Recent
 * activity read. [nowMs] is the time that the relative times and the chart's days are read against. The callbacks take a wallet's id
 * where the action is about one wallet, and [onBackup] opens the Show Secret flow of that wallet. [debugNotice], when set, shows a short
 * warning chip beside the wordmark, for example that the keystore is software-only. [notice], when set, shows a short confirmation such as
 * "Wallet Paired", and [onNoticeShown] is called once it has appeared, so the caller can forget it.
 */
@Composable
fun WalletHomeScreen(
    wallets: List<WalletMeta>?,
    recent: List<WalletReviewRecord>?,
    readiness: HomeReadiness?,
    nowMs: Long,
    onOpen: (String) -> Unit,
    onEdit: (String) -> Unit,
    onPair: (String) -> Unit,
    onCreate: () -> Unit,
    onRestore: () -> Unit,
    onScan: () -> Unit,
    onActivity: () -> Unit,
    onWallets: () -> Unit,
    onSettings: () -> Unit,
    onLock: () -> Unit,
    onStartPairing: () -> Unit,
    onNetworks: () -> Unit,
    onTokens: () -> Unit,
    onCatalog: () -> Unit,
    onLockout: () -> Unit,
    onBackup: (String) -> Unit,
    modifier: Modifier = Modifier,
    profiles: Map<String, WalletProfile> = emptyMap(),
    accounts: Map<String, Int> = emptyMap(),
    debugNotice: String? = null,
    notice: String? = null,
    onNoticeShown: () -> Unit = {},
) = LenslyClearTheme {
    var sheetWallet by remember { mutableStateOf<WalletMeta?>(null) }
    val walletNames = remember(wallets) { wallets.orEmpty().associate { it.id to it.name } }
    val newest = remember(recent) { recent?.sortedByDescending { it.record.atMs }?.take(HOME_ACTIVITY_LIMIT) }
    val records = remember(recent) { recent?.map { it.record } }
    // A vault with no wallet shows only the empty state.
    val empty = wallets != null && wallets.isEmpty()
    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            HomeTopBar(wordmark = "LENSLY", onLock = onLock, debugNotice = debugNotice)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .testTag(HOME_SCROLL_TAG)
                    .verticalScroll(rememberScrollState()),
            ) {
                Spacer(Modifier.height(SCAN_TOP))
                if (empty) {
                    EmptyVault(onCreate = onCreate, onRestore = onRestore, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
                } else {
                    ScanToSignButton(onClick = onScan, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
                    if (wallets != null) {
                        val needingBackup = walletsNeedingBackup(wallets)
                        if (needingBackup.isNotEmpty()) {
                            Spacer(Modifier.height(BACKUP_TOP))
                            BackupPanel(
                                wallets = needingBackup,
                                onBackup = onBackup,
                                modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                            )
                        }
                        ActivityChartSection(records = records, nowMs = nowMs, onOpen = onActivity)
                        RecentActivitySection(records = newest, walletNames = walletNames, nowMs = nowMs, onSeeAll = onActivity)
                        WalletListSection(
                            wallets = wallets,
                            profiles = profiles,
                            accounts = accounts,
                            onOpen = onOpen,
                            onLongPress = { sheetWallet = it },
                            onAllWallets = onWallets,
                        )
                        if (readiness != null) {
                            ReadinessSection(
                                readiness = readiness,
                                onNetworks = onNetworks,
                                onTokens = onTokens,
                                onCatalog = onCatalog,
                                onLockout = onLockout,
                            )
                            LogoCollageSection(
                                networkCount = readiness.networkCount,
                                tokenCount = readiness.tokenCount,
                                onNetworks = onNetworks,
                            )
                        }
                    }
                }
                // The room the content keeps clear of the dock: the bar. The collage caption has its own 16 dp under it.
                Spacer(Modifier.height(dockBarHeight()))
            }
        }
        ActionDock(
            onPair = onStartPairing,
            onWallets = onWallets,
            onActivity = onActivity,
            onSettings = onSettings,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        HomeNotice(
            notice = notice,
            onShown = onNoticeShown,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = dockBarHeight() + NOTICE_GAP),
        )
    }
    sheetWallet?.let { wallet ->
        WalletContextSheet(
            wallet = wallet,
            onDismiss = { sheetWallet = null },
            onOpen = onOpen,
            onEdit = onEdit,
            onPair = onPair,
        )
    }
}

/** The large primary button: the ink capsule, at least 52 dp high, with the viewfinder glyph and the words. It opens the scan of any wallet. */
@Composable
private fun ScanToSignButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SCAN_MIN_HEIGHT)
            .testTag(HOME_SCAN_TAG)
            .pressFeedback(interaction, enabled = true)
            .clip(ClearAirCapsule)
            .background(MaterialTheme.colorScheme.primary)
            .tapHaptic(haptics)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 24.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = LenslyIcons.ClearScan,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Scan to Sign",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimary,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The empty state, for a vault with no wallet: the invitation, then the two ways to start. Create begins a wallet's ceremony, as the
 * start screen's Create does, and Restore opens the restore flow.
 */
@Composable
private fun EmptyVault(onCreate: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        // The title sits 24 dp under the top bar: the 8 dp of the page and this gap.
        Spacer(Modifier.height(16.dp))
        Text(
            // The break keeps the two lines even, so "Wallet" never stands alone on the second line.
            text = "Create or Restore\nYour First Wallet",
            style = ClearAirType.titleXL.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(LenslySpacing.xs))
        Text(
            text = "Start with a new wallet of 24 words, or restore one you already have.",
            style = MaterialTheme.typography.bodyLarge.fullLine(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        // One primary action, and Restore as the text action beside it (control rule 1).
        PillButton(text = "Create", onClick = onCreate, accent = true, modifier = Modifier.fillMaxWidth())
        LumioTextAction(
            text = "Restore",
            onClick = onRestore,
            modifier = Modifier.align(Alignment.CenterHorizontally).touchOutset(vertical = 4.dp).heightIn(min = 48.dp),
        )
        Spacer(Modifier.height(LenslySpacing.md))
        Text(
            text = "Nothing leaves this device.",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall.fullLine(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The confirmation after a pairing: a pill that shows [notice] for a few seconds, then fades. It reports the notice once, through
 * [onShown], as soon as it appears, so a later visit does not show it again.
 */
@Composable
private fun HomeNotice(notice: String?, onShown: () -> Unit, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    LaunchedEffect(notice) {
        if (notice != null) {
            text = notice
            visible = true
            onShown()
        }
    }
    LaunchedEffect(visible) {
        if (visible) {
            delay(NOTICE_MS)
            visible = false
        }
    }
    // Under reduced motion the notice appears and goes at once, with no slide or fade.
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduced) EnterTransition.None else fadeIn(tween(ENTER_MS)) + slideInVertically(tween(ENTER_MS)) { it / 2 },
        exit = if (reduced) ExitTransition.None else fadeOut(tween(ENTER_MS)),
    ) {
        Text(
            text = text,
            modifier = Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .clip(ClearAirCapsule)
                .background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimary,
        )
    }
}
