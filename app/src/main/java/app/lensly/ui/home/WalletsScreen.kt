package app.lensly.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import app.lensly.ui.components.IslandDivider
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.LumioIsland
import app.lensly.ui.components.LumioTextAction
import app.lensly.ui.theme.LenslySpacing

/**
 * The Wallets list, reached from the See all link on Home or from the dock: every wallet as a row of one island, in the same order
 * as Home, with Add Wallet as a text action under it. A long press opens the same context sheet as on Home. [wallets] is null until
 * the list has been read.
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
) {
    var sheetWallet by remember { mutableStateOf<WalletMeta?>(null) }
    LenslyScreen(
        title = "Wallets",
        modifier = modifier,
        onBack = onBack,
        scrollable = false,
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = LenslySpacing.md),
        ) {
            if (wallets != null) {
                item(key = "wallets") {
                    LumioIsland {
                        wallets.forEachIndexed { position, wallet ->
                            if (position > 0) IslandDivider()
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
                    LumioTextAction(
                        text = "Add Wallet",
                        onClick = onAdd,
                        modifier = Modifier
                            .padding(top = LenslySpacing.xs)
                            .testTag(ADD_WALLET_TAG),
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
