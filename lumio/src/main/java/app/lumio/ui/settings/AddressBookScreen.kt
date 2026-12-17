package app.lumio.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AddressGroups
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.addressChainLabel
import app.lensly.app.hasAddressLikeName
import app.lensly.app.plainName
import app.lensly.app.plainNameOrNull
import app.lensly.app.withAddressLikeReason
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirMonogram
import app.lumio.ui.kit.ClearAirNote
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.RowStack
import app.lumio.ui.kit.canonicalAddress
import app.lumio.ui.kit.spokenAddress
import app.lumio.ui.shell.LumioPageScreen
import app.lumio.ui.transactions.AddressInfoSheet
import app.lumio.ui.transactions.monogramOf

/** The test tag of the search field. */
const val ADDRESS_SEARCH_TAG = "address-search"

/**
 * The Address Book: a note that it is read only, a search over the names and addresses, then each saved name under the Group it has, with its chain,
 * label and short address. A row opens the address's sheet, which hands over to Lensly with [onEdit], since names are added and changed on Lensly.
 * A pairing from Lensly again replaces the book. With no entry, it says how to add one.
 */
@Composable
fun AddressBookScreen(entries: List<AddressBookEntry>, offline: String?, onEdit: (String) -> Unit, onBack: () -> Unit, onLock: () -> Unit) {
    val palette = LocalClearAirPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    var opened by remember { mutableStateOf<AddressBookEntry?>(null) }
    val shown = entries.filter { it.matches(query) }
    // Named groups come first in alphabetical order, ignoring case, and the entries with no group follow under no header.
    val (named, ungrouped) = shown.partition { it.group.isNotBlank() }
    val groups = named.groupBy { it.group.trim() }.toList().sortedBy { (group, _) -> group.lowercase() }
    // Opened from Settings or from Search, so the back arrow names no place: it is read as Back.
    LumioPageScreen(
        title = SettingsPage.ADDRESS_BOOK.title,
        backLabel = null,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        sheet = {
            opened?.let { entry ->
                AddressInfoSheet(
                    address = entry.address,
                    entry = entry,
                    walletName = null,
                    seenIn = null,
                    onEdit = {
                        opened = null
                        onEdit(entry.address)
                    },
                    onAdd = {},
                    onClose = { opened = null },
                )
            }
        },
    ) {
        RowStack(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            ClearAirNote(text = READ_ONLY, modifier = Modifier.padding(top = 2.dp))
            SearchField(query = query, onQuery = { query = it })
            when {
                entries.isEmpty() -> Text(
                    text = "No entries yet. Add them on Lensly, then re-pair.",
                    modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.md),
                    style = ClearAirType.body,
                    color = palette.ink2,
                )
                shown.isEmpty() -> Text(
                    text = "No entry matches your search.",
                    modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.md),
                    style = ClearAirType.body,
                    color = palette.ink2,
                )
            }
            groups.forEach { (group, inGroup) ->
                ClearAirEyebrow(
                    text = "$group · ${inGroup.size}",
                    modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                    top = ClearAirSpacing.md + 1.dp,
                    bottom = ClearAirSpacing.xxs + 1.dp,
                )
                EntryRows(inGroup) { opened = it }
            }
            if (ungrouped.isNotEmpty()) {
                if (groups.isNotEmpty()) Spacer(Modifier.height(ClearAirSpacing.md))
                EntryRows(ungrouped) { opened = it }
            }
        }
    }
}

/**
 * The line under an entry's name in the list: its label as plain text, else its network, with the reason when its name or label looks like part of an
 * address and is not shown (#3386).
 */
internal fun entryRowDescription(entry: AddressBookEntry): String? {
    val line = plainNameOrNull(entry.label) ?: addressChainLabel(entry.address)
    return if (line == null) ADDRESS_LIKE_NAME_REASON.takeIf { entry.hasAddressLikeName() } else withAddressLikeReason(line, entry.hasAddressLikeName())
}

/** The rows of [entries], each with a hairline on its top edge from the second row on, which begins where its text does. */
@Composable
private fun EntryRows(entries: List<AddressBookEntry>, onOpen: (AddressBookEntry) -> Unit) {
    entries.forEachIndexed { index, entry ->
        val network = entryRowDescription(entry)
        // The name as plain text, or the address in groups when the name has nothing visible left, as the address sheet shows it.
        val name = entry.plainName()
        ClearAirRow(
            title = name,
            description = network,
            descriptionAddress = AddressGroups.frameShort(canonicalAddress(entry.address)),
            descriptionSpoken = listOfNotNull(network, spokenAddress(entry.address).text).joinToString(" · "),
            leading = { ClearAirMonogram(text = monogramOf(name, named = true)) },
            divider = index > 0,
            onClick = { onOpen(entry) },
        )
    }
}

/** The search field: a raised capsule with the search mark, in which the owner types a name or part of an address. */
@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier
            .padding(start = ClearAirSpacing.md, end = ClearAirSpacing.md, top = ClearAirSpacing.sm)
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(palette.raised)
            .padding(horizontal = ClearAirSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.SEARCH, color = palette.ink2, size = 20.dp)
        Spacer(Modifier.width(9.dp))
        Box(modifier = Modifier.weight(1f).offset(y = (-1).dp)) {
            if (query.isEmpty()) {
                Text(text = "Search names and addresses", style = ClearAirType.body, color = palette.ink2, maxLines = 1)
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = ClearAirType.body.copy(color = palette.ink),
                cursorBrush = SolidColor(palette.ink),
                modifier = Modifier.fillMaxWidth().testTag(ADDRESS_SEARCH_TAG).semantics { contentDescription = "Search names and addresses" },
            )
        }
    }
}

/** Whether the name, label or address of this entry holds [query], ignoring case and the space around it. An empty query matches every entry. */
private fun AddressBookEntry.matches(query: String): Boolean {
    val text = query.trim()
    return text.isEmpty() || listOfNotNull(name, label, address).any { it.contains(text, ignoreCase = true) }
}

/** The note under the top bar: the book is edited on Lensly, so it cannot be changed here. */
private const val READ_ONLY = "Read only · edited on Lensly"
