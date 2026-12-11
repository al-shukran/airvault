package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.theme.LenslyClearTheme

/**
 * The write-down of a wallet with a passphrase, the last step before the wallet is saved. The passphrase is part of
 * the only backup, so the owner confirms it is written down separately from the 24 words. Create Wallet stays off
 * until then. While [saving] is true, the button reads "Saving…" and stays off. It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun PassphraseBackupScreen(
    writtenDown: Boolean,
    onWrittenDownChange: (Boolean) -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    saving: Boolean = false,
) = LenslyClearTheme {
    LenslyScreen(
        title = "Passphrase Backup",
        modifier = modifier,
        bottomAction = {
            Column {
                CopiedCheck(
                    checked = writtenDown,
                    onCheckedChange = onWrittenDownChange,
                    label = "I wrote the passphrase down separately",
                )
                Spacer(Modifier.height(8.dp))
                PillButton(
                    text = if (saving) "Saving…" else "Create Wallet",
                    onClick = onCreate,
                    accent = true,
                    enabled = writtenDown && !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) {
        Spacer(Modifier.height(12.dp))
        FlowEyebrow("Part of the Backup")
        Spacer(Modifier.height(4.dp))
        FlowTitle("Write Down")
        Spacer(Modifier.height(16.dp))
        InlineBanner(message = "Write it down separately from the 24 words.", tone = BannerTone.Warning)
        Spacer(Modifier.height(12.dp))
        FlowSmall(
            "The 24 words alone restore a different, empty wallet. The encrypted copy on this device is not a " +
                "backup. Write the passphrase down now.",
        )
        if (errorMessage != null) {
            Spacer(Modifier.height(12.dp))
            InlineBanner(message = errorMessage, tone = BannerTone.Error)
        }
        Spacer(Modifier.height(16.dp))
    }
}
