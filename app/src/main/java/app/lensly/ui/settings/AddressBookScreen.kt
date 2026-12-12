package app.lensly.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.addressChainLabel
import app.lensly.app.export.PairingCodec
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.ClearAirGlyphs
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.ListRow
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.RowArrow
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.fullLine

/**
 * The Address Book: each saved address with its name, its chain and label, by name. A tap opens the entry to edit or delete it. Add Address opens the
 * form for a new one, and Add by Scanning reads one from the code that Lumio shows. The book is for display only, and no signing rule reads
 * it. [error] is shown when the book could not be read.
 */
@Composable
fun AddressBookScreen(
    entries: List<AddressBookEntry>,
    onOpen: (AddressBookEntry) -> Unit,
    onAdd: () -> Unit,
    onScan: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    LenslyScreen(
        title = "Address Book",
        modifier = modifier,
        onBack = onBack,
        bottomAction = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs)) {
                OutlineCapsule(text = "Add by Scanning", onClick = onScan)
                PillButton(text = "Add Address", onClick = onAdd, modifier = Modifier.fillMaxWidth(), accent = true)
            }
        },
    ) {
        if (error != null) {
            InlineBanner(message = error, tone = BannerTone.Error, modifier = Modifier.padding(top = ClearAirSpacing.xs))
        }
        if (entries.isEmpty() && error == null) {
            EmptyBook()
        }
        if (entries.size > PairingCodec.MAX_ADDRESS_BOOK) {
            val left = entries.size - PairingCodec.MAX_ADDRESS_BOOK
            Text(
                text = "Lumio pairs the first ${PairingCodec.MAX_ADDRESS_BOOK} entries, in the order they were added. The other $left are not sent.",
                style = ClearAirType.small.fullLine(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = ClearAirSpacing.xs),
            )
        }
        if (entries.isNotEmpty()) {
            SectionHeading("Saved Addresses")
            entries.sortedBy { it.name.lowercase() }.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                EntryRow(entry = entry, onClick = { onOpen(entry) })
            }
        }
    }
}

/** A section heading of the Address Book screens: the label in capitals, 20 dp below the content before it, in a row at least 48 dp high. */
@Composable
internal fun SectionHeading(title: String) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = ClearAirSpacing.touchTarget).padding(top = ClearAirSpacing.gutter, bottom = ClearAirSpacing.xxs),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = title.uppercase(),
            style = ClearAirType.eyebrow.fullLine(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** One saved address: its name, its chain and label and an arrow, then its full address with the copy button. A tap opens the entry. */
@Composable
private fun EntryRow(entry: AddressBookEntry, onClick: () -> Unit) {
    ListRow(onClick = onClick, contentPadding = PaddingValues(top = 10.dp, bottom = ClearAirSpacing.xxs)) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = entry.name, style = ClearAirType.rowTitle.fullLine(), color = MaterialTheme.colorScheme.onSurface)
                    // The chain the address is on, then the label. An EVM address is one account on every EVM network, so it names the family.
                    val subtitle = listOfNotNull(addressChainLabel(entry.address), entry.label).joinToString(" · ")
                    if (subtitle.isNotEmpty()) Text(text = subtitle, style = ClearAirType.caption.fullLine(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RowArrow()
            }
            AddressText(address = entry.address, icon = false, modifier = Modifier.heightIn(min = ClearAirSpacing.touchTarget))
        }
    }
}

/** What the screen shows while the book holds no entry: a person mark, a title and a line, centred. */
@Composable
private fun EmptyBook() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.md, end = ClearAirSpacing.md, top = ClearAirSpacing.xxl, bottom = ClearAirSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(imageVector = ClearAirGlyphs.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
        Text(
            text = "No Saved Addresses",
            style = ClearAirType.titleL.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = ClearAirSpacing.md).semantics { heading() },
        )
        Text(
            text = "Add an address here, or from a Review Record in the history.",
            style = ClearAirType.body.fullLine(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = ClearAirSpacing.xs),
        )
    }
}

/** The capsule of the second action: transparent with a 1 dp control-edge outline, at least 52 dp high, its label wrapping rather than clipping. */
@Composable
private fun OutlineCapsule(text: String, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .pressFeedback(interaction, enabled = true)
            .clip(ClearAirCapsule)
            .border(1.dp, MaterialTheme.colorScheme.outline, ClearAirCapsule)
            .tapHaptic(haptics)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = ClearAirSpacing.lg, vertical = ClearAirSpacing.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
    }
}
