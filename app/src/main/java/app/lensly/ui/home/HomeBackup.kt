package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletMeta
import app.lensly.ui.components.LenslyIcons
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.lenslyClearPalette

/** The test tag of the backup panel, so a test can find it. */
internal const val HOME_BACKUP_TAG = "home-backup"

/** The wallets whose seed phrase is not backed up yet, in list order. Home shows the backup panel while this is not empty. */
internal fun walletsNeedingBackup(wallets: List<WalletMeta>): List<WalletMeta> = wallets.filterNot { it.seedBackedUp }

/**
 * The backup panel, shown while a wallet's seed phrase is not backed up. It is one tappable note on the amber wash, with a shield, a title, one line on
 * why, and an arrow, and no button inside it. A tap runs [onBackup] for the first of [wallets], which opens the Show Secret flow. It has
 * no dismiss, so it stays until the seed is backed up. With more than one wallet to back up, the title counts them. [wallets] is never
 * empty.
 */
@Composable
internal fun BackupPanel(
    wallets: List<WalletMeta>,
    onBackup: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = lenslyClearPalette()
    val haptics = rememberKeyHaptics()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(HOME_BACKUP_TAG)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.spark.copy(alpha = BACKUP_WASH).compositeOver(palette.background))
            .tapHaptic(haptics)
            .clickable(role = Role.Button, onClick = { onBackup(wallets.first().id) })
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = LenslyIcons.ClearShield, contentDescription = null, tint = palette.sparkText, modifier = Modifier.size(22.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (wallets.size == 1) "Back Up Your 24 Words" else "Back Up ${wallets.size} Wallets",
                style = HomeType.rowTitle,
                color = palette.ink,
            )
            Text(
                text = "If this phone is lost, these words are the only way back.",
                style = HomeType.caption,
                color = palette.ink2,
            )
        }
        Icon(imageVector = LenslyIcons.ClearArrow, contentDescription = null, tint = palette.ink3, modifier = Modifier.size(18.dp))
    }
}

/** The share of the spark in the backup note's fill, over the page colour. */
private const val BACKUP_WASH = 0.16f
