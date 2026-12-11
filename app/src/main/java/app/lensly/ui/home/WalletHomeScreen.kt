package app.lensly.ui.home

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.semantics.Role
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
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.fullLine
import app.lensly.ui.wallet.WALLET_GUTTER
import kotlinx.coroutines.delay


/** The test tag of the Scan to sign button. */
internal const val HOME_SCAN_TAG = "home-scan"

/** The test tag of the scrolling content under the top bar. */
internal const val HOME_SCROLL_TAG = "home-scroll"

private val SCAN_HEIGHT = 56.dp

/** The room between two parts of the content: the 24 dp section step of the 8 dp grid. */
private val SECTION_GAP = LenslySpacing.lg

/** The room before Readiness, which is the group of device checks rather than of the wallet. */
private val READINESS_GAP = 40.dp

/** The room the content keeps clear of the dock: the bar and the page gutter. */
private val DOCK_CLEARANCE = DOCK_BAR_HEIGHT + WALLET_GUTTER

/** The bottom edge of the pairing confirmation: it sits just above the dock. */
private val NOTICE_BOTTOM = 100.dp

private const val ENTER_MS = 240

/** How long the pairing confirmation stays on screen. */
private const val NOTICE_MS = 2_400L

/**
 * Home: the vault's front page, from the top down. A small wordmark with the lock; the Scan to sign button; the backup panel, while a
 * wallet's seed is not backed up; the signing activity chart; Recent activity; the wallets as a row of cards; the readiness tiles; and a
 * collage of the supported logos. The action dock is a flat bar at the foot, and the content keeps clear of it. With no wallet, the
 * sections give way to the empty state with Create and Restore.
 *
 * [wallets], [recent] and [readiness] are null until each has been read. [recent] holds every Review Record, which the chart and Recent
 * activity read. [nowMs] is the time that the relative times and the chart's days are read against. The callbacks take a wallet's id
 * where the action is about one wallet, and [onBackup] opens the Show Secret flow of that wallet. [debugNotice], when set, shows a short
 * warning chip beside the wordmark, for example that the keystore is software-only. [notice], when set, shows a short confirmation such as
 * "Wallet Paired", and [onNoticeShown] is called once it has appeared, so the caller can forget it.
 *
 * The empty state takes the Lensly Clear look (the 2026-12-11 onboarding design, ONB-1). The Home with wallets keeps its look until its own
 * redesign phase.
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
) {
    var sheetWallet by remember { mutableStateOf<WalletMeta?>(null) }
    val walletNames = remember(wallets) { wallets.orEmpty().associate { it.id to it.name } }
    val newest = remember(recent) { recent?.sortedByDescending { it.record.atMs }?.take(HOME_ACTIVITY_LIMIT) }
    val records = remember(recent) { recent?.map { it.record } }
    // A vault with no wallet shows only the empty state.
    val empty = wallets != null && wallets.isEmpty()
    EmptyHomeTheme(empty) {
        Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                HomeTopBar(wordmark = "LENSLY", onLock = onLock, debugNotice = debugNotice)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .testTag(HOME_SCROLL_TAG)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Spacer(Modifier.height(SECTION_GAP))
                    if (empty) {
                        EmptyVault(onCreate = onCreate, onRestore = onRestore, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
                    } else {
                        ScanToSignButton(onClick = onScan, modifier = Modifier.padding(horizontal = WALLET_GUTTER))
                        if (wallets != null) {
                            val needingBackup = walletsNeedingBackup(wallets)
                            if (needingBackup.isNotEmpty()) {
                                Spacer(Modifier.height(SECTION_GAP))
                                BackupPanel(
                                    wallets = needingBackup,
                                    onBackup = onBackup,
                                    modifier = Modifier.padding(horizontal = WALLET_GUTTER),
                                )
                            }
                            Spacer(Modifier.height(SECTION_GAP))
                            ActivityChartSection(records = records, nowMs = nowMs, onOpen = onActivity)
                            Spacer(Modifier.height(SECTION_GAP))
                            RecentActivitySection(records = newest, walletNames = walletNames, nowMs = nowMs, onSeeAll = onActivity)
                            Spacer(Modifier.height(SECTION_GAP))
                            WalletListSection(
                                wallets = wallets,
                                profiles = profiles,
                                accounts = accounts,
                                onOpen = onOpen,
                                onLongPress = { sheetWallet = it },
                                onAllWallets = onWallets,
                            )
                            if (readiness != null) {
                                // Readiness starts beneath the dock on the first screen, so none of its heading shows above the dock.
                                Spacer(Modifier.height(READINESS_GAP))
                                ReadinessSection(
                                    readiness = readiness,
                                    onNetworks = onNetworks,
                                    onTokens = onTokens,
                                    onCatalog = onCatalog,
                                    onLockout = onLockout,
                                )
                                Spacer(Modifier.height(SECTION_GAP))
                                LogoCollageSection(
                                    networkCount = readiness.networkCount,
                                    tokenCount = readiness.tokenCount,
                                    onNetworks = onNetworks,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(DOCK_CLEARANCE))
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
                    .padding(bottom = NOTICE_BOTTOM),
            )
        }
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

/** The Lensly Clear theme for the empty state, and the theme in composition for any other. */
@Composable
private fun EmptyHomeTheme(empty: Boolean, content: @Composable () -> Unit) {
    if (empty) LenslyClearTheme(content = content) else content()
}

/** The large primary button: the accent fill, the viewfinder glyph and the words. It opens the scan of any wallet. */
@Composable
private fun ScanToSignButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(SCAN_HEIGHT)
            .testTag(HOME_SCAN_TAG)
            .pressFeedback(interaction, enabled = true)
            .clip(LenslyPillShape)
            .background(MaterialTheme.colorScheme.primary)
            .tapHaptic(haptics)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = LenslyIcons.QrScan,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(LenslySpacing.sm))
        Text(
            text = "Scan to Sign",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimary,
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
        Text(
            // The break keeps the two lines even, so "wallet" never stands alone on the second line.
            text = "Create or restore\nyour first wallet",
            style = MaterialTheme.typography.headlineLarge.fullLine(),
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
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(LenslySpacing.sm))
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
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(ENTER_MS)) + slideInVertically(tween(ENTER_MS)) { it / 2 },
        exit = fadeOut(tween(ENTER_MS)),
    ) {
        Text(
            text = text,
            modifier = Modifier
                .clip(LenslyPillShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = LenslySpacing.md, vertical = LenslySpacing.sm),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
