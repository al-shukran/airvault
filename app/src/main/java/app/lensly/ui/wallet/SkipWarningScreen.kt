package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.fullLine

/**
 * Warning shown before the owner skips the ceremony. The wallet then trusts only the device's random
 * generator and is labelled DEVICE-GENERATED. Back is the top bar's arrow; skipping is the one filled action. The page takes the Lensly
 * Clear look (the 2026-12-11 onboarding design).
 */
@Composable
fun SkipWarningScreen(
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    LenslyScreen(
        title = "Seed Ceremony",
        modifier = modifier,
        onBack = onBack,
        bottomAction = {
            PillButton(
                text = "Skip Anyway",
                onClick = onConfirm,
                accent = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Spacer(Modifier.height(LenslySpacing.sm))
        WalletEyebrow("Skip the Ceremony")
        Spacer(Modifier.height(LenslySpacing.xxs))
        ScreenHeadline(text = "No Mixing")
        Spacer(Modifier.height(LenslySpacing.sm))
        Text(
            text = "This wallet will trust only the device's random generator.",
            style = MaterialTheme.typography.bodyLarge.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(LenslySpacing.md))
        InlineBanner(
            title = "Device-generated",
            message = "The wallet is labelled DEVICE-GENERATED. Your own rolls and flips will not be used.",
            tone = BannerTone.Warning,
        )
    }
}
