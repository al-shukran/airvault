package app.lumio.ui.send

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon

/**
 * The Pending Send card of a send that is not confirmed: under the sent screen's close line, or under the hero of the transaction page. Its first row, Pending
 * Send, has [summary] under its title and opens Pending Send ([onOpen], #2764); null leaves it with no action, on a chain whose Pending Send is not
 * built. Its second row, Cancel This Send, calls [onCancel].
 * A transfer with nothing to cancel, as the Solana one-time setup, passes a null [onCancel] and the card has no Cancel This Send row (#2805).
 */
@Composable
fun PendingSendCard(summary: String, onCancel: (() -> Unit)?, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.md, end = ClearAirSpacing.gutter)
            .clip(RoundedCornerShape(20.dp))
            .background(palette.raised),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
                .padding(start = 18.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Pending Send", style = ClearAirType.rowTitle, color = palette.ink)
                Text(
                    text = summary,
                    style = ClearAirType.caption,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.ink2, size = 16.dp)
        }
        if (onCancel != null) {
            Box(modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp).height(1.dp).background(palette.hairline))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onCancel)
                    .padding(start = 18.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(palette.background),
                    contentAlignment = Alignment.Center,
                ) {
                    ClearAirIcon(glyph = ClearAirGlyph.CLOSE, color = palette.ink, size = 16.dp, stroke = 2f)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Cancel This Send", style = ClearAirType.rowTitle, color = palette.ink)
                    Text(
                        text = "Wrong address or amount? Lumio can try to stop it before it confirms.",
                        style = ClearAirType.caption,
                        color = palette.ink2,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.ink2, size = 16.dp)
            }
        }
    }
}
