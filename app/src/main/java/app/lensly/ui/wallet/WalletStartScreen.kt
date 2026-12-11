package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.KitIcons
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.fullLine

/**
 * First screen of the wallet flow: create a new wallet, restore one from its 24 words, or import a single private key.
 * The caller decides what each choice starts. Create is the primary choice, so it is the one filled row. The page takes the Lensly Clear
 * look (the 2026-12-11 onboarding design).
 */
@Composable
fun WalletStartScreen(
    onCreate: () -> Unit,
    onRestore: () -> Unit,
    onImportKey: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    LenslyScreen(
        title = "Wallet",
        modifier = modifier,
        bottomAction = {
            Text(
                text = "Nothing leaves this device.",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall.fullLine(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        },
    ) {
        Spacer(Modifier.height(LenslySpacing.sm))
        ScreenHeadline(text = "New Wallet")
        Spacer(Modifier.height(LenslySpacing.md))
        ChoiceRow(
            title = "Create",
            description = "Make a new 24-word recovery phrase on this device. You can add your own dice or coin rolls.",
            onClick = onCreate,
            primary = true,
        )
        ChoiceRow(
            title = "Restore",
            description = "Type the 24 words you already have.",
            onClick = onRestore,
        )
        ChoiceRow(
            title = "Import Private Key",
            description = "Type one key of 64 hex digits, with or without 0x.",
            onClick = onImportKey,
        )
        Spacer(Modifier.height(LenslySpacing.md))
    }
}

/**
 * A full-width choice: a title and a line on what it does, with an arrow. It shrinks and dims while pressed and plays
 * the key haptic, as the shared buttons do. The primary choice is the one filled row with 16 dp corners; the others are rows of at least
 * 62 dp under a hairline.
 */
@Composable
private fun ChoiceRow(
    title: String,
    description: String,
    onClick: () -> Unit,
    primary: Boolean = false,
) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.medium
    val ink = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedback(interaction, enabled = true)
            .clip(shape)
            .then(if (primary) Modifier.background(MaterialTheme.colorScheme.primary, shape) else Modifier.heightIn(min = 62.dp))
            .tapHaptic(haptics)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = LenslySpacing.md, vertical = if (primary) 14.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LenslySpacing.xxs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.fullLine(),
                color = ink,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium.fullLine(),
                color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(LenslySpacing.sm))
        Icon(
            imageVector = KitIcons.Arrow,
            contentDescription = null,
            tint = if (primary) ink else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp),
        )
    }
    if (!primary) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
