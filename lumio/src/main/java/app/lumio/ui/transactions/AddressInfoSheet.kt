package app.lumio.ui.transactions

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.app.ADDRESS_NOTES_MAX_LENGTH
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.isAddressLikeName
import app.lensly.app.plainName
import app.lensly.app.plainNameOf
import app.lensly.app.plainNameOrNull
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.AddressCells
import app.lumio.ui.kit.ClearAirAddressGrid
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirNote
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.inLineBox
import app.lumio.ui.kit.rememberCopyAction

/**
 * The line box of a key and value row. Compose rounds the face's ascent up and sets the text about a dp under the browser's line box, so a quarter of
 * the leading goes above the text, not half: three eighths of it.
 */
private val ROW_LINE = LineHeightStyle(alignment = LineHeightStyle.Alignment(topRatio = 0.375f), trim = LineHeightStyle.Trim.None)

/** A sheet's value in the frame's Archivo face, 14/21 SemiBold. */
private val SHEET_VALUE = ClearAirType.rowTitle.copy(fontSize = 14.sp, lineHeight = 21.sp, letterSpacing = 0.sp, lineHeightStyle = ROW_LINE)

/** The notes of a sheet: the same face as [SHEET_VALUE], Regular. */
private val SHEET_NOTES = SHEET_VALUE.copy(fontWeight = FontWeight.Normal)

/** The address on the sheet, in the frame's JetBrains Mono at 16/25, its groups 11 dp apart and its lines 27 dp apart. */
private val SHEET_ADDRESS = ClearAirType.address.copy(fontSize = 16.sp, lineHeight = 25.sp, letterSpacing = 0.sp).inLineBox()
private val SHEET_CELLS = AddressCells(gap = 11.dp, pitch = 27.dp)

/** The initials in the sheet's 48 dp disc: the heading face at 15, bold, as the frame sets them. */
private val MONOGRAM_TEXT = ClearAirType.rowTitle.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)

/** A key's label on the sheet: the body face at 14/21, as the frame sets it. */
private val SHEET_LABEL = ClearAirType.body.copy(fontSize = 14.sp, lineHeight = 21.sp, lineHeightStyle = ROW_LINE)

/** The frame's measures of the sheet: each key and value row is 40 dp, with a hairline under all but the last. */
private val SHEET_ROW = 40.dp
private val HEADER_BOTTOM = 10.dp
private val ROWS_BOTTOM = 7.dp
private val EYEBROW_TOP = 3.dp
private val EYEBROW_BOTTOM = 11.dp
private val NOTE_TOP = 6.dp

/** The sheet is at least this tall under its grabber, the height of the frame's sheet for an unknown address, and its footer sits at the bottom. */
private val SHEET_MIN_HEIGHT = 394.dp

/** The space above the footer at the least, the capsule's and text action's place, and the space under them, as the frame sets them. */
private val FOOTER_GAP = 50.dp
private val FOOTER_BOTTOM = 13.dp
private val ACTION_LIFT = 4.dp

/** The line under a known name on the address sheet: the same words in both themes, whatever the entry's group (frame p2-12). */
private const val SHEET_SOURCE = "Address book · from Lensly"

/** How Lumio says it knows a saved address on a transaction page: its group when the owner gave one, otherwise that the entry came from Lensly. */
internal fun addressBookSourceOf(entry: AddressBookEntry): String =
    if (entry.group.isEmpty()) SHEET_SOURCE else "Address book · Group ${entry.group}"

/**
 * The address-book sheet of an address on a transaction page. Its name, label and notes are shown as plain text. It is read only: a known address shows what Lensly holds for it, and an unknown one says
 * so and how often it has come up in the wallet's history. [entry] is null for an address that is not in the address book. The capsule copies the
 * address, and the text action hands over to Lensly: [onEdit] for a known entry and [onAdd] for an unknown one.
 */
@Composable
fun AddressInfoSheet(
    address: String,
    entry: AddressBookEntry?,
    walletName: String?,
    seenIn: Int?,
    onEdit: () -> Unit,
    onAdd: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    val copy = rememberCopyAction(value = address, label = "Address")
    // The dark frame of an unknown address (p2-13) sets its question mark in the muted ink. Copy Address is the shared button type in every frame that draws it
    // (coordinator ruling 2026-12-07).
    val frameDark = entry == null && isSystemInDarkTheme()
    ClearAirSheet(visible = true, onClose = onClose) {
        // The footer sits at the bottom of a sheet that is at least the frame's height, and at least FOOTER_GAP under the note.
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = SHEET_MIN_HEIGHT),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, bottom = HEADER_BOTTOM),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Monogram(
                        text = monogramOf(entry?.plainName().orEmpty(), named = entry != null),
                        known = entry != null,
                        size = MONOGRAM_BIG,
                        textStyle = MONOGRAM_TEXT,
                        ring = 1.dp,
                        textColor = if (frameDark) palette.ink2 else null,
                    )
                    Spacer(Modifier.width(ClearAirSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = entry?.plainName() ?: "Not in Address Book", style = ClearAirType.titleL.inLineBox(), color = palette.ink)
                        val summary = when {
                            entry != null -> SHEET_SOURCE
                            seenIn != null && walletName != null -> "Seen in $seenIn ${if (seenIn == 1) "transaction" else "transactions"} with $walletName"
                            else -> "Tap to add it on Lensly"
                        }
                        Text(text = summary, style = ClearAirType.small.inLineBox(), color = palette.ink2)
                    }
                }
                val rows = listOfNotNull(
                    entry?.group?.takeIf { it.isNotEmpty() }?.let { Triple("Group", it, SHEET_VALUE) },
                    plainNameOrNull(entry?.label)?.let { Triple("Label", it, SHEET_VALUE) },
                    plainNameOf(entry?.notes.orEmpty(), ADDRESS_NOTES_MAX_LENGTH).takeIf { it.isNotEmpty() }?.let { Triple("Notes", it, SHEET_NOTES) },
                )
                rows.forEachIndexed { index, (label, value, style) ->
                    KeyValue(label = label, value = value, valueStyle = style, labelStyle = SHEET_LABEL, minHeight = SHEET_ROW, divider = index < rows.lastIndex)
                }
                if (rows.isNotEmpty()) Spacer(Modifier.height(ROWS_BOTTOM))
                ClearAirEyebrow(text = "Address", modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter), top = EYEBROW_TOP, bottom = EYEBROW_BOTTOM)
                ClearAirAddressGrid(address = address, modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter), style = SHEET_ADDRESS, cells = SHEET_CELLS)
                Spacer(Modifier.height(NOTE_TOP))
                // An entry whose name reads as an address shows its address as the title, and one whose label does has no Label row; the sheet says why (#3316, #3326).
                if (isAddressLikeName(entry?.name) || isAddressLikeName(entry?.label)) {
                    ClearAirNote(text = ADDRESS_LIKE_NAME_REASON, textStyle = ClearAirType.small.inLineBox())
                    Spacer(Modifier.height(NOTE_TOP))
                }
                ClearAirNote(text = "Address-book entries are made on Lensly. Add or edit it there, then re-pair to update Lumio.", textStyle = ClearAirType.small.inLineBox())
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = FOOTER_GAP, bottom = FOOTER_BOTTOM),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ClearAirPrimaryButton(
                    text = if (copy.copied) "Address Copied" else "Copy Address",
                    onClick = copy.copy,
                    icon = ClearAirGlyph.COPY,
                    labelStyle = ClearAirType.button,
                )
                ClearAirTextAction(
                    text = if (entry != null) "Edit on Lensly" else "Add on Lensly",
                    onClick = if (entry != null) onEdit else onAdd,
                    labelLift = ACTION_LIFT,
                )
            }
        }
    }
}
