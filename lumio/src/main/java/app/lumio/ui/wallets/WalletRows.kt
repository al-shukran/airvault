package app.lumio.ui.wallets

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.app.familyLabel
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.data.Clock
import app.lumio.ui.home.agoText
import app.lumio.ui.kit.ClearAirTextAction
import app.airvault.core.model.AddressGroups
import app.lumio.data.net.Networks
import app.lumio.home.HomeFormat
import app.lumio.home.NativeAsset
import app.lumio.tokens.TokenHolding
import app.lumio.wallets.WalletAccount
import app.lumio.wallets.WalletAccounts
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.delay

/** The indent of a row's divider in a list: past the gutter, the 36 dp leading mark and the gap after it, so the line starts at the row's text. */
internal val ROW_DIVIDER_INDENT = ClearAirSpacing.gutter + 36.dp + ClearAirSpacing.sm

/** One minute in milliseconds: the freshness line ages once a minute. */
private const val MINUTE_MS = 60_000L

/** An account that holds nothing, or is worth less than this many dollars, folds into its family's "More Accounts" row. */
internal const val FOLD_BELOW_USD = 13_000.0

/** The threshold as the fold row names it. */
private const val FOLD_THRESHOLD_LABEL = "\$13K"

/** The line under a wallet's name: its accounts and the chain families they sit on, such as "30 accounts · 4 apps". */
internal fun summaryLine(accounts: List<WalletAccount>): String {
    if (accounts.isEmpty()) return "No accounts"
    return "${plural(accounts.size, "account")} · ${plural(accounts.map { it.namespace }.distinct().size, "app")}"
}

private fun plural(count: Int, noun: String): String = if (count == 1) "1 $noun" else "$count ${noun}s"

/** The chain families of a wallet's islands, Ethereum first, in the order the approved Accounts frames list them (issue #1427). */
private val ISLAND_FAMILIES = listOf(Networks.EIP155, Networks.BIP122, Networks.SOLANA, Networks.ALGORAND)

/** The accounts of each chain family on the side, in island order, by CAIP-2 namespace. A family with no account has no island. */
internal fun accountsByChain(accounts: List<WalletAccount>): List<Pair<String, List<WalletAccount>>> =
    ISLAND_FAMILIES.mapNotNull { family -> accounts.filter { it.namespace == family }.takeIf { it.isNotEmpty() }?.let { family to it } }

/**
 * The line under a total: "Checking…" while a read runs, else the age of the last complete read. A read that did not answer keeps the time before it.
 * Every screen that shows a total says it this way.
 */
internal fun freshnessLine(refreshing: Boolean, updatedAtMs: Long?, nowMs: Long): String = when {
    refreshing -> "Checking…"
    updatedAtMs == null -> "Not updated yet"
    else -> updatedAgo(nowMs - updatedAtMs)
}

/** "Updated just now" under a minute, "Updated 3 min ago" under an hour, and then "Updated 2 h ago". */
internal fun updatedAgo(ageMs: Long): String {
    val minutes = (ageMs / MINUTE_MS).coerceAtLeast(0L)
    return when {
        minutes < 1 -> "Updated just now"
        minutes < 60 -> "Updated $minutes min ago"
        else -> "Updated ${minutes / 60} h ago"
    }
}

/** The title of an account: the name the owner gave it in Lensly, or "Account" and its place in the wallet. */
internal fun accountTitle(account: WalletAccount): String = account.name ?: unnamedTitle(account.index)

/** The title of an account that has no name: "Account" and its place in the wallet, counted from 1. */
internal fun unnamedTitle(index: Int): String = "Account ${index + 1}"

/** The monogram of an account that has no name: its chain's letter and its place, such as "E1" for the first Ethereum account. */
internal fun unnamedMonogram(namespace: String, index: Int): String = "${familyLabel(namespace).first()}${index + 1}"

/** The index that follows a named account's title, such as "#5": its place among the accounts of its app, from 0. An unnamed account's title has it already. */
internal fun accountIndex(account: WalletAccount): String? = if (account.name == null) null else "#${account.index}"

/**
 * The two letters of an account's monogram: the capitals of its name, else the name's first two letters. An account with no name has its chain's
 * letter and its place, such as "E1" for the first Ethereum account.
 */
internal fun monogramOf(account: WalletAccount): String {
    val name = account.name?.trim().orEmpty()
    val capitals = name.filter { it.isUpperCase() }
    val letters = when {
        capitals.length >= 2 -> capitals.take(2)
        name.length >= 2 -> name.take(2)
        else -> ""
    }
    if (letters.isNotEmpty()) return letters.uppercase()
    return unnamedMonogram(account.namespace, account.index)
}

/**
 * The line under an account's title: its script for Bitcoin, the name of its chain when it holds no token, or its count of assets, or null. The token
 * count needs a read of the native coin, so an account no read has reached has no line, and its address, which is a line of its own, takes its place.
 */
internal fun accountSummary(account: WalletAccount, tokens: Int): String? =
    account.script ?: account.balance?.let { if (tokens == 0) account.networkName else plural(1 + tokens, "asset") }

/**
 * The coins of a native balance as the wallet screens write them: Bitcoin in four decimals, cut down, as the approved frames set it ("0.2000 BTC");
 * other coins as [HomeFormat.coins]. The shared formatter is not changed.
 */
internal fun nativeCoins(balance: NativeAsset): String =
    if (balance.network.isBtc) balance.balance.setScale(4, RoundingMode.DOWN).toPlainString() else HomeFormat.coins(balance.balance)

/** Ten thousand, where a token's amount turns to thousands. */
private val TEN_THOUSAND = BigDecimal(10_000)

/** Ten million, where a token's amount turns to millions. */
private val TEN_MILLION = BigDecimal(10_000_000)

/**
 * A token's amount on a coin line: under 10,000 as [HomeFormat.coins]; from 10,000 in thousands with one decimal and "K", such as "20.1K" and "10K";
 * from 10,000,000 in millions with "M". Each is cut down, never rounded up.
 */
internal fun tokenCoins(amount: BigDecimal): String = when {
    amount < TEN_THOUSAND -> HomeFormat.coins(amount)
    amount < TEN_MILLION -> oneDecimalCutDown(amount.movePointLeft(3)) + "K"
    else -> oneDecimalCutDown(amount.movePointLeft(6)) + "M"
}

/** [value] cut down to one decimal, with a ".0" dropped. */
private fun oneDecimalCutDown(value: BigDecimal): String = value.setScale(1, RoundingMode.DOWN).stripTrailingZeros().toPlainString()

/** A token as the coin line names it: its amount and its symbol, such as "20.1K USDC". */
internal fun topTokenText(holding: TokenHolding): String =
    "${tokenCoins(BigDecimal(holding.amount).movePointLeft(holding.token.decimals))} ${holding.token.symbol}"

/** The coin line of an account's value: its native coin, then its [top] token after " · " when it has one, such as "11 ETH · 20.1K USDC". */
internal fun coinsLine(balance: NativeAsset, top: String?): String = listOfNotNull("${nativeCoins(balance)} ${balance.symbol}", top).joinToString(" · ")

/** The coin line of an account's value as the approved account frames set it: JetBrains Mono 12 on a 17 dp line. */
internal val ROW_COINS: TextStyle = TextStyle(
    fontFamily = ClearAirType.address.fontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 17.sp,
    letterSpacing = (-0.24).sp,
)

/** The sum of the dollar values [usdOf] gives the [accounts], or null when none of them has a price. */
internal fun groupUsd(accounts: List<WalletAccount>, usdOf: (WalletAccount) -> Double?): Double? =
    accounts.mapNotNull(usdOf).takeIf { it.isNotEmpty() }?.sum()

/** The accounts of one chain family that its island shows, and the ones that fold into its "More Accounts" row. */
internal class AccountFold(val shown: List<WalletAccount>, val folded: List<WalletAccount>) {
    /** The folded accounts that hold nothing. */
    val empty: Int = folded.count { it.balance?.balance?.signum() == 0 }

    /** The folded accounts that hold something under [FOLD_BELOW_USD]. */
    val under: Int = folded.size - empty
}

/**
 * Splits a family's [accounts]: one whose value folds away when it is under [FOLD_BELOW_USD]. The value is its native coin's dollars from [usdOf]
 * plus its tokens' dollars from [tokenUsdOf], so an account that holds nothing but tokens worth the threshold stays. An account that no read has
 * reached always shows, so its bar keeps its place until its balance lands, and so does one whose coin has no price while it holds a coin.
 */
internal fun foldAccounts(
    accounts: List<WalletAccount>,
    usdOf: (WalletAccount) -> Double?,
    tokenUsdOf: (WalletAccount) -> Double? = { null },
): AccountFold {
    val (folded, shown) = accounts.partition { account ->
        val balance = account.balance ?: return@partition false
        val coin = usdOf(account)
        if (coin == null && balance.balance.signum() != 0) return@partition false
        (coin ?: 0.0) + (tokenUsdOf(account) ?: 0.0) < FOLD_BELOW_USD
    }
    return AccountFold(shown = shown, folded = folded)
}

/** The title of a fold row: "7 More Accounts", or "1 More Account". */
internal fun moreAccountsTitle(count: Int): String = if (count == 1) "1 More Account" else "$count More Accounts"

/** The line under a fold row: how many of its accounts hold nothing and how many are under the threshold, such as "4 empty, 3 under $13K". */
internal fun foldSummary(fold: AccountFold): String = listOfNotNull(
    fold.empty.takeIf { it > 0 }?.let { "$it empty" },
    fold.under.takeIf { it > 0 }?.let { "$it under $FOLD_THRESHOLD_LABEL" },
).joinToString(", ")

/**
 * The screen-reader way to refresh a total (#4128): the custom action "Refresh balances" runs the same refresh as the pull. The block is
 * merged, so the action is offered once for the whole total.
 */
internal fun Modifier.refreshBalancesAction(onRefresh: () -> Unit): Modifier =
    semantics(mergeDescendants = true) {
        customActions = listOf(CustomAccessibilityAction("Refresh balances") { onRefresh(); true })
    }

/**
 * The freshness line of a total, which ages once a minute. Its text changes as a read starts and ends, and nothing else on the page moves.
 */
@Composable
internal fun FreshnessLine(refreshing: Boolean, updatedAtMs: Long?, clock: Clock, modifier: Modifier = Modifier) {
    val nowMs by produceState(clock.nowMs(), clock) {
        while (true) {
            value = clock.nowMs()
            delay(MINUTE_MS)
        }
    }
    Text(
        text = freshnessLine(refreshing, updatedAtMs, nowMs),
        modifier = modifier.semantics { if (refreshing) liveRegion = LiveRegionMode.Polite },
        style = ClearAirType.body,
        color = LocalClearAirPalette.current.ink2,
    )
}

/** The age of a kept balance under its value, "as of 4 min ago", while the latest read has not reached it. It counts again each minute, as [FreshnessLine] does. */
@Composable
internal fun AsOfLine(readAtMs: Long, clock: Clock) {
    val nowMs by produceState(clock.nowMs(), clock) {
        while (true) {
            value = clock.nowMs()
            delay(MINUTE_MS)
        }
    }
    Text(text = "as of ${agoText(nowMs - readAtMs)}", style = ClearAirType.label, color = LocalClearAirPalette.current.ink2)
}

/** The sweep of a checking line's sheen, in milliseconds: the same crossing as a bar's sheen. */
private const val CHECKING_SHEEN_MS = 1600

/**
 * A line that a read is still filling in, such as "Checking…". A sheen crosses its letters every 1.6 s, and only the letters take it, so the page under the
 * line stays still. Under reduced motion the line stays still too.
 */
@Composable
internal fun ShimmerText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    if (LocalReducedMotion.current) {
        Text(text = text, modifier = modifier, style = style, color = palette.ink2)
        return
    }
    val transition = rememberInfiniteTransition(label = "checking line")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(CHECKING_SHEEN_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "checking line sheen",
    )
    val sheen = palette.ink.copy(alpha = 0.3f)
    Text(
        text = text,
        modifier = modifier
            // Offscreen, so the sheen blends only with the letters drawn here, and not with the page under them.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val band = size.width * 0.5f
                val centre = (sweep * 2f - 1f) * size.width
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, sheen, Color.Transparent),
                        startX = centre - band / 2f,
                        endX = centre + band / 2f,
                    ),
                    blendMode = BlendMode.SrcAtop,
                )
            },
        style = style,
        color = palette.ink2,
    )
}

/**
 * A chain that did not answer, under its island: a spark, its failure in [text], and a Retry that reads that chain again. The Retry is shown only when
 * [showRetry] is true.
 */
@Composable
internal fun ChainFailureNote(text: String, showRetry: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(8.dp)) { drawCircle(color = palette.spark) }
        Spacer(Modifier.width(ClearAirSpacing.xs))
        // The note takes the width the Retry action leaves, so a long network name wraps and the action stays in view.
        Text(text = text, style = ClearAirType.body, color = palette.ink2, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
        if (showRetry) {
            Spacer(Modifier.width(ClearAirSpacing.xs))
            ClearAirTextAction(text = "Retry", onClick = onRetry)
        }
    }
}

/** A note about a read that did not answer. It wraps, and it never blocks the page under it. */
@Composable
internal fun WalletNotice(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        modifier = modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = ClearAirType.label,
        color = LocalClearAirPalette.current.rose,
    )
}

/** The hairline between two rows of the activity list, from [indent] to the gutter on the right, so it begins where the row's text does. */
@Composable
internal fun RowDivider(indent: Dp) {
    Box(
        modifier = Modifier
            .padding(start = indent, end = ClearAirSpacing.gutter)
            .fillMaxWidth()
            .height(1.dp)
            .background(LocalClearAirPalette.current.hairline),
    )
}
