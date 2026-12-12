package app.lumio

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.app.autoAccountName
import app.lensly.app.InternalAccount
import app.lensly.app.isAddressLikeName
import app.lensly.app.plainName
import app.lensly.app.plainNameOrNull
import app.lensly.core.registry.Registry
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.approvals.ApprovalAccount
import app.lumio.approvals.ApprovalCache
import app.lumio.approvals.ApprovalCheck
import app.lumio.approvals.ApprovalKey
import app.lumio.approvals.ApprovalNetwork
import app.lumio.approvals.ApprovalScan
import app.lumio.approvals.ApprovalTarget
import app.lumio.approvals.ApprovalTokens
import app.lumio.approvals.ApprovalsPage
import app.lumio.approvals.ApprovalsPages
import app.lumio.approvals.checkedAtAfter
import app.lumio.approvals.EvmApprovalReads
import app.lumio.approvals.RevokeMark
import app.lumio.approvals.UncheckedReason
import app.lumio.approvals.mark
import app.lumio.approvals.withoutRevoked
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.pair.plainNames
import app.lumio.pair.sharedAddressBook
import app.lumio.tokens.CustomTokenStore
import app.lumio.tokens.Token
import app.lumio.ui.approvals.TokenApprovalsScreen
import app.lumio.ui.transactions.AccountFace
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.home.tokenIcon
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the approvals check reads before it starts: the EVM networks that are on in the current mode, each with its [targets] entry and its token
 * counts, every EVM account of every paired wallet, the tokens by chain and lower-case contract, the names Lumio holds for addresses (the
 * address book and the wallets' own accounts) by lower-case address, and the bundled spender list's names (`SpenderNames`, #2762 D3) by chain
 * ID and lower-case address. [addressLike] holds the lower-case addresses whose name Lumio holds is not shown because it looks like part of an
 * address ([approvalAddressLikeOf], #3386). [custom] holds the chain IDs and lower-case contracts of the tokens only the owner added, which no list of
 * Lumio's holds: their rows and revoke reviews mark them as custom tokens that are not verified (#3724).
 */
internal class ApprovalsSetup(
    val networks: List<ApprovalNetwork>,
    val targets: List<ApprovalTarget>,
    val accounts: List<ApprovalAccount>,
    val tokens: Map<Pair<Long, String>, Token>,
    val names: Map<String, String>,
    val listed: Map<Pair<Long, String>, String>,
    val icons: Map<Pair<Long, String>, AssetIconSpec>,
    val networkIcons: Map<Long, AssetIconSpec>,
    val addressLike: Set<String> = emptySet(),
    val custom: Set<Pair<Long, String>> = emptySet(),
) {
    /** Whether the token of [contract] (lower case) on [chainId] is one only the owner added ([custom]). */
    fun isCustom(chainId: Long, contract: String): Boolean = (chainId to contract) in custom

    /**
     * The page for [checks] ([ApprovalsPages.pageOf]) with the tokens, spender names and marks this setup holds: a spender whose name looks like part
     * of an address ([addressLike]) and a token only the owner added ([custom]). [revokes] and [checkedAt] are as there.
     */
    fun pageOf(checks: Map<Long, ApprovalCheck>, revokes: Map<ApprovalKey, RevokeMark> = emptyMap(), checkedAt: String? = null): ApprovalsPage =
        ApprovalsPages.pageOf(networks, accounts, checks, { chainId, contract -> tokens[chainId to contract] }, ::spenderName, revokes, checkedAt, addressLike::contains, ::isCustom)

    /**
     * The name of [spender] (lower case) on [chainId]: the address book's or the wallets' own, which win as the user set them, else the bundled
     * spender list's for that network, else null ("Unknown Spender").
     */
    fun spenderName(chainId: Long, spender: String): String? = names[spender] ?: listed[chainId to spender]
}

/** Reads [ApprovalsSetup] from the vault. It reads the vault, so the caller runs it off the main thread. */
internal fun approvalsSetupOf(registry: Registry, defaults: List<Token>, listed: Map<Pair<Long, String>, String>, session: VaultSession, mode: NetworkMode): ApprovalsSetup {
    val settings = EvmSettingsStore.read(session)
    val chains = EvmCatalog.chains(registry, settings).filter { it.chainId in settings.enabled && mode.holds(it) }
    val custom = CustomTokenStore.read(session)
    val wallets = PairedWallets.list(session)
    val targets = chains.map { ApprovalTarget(it, ApprovalTokens.onChain(registry, defaults, custom, it.chainId)) }
    val networks = chains.zip(targets) { chain, target ->
        ApprovalNetwork(chain.chainId, chain.name, target.tokens.size, ApprovalTokens.onChain(registry, defaults, emptyList(), chain.chainId).size)
    }
    val accounts = approvalAccountsOf(wallets)
    val (tokens, added) = approvalTokensOf(registry.tokens().map { Token(it.chainId, it.contract, it.symbol, it.name, it.decimals) } + defaults, custom)
    val icons = tokens.mapValues { (key, token) -> tokenIcon(registry.token(key.first, key.second), null, token.symbol) }
    return ApprovalsSetup(
        networks, targets, accounts, tokens, approvalNamesOf(wallets), listed, icons, chains.associate { it.chainId to chainIconOf(registry, it.chainId, it.name) },
        approvalAddressLikeOf(wallets),
        added,
    )
}

/**
 * The tokens by chain ID and lower-case contract, and the keys of the ones only [custom] holds. A token listed twice keeps the first: [known] (the
 * registry's, then the bundled defaults), then the owner's [custom] tokens, so an added token with a known contract is the known token (#3724).
 */
internal fun approvalTokensOf(known: List<Token>, custom: List<Token>): Pair<Map<Pair<Long, String>, Token>, Set<Pair<Long, String>>> {
    val tokens = LinkedHashMap<Pair<Long, String>, Token>()
    known.forEach { tokens.putIfAbsent(it.chainId to it.contract.lowercase(), it) }
    val added = custom.mapNotNull { token -> (token.chainId to token.contract.lowercase()).takeIf { tokens.putIfAbsent(it, token) == null } }.toSet()
    return tokens to added
}

/**
 * The EVM accounts of [wallets] as their headers show them. A name goes through [plainNameOrNull], as on Send: one with nothing visible left, or one
 * that reads as an address, gives way to the account's Auto-Name, then to "Account" ([AccountFace.UNKNOWN]) when the Auto-Name reads as an address too
 * (a wallet named before the check), and direction characters are removed. A dropped name is marked ([ApprovalAccount.addressLikeName], [nameDropped]),
 * so its header says why (#3386, #3442).
 */
internal fun approvalAccountsOf(wallets: List<PairedWallet>): List<ApprovalAccount> = wallets.flatMap { wallet ->
    wallet.evmAccounts.map {
        val own = InternalAccount(it.name, autoAccountName(wallet.autoNameBase, it.index), null)
        ApprovalAccount(wallet.id, wallet.name, own.plainName() ?: AccountFace.UNKNOWN.title, it.index, it.address, own.nameDropped())
    }
}

/**
 * The names of spenders by lower-case address: the address book's and the wallets' own accounts', as plain text ([plainNameOrNull]). A name with
 * nothing visible left, or one that reads as an address, is left out, so its row reads the bundled list's name for that network, or "Unknown Spender",
 * above the spender's address, and says why when the name looks like part of an address ([approvalAddressLikeOf], #3386).
 */
internal fun approvalNamesOf(wallets: List<PairedWallet>): Map<String, String> =
    sharedAddressBook(wallets).mapNotNull { entry -> plainNameOrNull(entry.name)?.let { entry.address.lowercase() to it } }.toMap() +
        ownAccountsOf(wallets).plainNames().mapKeys { it.key.lowercase() }

/**
 * The lower-case addresses whose name Lumio holds is not shown on a spender's row because it looks like part of an address (#3386): an own account
 * whose Display Name, or Auto-Name with no Display Name, does ([nameDropped], #3442), and an address book entry whose name does when no other entry and no own account names that address.
 */
internal fun approvalAddressLikeOf(wallets: List<PairedWallet>): Set<String> {
    val own = ownAccountsOf(wallets).mapKeys { it.key.lowercase() }
    val book = sharedAddressBook(wallets)
    val named = book.filter { plainNameOrNull(it.name) != null }.map { it.address.lowercase() }.toSet() + own.keys
    return book.filter { isAddressLikeName(it.name) }.map { it.address.lowercase() }.filterNot { it in named }.toSet() +
        own.filterValues { it.nameDropped() }.keys
}

/**
 * The Token Approvals screen (#2762 T5, T6), opened from its Settings row. Opening it checks every network that is on; [ApprovalsPages] decides what it
 * shows from each network's state, so "No Open Approvals" shows only once every network was read in full. Check Again checks them all again, and a
 * network's note checks that network again. Tapping a row opens its revoke. A row whose revoke the vault follows shows where it stands, and leaves the
 * list once an allowance read after its receipt is 0 ([withoutRevoked]).
 */
@Composable
internal fun TokenApprovalsRoute(navController: NavHostController, gate: VaultGate, selection: NetworkSelection, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    val vault = app.lumioVault()
    val mode = selection.mode
    // A read that fails is kept as a failure, so the page says the check did not start and Check Again reads it again (`reads`).
    var reads by remember { mutableIntStateOf(0) }
    val setup by produceState<Result<ApprovalsSetup>?>(initialValue = null, session, mode, reads) {
        value = if (session == null) null else withContext(Dispatchers.IO) { runCatching { approvalsSetupOf(app.registry, app.defaultTokens, app.spenderNames, session, mode) } }
    }
    val scope = rememberCoroutineScope()
    var checks by remember { mutableStateOf<Map<Long, ApprovalCheck>>(emptyMap()) }
    var startedAt by remember { mutableStateOf<Map<Long, Long>>(emptyMap()) }
    var checkedAt by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val read = setup ?: return
    if (session == null || vault == null) return
    val current = read.getOrNull()
    if (current == null) {
        TokenApprovalsScreen(
            page = ApprovalsPage.NotStarted,
            iconOf = { AssetIconSpec.Letter("?") },
            networkIconOf = { AssetIconSpec.Letter("?") },
            backLabel = navController.backLabel(),
            offline = rememberSettingsOffline(),
            onRevoke = {},
            onCheckAgain = { reads++ },
            onRetry = {},
            onBack = { navController.popBackStack() },
            onLock = onLock,
        )
        return
    }
    val scan = remember(session, vault) { ApprovalScan(EvmApprovalReads(app.evmReadsFor(session)), ApprovalCache(vault.cache)) }
    val owners = current.accounts.map { it.address }
    // Checks [targets], one network or all of them: their states start again as waiting, and the clock time is set when the last one ends
    // (checkedAtAfter: a check of one network again keeps the time of the check before it).
    fun start(targets: List<ApprovalTarget>) {
        job?.cancel()
        val before = checkedAt
        val everyNetwork = targets.size == current.targets.size
        checkedAt = null
        checks = checks + targets.associate { it.chain.chainId to ApprovalCheck.Waiting }
        val now = System.currentTimeMillis()
        startedAt = startedAt + targets.associate { it.chain.chainId to now }
        job = scope.launch {
            scan.check(targets, owners).collect { states -> checks = checks + states }
            checkedAt = checkedAtAfter(before, everyNetwork, DateFormat.format("HH:mm", Date()).toString())
        }
    }
    LaunchedEffect(current) { start(current.targets) }
    val revokes by vault.revokes.states.collectAsState()
    TokenApprovalsScreen(
        page = current.pageOf(
            checks = withoutRevoked(checks, revokes, startedAt),
            revokes = revokes.mapNotNull { (key, state) -> state.mark()?.let { key to it } }.toMap(),
            checkedAt = checkedAt,
        ),
        iconOf = { line -> current.icons[line.chainId to line.token] ?: AssetIconSpec.Letter(line.symbol.take(1).uppercase()) },
        networkIconOf = { chainId -> current.networkIcons[chainId] ?: AssetIconSpec.Letter("?") },
        backLabel = navController.backLabel(),
        offline = rememberSettingsOffline(),
        onRevoke = { line -> navController.navigate(LumioRoute.revoke(line.key)) },
        onCheckAgain = { start(current.targets) },
        onRetry = { chainId -> start(current.targets.filter { it.chain.chainId == chainId }) },
        onBack = { navController.popBackStack() },
        onLock = onLock,
        onOpen = { reason ->
            navController.navigate(if (reason == UncheckedReason.NO_NETWORK) LumioRoute.SETTINGS_NETWORKS else LumioRoute.SETTINGS_WALLETS)
        },
    )
}
