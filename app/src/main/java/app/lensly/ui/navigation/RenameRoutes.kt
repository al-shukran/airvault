package app.lensly.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.lensly.app.UnreadableWallet
import app.lensly.app.VaultGate
import app.lensly.app.WalletStore
import app.lensly.app.batchBaseMaxLength
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.wallet.WalletNameScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The rename route of the hidden graph: a batch of accounts' Display Names, on the shared name screen. It saves on DONE and returns
 * to the wallet, whose detail reads the names again when it is shown. A single account's name, its colour, icon, label and group,
 * and a wallet's profile are edited on their profile screens.
 */
internal fun NavGraphBuilder.renameRoutes(navController: NavHostController, gate: VaultGate) {
    vaultComposable(
        HiddenRoute.RENAME_ACCOUNTS,
        arguments = walletIdArguments() + navArgument(HiddenRoute.ACCOUNT_INDICES_ARG) { type = NavType.StringType },
    ) { entry ->
        LenslyClearTheme {
            HiddenBackdrop { RenameAccountsRoute(navController, gate, entry.walletId(), entry.accountIndices()) }
        }
    }
}

/**
 * Batch Rename: gives each selected account of wallet [walletId] the name "<base> <index>", built from the base typed here, in
 * one write. The base is limited so that the longest generated name still fits. DONE with nothing typed keeps every account
 * as it is. A route whose accounts do not all exist goes back without saving.
 */
@Composable
private fun RenameAccountsRoute(navController: NavHostController, gate: VaultGate, walletId: String, indices: List<Int>) {
    val session = rememberOpenSession(navController, gate) ?: return
    val scope = rememberCoroutineScope()
    var loaded by remember(walletId, indices) { mutableStateOf(false) }
    LaunchedEffect(walletId, indices) {
        whileUnlocked(navController, gate) {
            val meta = withContext(Dispatchers.IO) { WalletStore(session).meta(walletId) }
            if (meta == null || indices.isEmpty() || indices.any { it !in 0 until meta.accountCount }) {
                navController.popBackStack()
            } else {
                loaded = true
            }
        }
    }
    if (!loaded) return

    var name by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<String?>(null) }
    val limit = batchBaseMaxLength(indices)

    WalletNameScreen(
        name = name,
        title = "Account Names",
        batch = indices.size > 1,
        placeholder = "Base name",
        emptyHelp = "Leave empty to keep their names",
        maxLength = limit,
        errorMessage = refusal,
        onKey = { c -> if (!saving && name.length < limit) name += c },
        onBackspace = { if (!saving && name.isNotEmpty()) name = name.dropLast(1) },
        onDone = {
            if (!saving) {
                val typed = name.trim()
                if (typed.isEmpty()) {
                    // Nothing typed, so every account keeps its name. No record is written.
                    navController.popBackStack()
                } else {
                    refusal = null
                    saving = true
                    scope.launch {
                        whileUnlocked(navController, gate) {
                            try {
                                withContext(Dispatchers.IO) { WalletStore(session).renameAccounts(walletId, indices, typed) }
                                navController.popBackStack()
                            } catch (e: UnreadableWallet) {
                                // A record that cannot be read leads to the notice that the wallet could not be read (#3187).
                                throw e
                            } catch (e: IllegalArgumentException) {
                                refusal = e.message
                                saving = false
                            }
                        }
                    }
                }
            }
        },
    )
}

internal fun NavBackStackEntry.accountIndex(): Int = requireNotNull(arguments).getInt(HiddenRoute.ACCOUNT_INDEX_ARG)

/**
 * The accounts of a batch route, from its comma-separated list. A malformed list is empty, so the route goes back. Shared by the
 * batch rename and the batch style routes.
 */
internal fun NavBackStackEntry.accountIndices(): List<Int> {
    val parts = arguments?.getString(HiddenRoute.ACCOUNT_INDICES_ARG).orEmpty().split(",")
    val indices = parts.mapNotNull { it.toIntOrNull() }
    return if (indices.size == parts.size) indices else emptyList()
}
