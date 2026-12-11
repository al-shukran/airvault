package app.lensly.ui.home

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.app.VisualIdentity
import app.lensly.ui.profile.ProfileAvatar

/**
 * The options of one account: its address goes out as a code when [onExport] is given, and its profile is edited. The address is public.
 * A Bitcoin account has no code of its own, so it passes neither [address] nor [onExport], and the sheet offers only the profile.
 */
@Composable
internal fun AccountOptionsSheet(
    name: String,
    identity: VisualIdentity,
    address: String?,
    onDismiss: () -> Unit,
    onExport: (() -> Unit)?,
    onEdit: () -> Unit,
) = ClearSheet(onDismiss = onDismiss) {
    AccountOptionsContent(name = name, identity = identity, address = address, onExport = onExport, onEdit = onEdit)
}

/** What the account options sheet holds under its handle. A screenshot draws it in place of the sheet window. */
@Composable
internal fun ColumnScope.AccountOptionsContent(name: String, identity: VisualIdentity, address: String?, onExport: (() -> Unit)?, onEdit: () -> Unit) {
    SheetHeader(name = name, address = address, lead = { ProfileAvatar(identity = identity, size = 36.dp) })
    if (onExport != null) SheetOption(icon = HomeIcons.Export, label = "Export Address", onClick = onExport, divider = false)
    SheetOption(icon = HomeIcons.Pencil, label = "Edit Profile", onClick = onEdit, divider = onExport != null)
    Spacer(Modifier.height(12.dp))
}
