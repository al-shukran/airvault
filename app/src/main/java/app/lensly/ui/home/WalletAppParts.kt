package app.lensly.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletApp
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.AlgorandIcon
import app.lensly.ui.components.AddressIcon
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.BitcoinIcon
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.DotProgress
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.SolanaIcon
import app.lensly.ui.components.lumioPress
import app.lensly.ui.components.pressOutset
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.lenslyClearPalette

/** How far a pressed account row shrinks: the same 0.98 as the other rows. */
private const val ACCOUNT_PRESS_SCALE = 0.98f

/** How many accounts an App holds, in words a reader takes in at a glance: "1 account", "3 accounts". */
internal fun accountCountLabel(count: Int): String = if (count == 1) "1 account" else "$count accounts"

/** The logo of an App: the Bitcoin logo, or the Ethereum logo that every EVM address shows. It is decorative beside the App's name. */
@Composable
internal fun AppIcon(app: WalletApp, size: Dp, modifier: Modifier = Modifier) {
    when (app) {
        WalletApp.BITCOIN -> BitcoinIcon(size = size, modifier = modifier)
        WalletApp.ETHEREUM -> AddressIcon(size = size, modifier = modifier)
        WalletApp.SOLANA -> SolanaIcon(size = size, modifier = modifier)
        WalletApp.ALGORAND -> AlgorandIcon(size = size, modifier = modifier)
    }
}

/**
 * The head of an App's accounts: the App's 40 dp logo beside the wallet's name in the title role, and under the name how many accounts the App
 * holds. The top bar already names the App, so the head does not repeat it.
 */
@Composable
internal fun AppHeader(app: WalletApp, walletName: String, count: Int) {
    val palette = lenslyClearPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, bottom = ClearAirSpacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(40.dp), contentAlignment = Alignment.Center) { AppIcon(app = app, size = 40.dp) }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = walletName, style = ClearText.titleL, color = palette.ink)
            Text(text = accountCountLabel(count), style = ClearText.caption, color = palette.ink2)
        }
    }
}

/**
 * The frame of an App's accounts: the top bar with the App's options, the App's head, then the "Accounts" heading with [trailing] at its end and
 * [beforeAccounts] under it, and the accounts as rows. The list scrolls on its own, so a wallet with hundreds of accounts composes only the rows
 * on screen. [footer] sits under the list behind a hairline: the one text action, and the notes.
 */
@Composable
internal fun AppAccountsScaffold(
    title: String,
    app: WalletApp,
    walletName: String,
    count: Int,
    onBack: () -> Unit,
    onOptions: () -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
    beforeAccounts: @Composable () -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
    accounts: LazyListScope.() -> Unit,
) {
    val hairline = lenslyClearPalette().hairline
    ClearScreen(
        modifier = modifier,
        topBar = {
            DetailTopBar(title = title, onBack = onBack, onOptions = onOptions, optionsLabel = "App options", optionsIcon = HomeIcons.More)
        },
        footer = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind { drawRect(hairline, size = Size(size.width, 1.dp.toPx())) }
                    .padding(top = 5.dp),
                content = footer,
            )
        },
    ) {
        AppHeader(app = app, walletName = walletName, count = count)
        ClearSection(title = "Accounts", action = trailing)
        beforeAccounts()
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f), content = accounts)
    }
}

/**
 * One account: an optional checkbox ([checked] is null when nothing is being selected) and [avatar], then the [header] (its name and tags), and
 * under it [below] (its address), in line with the name, or at the left edge at large text. A hairline runs above the row unless [divider] is
 * false, which it is for the first row of a list or of a group. A tap calls [onClick] and a long press [onLongClick]; a row without [onClick]
 * takes no press.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountRow(
    divider: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    checked: Boolean? = null,
    avatar: (@Composable () -> Unit)? = null,
    below: (@Composable ColumnScope.() -> Unit)? = null,
    header: @Composable FlowRowScope.() -> Unit,
) {
    val hairline = lenslyClearPalette().hairline
    val inset = (if (checked != null) 32.dp else 0.dp) + (if (avatar != null) 48.dp else 0.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Before lumioPress, which sets the button role first in the chain and would keep it.
            .then(
                if (checked != null) {
                    Modifier.semantics {
                        role = Role.Checkbox
                        toggleableState = ToggleableState(checked)
                    }
                } else {
                    Modifier
                },
            )
            .then(
                if (onClick != null) {
                    Modifier.lumioPress(scale = ACCOUNT_PRESS_SCALE, onClick = onClick, onLongClick = onLongClick)
                } else {
                    Modifier
                },
            )
            .hairlineAbove(hairline, divider)
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 10.dp, bottom = ClearAirSpacing.xxs),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
            if (checked != null) RowCheckbox(checked = checked)
            avatar?.invoke()
            FlowRow(
                modifier = Modifier.weight(1f).heightIn(min = 36.dp),
                horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
                // The lines sit in the middle of the 36 dp the avatar sets, so a one-line header is centred on the avatar.
                verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xxs, Alignment.CenterVertically),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) { header() }
        }
        if (below != null) {
            Column(modifier = Modifier.padding(start = if (isLargeText()) 0.dp else inset), content = below)
        }
    }
}

/**
 * The address of an account as the area draws it: the whole address in groups of four in the address role, with the copy button. A tap on the text calls [onClick], the action of the row it is in; a long press on the text copies the address.
 */
@Composable
internal fun AccountAddress(address: String, icon: Boolean, onClick: (() -> Unit)? = null) {
    AddressText(
        address = address,
        style = ClearText.address,
        color = lenslyClearPalette().ink,
        icon = icon,
        onClick = onClick,
        iconSize = 14.dp,
        stacked = isLargeText(),
        tightText = true,
    )
}

/** A note in the footer of an account list: the banner of the kit, 20 dp from the sides and 4 dp under the hairline. */
@Composable
internal fun FooterNote(message: String, tone: BannerTone) {
    InlineBanner(
        message = message,
        tone = tone,
        modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xxs),
    )
}

/** The tip under the last action of an account list, in the caption role. */
@Composable
internal fun FooterTip(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, bottom = 10.dp),
        style = ClearText.caption,
        color = lenslyClearPalette().ink2,
    )
}

/** The heading of the list while accounts are being selected: how many are selected, in the eyebrow role, and Done. */
@Composable
internal fun SelectionBar(count: Int, onDone: () -> Unit) {
    val palette = lenslyClearPalette()
    val haptics = rememberKeyHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "$count selected".uppercase(),
            style = ClearText.eyebrow,
            color = palette.ink2,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Box(
            modifier = Modifier
                .pressOutset(Modifier.tapHaptic(haptics).lumioPress(scale = 0.97f, onClick = onDone), horizontal = 4.dp, vertical = 4.dp)
                .heightIn(min = 40.dp)
                .widthIn(min = 40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "Done", style = ClearText.label, color = palette.ink)
        }
    }
}

/** A group's name over its accounts, with the count of them. The ungrouped accounts are headed "Ungrouped". A hairline runs along the top of every group but the first. */
@Composable
internal fun GroupHeader(name: String, count: Int, divider: Boolean) {
    val palette = lenslyClearPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hairlineAbove(palette.hairline, divider, inset = 0.dp, rightInset = 0.dp)
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, bottom = ClearAirSpacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
    ) {
        Text(
            text = name.uppercase(),
            modifier = Modifier.alignByBaseline(),
            style = ClearText.eyebrow,
            color = palette.ink2,
        )
        Spacer(Modifier.weight(1f))
        Text(text = "$count", modifier = Modifier.alignByBaseline(), style = ClearText.caption, color = palette.ink2)
    }
}

/** A row that waits for its accounts: a dot progress, and its words in the label role. */
@Composable
internal fun DerivingRow(label: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DotProgress(description = label)
        Text(text = label.uppercase(), style = ClearText.label, color = lenslyClearPalette().ink2)
    }
}

/**
 * The options of one App: its generate and select actions, then pairing and signing, which act on the whole wallet. The App's logo and name head
 * the sheet. A null action is not offered: [onGenerate] is null for a Single Key, and [onSelect] is null where there is no list of accounts to
 * select from.
 */
@Composable
internal fun AppOptionsSheet(
    app: WalletApp,
    onDismiss: () -> Unit,
    onGenerate: (() -> Unit)?,
    onSelect: (() -> Unit)?,
    onPair: () -> Unit,
    onScan: () -> Unit,
) = ClearSheet(onDismiss = onDismiss) {
    AppOptionsContent(app = app, onGenerate = onGenerate, onSelect = onSelect, onPair = onPair, onScan = onScan)
}

/** What the App options sheet holds under its handle. A screenshot draws it in place of the sheet window. */
@Composable
internal fun ColumnScope.AppOptionsContent(
    app: WalletApp,
    onGenerate: (() -> Unit)?,
    onSelect: (() -> Unit)?,
    onPair: () -> Unit,
    onScan: () -> Unit,
) {
    SheetHeader(name = app.label, lead = { AppIcon(app = app, size = 28.dp) })
    var first = true
    if (onGenerate != null) {
        SheetOption(icon = HomeIcons.Plus, label = "Generate Accounts", onClick = onGenerate, divider = !first)
        first = false
    }
    if (onSelect != null) {
        SheetOption(icon = HomeIcons.Tick, label = "Select Accounts", onClick = onSelect, divider = !first)
        first = false
    }
    SheetOption(icon = HomeIcons.Qr, label = "Pair This Wallet", onClick = onPair, divider = !first)
    SheetOption(icon = HomeIcons.Scan, label = "Scan to Sign", onClick = onScan)
    Spacer(Modifier.height(12.dp))
}
