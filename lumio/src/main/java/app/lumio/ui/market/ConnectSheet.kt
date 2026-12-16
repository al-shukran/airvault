package app.lumio.ui.market

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AddressGroups
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.provider.SiteAccount
import app.lumio.ui.kit.ADDRESS_LINE_STYLE
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRadio
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.canonicalAddress
import app.lumio.ui.kit.compactAddressText
import app.lumio.ui.kit.saysWhole
import app.lumio.ui.kit.spokenFullAddress
import app.lumio.ui.transactions.monogramOf

/** The gap above a sheet of a site's request, so the site's address stays in view above it. */
private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private const val LARGE_TEXT = 1.5f

/**
 * The Connect sheet of the page on [host], with its account list. [accounts] are the accounts that can use [network], at least one, and the first is
 * chosen. A site that is not [listed] is warned about before the rows. Closing the sheet declines. [mark] is the listed app's logo.
 */
@Composable
fun ConnectSheet(
    visible: Boolean,
    host: String,
    network: String,
    accounts: List<SiteAccount>,
    listed: Boolean,
    onConnect: (String) -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
    mark: (@Composable () -> Unit)? = null,
) {
    val top = if (LocalDensity.current.fontScale >= LARGE_TEXT) SHEET_TOP_LARGE_TEXT else SHEET_TOP
    ClearAirSheet(visible = visible, onClose = onDecline, modifier = modifier, top = top) {
        var chosen by remember(host, accounts) { mutableStateOf(accounts.first()) }
        var choosing by remember(host, accounts) { mutableStateOf(false) }
        if (choosing) {
            AccountPicker(
                host = host,
                network = network,
                accounts = accounts,
                chosen = chosen,
                onBack = { choosing = false },
                onChoose = {
                    chosen = it
                    choosing = false
                },
            )
        } else {
            ConnectContent(host, network, chosen, listed, mark, onChange = { choosing = true }, onConnect = { onConnect(chosen.address) }, onDecline = onDecline)
        }
    }
}

@Composable
private fun ConnectContent(
    host: String,
    network: String,
    account: SiteAccount,
    listed: Boolean,
    mark: (@Composable () -> Unit)?,
    onChange: () -> Unit,
    onConnect: () -> Unit,
    onDecline: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    Column {
        Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter)) {
            // At large text the warning comes first, so a long host never pushes it under the buttons.
            val large = LocalDensity.current.fontScale >= LARGE_TEXT
            if (!listed && large) UnlistedWarning()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)) {
                ClearAirDisc {
                    if (listed && mark != null) mark() else Text(text = if (listed) host.take(1).uppercase() else "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.clearAndSetSemantics {})
                }
                Spacer(Modifier.width(12.dp))
                val question = "Connect to $host?"
                Text(
                    text = question.breakableHost(),
                    style = ClearAirType.titleL,
                    color = palette.ink,
                    modifier = Modifier.semantics { heading() }.saysWhole(question),
                )
            }
            if (!listed && !large) UnlistedWarning()
            // At large text the label takes its own line, so the account name is not broken beside it and Change.
            val stacked = large
            if (stacked) Box(Modifier.padding(top = 4.dp)) { Key("Account") }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = ClearAirSpacing.touchTarget)) {
                if (!stacked) Key("Account")
                Text(
                    text = account.name,
                    style = ClearAirType.rowTitle,
                    color = palette.ink,
                    modifier = Modifier.weight(1f).padding(start = if (stacked) 0.dp else 12.dp),
                    textAlign = if (stacked) TextAlign.Start else TextAlign.End,
                )
                Box(
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier
                        .heightIn(min = ClearAirSpacing.touchTarget)
                        .widthIn(min = ClearAirSpacing.touchTarget)
                        .clickable(role = Role.Button, onClick = onChange)
                        .padding(start = 12.dp),
                ) { Text(text = "Change", style = ClearAirType.rowTitle, color = palette.vaultBlue) }
            }
            Hairline()
            GroupedAddress(account.address, Modifier.padding(vertical = 10.dp))
            Hairline()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = ClearAirSpacing.touchTarget)) {
                Key("Network")
                Text(text = network, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.weight(1f).padding(start = 12.dp), textAlign = TextAlign.End)
            }
            Hairline()
            if (listed) Note("$host can see this address and its public balances, and can ask you to sign.")
            Note("Connecting alone cannot move funds. Signing happens on Lensly.")
            Spacer(Modifier.height(8.dp))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 12.dp)) {
            ClearAirPrimaryButton(text = "Connect", onClick = onConnect)
            ClearAirTextAction(text = "Don't Connect", onClick = onDecline)
        }
    }
}

@Composable
private fun UnlistedWarning() {
    val palette = LocalClearAirPalette.current
    Row(modifier = Modifier.padding(top = 4.dp, bottom = 12.dp).testTag(CONNECT_WARNING_TAG)) {
        Text(text = "!", style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.width(16.dp).clearAndSetSemantics {}, textAlign = TextAlign.Center)
        Spacer(Modifier.width(ClearAirSpacing.xs))
        Text(
            text = "Lumio does not know this site. A look-alike address can ask you to sign away your funds. Check it letter by letter.",
            style = ClearAirType.label,
            color = palette.sparkText,
        )
    }
}

@Composable
private fun AccountPicker(
    host: String,
    network: String,
    accounts: List<SiteAccount>,
    chosen: SiteAccount,
    onBack: () -> Unit,
    onChoose: (SiteAccount) -> Unit,
) {
    val palette = LocalClearAirPalette.current
    BackHandler(onBack = onBack)
    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, end = ClearAirSpacing.gutter)) {
            ClearAirIconButton(glyph = ClearAirGlyph.BACK, label = "Back", onClick = onBack)
            ClearAirEyebrow(text = "$host · $network", top = 0.dp)
        }
        Text(
            text = "Which Account?",
            style = ClearAirType.titleL,
            color = palette.ink,
            modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = 4.dp, end = ClearAirSpacing.gutter, bottom = 4.dp).semantics { heading() },
        )
        accounts.forEachIndexed { index, account ->
            ClearAirRow(
                title = account.name,
                descriptionLine = { Text(text = compactAddressText(account.address), style = ADDRESS_LINE_STYLE, color = palette.ink2) },
                leading = { Initials(account.name) },
                selected = account == chosen,
                trailing = { ClearAirRadio(selected = account == chosen, modifier = Modifier.offset(y = 2.dp)) },
                onClick = { onChoose(account) },
                chevron = false,
                divider = index > 0,
                dividerFromEdge = true,
            )
        }
        Text(
            text = "Only accounts that can use $network are listed.",
            style = ClearAirType.caption,
            color = palette.ink2,
            modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = 12.dp, end = ClearAirSpacing.gutter),
        )
    }
}

/** The initials of an account in its disc, sized in the disc's own pixels so a large font scale keeps them inside it. */
@Composable
private fun Initials(name: String) {
    val density = LocalDensity.current
    ClearAirDisc {
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
            Text(text = monogramOf(name, named = true), style = ClearAirType.label, color = LocalClearAirPalette.current.ink)
        }
    }
}

/** The whole address in groups of four, the first and last group heavy. A screen reader spells it by group. */
@Composable
internal fun GroupedAddress(address: String, modifier: Modifier) {
    val palette = LocalClearAirPalette.current
    val groups = AddressGroups.group(canonicalAddress(address)).split(' ')
    val text = buildAnnotatedString {
        groups.forEachIndexed { index, group ->
            if (index > 0) append(' ')
            if (index == 0 || index == groups.lastIndex) {
                withStyle(SpanStyle(color = palette.ink, fontWeight = FontWeight.Bold)) { append(group) }
            } else {
                append(group)
            }
        }
    }
    val spoken = spokenFullAddress(address)
    Text(text = text, style = ADDRESS_LINE_STYLE, color = palette.ink2, modifier = modifier.testTag(CONNECT_ADDRESS_TAG).semantics { contentDescription = spoken.text })
}

@Composable
private fun Key(text: String) = Text(text = text, style = ClearAirType.small, color = LocalClearAirPalette.current.ink2)

@Composable
private fun Note(text: String) = Text(text = text, style = ClearAirType.small, color = LocalClearAirPalette.current.ink2, modifier = Modifier.padding(top = 10.dp))

@Composable
private fun Hairline() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalClearAirPalette.current.hairline))

internal const val CONNECT_WARNING_TAG = "connect-unlisted-warning"
internal const val CONNECT_ADDRESS_TAG = "connect-address"
