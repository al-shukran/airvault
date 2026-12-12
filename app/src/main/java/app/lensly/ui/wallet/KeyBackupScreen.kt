package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LocalMonoFamily
import app.lensly.ui.theme.lenslyClearPalette
import app.lensly.ui.theme.fullLine

/**
 * The write-down of a Single Key import, the last step before the wallet is saved. The key is shown once, in groups of
 * four, so it can be copied onto a backup by hand. Lensly keeps an encrypted copy, but that copy is not a backup. The
 * owner confirms that the copy exists, and only then can Create Wallet be pressed. While [saving] is true, the button reads
 * "Saving…" and stays off. It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun KeyBackupScreen(
    hex: String,
    copied: Boolean,
    onCopiedChange: (Boolean) -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    saving: Boolean = false,
) = LenslyClearTheme {
    val palette = lenslyClearPalette()
    LenslyScreen(
        title = "Key Backup",
        modifier = modifier,
        bottomAction = {
            Column {
                CopiedCheck(
                    checked = copied,
                    onCheckedChange = onCopiedChange,
                    label = "I copied the key onto my backup",
                )
                Spacer(Modifier.height(8.dp))
                PillButton(
                    text = if (saving) "Saving…" else "Create Wallet",
                    onClick = onCreate,
                    accent = true,
                    enabled = copied && !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) {
        Spacer(Modifier.height(12.dp))
        FlowEyebrow("Single Key, Shown Once")
        Spacer(Modifier.height(4.dp))
        FlowTitle("Write Down")
        Spacer(Modifier.height(16.dp))
        InlineBanner(message = "Never photograph this key.", tone = BannerTone.Warning)
        Spacer(Modifier.height(12.dp))
        FlowSmall(
            "This is the only time the key is shown. Lensly cannot make it again, and the encrypted copy on " +
                "this device is not a backup. Copy the key onto your backup now.",
        )
        Spacer(Modifier.height(16.dp))
        FlowPanel {
            FlowEyebrow("Private Key")
            Column(
                modifier = Modifier.padding(top = 4.dp).hiddenFromAccessibility("Private Key Hidden"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (line in formatHexLines(hex)) {
                    Text(
                        text = line,
                        style = ClearAirType.rowValue.copy(fontFamily = LocalMonoFamily.current, fontWeight = FontWeight.Normal).fullLine(),
                        color = palette.ink,
                    )
                }
            }
        }
        if (errorMessage != null) {
            Spacer(Modifier.height(12.dp))
            InlineBanner(message = errorMessage, tone = BannerTone.Error)
        }
        Spacer(Modifier.height(16.dp))
    }
}
