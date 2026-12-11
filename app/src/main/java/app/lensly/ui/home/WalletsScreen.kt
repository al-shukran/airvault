package app.lensly.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lensly.app.WalletMeta
import app.lensly.app.WalletProfile
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslyClearTheme

/**
 * The Wallets list, reached from the See all link on Home or from the dock: every wallet as a row, in the same order as Home, with Add Wallet as a
 * text action under them. A long press opens the same context sheet as on Home. [wallets] is null until the list has been read. The page is drawn in
 * [LenslyClearTheme], the 2026-12-11 look, whatever theme surrounds it.
 */
@Composable
fun WalletsScreen(
    wallets: List<WalletMeta>?,
    onOpen: (String) -> Unit,
    onEdit: (String) -> Unit,
    onPair: (String) -> Unit,
    onAdd: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    profiles: Map<String, WalletProfile> = emptyMap(),
    accounts: Map<String, Int> = emptyMap(),
) = LenslyClearTheme {
    val haptics = rememberKeyHaptics()
    var sheetWallet by remember { mutableStateOf<WalletMeta?>(null) }
    ClearScreen(modifier = modifier, topBar = { DetailTopBar(title = "Wallets", onBack = onBack) }) {
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (wallets != null) {
                item(key = "wallets") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        wallets.forEachIndexed { position, wallet ->
                            WalletRow(
                                wallet = wallet,
                                profile = profiles[wallet.id] ?: WalletProfile(),
                                accounts = accounts[wallet.id] ?: 0,
                                position = position,
                                onClick = { onOpen(wallet.id) },
                                onLongPress = { sheetWallet = wallet },
                                showFingerprint = true,
                                unreadableApps = wallet.unreadableApps,
                            )
                        }
                    }
                }
                item(key = "add") {
                    Spacer(Modifier.height(ClearAirSpacing.xs))
                    ClearTextAction(
                        text = "Add Wallet",
                        onClick = onAdd,
                        modifier = Modifier
                            .fillMaxWidth()
                            .tapHaptic(haptics)
                            .testTag(ADD_WALLET_TAG),
                        inset = ClearAirSpacing.gutter,
                    )
                }
            }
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
