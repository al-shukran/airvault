package app.lensly.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.app.ADDRESS_NOTES_MAX_LENGTH
import app.lensly.app.DISPLAY_NAME_MAX_LENGTH
import app.lensly.app.PROFILE_TEXT_MAX_LENGTH
import app.lensly.app.bitcoinNetworkName
import app.lensly.app.btcNetworkOf
import app.lensly.app.chainOfAddress
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.LenslyTextField
import app.lensly.ui.components.ListRow
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.RowArrow
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.fullLine

/** The fields of the Address Book form. */
enum class AddressBookField { ADDRESS, NAME, GROUP, LABEL, NOTES }

/** The longest address the form takes: a Bitcoin address is at most 62 characters, an EVM address 42. */
const val ADDRESS_BOOK_ADDRESS_MAX_LENGTH = 64

/** The network [address] is on, as the form names it, or null when it is not a valid address of Ethereum, Bitcoin, Solana or Algorand. */
internal fun addressNetworkName(address: String): String? = when (chainOfAddress(address)?.namespace) {
    "eip155" -> "Ethereum and EVM Networks"
    "bip122" -> btcNetworkOf(address)?.let(::bitcoinNetworkName)
    "solana" -> "Solana"
    "algorand" -> "Algorand"
    else -> null
}

/**
 * The form of one Address Book entry: its address, its network, its name, its group, its label and its notes. A new entry from a record opens
 * with the address it was started from, which is fixed, since it is the key of the entry; so does a saved entry. Only a new entry the owner
 * starts from the list takes a typed address, and its network follows the address. The keyboard starts hidden and opens on the field tapped,
 * as the account profile does. [onDelete] is set only for an entry that is saved, and [error] is the reason a save was refused, shown until
 * the next save.
 */
@Composable
fun AddressBookFormScreen(
    title: String,
    address: String,
    name: String,
    group: String,
    label: String,
    notes: String,
    focused: AddressBookField?,
    onFocus: (AddressBookField?) -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** True when the address is fixed: it came from a record, or the entry is saved, so it is shown and not typed. */
    addressFixed: Boolean = false,
    onDelete: (() -> Unit)? = null,
    error: String? = null,
) {
    val unfocus = { onFocus(null) }
    KeyboardHost(focused = focused != null, onUnfocus = unfocus) {
        LenslyScreen(
            title = title,
            modifier = modifier,
            onBack = onBack,
            bottomAction = {
                if (focused != null) {
                    SecureKeyboard(onKey = onKey, onBackspace = onBackspace, onDone = unfocus)
                } else {
                    PillButton(text = "Save", onClick = onSave, modifier = Modifier.fillMaxWidth(), accent = true)
                }
            },
        ) {
            if (error != null) {
                InlineBanner(message = error, tone = BannerTone.Error, modifier = Modifier.padding(top = ClearAirSpacing.xs))
            }
            SectionHeading("Entry")
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.sm, bottom = ClearAirSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
            ) {
                if (addressFixed) {
                    ReadOnlyValue(label = "Address") {
                        Text(text = groupAddress(address), style = ClearAirType.address.fullLine(), color = MaterialTheme.colorScheme.onSurface)
                    }
                } else {
                    FormField(
                        label = "Address",
                        value = address,
                        placeholder = "Ethereum, Bitcoin, Solana or Algorand address",
                        focused = focused == AddressBookField.ADDRESS,
                        maxLength = ADDRESS_BOOK_ADDRESS_MAX_LENGTH,
                        onFocus = { onFocus(AddressBookField.ADDRESS) },
                        mono = true,
                    )
                }
                ReadOnlyValue(label = "Network") {
                    Text(text = addressNetworkName(address) ?: "Set by the address", style = ClearAirType.body.fullLine(), color = MaterialTheme.colorScheme.onSurface)
                }
                FormField(
                    label = "Address Name",
                    value = name,
                    placeholder = "Name this address",
                    focused = focused == AddressBookField.NAME,
                    maxLength = DISPLAY_NAME_MAX_LENGTH,
                    onFocus = { onFocus(AddressBookField.NAME) },
                )
                FormField(
                    label = "Address Group",
                    value = group,
                    placeholder = "No group",
                    focused = focused == AddressBookField.GROUP,
                    maxLength = PROFILE_TEXT_MAX_LENGTH,
                    onFocus = { onFocus(AddressBookField.GROUP) },
                )
                FormField(
                    label = "Address Label",
                    value = label,
                    placeholder = "No label",
                    focused = focused == AddressBookField.LABEL,
                    maxLength = PROFILE_TEXT_MAX_LENGTH,
                    onFocus = { onFocus(AddressBookField.LABEL) },
                )
                FormField(
                    label = "Address Notes",
                    value = notes,
                    placeholder = "No notes",
                    focused = focused == AddressBookField.NOTES,
                    maxLength = ADDRESS_NOTES_MAX_LENGTH,
                    onFocus = { onFocus(AddressBookField.NOTES) },
                )
            }
            if (onDelete != null) {
                SectionHeading("Delete")
                ListRow(onClick = onDelete, modifier = Modifier.heightIn(min = 62.dp), contentPadding = PaddingValues(vertical = ClearAirSpacing.xs)) {
                    Text(
                        text = "Delete Address",
                        style = ClearAirType.rowTitle.fullLine(),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(ClearAirSpacing.sm))
                    RowArrow()
                }
            }
        }
    }
}

/**
 * One text field of the form: its name above, the count of its characters while it takes the keys, and its value in a box that wraps. A tap
 * on the box calls [onFocus], which makes it the field the keyboard types into. A field that takes the keys scrolls into view, so the
 * keyboard does not cover it. [mono] sets the value as an address.
 */
@Composable
private fun FormField(
    label: String,
    value: String,
    placeholder: String,
    focused: Boolean,
    maxLength: Int,
    onFocus: () -> Unit,
    mono: Boolean = false,
) {
    val scrollIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) scrollIntoView.bringIntoView() }
    LenslyTextField(
        value = value,
        label = label,
        // A field that takes the keys shows the cursor alone, as the profile fields do.
        placeholder = if (focused) "" else placeholder,
        focused = focused,
        counter = if (focused) "${value.length}/$maxLength" else "",
        mono = mono,
        onClick = onFocus,
        modifier = Modifier.bringIntoViewRequester(scrollIntoView),
    )
}

/** A value the form shows and does not take: its label above it, in the same place a field has. */
@Composable
private fun ReadOnlyValue(label: String, value: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = label.uppercase(), style = ClearAirType.eyebrow.fullLine(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        value()
    }
}
