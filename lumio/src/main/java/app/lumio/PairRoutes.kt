package app.lumio

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.app.export.PairingPayload
import app.lensly.app.vaultGate
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lensly.core.vault.VaultSession
import app.lumio.data.config.FinishItem
import app.lumio.data.config.FinishSetupStore
import app.lumio.home.HomeLoader
import app.lumio.network.NetworkMode
import app.lumio.pair.FirstSync
import app.lumio.pair.FirstSyncImport
import app.lumio.pair.FirstSyncImports
import app.lumio.pair.AccountDiff
import app.lumio.pair.BookDiff
import app.lumio.pair.PairBookDiff
import app.lumio.pair.PairAccountDiff
import app.lumio.pair.PairScan
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.pair.PairNeedsTick
import app.lumio.pair.PairingRefusal
import app.lumio.pair.ScanStep
import app.lumio.pair.SyncRow
import app.lumio.pair.SyncStep
import app.lumio.scan.rememberScanPump
import app.lumio.ui.pair.FirstSyncScreen
import app.lumio.ui.pair.PairChrome
import app.lumio.ui.pair.PairReviewScreen
import app.lumio.ui.pair.PairScanScreen
import app.lumio.ui.pair.updateNeedsTick
import app.lumio.ui.update.outdatedLine
import app.lumio.update.sentVersion
import app.lumio.wallets.WalletsLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the scan says on the camera's one status line: before a part arrives, while an undeclared code is read, and when no new part comes. */
internal const val SCAN_HINT = "Looking for Lensly's code"
internal const val SCAN_READING = "Reading the code. Keep the camera on it."
internal const val SCAN_STALLED = "Move a little closer, or tilt to cut glare."

/** How long a scan waits for a new part before it asks the owner to move closer (section 2.1). */
private const val STALL_AFTER_MS = 6_000L

/** The pause after the last part, while the bar fills and the check shows, before the review opens (section 2.1). */
private const val COMPLETE_MS = 350L

/** The status line while an animated code is read: how many of its parts are in, against the number that it declares. */
internal fun readingStatus(received: Int, expected: Int): String =
    if (expected <= 0) SCAN_READING else "${minOf(received, expected)} of about $expected parts · hold steady"
private const val SAVE_FAILED = "The pairing could not be saved. Try again."

/** The pause between the frames of the debug fixture, long enough for the progress to show. */
private const val FIXTURE_FRAME_MS = 350L

/**
 * The scan for a pairing code, on [route] and drawn with [chrome]: the first run's step 10 or a page pushed from Wallets, Settings or Re-Pair. Each
 * frame goes through [PairScan]. A complete pairing opens the review, and a refused code is reported before the scan starts again. A pairing that
 * [PairedWallets.save] would refuse, one that gives an account of a paired wallet another key, is refused here in the same way, so the review does
 * not open for it and a code still in view is refused again in place. Back leaves the scan: from the first run it opens Home, as the system back does.
 */
@Composable
internal fun PairScanRoute(navController: NavHostController, draft: PairDraft, route: String, chrome: PairChrome) {
    val activity = LocalActivity.current
    val gate = LocalContext.current.vaultGate()
    var scan by remember { mutableStateOf(PairScan()) }
    val scanPump = rememberScanPump()
    var progress by remember { mutableStateOf<Float?>(null) }
    var status by remember { mutableStateOf(SCAN_HINT) }
    var finished by remember { mutableStateOf(false) }
    var complete by remember { mutableStateOf(false) }
    // A refusal is the only text that says why the pairing did not open: it stays until a new part is read, and the stall hint never replaces it.
    var refused by remember { mutableStateOf(false) }
    // True while the scan read a code that is not part of the code being read: the page says so, with Start Scan Again (#3695).
    var notPart by remember { mutableStateOf(false) }
    var parts by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    // The page is still the current destination only while it shows: Back and the top bar's back pop it before a check or the pause ends (#3768).
    fun onThisPage(): Boolean = navController.currentBackStackEntry?.destination?.route == route

    fun onText(text: String) {
        if (finished) return
        val owner = scan
        scanPump.submit(text, isCurrent = { scan === owner }, decode = { owner.onText(it) }) { step ->
            // A taken part clears the not-part line, as a new code does on Lensly; Ignored changes nothing.
            if (step != ScanStep.Ignored) notPart = step == ScanStep.NotPart
            when (step) {
                is ScanStep.Reading -> {
                    progress = step.fraction
                    status = readingStatus(step.received, step.expected)
                    refused = false
                    parts++
                }
                is ScanStep.Complete -> {
                    finished = true
                    // The code read is a new one, so an earlier refusal no longer says anything about it.
                    if (refused) status = SCAN_HINT
                    refused = false
                    scope.launch {
                        // A refusal that cannot be read here leaves the check to the save, which makes it again (issue #1901).
                        val session = gate.openSession()
                        val refusal = session?.let { open -> onVault(null) { PairedWallets.refusalOf(open, step.pairing) } }
                        // Back or the top bar's back during the read left this page: the result is dropped (#3768).
                        if (!onThisPage()) return@launch
                        if (refusal != null) {
                            scan = PairScan()
                            progress = null
                            status = refusal
                            refused = true
                            finished = false
                            return@launch
                        }
                        progress = 1f
                        complete = true
                        // The bar fills and the check shows for a moment before the review opens (section 2.1).
                        delay(COMPLETE_MS)
                        // Back during the pause left this page, so the review does not open over the page Back opened (#3768).
                        if (!onThisPage()) return@launch
                        draft.pairing = step.pairing
                        val opener = navController.previousBackStackEntry?.destination?.route
                        draft.fromWarning = route == LumioRoute.PAIR_RESCAN && (opener == LumioRoute.HOME || opener == LumioRoute.LENSLY_UPDATE)
                        navController.navigate(LumioRoute.PAIR_REVIEW) {
                            popUpTo(route) { inclusive = true }
                        }
                    }
                }
                is ScanStep.Refused -> {
                    scan = PairScan()
                    progress = null
                    status = step.reason
                    refused = true
                }
                ScanStep.NotPart, ScanStep.Ignored -> Unit
            }
        }
    }

    /** Start Scan Again: a new scan on the same page, with the scan hint and the stall wait started over (#3695). */
    fun scanAgain() {
        scan = PairScan()
        progress = null
        status = SCAN_HINT
        refused = false
        notPart = false
        parts++
    }

    // A debug build can read a fixture in place of the camera, so the flow can be shown without one. Release builds have no fixture.
    LaunchedEffect(Unit) {
        DebugPairFixture.partsFor(activity?.intent)?.forEach { part ->
            delay(FIXTURE_FRAME_MS)
            onText(part)
        }
    }
    // Each new part restarts the wait: when none comes for a while, the code is probably out of focus or in glare. A refusal stays (issue #2939),
    // and so does the caption under a code that is not part of this one: moving closer is the wrong advice there (#3695).
    LaunchedEffect(parts) {
        delay(STALL_AFTER_MS)
        if (!finished && !refused && !notPart) status = SCAN_STALLED
    }
    BackHandler { navController.popBackStack() }
    PairScanScreen(
        chrome = chrome,
        progress = progress,
        status = status,
        complete = complete,
        refused = refused,
        // The Camera Denied note hides a refusal, so the refusal is cleared, and the scan hint waits for the camera to come back (issue #3012).
        onRefusalHidden = {
            refused = false
            status = SCAN_HINT
        },
        onStartAgain = if (notPart) ({ scanAgain() }) else null,
        onText = ::onText,
    )
}

/** The scan as a page pushed from Wallets, Settings or Re-Pair: back returns one page, and the lock locks Lumio. */
@Composable
internal fun PairPage(navController: NavHostController, draft: PairDraft, route: String, title: String, onLock: () -> Unit) =
    PairScanRoute(navController, draft, route, PairChrome.Page(title = title, onBack = { navController.popBackStack() }, onLock = onLock))

/**
 * The review of the pairing that the scan read. Saving stores it, and the owner returns to Home. For a wallet that is already paired it lists the
 * accounts the pairing adds and removes, and for every pairing what it changes in the wallet's Address Book. A pairing that the save refuses shows the refusal in place of the save failure: the scan refuses it before
 * the review opens, so this is only reached when the wallet changed in between.
 */
@Composable
internal fun PairReviewRoute(
    navController: NavHostController,
    gate: VaultGate,
    draft: PairDraft,
    onChanged: () -> Unit,
    onLock: () -> Unit,
) {
    val session = gate.openSession()
    // The review keeps the pairing it opened with. Save clears the draft, and that must not send the review back to Wallets as it leaves for First sync.
    val pairing = remember { draft.pairing }
    var error by remember { mutableStateOf<String?>(null) }
    // True while a save runs: Save is disabled, and a tap during the save does nothing (#3666, #3680).
    var saving by remember { mutableStateOf(false) }
    // System back waits for a save that runs, so the save's outcome (First sync) still follows it (#3574, #3590).
    BackHandler(enabled = saving) {}
    val scope = rememberCoroutineScope()
    // What the pairing changes in the paired wallet of its fingerprint. Null while it is read. A read that fails counts as no paired wallet, and its
    // book as empty (issue #1900); the save checks the wallet again.
    var changes by remember { mutableStateOf<PairChanges?>(null) }
    // The owner's tick on an update that adds accounts or Address Book entries (#3654).
    var ticked by remember { mutableStateOf(false) }
    LaunchedEffect(session, pairing) {
        if (session != null && pairing != null) {
            changes = onVault(PairChanges(null, PairBookDiff.diff(emptyList(), pairing.addressBook))) { pairChangesOf(session, pairing) }
        }
    }
    if (session == null) {
        LaunchedEffect(Unit) { navController.openHidden(GateRoutes.GATE) }
        return
    }
    if (pairing == null) {
        LaunchedEffect(Unit) { navController.leaveReview(gate, draft) }
        return
    }
    val warning = (gate.sessionAttachment() as? LumioVault)?.lenslyWarning
    val stored = changes?.stored
    val diff = stored?.second
    PairReviewScreen(
        pairing = pairing,
        alreadyPaired = stored != null,
        error = error ?: stored?.takeIf { it.second.conflict }?.let { PairAccountDiff.refusal(it.first) },
        added = diff?.added.orEmpty(),
        removed = diff?.removed.orEmpty(),
        book = changes?.book,
        busy = saving,
        ticked = ticked,
        onTick = { ticked = it },
        outdated = outdatedLine(pairing.sentVersion(), warning?.view?.collectAsState()?.value?.safe),
        onSave = {
            if (saving) return@PairReviewScreen
            saving = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { PairedWallets.save(session, pairing, System.currentTimeMillis(), compared = ticked) }.onSuccess {
                        runCatching { FinishSetupStore.tick(session, FinishItem.PAIR) }
                    }
                }
                val saved = result.getOrNull()
                val failure = result.exceptionOrNull()
                if (failure is PairNeedsTick) {
                    // The save found an update to compare that the review did not show: it had not read the wallet yet, or the wallet changed since.
                    // The review reads the changes again and waits for the box; changes that cannot be read show the save failure (#3654).
                    val now = withContext(Dispatchers.IO) { runCatching { pairChangesOf(session, pairing) }.getOrNull() }
                    if (now?.needsTick == true) changes = now else error = SAVE_FAILED
                }
                saving = false
                if (saved == null) {
                    if (failure !is PairNeedsTick) error = (failure as? PairingRefusal)?.message ?: SAVE_FAILED
                } else {
                    draft.clear()
                    onChanged()
                    // The pairing replaced the wallet's records, so the import kept for its earlier pairing is dropped: the next import reads them.
                    (gate.sessionAttachment() as? LumioVault)?.also { vault ->
                        vault.firstSyncs.drop(saved.id)
                        vault.portfolio?.forgetTransaction()
                    }
                    // The first sync leads on to the wallet, so it waits while the pairing just saved is still from an out-of-date Lensly and the last
                    // warning is due.
                    warning?.refresh()
                    if (gate.lenslyGateDue()) {
                        navController.popBackStack(LumioRoute.HOME, inclusive = false)
                    } else {
                        navController.navigate(LumioRoute.firstSync(saved.id)) { popUpTo(LumioRoute.WALLETS) { inclusive = false } }
                    }
                }
            }
        },
        onCancel = {
            // Cancel and the top bar's back wait for a save that runs, for the same reason (#3574, #3590).
            if (saving) return@PairReviewScreen
            navController.leaveReview(gate, draft)
        },
        onLock = onLock,
    )
}

/**
 * What a pairing changes in the paired wallet of its fingerprint: [stored] is the wallet's name and what the pairing changes in its accounts, null
 * when no wallet has the fingerprint (a wallet that does not read in full holds nothing to compare, so each account is added), and [book] what it
 * changes in the wallet's Address Book. [needsTick] is true for an update that adds accounts or Address Book entries ([updateNeedsTick], #3654).
 */
private class PairChanges(val stored: Pair<String, AccountDiff>?, val book: BookDiff) {
    val needsTick: Boolean get() = stored != null && updateNeedsTick(stored.second.added, book)
}

/** What [pairing] changes in the paired wallet of its fingerprint in [session], readable or not ([PairedWallets.unreadableWith]). */
private fun pairChangesOf(session: VaultSession, pairing: PairingPayload): PairChanges {
    val wallet = PairedWallets.list(session).firstOrNull { it.fingerprint == pairing.fingerprint }
        ?: PairedWallets.unreadableWith(session, pairing.fingerprint)
    return PairChanges(wallet?.let { it.name to PairAccountDiff.diff(it, pairing) }, PairBookDiff.diff(wallet?.addressBook.orEmpty(), pairing.addressBook))
}

/**
 * Runs [block] off the main thread, and returns [default] when it cannot read: the lock may have closed the session under it, and a Home
 * that shows nothing is better than a crash.
 */
internal suspend fun <T> onVault(default: T, block: suspend () -> T): T = withContext(Dispatchers.IO) {
    try {
        block()
    } catch (e: Exception) {
        default
    }
}

/**
 * The first sync of the wallet [walletId], opened when its pairing is saved. Its reads run on the vault's scan scope, so they go on when the owner
 * leaves and stop when the vault locks. This is the last step of the onboarding, so only Continue leaves it, for the wallet. View Accounts opens the
 * wallet above this step, and the system back stays here.
 */
@Composable
internal fun FirstSyncRoute(navController: NavHostController, gate: VaultGate, walletId: String, mode: NetworkMode, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val session = gate.openSession()
    // A locked vault has no Lumio state, so its import is not kept and each visit starts it again.
    val vault = gate.sessionAttachment() as? LumioVault
    val imports = vault?.firstSyncs ?: FirstSyncImports()
    // The import as an earlier visit left it: its rows show on the first frame, and its reads do not run again.
    var imported by remember(session, walletId, mode) { mutableStateOf(imports.get(walletId, mode)) }
    fun finish() {
        navController.backToAccounts()
        navController.navigate(LumioRoute.wallet(walletId))
    }
    fun viewAccounts() {
        navController.navigate(LumioRoute.wallet(walletId)) { launchSingleTop = true }
    }
    // The system back stays on this step, so only Continue leaves the onboarding.
    BackHandler {}
    if (session == null) {
        LaunchedEffect(Unit) { navController.openHidden(GateRoutes.GATE) }
        return
    }
    // Each visit reads the wallet again. The vault may have lost it while the owner was away, and a wallet
    // that is gone leaves for the wallets list.
    LaunchedEffect(session, walletId, mode) {
        val wallet = onVault(null) { PairedWallets.list(session).firstOrNull { it.id == walletId } }
        if (wallet == null) {
            navController.backToAccounts()
        } else {
            val sync = imports.get(walletId, mode)?.sync ?: FirstSync(firstSyncSteps(app, session, mode, wallet))
            imported = FirstSyncImport(wallet, sync).also { imports.put(walletId, mode, it) }
        }
    }
    val current = imported ?: return
    val sync = current.sync
    // The reads write the vault's caches, so the board shows them as each step ends, even when the owner left for the wallet page in the meantime.
    LaunchedEffect(sync) { vault?.startFirstSync(sync) }
    val rows by sync.rows.collectAsState()
    val wallet = current.wallet
    val families = listOf<List<*>>(wallet.evmAddresses, wallet.bitcoin, wallet.solana, wallet.algorand)
    FirstSyncScreen(
        walletName = wallet.name,
        accounts = families.sumOf { it.size },
        chains = families.count { it.isNotEmpty() },
        rows = rows,
        onViewAccounts = ::viewAccounts,
        onFinish = ::finish,
        onLock = onLock,
    )
}

/**
 * Runs [sync] on this vault's work scope, so it goes on when the screen leaves and ends when the vault locks. A vault that locked mid-sync drops its
 * imports with it, so the next unlock starts the first sync again.
 */
internal fun LumioVault.startFirstSync(sync: FirstSync): Job = scans.launch { sync.run { wallets?.showCaches() } }

/**
 * The reads of the first sync of [wallet] on [mode]'s side, in order: the Bitcoin scans, the Ethereum balances, the Solana and Algorand balances,
 * then the prices. A row exists only for a chain that the wallet has accounts on.
 */
internal fun firstSyncSteps(app: LumioApp, session: VaultSession, mode: NetworkMode, wallet: PairedWallet): List<SyncStep> = buildList {
    if (wallet.bitcoin.isNotEmpty()) {
        add(
            SyncStep(listOf(SyncRow.BITCOIN)) {
                HomeLoader.scanBitcoin(app, session, mode)
                emptySet()
            },
        )
    }
    if (wallet.evmAddresses.isNotEmpty()) {
        add(
            SyncStep(listOf(SyncRow.EVM)) {
                if (HomeLoader.refreshEvm(app, session, mode).isEmpty()) emptySet() else setOf(SyncRow.EVM)
            },
        )
    }
    val native = listOfNotNull(
        SyncRow.SOLANA.takeIf { wallet.solana.isNotEmpty() },
        SyncRow.ALGORAND.takeIf { wallet.algorand.isNotEmpty() },
    )
    if (native.isNotEmpty()) {
        add(
            SyncStep(native) {
                HomeLoader.refreshNative(app, session, mode).map { if (it.network.isSol) SyncRow.SOLANA else SyncRow.ALGORAND }.toSet()
            },
        )
    }
    add(
        SyncStep(listOf(SyncRow.PRICES)) {
            WalletsLoader.read(app, session, mode)
            emptySet()
        },
    )
}
