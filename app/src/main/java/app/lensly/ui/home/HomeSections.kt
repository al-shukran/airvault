package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.WalletProfile
import app.lensly.app.WalletReviewRecord
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.visualIdentity
import app.lensly.ui.components.LenslyIcons
import app.lensly.ui.components.lumioPress
import app.lensly.ui.components.pressOutset
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.profile.ProfileAvatar
import app.lensly.ui.settings.FailureCapChoice
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette

/** The test tags of the Home sections, the carousel and the readiness tiles. */
internal const val HOME_CAROUSEL_TAG = "home-carousel"
internal const val HOME_ACTIVITY_ROW_TAG = "home-activity-row"
internal const val READINESS_NETWORKS_TAG = "readiness-networks"
internal const val READINESS_TOKENS_TAG = "readiness-tokens"
internal const val READINESS_CATALOG_TAG = "readiness-catalog"
internal const val READINESS_LOCKOUT_TAG = "readiness-lockout"
internal const val READINESS_WARNING_TAG = "readiness-warning"
internal const val READINESS_READY_DOT_TAG = "readiness-ready-dot"

/** How many records Recent activity shows: the newest ones. */
internal const val HOME_ACTIVITY_LIMIT = 3

/** A wrong-password wait below this is a short one, so its tile carries a warning dot. */
private const val SHORT_LOCKOUT_MS = 10_000L

/** The font scale from which the Home rows put their values under their names (the large text threshold of the approved design). */
private const val LARGE_TEXT_SCALE = 1.5f

/** The height of a row with a lead, and of a readiness row, and the inset of the hairline above a row that has a 36 dp lead. */
private val LEAD_ROW_HEIGHT = 62.dp
private val READINESS_ROW_HEIGHT = 56.dp
private val LEAD_HAIRLINE_INSET = 68.dp

/** The size of a status dot of the readiness rows. */
private val STATUS_DOT = 7.dp

/**
 * What the readiness tiles show: how many networks and tokens the catalog holds, the sequence of the installed catalog package
 * (null while the built-in catalog is all there is), and the lockout cap in force.
 */
data class HomeReadiness(
    val networkCount: Int,
    val tokenCount: Int,
    val catalogSequence: Long?,
    val lockout: FailureCapChoice,
)

/**
 * RECENT ACTIVITY: the records in [records], already the newest ones, each with its outcome, a summary of at most two lines, the
 * wallet it belongs to and when it was made. [walletNames] names each wallet by id. With no record it says nothing has been signed.
 * [records] is null until the read finishes, and then the section shows only its heading. [onSeeAll] opens the full Activity.
 */
@Composable
internal fun RecentActivitySection(
    records: List<WalletReviewRecord>?,
    walletNames: Map<String, String>,
    nowMs: Long,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Recent Activity") {
            SectionLink(text = "See All", onClick = onSeeAll)
        }
        if (records != null) {
            if (records.isEmpty()) {
                EmptyLine(text = "Nothing signed yet")
            } else {
                records.forEachIndexed { index, item ->
                    ActivityRow(item = item, walletName = walletNames[item.walletId], nowMs = nowMs, first = index == 0)
                }
            }
        }
    }
}

/**
 * WALLETS: every wallet of the session as a row, in the order of the Wallets list. A tap opens a wallet, and a long press
 * opens its context sheet, as on the Wallets list. [onAllWallets] opens the full list.
 */
@Composable
internal fun WalletListSection(
    wallets: List<WalletMeta>,
    profiles: Map<String, WalletProfile>,
    accounts: Map<String, Int>,
    onOpen: (String) -> Unit,
    onLongPress: (WalletMeta) -> Unit,
    onAllWallets: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Wallets") {
            SectionLink(text = "All Wallets", onClick = onAllWallets)
        }
        Column(modifier = Modifier.fillMaxWidth().testTag(HOME_CAROUSEL_TAG)) {
            wallets.forEachIndexed { index, wallet ->
                HomeWalletRow(
                    wallet = wallet,
                    profile = profiles[wallet.id] ?: WalletProfile(),
                    accounts = accounts[wallet.id] ?: 0,
                    position = index,
                    first = index == 0,
                    onClick = { onOpen(wallet.id) },
                    onLongPress = { onLongPress(wallet) },
                )
            }
        }
    }
}

/**
 * READINESS: the networks and the tokens the catalog holds, the installed catalog's version, and the lockout cap, as four rows.
 * Each row has a status dot after its value, and a tap opens its Settings screen.
 */
@Composable
internal fun ReadinessSection(
    readiness: HomeReadiness,
    onNetworks: () -> Unit,
    onTokens: () -> Unit,
    onCatalog: () -> Unit,
    onLockout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Readiness")
        ReadinessRow(
            label = "Networks",
            value = readiness.networkCount.toString(),
            ready = countStatus(readiness.networkCount),
            tag = READINESS_NETWORKS_TAG,
            first = true,
            onClick = onNetworks,
        )
        ReadinessRow(
            label = "Tokens",
            value = readiness.tokenCount.toString(),
            ready = countStatus(readiness.tokenCount),
            tag = READINESS_TOKENS_TAG,
            first = false,
            onClick = onTokens,
        )
        ReadinessRow(
            label = "Catalog",
            value = readiness.catalogSequence?.let { "Sequence $it" } ?: "Built-in",
            ready = true,
            tag = READINESS_CATALOG_TAG,
            first = false,
            onClick = onCatalog,
        )
        ReadinessRow(
            label = "Lockout",
            // The default cap reads as Default here, as it always has, so a vault that never changed it sees no change.
            value = if (readiness.lockout == FailureCapChoice.DEFAULT) "Default" else readiness.lockout.label,
            ready = lockoutStatus(readiness.lockout),
            tag = READINESS_LOCKOUT_TAG,
            first = false,
            onClick = onLockout,
        )
    }
}

/**
 * One row of a Home list: no card, on the page, [minHeight] high with the 20 dp gutter and 8 dp above and below, its parts 12 dp apart. A
 * hairline runs along its top edge from [hairlineInset] to the gutter, unless it is the [first] row. With [onClick] the whole row is a button
 * that presses to 0.98, and [onLongClick] adds a long press.
 */
@Composable
internal fun HomeRow(
    modifier: Modifier = Modifier,
    first: Boolean = false,
    hairlineInset: Dp = ClearAirSpacing.gutter,
    minHeight: Dp = LEAD_ROW_HEIGHT,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val hairline = lenslyClearPalette().hairline
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.lumioPress(scale = ROW_PRESS_SCALE, onClick = onClick, onLongClick = onLongClick) else Modifier)
            .drawBehind {
                if (!first) {
                    val start = hairlineInset.toPx()
                    drawRect(hairline, topLeft = Offset(start, 0f), size = Size(size.width - start - ClearAirSpacing.gutter.toPx(), 1.dp.toPx()))
                }
            }
            .heightIn(min = minHeight)
            .padding(horizontal = ClearAirSpacing.gutter, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * The Clear Air text styles with the line box of the approved frames. Compose trims the room a line height adds above the first line and below the
 * last, so a block of text is shorter than the CSS block of the frame; these keep the whole line height, so the Home blocks measure as drawn.
 */
internal object HomeType {
    val rowTitle = ClearAirType.rowTitle.fullLine()
    val body = ClearAirType.body.fullLine()
    val small = ClearAirType.small.fullLine()
    val caption = ClearAirType.caption.fullLine()
    val label = ClearAirType.label.fullLine()
    val eyebrow = ClearAirType.eyebrow.fullLine()
}

/** How far a pressed row shrinks. */
private const val ROW_PRESS_SCALE = 0.98f

/** The arrow that ends a row that opens something. */
@Composable
private fun RowChevron() {
    Icon(imageVector = LenslyIcons.ClearArrow, contentDescription = null, tint = lenslyClearPalette().ink3, modifier = Modifier.size(18.dp))
}

/**
 * One wallet as a row of the Home list: its avatar, its name, and under the name its accounts and a Single key label when it is one. A tap calls
 * [onClick]; a long press calls [onLongPress]. The row carries the card's test tag, so a test counts the wallets on screen.
 */
@Composable
private fun HomeWalletRow(
    wallet: WalletMeta,
    profile: WalletProfile,
    accounts: Int,
    position: Int,
    first: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val haptics = rememberKeyHaptics()
    val feedback = LocalHapticFeedback.current
    val palette = lenslyClearPalette()
    val identity = visualIdentity(profile.colour, profile.icon, position)
    val kind = if (wallet.kind == WalletKind.SINGLE_KEY) "Single key" else null
    val details = listOfNotNull(kind, accountCountLabel(accounts)).joinToString(" · ")
    HomeRow(
        modifier = Modifier.testTag(WALLET_CARD_TAG).tapHaptic(haptics),
        first = first,
        hairlineInset = LEAD_HAIRLINE_INSET,
        onClick = onClick,
        onLongClick = {
            feedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onLongPress()
        },
    ) {
        ProfileAvatar(identity = identity, size = 36.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = wallet.name, style = HomeType.rowTitle, color = palette.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(text = details, style = HomeType.caption, color = palette.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RowChevron()
    }
}

/**
 * One readiness row: its label, then its value and status dot at the end. The whole row opens its Settings screen. At large text the value,
 * the dot and the arrow move under the label.
 */
@Composable
private fun ReadinessRow(label: String, value: String, ready: Boolean, tag: String, first: Boolean, onClick: () -> Unit) {
    val palette = lenslyClearPalette()
    val large = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val title: @Composable () -> Unit = { Text(text = label, style = HomeType.rowTitle, color = palette.ink) }
    val trailing: @Composable RowScope.() -> Unit = {
        Text(text = value, style = HomeType.body, color = palette.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (ready) {
            Box(modifier = Modifier.testTag(READINESS_READY_DOT_TAG).size(STATUS_DOT).clip(CircleShape).background(palette.gain))
        } else {
            Icon(imageVector = LenslyIcons.ClearWarning, contentDescription = null, tint = palette.sparkText, modifier = Modifier.testTag(READINESS_WARNING_TAG).size(16.dp))
        }
        RowChevron()
    }
    HomeRow(
        modifier = Modifier.testTag(tag).semantics { stateDescription = if (ready) "Ready" else "Warning" },
        first = first,
        minHeight = READINESS_ROW_HEIGHT,
        onClick = onClick,
    ) {
        if (large) {
            Column(modifier = Modifier.weight(1f)) {
                title()
                Row(
                    modifier = Modifier.align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    content = trailing,
                )
            }
        } else {
            Box(modifier = Modifier.weight(1f)) { title() }
            Row(
                horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                content = trailing,
            )
        }
    }
}

/**
 * A section's heading: its title in the eyebrow style, with an optional action at the end of the same row. The row is at least 48 dp high with 20 dp
 * above the title and 4 dp below it, and the action wraps under the title at large text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.gutter, bottom = ClearAirSpacing.xxs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(),
            modifier = Modifier.semantics { heading() },
            style = HomeType.eyebrow,
            color = lenslyClearPalette().ink2,
        )
        action?.invoke()
    }
}

/** The link at the end of a heading: its label in the ink colour and an arrow. A tap runs [onClick] with the key haptic. */
@Composable
private fun SectionLink(text: String, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    val ink = lenslyClearPalette().ink
    Row(
        modifier = Modifier
            .pressOutset(Modifier.tapHaptic(haptics).lumioPress(scale = ROW_PRESS_SCALE, onClick = onClick), vertical = 4.dp)
            .heightIn(min = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = HomeType.label, color = ink)
        Icon(imageVector = LenslyIcons.ClearArrow, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
    }
}

/** One row of Recent activity: the outcome mark, the summary, and the wallet and time under it. */
@Composable
private fun ActivityRow(item: WalletReviewRecord, walletName: String?, nowMs: Long, first: Boolean) {
    val record = item.record
    val palette = lenslyClearPalette()
    HomeRow(modifier = Modifier.testTag(HOME_ACTIVITY_ROW_TAG), first = first, hairlineInset = LEAD_HAIRLINE_INSET) {
        OutcomeMark(outcome = record.outcome)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = activitySummary(record),
                style = HomeType.body,
                color = palette.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row {
                // The name gives way first, so the time is always whole.
                Text(
                    text = walletName ?: "Wallet",
                    modifier = Modifier.weight(1f, fill = false),
                    style = HomeType.caption,
                    color = palette.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = " · ${relativeAge(record.atMs, nowMs)}",
                    style = HomeType.caption,
                    color = palette.ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** The outcome as a small round mark on the raised fill, with its outline icon in the outcome's colour. */
@Composable
private fun OutcomeMark(outcome: ReviewOutcome) {
    val palette = lenslyClearPalette()
    val (icon, tint) = when (outcome) {
        ReviewOutcome.SIGNED -> LenslyIcons.ClearCheck to palette.gain
        ReviewOutcome.REFUSED -> LenslyIcons.ClearWarning to palette.rose
        ReviewOutcome.CANCELLED -> LenslyIcons.ClearCross to palette.ink2
    }
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(palette.raised),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = outcomeLabel(outcome), tint = tint, modifier = Modifier.size(18.dp))
    }
}

/** A count is ready when the catalog holds any of it. */
private fun countStatus(count: Int): Boolean = count > 0

/** A lockout under [SHORT_LOCKOUT_MS] warns. The default and the longer caps are ready. */
private fun lockoutStatus(choice: FailureCapChoice): Boolean {
    val cap = choice.capMs
    return cap == null || cap >= SHORT_LOCKOUT_MS
}

/** One line under a heading, for a list with nothing in it yet. */
@Composable
private fun EmptyLine(text: String) {
    val palette = lenslyClearPalette()
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ClearAirSpacing.gutter)
            .drawBehind { drawRect(palette.hairline, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx())) }
            .padding(vertical = ClearAirSpacing.sm),
        style = HomeType.small,
        color = palette.ink2,
    )
}
