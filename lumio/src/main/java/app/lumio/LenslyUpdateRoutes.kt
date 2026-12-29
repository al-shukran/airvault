package app.lumio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.ui.update.LenslyUpdateBanner
import app.lumio.ui.update.LenslyUpdateCard
import app.lumio.ui.update.LenslyUpdateGate
import app.lumio.ui.update.LenslyUpdateGuide
import app.lumio.ui.update.keptText
import app.lumio.ui.update.pairedRows
import app.lumio.ui.update.warningBody
import app.lumio.update.LenslyWarning
import app.lumio.update.WarningStage
import app.lumio.update.WarningView
import kotlinx.coroutines.launch

private const val CARD_IN_MS = 200
private const val CARD_OUT_MS = 150
private const val CARD_CLOSE_MS = 200

/**
 * Home, or the last warning about an out-of-date Lensly in its place. Home is the only screen an unlock opens, so while the last warning is due nothing
 * of the wallet is composed until the owner types KEEP or pairs with an updated Lensly. Nothing shows until the warning's state is read.
 */
@Composable
internal fun GuardedHomeRoute(navController: NavHostController, gate: VaultGate, selection: NetworkSelection, listVersion: Int, onLock: () -> Unit) {
    val vault = gate.sessionAttachment() as? LumioVault
    val warning = vault?.lenslyWarning
    if (vault == null || warning == null) {
        HomeRoute(navController = navController, gate = gate, selection = selection, listVersion = listVersion, onLock = onLock)
        return
    }
    val view = warning.view.collectAsState().value ?: return
    val selectedId = view.wallets.active(selection) { it.id }?.id
    if (view.stage == WarningStage.GATE) {
        LenslyUpdateGate(
            body = warningBody(view.stage, view.affected, selectedId),
            paired = pairedRows(view.affected),
            safe = view.safe.toString(),
            onHowTo = { navController.navigate(LumioRoute.LENSLY_UPDATE) },
            onPairAgain = { navController.navigate(LumioRoute.PAIR_RESCAN) },
            // On the vault's scope: the gate leaves as soon as the word counts, and the write must not end with it.
            onKeep = { vault.scans.launch { warning.keep() } },
            onLock = onLock,
        )
        return
    }
    HomeRoute(navController = navController, gate = gate, selection = selection, listVersion = listVersion, onLock = onLock) {
        HomeWarning(navController, view, selectedId, warning) { vault.scans.launch { warning.dismiss() } }
    }
}

/** The warning inside Home: the card while a warning is due, or the banner after KEEP. The first card of a visit moves in and is read out. */
@Composable
private fun HomeWarning(navController: NavHostController, view: WarningView, selectedId: String?, warning: LenslyWarning, onDismiss: () -> Unit) {
    val due = view.stage == WarningStage.FIRST || view.stage == WarningStage.SECOND
    val first = remember(due) { due && warning.announce() }
    // The card that leaves keeps its words while it fades.
    var shown by remember { mutableStateOf(view) }
    if (due && shown != view) shown = view
    val visible = remember { MutableTransitionState(due && !first) }
    visible.targetState = due
    if (view.stage == WarningStage.KEPT && view.safe != null) {
        val (title, line) = keptText(view.affected, view.safe)
        LenslyUpdateBanner(title = title, line = line, onOpen = { navController.navigate(LumioRoute.LENSLY_UPDATE) })
        return
    }
    val still = LocalReducedMotion.current
    val rise = with(LocalDensity.current) { 8.dp.roundToPx() }
    AnimatedVisibility(
        visibleState = visible,
        enter = if (still) EnterTransition.None else fadeIn(tween(CARD_IN_MS)) + slideInVertically(tween(CARD_IN_MS)) { rise },
        exit = if (still) ExitTransition.None else fadeOut(tween(CARD_OUT_MS)) + shrinkVertically(tween(CARD_CLOSE_MS, delayMillis = CARD_OUT_MS)),
    ) {
        LenslyUpdateCard(
            level = if (shown.stage == WarningStage.SECOND) 2 else 1,
            body = warningBody(shown.stage, shown.affected, selectedId),
            paired = pairedRows(shown.affected),
            safe = shown.safe.toString(),
            onHowTo = { navController.navigate(LumioRoute.LENSLY_UPDATE) },
            onPairAgain = { navController.navigate(LumioRoute.PAIR_RESCAN) },
            onDismiss = onDismiss,
            announced = first,
        )
    }
}

/** How to update Lensly. It leaves when no paired wallet needs it any more. */
@Composable
internal fun LenslyUpdateRoute(navController: NavHostController, gate: VaultGate, onLock: () -> Unit) {
    if (gate.openSession() == null) {
        LaunchedEffect(Unit) { navController.openHidden(GateRoutes.GATE) }
        return
    }
    val warning = (gate.sessionAttachment() as? LumioVault)?.lenslyWarning
    val view = warning?.view?.collectAsState()?.value
    if (view == null || view.affected.isEmpty()) {
        LaunchedEffect(view) { if (warning == null || view != null) navController.popBackStack() }
        return
    }
    LenslyUpdateGuide(
        paired = pairedRows(view.affected),
        safe = view.safe.toString(),
        onPairAgain = { navController.navigate(LumioRoute.PAIR_RESCAN) },
        onBack = { navController.popBackStack() },
        onLock = onLock,
    )
}

/** Reads the paired wallets again for the warning, each time one is saved or deleted. */
@Composable
internal fun RefreshLenslyWarning(listVersion: Int) {
    val app = LocalContext.current.applicationContext as LumioApp
    LaunchedEffect(listVersion) { if (listVersion > 0) app.lumioVault()?.lenslyWarning?.refresh() }
}

/** Whether the last warning stands in place of the wallet. */
internal fun VaultGate.lenslyGateDue(): Boolean = (sessionAttachment() as? LumioVault)?.lenslyWarning?.view?.value?.stage == WarningStage.GATE

/**
 * Leaves a pairing that was not saved: back to the warning that opened it, or to Accounts. While the last warning is due it is always the warning, also
 * after a turn of the phone has dropped the draft, so no way out of the pairing opens the wallet.
 */
internal fun NavHostController.leaveReview(gate: VaultGate, draft: PairDraft) {
    val back = draft.fromWarning || gate.lenslyGateDue()
    draft.clear()
    if (!back || !popBackStack()) backToAccounts()
}
