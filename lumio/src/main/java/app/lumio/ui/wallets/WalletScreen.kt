package app.lumio.ui.wallets

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import app.lumio.ui.kit.ROW_DESCRIPTION
import app.lumio.ui.kit.RevealAnnouncement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AddressGroups
import app.lumio.ui.kit.canonicalAddress
import app.lumio.ui.kit.spokenFullAddress
import app.lensly.app.familyLabel
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.Clock
import app.lumio.data.WallClock
import app.lumio.network.NetworkMode
import app.lumio.ui.kit.ClearAirAmount
import app.lumio.ui.kit.ClearAirIncomplete
import app.lumio.ui.kit.INCOMPLETE
import app.lumio.ui.kit.IncompleteStyle
import app.lumio.ui.kit.ClearAirChangeLine
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirMonogram
import app.lumio.ui.kit.ClearAirRefreshBox
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirWalletEmblem
import app.lumio.ui.kit.WalletEmblemTone
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.kit.keepNumbersWithWords
import app.lumio.ui.kit.LocalValueStacked
import app.lumio.ui.kit.ClearAirEyebrowTotal
import app.lumio.ui.kit.HIDDEN_AMOUNT
import app.lumio.ui.kit.ValueLayout
import app.lumio.ui.kit.ValueRow
import app.lumio.ui.kit.valueWidthPx
import app.lumio.ui.kit.valuesStack
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import app.lumio.ui.network.label
import app.lumio.wallets.BalanceSlot
import app.lumio.wallets.WalletAccount
import app.lumio.wallets.WalletReads
import app.lumio.wallets.balanceSlotOf
import app.lumio.wallets.bitcoinIncomplete
import app.lumio.wallets.failureShown
import app.lumio.wallets.isCheckingPrice
import app.lumio.wallets.unreachableNote
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The emblem beside the wallet's detail line, as C6 draws it. */
private val DETAIL_EMBLEM = 24.dp

/**
 * One paired wallet (C2), as the body of its page: its total under a "Total" eyebrow with its change over 24 hours ([changePct] and [changeUsd]) and the
 * freshness line, and the line that says how many accounts it holds in how many Lensly apps. Each chain family is an island under its own eyebrow and
 * its total. An account opens its own page. A family's
 * accounts that hold nothing, or are worth under [FOLD_BELOW_USD], fold into one "More Accounts" row that opens them in place. Pulling down reads the
 * balances again. The page's top bar is the shell's, so this has none. [tokenCounts] holds the tokens each Ethereum account holds, and [usdOf] gives an
 * account's value in dollars. [tokenUsd] gives the dollars of the tokens an account holds, which count toward its fold. [topTokens] names the token on each account's coin line. [notice] names a read that failed as a
 * whole. [reads] says which chains are checked and which did not answer: an island that has a value missing, last known or incomplete because of a chain
 * that did not answer says so under its eyebrow, with a Retry that calls [onRetry] with the chain's family. That Retry is hidden while [refreshing].
 */
@Composable
fun WalletScreen(
    mode: NetworkMode,
    accounts: List<WalletAccount>,
    tokenCounts: Map<WalletAccount, Int>,
    totalUsd: Double?,
    usdOf: (WalletAccount) -> Double?,
    showTotal: Boolean,
    showBalances: Boolean,
    updatedAtMs: Long?,
    notice: String?,
    onAccount: (WalletAccount) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    tokenUsd: Map<WalletAccount, Double> = emptyMap(),
    topTokens: Map<WalletAccount, String> = emptyMap(),
    changePct: Double? = null,
    changeUsd: Double? = null,
    refreshing: Boolean = false,
    refreshByPull: Boolean = false,
    pairedAtMs: Long? = null,
    tone: WalletEmblemTone = WalletEmblemTone.BLUE,
    reads: WalletReads = WalletReads(),
    onRetry: (String) -> Unit = {},
    clock: Clock = WallClock,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    ClearAirRefreshBox(refreshByPull = refreshByPull, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = ClearAirSpacing.md)) {
            item(key = "hero") {
                WalletHero(
                    detail = walletDetailLine(accounts, pairedAtMs, zone),
                    tone = tone,
                    totalUsd = totalUsd,
                    changePct = changePct,
                    changeUsd = changeUsd,
                    showTotal = showTotal,
                    reads = reads,
                    refreshing = refreshing,
                    updatedAtMs = updatedAtMs,
                    clock = clock,
                    incomplete = bitcoinIncomplete(accounts),
                    onRefresh = onRefresh,
                )
            }
            notice?.let { message ->
                item(key = "notice") {
                    WalletNotice(message = message, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
                }
            }
            if (accounts.isEmpty()) {
                item(key = "none") {
                    Text(
                        text = "This wallet has no accounts on ${mode.label().lowercase()} yet.",
                        modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.md),
                        style = ClearAirType.body,
                        color = LocalClearAirPalette.current.ink2,
                    )
                }
            }
            accountsByChain(accounts).forEach { (family, group) ->
                item(key = "chain-$family") {
                    ChainIsland(
                        family = family,
                        group = group,
                        tokenCounts = tokenCounts,
                        usdOf = usdOf,
                        tokenUsd = tokenUsd,
                        topTokens = topTokens,
                        showTotal = showTotal,
                        showBalances = showBalances,
                        reads = reads,
                        refreshing = refreshing,
                        clock = clock,
                        onRetry = onRetry,
                        onAccount = onAccount,
                    )
                }
            }
        }
    }
}

/**
 * The hero of a wallet: "Total" over its total, its change over 24 hours, the line that says what it holds, and the freshness line. A wallet with no
 * price says so in place of its total. [incomplete] puts [INCOMPLETE] under a total that may be less than the coins held.
 */
@Composable
private fun WalletHero(
    detail: String?,
    tone: WalletEmblemTone,
    totalUsd: Double?,
    changePct: Double?,
    changeUsd: Double?,
    showTotal: Boolean,
    reads: WalletReads,
    refreshing: Boolean,
    updatedAtMs: Long?,
    clock: Clock,
    incomplete: Boolean,
    onRefresh: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.sm)
            .refreshBalancesAction(onRefresh),
    ) {
        if (detail != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ClearAirWalletEmblem(tile = DETAIL_EMBLEM, tone = tone)
                Spacer(Modifier.width(ClearAirSpacing.xs))
                Text(text = detail, style = ClearAirType.body, color = LocalClearAirPalette.current.ink2)
            }
        }
        ClearAirEyebrow(text = "Total")
        if (totalUsd == null) {
            if (isCheckingPrice(reads)) {
                ShimmerText(text = "Checking price…", style = ClearAirType.rowTitle, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                Text(text = "No price yet", style = ClearAirType.rowTitle, color = LocalClearAirPalette.current.ink2)
            }
        } else {
            ClearAirAmount(text = LocalFiat.current.amount(totalUsd), hidden = !showTotal, style = ClearAirType.total)
        }
        ClearAirChangeLine(changePct = changePct, changeUsd = changeUsd, shown = showTotal, modifier = Modifier.padding(top = ClearAirSpacing.xxs))
        if (incomplete && totalUsd != null) ClearAirIncomplete(Modifier.padding(top = ClearAirSpacing.xxs))
        FreshnessLine(
            refreshing = refreshing,
            updatedAtMs = updatedAtMs,
            clock = clock,
            modifier = Modifier.padding(top = ClearAirSpacing.xxs),
        )
    }
}

/**
 * The accounts of one chain [family] as an island under its eyebrow: "Ethereum App · 10" with the family's total at the right. Its accounts that
 * hold nothing, or are under the threshold, fold into one row. Opening that row shows them in place, and the island keeps its own state.
 */
@Composable
private fun ChainIsland(
    family: String,
    group: List<WalletAccount>,
    tokenCounts: Map<WalletAccount, Int>,
    usdOf: (WalletAccount) -> Double?,
    tokenUsd: Map<WalletAccount, Double>,
    topTokens: Map<WalletAccount, String>,
    showTotal: Boolean,
    showBalances: Boolean,
    reads: WalletReads,
    refreshing: Boolean,
    clock: Clock,
    onRetry: (String) -> Unit,
    onAccount: (WalletAccount) -> Unit,
) {
    val fold = foldAccounts(group, usdOf, tokenUsdOf = { tokenUsd[it] })
    var expanded by rememberSaveable(family) { mutableStateOf(false) }
    // The names a screen reader hears when the fold opens are taken then (#4195), so a refresh that changes the folded set does not repeat them (#4246).
    val revealedNames = remember(expanded) { fold.folded.joinToString(", ") { accountTitle(it) } }
    val measurer = rememberTextMeasurer()
    val amountOf: (Double) -> String = LocalFiat.current::amount
    val foldUsd = groupUsd(fold.folded, usdOf)
    val foldIncomplete = fold.folded.any { it.incomplete }
    val rows = if (expanded) group else fold.shown
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = ClearAirSpacing.sm)) {
        ClearAirEyebrowTotal(
            text = "${familyLabel(family)} App · ${group.size}",
            total = groupUsd(group, usdOf)?.let { LocalFiat.current.amount(it) },
            totalHidden = !showTotal,
            totalStyle = ClearAirType.rowValue,
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
            verticalAlignment = Alignment.CenterVertically,
            incomplete = bitcoinIncomplete(group),
        )
        // A chain that did not answer says so once, under the eyebrow, with a Retry. It says so only while a value is missing, last known or incomplete
        // because of it. The rest of the island stays live. The Retry waits while a refresh runs, since that refresh reads the chain already.
        if (failureShown(group, family, reads)) {
            ChainFailureNote(
                text = unreachableNote(group.first().networkName, keptBalance = group.any { it.balance != null }),
                showRetry = !refreshing,
                onRetry = { onRetry(family) },
                modifier = Modifier.padding(bottom = ClearAirSpacing.xs),
            )
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
            val valuePxs = rows.map { account ->
                measurer.valueWidthPx(accountValueLines(account, topTokens[account], usdOf(account), showTotal, showBalances, balanceSlotOf(account, reads), amountOf))
            }
            val foldPx = foldUsd?.let {
                measurer.valueWidthPx(listOfNotNull((if (showTotal) amountOf(it) else HIDDEN_AMOUNT) to ClearAirType.rowValue, (INCOMPLETE to IncompleteStyle).takeIf { foldIncomplete }))
            }
            val valueRows = rows.mapIndexed { index, account ->
                ValueRow(title = accountTitle(account), index = accountIndex(account), description = accountSummary(account, tokenCounts[account] ?: 0), descriptionRun = accountAddressRun(account), valuePx = valuePxs[index], chevron = false)
            }
            val foldRows = if (fold.folded.isEmpty()) emptyList() else listOf(ValueRow(title = moreAccountsTitle(fold.folded.size), description = foldSummary(fold), valuePx = foldPx, chevron = false))
            val stacked = valuesStack(valueRows + foldRows, widthPx)
            Column {
                rows.forEachIndexed { index, account ->
                    AccountItem(
                        account = account,
                        tokens = tokenCounts[account] ?: 0,
                        topToken = topTokens[account],
                        usd = usdOf(account),
                        showTotal = showTotal,
                        showBalances = showBalances,
                        slot = balanceSlotOf(account, reads),
                        clock = clock,
                        divider = index > 0,
                        valueLayout = ValueLayout(widthPx, valuePxs[index], stacked),
                        onClick = { onAccount(account) },
                    )
                }
                if (fold.folded.isNotEmpty()) {
                    Box {
                        FoldRow(
                            count = fold.folded.size,
                            summary = foldSummary(fold),
                            usd = foldUsd,
                            showTotal = showTotal,
                            incomplete = foldIncomplete,
                            divider = rows.isNotEmpty(),
                            valueLayout = ValueLayout(widthPx, foldPx, stacked),
                            expanded = expanded,
                            onClick = { expanded = !expanded },
                        )
                        // A screen reader names the revealed accounts when the fold row opens (#4127). Names only: balances refresh.
                        if (expanded) RevealAnnouncement(revealedNames)
                    }
                }
            }
        }
    }
}

/**
 * The line under an account's title: its address in the frames' short form, in the address font, then its summary in the sans description style, such as
 * "0x1020…122D · 3 assets". A screen reader says the whole address group by group.
 */
@Composable
private fun AccountLine(account: WalletAccount, tokens: Int) {
    val summary = accountSummary(account, tokens)
    val text = buildAnnotatedString {
        withStyle(SpanStyle(fontFamily = ClearAirType.address.fontFamily)) { append(AddressGroups.compact(canonicalAddress(account.address))) }
        if (summary != null) append(" · ${keepNumbersWithWords(summary)}")
    }
    Text(
        text = text,
        style = ROW_DESCRIPTION,
        color = LocalClearAirPalette.current.ink2,
        modifier = Modifier.semantics { contentDescription = accountSpoken(account, tokens) },
    )
}

/** The compact address of an account, in the address face, as its line draws it: the widest run that its description cannot break. */
private fun accountAddressRun(account: WalletAccount): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(fontFamily = ClearAirType.address.fontFamily)) { append(AddressGroups.compact(canonicalAddress(account.address))) }
}

/** The same line for a screen reader: the whole address spoken group by group, then the summary. */
internal fun accountSpoken(account: WalletAccount, tokens: Int): String =
    listOfNotNull(spokenFullAddress(account.address, lead = null).text, accountSummary(account, tokens)).joinToString(", ")

/**
 * One account of a wallet: its monogram, its title, its short address and summary on one line, and its value at the right. The value is its dollars
 * when it has a price, with its coins under it; a balance no read has reached is a bar of the value's size.
 */
@Composable
private fun AccountItem(
    account: WalletAccount,
    tokens: Int,
    topToken: String?,
    usd: Double?,
    showTotal: Boolean,
    showBalances: Boolean,
    slot: BalanceSlot,
    clock: Clock,
    divider: Boolean,
    valueLayout: ValueLayout,
    onClick: () -> Unit,
) {
    ClearAirRow(
        title = accountTitle(account),
        index = accountIndex(account),
        descriptionLine = { AccountLine(account = account, tokens = tokens) },
        descriptionRun = accountAddressRun(account),
        valueLayout = valueLayout,
        leading = { ClearAirMonogram(text = monogramOf(account)) },
        trailing = { AccountValue(account = account, topToken = topToken, usd = usd, showTotal = showTotal, showBalances = showBalances, slot = slot, clock = clock) },
        onClick = onClick,
        divider = divider,
        chevron = false,
    )
}

/**
 * The value of an account at the right of its row: its dollars over its coins, or only its coins without a price. Without a kept balance it says what the
 * read is doing: "Checking…" while its chain is read, or "Not checked" when its chain did not answer. An incomplete Bitcoin balance says so under it, and a
 * last known balance says how old it is.
 */
@Composable
private fun AccountValue(account: WalletAccount, topToken: String?, usd: Double?, showTotal: Boolean, showBalances: Boolean, slot: BalanceSlot, clock: Clock) {
    val balance = account.balance
    Column(horizontalAlignment = if (LocalValueStacked.current) Alignment.Start else Alignment.End) {
        if (balance == null) {
            when (slot) {
                BalanceSlot.Checking -> ShimmerText(text = "Checking…", style = ClearAirType.label)
                BalanceSlot.NotChecked -> Text(text = "Not checked", style = ClearAirType.label, color = LocalClearAirPalette.current.ink2)
                else -> Unit
            }
            return@Column
        }
        val coins = coinsLine(balance, topToken)
        if (usd == null) {
            ClearAirAmount(text = coins, hidden = !showBalances, style = ClearAirType.rowValue)
        } else {
            ClearAirAmount(text = LocalFiat.current.amount(usd), hidden = !showTotal, style = ClearAirType.rowValue)
            ClearAirAmount(text = coins, hidden = !showBalances, style = ROW_COINS, color = LocalClearAirPalette.current.ink2)
        }
        if (slot is BalanceSlot.Value && slot.incomplete) {
            Text(text = "Incomplete", style = ClearAirType.label, color = LocalClearAirPalette.current.ink2)
        }
        account.readAtMs?.takeIf { slot is BalanceSlot.Value && slot.stale }?.let { AsOfLine(readAtMs = it, clock = clock) }
    }
}

/** The lines an account's value draws, each with its style, as [AccountValue] sets them: the dollars (or the coins, without a price) over the coins, masked when hidden. */
private fun accountValueLines(account: WalletAccount, topToken: String?, usd: Double?, showTotal: Boolean, showBalances: Boolean, slot: BalanceSlot, amountOf: (Double) -> String): List<Pair<String, TextStyle>> {
    val balance = account.balance ?: return when (slot) {
        BalanceSlot.Checking -> listOf("Checking…" to ClearAirType.label)
        BalanceSlot.NotChecked -> listOf("Not checked" to ClearAirType.label)
        else -> emptyList()
    }
    val coins = if (showBalances) coinsLine(balance, topToken) else HIDDEN_AMOUNT
    if (usd == null) return listOf(coins to ClearAirType.rowValue)
    val dollars = if (showTotal) amountOf(usd) else HIDDEN_AMOUNT
    return listOf(dollars to ClearAirType.rowValue, coins to ROW_COINS)
}

/**
 * The row that holds an island's folded accounts: "+7" as its monogram, "7 More Accounts", what they hold, and their total, with [INCOMPLETE] under it
 * when one of them is [WalletAccount.incomplete]. Opening it shows them.
 */
@Composable
private fun FoldRow(count: Int, summary: String, usd: Double?, showTotal: Boolean, incomplete: Boolean, divider: Boolean, valueLayout: ValueLayout?, expanded: Boolean, onClick: () -> Unit) {
    ClearAirRow(
        title = moreAccountsTitle(count),
        description = summary,
        valueLayout = valueLayout,
        leading = { ClearAirMonogram(text = "+$count") },
        trailing = if (usd == null) {
            null
        } else {
            {
                Column(horizontalAlignment = if (LocalValueStacked.current) Alignment.Start else Alignment.End) {
                    ClearAirAmount(text = LocalFiat.current.amount(usd), hidden = !showTotal, style = ClearAirType.rowValue)
                    if (incomplete) ClearAirIncomplete()
                }
            }
        },
        expanded = expanded,
        onClick = onClick,
        divider = divider,
        chevron = false,
    )
}

/**
 * The line under a wallet's total: how many accounts it holds on the side and in how many Lensly apps, and the day it was paired, such as "30 accounts
 * in 4 Lensly apps · paired 21 Nov". Null when it holds no account on the side.
 */
internal fun walletDetailLine(accounts: List<WalletAccount>, pairedAtMs: Long?, zone: ZoneId): String? {
    if (accounts.isEmpty()) return null
    val apps = accounts.map { it.namespace }.distinct().size
    val appsText = if (apps == 1) "1 Lensly app" else "$apps Lensly apps"
    val accountsText = if (accounts.size == 1) "1 account" else "${accounts.size} accounts"
    val paired = pairedAtMs?.let { " · paired ${PAIRED_DATE.withZone(zone).format(Instant.ofEpochMilli(it))}" }.orEmpty()
    return "$accountsText in $appsText$paired"
}

/** The day a wallet was paired, as "21 Nov". */
private val PAIRED_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
