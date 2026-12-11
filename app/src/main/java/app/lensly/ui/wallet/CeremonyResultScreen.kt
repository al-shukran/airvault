package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.fullLine

/**
 * Ceremony result. It shows the commitment fixed before the owner's rolls, the hash after the mix,
 * and the checksum word. The owner confirms they compared the two hashes. The page takes the Lensly Clear look (the 2026-12-11
 * onboarding design): the checksum word is set as it is, in lower case, beside its label.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CeremonyResultScreen(
    commitmentHex: String,
    mixedHashHex: String,
    checksumWord: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    LenslyScreen(
        title = "Ceremony Result",
        modifier = modifier,
        bottomAction = {
            PillButton(
                text = "I compared them",
                onClick = onConfirm,
                accent = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Spacer(Modifier.height(LenslySpacing.sm))
        ScreenHeadline(text = "Compare")
        Spacer(Modifier.height(LenslySpacing.sm))
        Text(
            text = "The first hash was fixed before your rolls. The second proves the mix used them.",
            style = MaterialTheme.typography.bodyLarge.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(LenslySpacing.md))
        WalletPanel {
            WalletEyebrow("Pre-commitment")
            HashLines(hex = commitmentHex)
        }
        Spacer(Modifier.height(LenslySpacing.sm))
        WalletPanel {
            WalletEyebrow("Mixed Verification Hash")
            HashLines(hex = mixedHashHex)
        }
        Spacer(Modifier.height(LenslySpacing.sm))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FlowRow(
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
            verticalArrangement = Arrangement.spacedBy(LenslySpacing.xs, Alignment.CenterVertically),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            WalletEyebrow("Checksum Word")
            Text(
                text = checksumWord,
                modifier = Modifier.weight(1f, fill = true),
                style = ClearAirType.rowValue.copy(fontSize = 20.sp, lineHeight = 26.sp).fullLine(),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(LenslySpacing.md))
    }
}
