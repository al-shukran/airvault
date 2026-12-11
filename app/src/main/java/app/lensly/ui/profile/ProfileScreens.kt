package app.lensly.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lensly.app.AccountDraft
import app.lensly.app.DISPLAY_NAME_MAX_LENGTH
import app.lensly.app.PROFILE_TEXT_MAX_LENGTH
import app.lensly.app.ProfileColour
import app.lensly.app.ProfileField
import app.lensly.app.ProfileIcon
import app.lensly.app.StyleEdits
import app.lensly.app.StyleField
import app.lensly.app.TextEdit
import app.lensly.app.VisualIdentity
import app.lensly.app.WALLET_MAX_GROUPS
import app.lensly.app.WalletProfileDraft
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.home.ClearText
import app.lensly.ui.home.ClearTextAction
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.lenslyClearPalette
import app.lensly.ui.wallet.WalletEyebrow

/**
 * The profile editor of one account: its Display Name, label and group, then its colour and icon. The field that takes the keys
 * is outlined, and [onKey] and [onBackspace] feed it. No field takes the keys until one is tapped, so the keyboard starts hidden
 * and SAVE shows. A tap on a field shows the keyboard. A tap outside the fields, the keyboard's DONE or the system Back hides it
 * again, through [onFocus] with null. A blank name is the Auto-Name, and SAVE saves the whole profile. [groups] are the groups the
 * wallet's other accounts use, offered as quick picks. RESET NAME shows while the account has a name, and RESET STYLE gives back the
 * generated colour and icon and clears the label and group.
 */
@Composable
fun AccountProfileScreen(
    draft: AccountDraft,
    autoName: String,
    groups: List<String>,
    onFocus: (ProfileField?) -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onPickColour: (ProfileColour) -> Unit,
    onPickIcon: (ProfileIcon) -> Unit,
    onPickGroup: (String) -> Unit,
    onResetName: () -> Unit,
    onResetStyle: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    /** The reason a save was refused, shown above the fields until the next save. Null when there is none. */
    error: String? = null,
) {
    val focused = draft.focus != null
    val unfocus = { onFocus(null) }
    LenslyClearTheme {
        KeyboardHost(focused = focused, onUnfocus = unfocus) {
        LenslyScreen(
            title = "Account Profile",
            modifier = modifier,
            keyboardFooter = true,
            bottomAction = {
                ProfileBottom(focused = focused, onKey = onKey, onBackspace = onBackspace, onUnfocus = unfocus, onSave = onSave)
            },
        ) {
            ProfileHeader(identity = VisualIdentity(draft.colour, draft.icon), title = draft.name.ifEmpty { autoName })
            if (error != null) InlineBanner(message = error, tone = BannerTone.Error, modifier = Modifier.padding(top = LenslySpacing.sm))
            ProfileFieldRow(
                label = "Name",
                value = draft.name,
                placeholder = autoName,
                focused = draft.focus == ProfileField.NAME,
                maxLength = DISPLAY_NAME_MAX_LENGTH,
                onFocus = { onFocus(ProfileField.NAME) },
            )
            ProfileFieldRow(
                label = "Label",
                value = draft.label,
                placeholder = "No label",
                focused = draft.focus == ProfileField.LABEL,
                maxLength = PROFILE_TEXT_MAX_LENGTH,
                onFocus = { onFocus(ProfileField.LABEL) },
            )
            ProfileFieldRow(
                label = "Group",
                value = draft.group,
                placeholder = "No group",
                focused = draft.focus == ProfileField.GROUP,
                maxLength = PROFILE_TEXT_MAX_LENGTH,
                onFocus = { onFocus(ProfileField.GROUP) },
            )
            if (groups.isNotEmpty()) {
                ChipLine {
                    groups.forEach { group -> ProfileChip(text = group, onClick = { onPickGroup(group) }) }
                }
            }
            ColourAndIcon(colour = draft.colour, icon = draft.icon, onPickColour = onPickColour, onPickIcon = onPickIcon)
            Spacer(Modifier.height(LenslySpacing.sm))
            if (draft.name.isNotEmpty()) ClearTextAction(text = "Reset Name", onClick = onResetName)
            ClearTextAction(text = "Reset Style", onClick = onResetStyle)
            Spacer(Modifier.height(LenslySpacing.md))
        }
        }
    }
}

/**
 * The profile editor of one wallet: its name, label and groups, then its colour and icon. A blank name keeps the current one, since a
 * wallet always has one. The group field adds the group typed when SAVE runs, and a tap on a group takes the wallet out of it. A
 * wallet sits in at most [WALLET_MAX_GROUPS] groups. The keyboard starts hidden and works as in [AccountProfileScreen].
 */
@Composable
fun WalletProfileScreen(
    draft: WalletProfileDraft,
    onFocus: (ProfileField?) -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onPickColour: (ProfileColour) -> Unit,
    onPickIcon: (ProfileIcon) -> Unit,
    onRemoveGroup: (String) -> Unit,
    onResetStyle: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    /** The reason a save was refused, shown above the fields until the next save. Null when there is none. */
    error: String? = null,
) {
    val full = draft.groups.size >= WALLET_MAX_GROUPS
    val focused = draft.focus != null
    val unfocus = { onFocus(null) }
    LenslyClearTheme {
        KeyboardHost(focused = focused, onUnfocus = unfocus) {
        LenslyScreen(
            title = "Wallet Profile",
            modifier = modifier,
            keyboardFooter = true,
            bottomAction = {
                ProfileBottom(focused = focused, onKey = onKey, onBackspace = onBackspace, onUnfocus = unfocus, onSave = onSave)
            },
        ) {
            ProfileHeader(identity = VisualIdentity(draft.colour, draft.icon), title = draft.name)
            if (error != null) InlineBanner(message = error, tone = BannerTone.Error, modifier = Modifier.padding(top = LenslySpacing.sm))
            ProfileFieldRow(
                label = "Name",
                value = draft.name,
                placeholder = "Keep the current name",
                focused = draft.focus == ProfileField.NAME,
                maxLength = DISPLAY_NAME_MAX_LENGTH,
                onFocus = { onFocus(ProfileField.NAME) },
            )
            ProfileFieldRow(
                label = "Label",
                value = draft.label,
                placeholder = "No label",
                focused = draft.focus == ProfileField.LABEL,
                maxLength = PROFILE_TEXT_MAX_LENGTH,
                onFocus = { onFocus(ProfileField.LABEL) },
            )
            ProfileFieldRow(
                label = "Group",
                value = draft.pendingGroup,
                placeholder = if (full) "Eight groups at most" else "Add a Group",
                focused = draft.focus == ProfileField.GROUP,
                maxLength = PROFILE_TEXT_MAX_LENGTH,
                onFocus = { onFocus(ProfileField.GROUP) },
            )
            if (draft.groups.isNotEmpty()) {
                ChipLine {
                    draft.groups.forEach { group -> ProfileChip(text = group, onClick = { onRemoveGroup(group) }) }
                }
                WalletEyebrow("Tap a group to take the wallet out of it", modifier = Modifier.padding(top = LenslySpacing.xs))
            }
            ColourAndIcon(colour = draft.colour, icon = draft.icon, onPickColour = onPickColour, onPickIcon = onPickIcon)
            Spacer(Modifier.height(LenslySpacing.sm))
            ClearTextAction(text = "Reset Style", onClick = onResetStyle)
            Spacer(Modifier.height(LenslySpacing.md))
        }
        }
    }
}

/**
 * The batch style editor: the colour, icon, label and group that every selected account gets, applied in one write on SAVE. A
 * colour, icon, label or group that is not set here keeps each account's own. CLEAR removes a label or group from every selected
 * account, and RESET STYLE gives every selected account its generated look at once. The keyboard starts hidden and works as in
 * [AccountProfileScreen].
 */
@Composable
fun StyleAccountsScreen(
    count: Int,
    edits: StyleEdits,
    onFocus: (StyleField?) -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onPickColour: (ProfileColour) -> Unit,
    onPickIcon: (ProfileIcon) -> Unit,
    onClear: (StyleField) -> Unit,
    onResetStyle: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    /** The reason a save was refused, shown above the fields until the next save. Null when there is none. */
    error: String? = null,
) {
    val focused = edits.focus != null
    val unfocus = { onFocus(null) }
    LenslyClearTheme {
        KeyboardHost(focused = focused, onUnfocus = unfocus) {
        LenslyScreen(
            title = "Account Style",
            modifier = modifier,
            keyboardFooter = true,
            bottomAction = {
                ProfileBottom(focused = focused, onKey = onKey, onBackspace = onBackspace, onUnfocus = unfocus, onSave = onSave)
            },
        ) {
            Column(modifier = Modifier.padding(top = LenslySpacing.xs)) {
                val palette = lenslyClearPalette()
                Text(text = "Set for $count accounts", style = ClearText.rowTitle, color = palette.ink)
                Text(
                    text = "Pick what to set. Each account keeps what is not set here.",
                    style = ClearText.caption,
                    color = palette.ink2,
                )
            }
            if (error != null) InlineBanner(message = error, tone = BannerTone.Error, modifier = Modifier.padding(top = LenslySpacing.sm))
            WalletEyebrow("Colour", modifier = Modifier.padding(top = LenslySpacing.sm))
            ProfileColourRow(selected = edits.colour, onPick = onPickColour, modifier = Modifier.padding(top = LenslySpacing.xs))
            WalletEyebrow("Icon", modifier = Modifier.padding(top = LenslySpacing.md))
            ProfileIconRow(selected = edits.icon, onPick = onPickIcon, modifier = Modifier.padding(top = LenslySpacing.xs))
            ProfileFieldRow(
                label = "Label",
                value = edits.label.shown(),
                placeholder = if (edits.label == TextEdit.Clear) "Cleared from every account" else "Keep each account's label",
                focused = edits.focus == StyleField.LABEL,
                maxLength = PROFILE_TEXT_MAX_LENGTH,
                onFocus = { onFocus(StyleField.LABEL) },
            )
            ClearTextAction(text = "Clear Label", onClick = { onClear(StyleField.LABEL) })
            ProfileFieldRow(
                label = "Group",
                value = edits.group.shown(),
                placeholder = if (edits.group == TextEdit.Clear) "Cleared from every account" else "Keep each account's group",
                focused = edits.focus == StyleField.GROUP,
                maxLength = PROFILE_TEXT_MAX_LENGTH,
                onFocus = { onFocus(StyleField.GROUP) },
            )
            ClearTextAction(text = "Clear Group", onClick = { onClear(StyleField.GROUP) })
            ClearTextAction(text = "Reset Style", onClick = onResetStyle)
            Spacer(Modifier.height(LenslySpacing.md))
        }
        }
    }
}

/**
 * The foot of a profile editor. While a field takes the keys, the keyboard is up, and its DONE hides it, since a profile saves with
 * SAVE and DONE does not. While the keyboard is hidden, SAVE takes its place, in line with the page gutter.
 */
@Composable
private fun ColumnScope.ProfileBottom(
    focused: Boolean,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onUnfocus: () -> Unit,
    onSave: () -> Unit,
) {
    BottomSlot(visible = focused) {
        SecureKeyboard(onKey = onKey, onBackspace = onBackspace, onDone = onUnfocus)
    }
    BottomSlot(visible = !focused) {
        PillButton(
            text = "Save",
            onClick = onSave,
            modifier = Modifier.fillMaxWidth().padding(start = LenslySpacing.xxs, end = LenslySpacing.xxs, top = LenslySpacing.xs),
            accent = true,
        )
    }
}

/** The avatar and the name of the thing being edited, at the top of its editor. */
@Composable
private fun ProfileHeader(identity: VisualIdentity, title: String) {
    Row(modifier = Modifier.padding(top = LenslySpacing.xs, bottom = LenslySpacing.xxs), verticalAlignment = Alignment.CenterVertically) {
        ProfileAvatar(identity = identity, size = 40.dp)
        Spacer(Modifier.width(LenslySpacing.sm))
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = ClearText.rowTitle,
            color = lenslyClearPalette().ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The colour and the icon pickers, each under its heading. */
@Composable
private fun ColumnScope.ColourAndIcon(
    colour: ProfileColour?,
    icon: ProfileIcon?,
    onPickColour: (ProfileColour) -> Unit,
    onPickIcon: (ProfileIcon) -> Unit,
) {
    WalletEyebrow("Colour", modifier = Modifier.padding(top = LenslySpacing.md))
    ProfileColourRow(selected = colour, onPick = onPickColour, modifier = Modifier.padding(top = LenslySpacing.xs))
    WalletEyebrow("Icon", modifier = Modifier.padding(top = LenslySpacing.md))
    ProfileIconRow(selected = icon, onPick = onPickIcon, modifier = Modifier.padding(top = LenslySpacing.xs))
}

/** The chips of a profile editor, 8 dp apart, onto a new line when they do not fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipLine(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = LenslySpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
        verticalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
    ) { content() }
}

/** The text a batch field shows: what is typed, or nothing while the field keeps or clears each account's text. */
private fun TextEdit.shown(): String = (this as? TextEdit.Set)?.text.orEmpty()
