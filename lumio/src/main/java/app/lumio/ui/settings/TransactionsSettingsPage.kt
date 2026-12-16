package app.lumio.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lumio.data.config.TransactionSettings
import app.lumio.ui.kit.ClearAirAlertNote
import app.lumio.ui.kit.ClearAirNote
import app.lumio.ui.kit.ClearAirStopSlider
import app.lumio.ui.kit.ClearAirSwitchRow

/**
 * The Transactions page: whether spam is hidden from Activity, the Last Chance pause before a send is broadcast, and the backup of the transaction
 * comments, which [comments] draws. Each control applies as the owner changes it, and [notice] shows a change that the vault refused.
 */
@Composable
fun TransactionsSettingsPage(
    settings: TransactionSettings,
    notice: String?,
    onHideSpam: (Boolean) -> Unit,
    onLastChance: (Int) -> Unit,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    comments: @Composable () -> Unit,
) {
    SettingsPageScreen(SettingsPage.TRANSACTIONS, offline, onBack, onLock) {
        notice?.let {
            ClearAirAlertNote(text = it, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs))
        }
        ClearAirSwitchRow(
            modifier = Modifier.padding(top = 1.dp),
            title = "Hide Spam",
            description = "Keeps spam and scam transfers out of Activity. You can still show them there.",
            checked = settings.hideSpam,
            onCheckedChange = onHideSpam,
            switchDrop = 2.dp,
            descriptionLift = (-3).dp,
        )
        val choices = TransactionSettings.LAST_CHANCE_CHOICES
        SettingsValueLine(title = "Last Chance before Sending", value = "${settings.lastChanceSeconds} s", top = 26.dp)
        ClearAirStopSlider(
            // Only the ends are labelled. The line above carries the value, and the track has a stop for each choice.
            labels = choices.map { if (it == choices.first() || it == choices.last()) "$it s" else "" },
            selected = choices.indexOf(settings.lastChanceSeconds).coerceAtLeast(0),
            onSelect = { index -> onLastChance(choices[index]) },
            labelLift = 3.dp,
            labelStyle = ClearAirType.label.copy(fontWeight = FontWeight.Normal),
            spoken = choices.map { "$it s" },
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter).padding(top = 4.dp),
        )
        SettingsExplainer(
            text = "After Lensly signs, Lumio waits this long before sending, so you can still stop it. At 0 s, Lumio waits for Send Now and never sends on its own.",
            modifier = Modifier.padding(top = ClearAirSpacing.xs + 3.dp),
        )
        // At 0 s there is no countdown, so the note that names it shows only above 0 s.
        if (settings.lastChanceSeconds > 0) {
            ClearAirNote(
                text = "The countdown shows on \"Signed by Lensly\", with Send Now and Stop, Don't Send. " +
                    "The default is ${TransactionSettings.DEFAULT_LAST_CHANCE_SECONDS} seconds.",
                modifier = Modifier.padding(top = ClearAirSpacing.md + 2.dp),
                vertical = 14.dp,
            )
        }
        comments()
    }
}
