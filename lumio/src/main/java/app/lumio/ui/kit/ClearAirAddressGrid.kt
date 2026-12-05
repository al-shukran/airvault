package app.lumio.ui.kit

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/**
 * An address in groups of four, as [groupAddress] writes it: the `0x` stays with the first group, and every second group is dimmed, so the address
 * reads aloud in pairs. Text wraps only at the spaces, so a group is never split. [groupsPerLine] breaks the address after that many groups, for a frame
 * that sets a line of groups, such as the Receive code's five. [style] sets the size and line height. [ends] sets the address sheet's look in place of
 * the pairs: the `0x` is dimmed, the first and last groups are ink in bold, and the groups between them are ink2 in medium.
 */
@Composable
fun ClearAirAddressGrid(
    address: String,
    modifier: Modifier = Modifier,
    groupsPerLine: Int? = null,
    style: TextStyle = ClearAirType.address.copy(fontSize = 14.5.sp, lineHeight = 22.sp),
    ends: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    val groups = groupAddress(address).split(' ')
    val edge = SpanStyle(color = palette.ink, fontFamily = ClearAirType.addressBold.fontFamily, fontWeight = FontWeight.Bold)
    val middle = SpanStyle(color = palette.ink2, fontWeight = FontWeight.Medium)
    val grouped = buildAnnotatedString {
        groups.forEachIndexed { index, group ->
            if (index > 0) append(if (groupsPerLine != null && index % groupsPerLine == 0) '\n' else ' ')
            when {
                !ends -> withStyle(SpanStyle(color = if (index % 2 == 1) palette.ink2 else palette.ink)) { append(group) }
                index == 0 && group.startsWith("0x") -> {
                    withStyle(SpanStyle(color = palette.ink3, fontWeight = FontWeight.Medium)) { append("0x") }
                    withStyle(edge) { append(group.substring(2)) }
                }
                index == 0 || index == groups.lastIndex -> withStyle(edge) { append(group) }
                else -> withStyle(middle) { append(group) }
            }
        }
    }
    Text(
        text = grouped,
        modifier = modifier,
        style = style,
        color = palette.ink,
    )
}
