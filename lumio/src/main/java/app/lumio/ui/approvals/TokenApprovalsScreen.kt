package app.lumio.ui.approvals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.approvals.APPROVALS_LEAD
import app.lumio.approvals.APPROVALS_TITLE
import app.lumio.approvals.ApprovalAccountGroup
import app.lumio.approvals.ApprovalCheck
import app.lumio.approvals.ApprovalLine
import app.lumio.approvals.ApprovalNetworkLine
import app.lumio.approvals.ApprovalsPage
import app.lumio.approvals.CHECK_AGAIN
import app.lumio.approvals.CONFIRMING
import app.lumio.approvals.NETWORKS_EYEBROW
import app.lumio.approvals.NOT_STARTED_BODY
import app.lumio.approvals.NOT_STARTED_TITLE
import app.lumio.approvals.NO_OPEN_APPROVALS
import app.lumio.approvals.REVOKING
import app.lumio.approvals.UncheckedReason
import app.lumio.approvals.WHAT_LUMIO_CHECKED
import app.lumio.approvals.checkedLine
import app.lumio.ui.home.AssetDisc
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.AddressLine
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ROW_DESCRIPTION
import app.lumio.ui.shell.LumioPageScreen

/** The test tag of each progress segment of the check card, for the tests that count them. */
internal const val APPROVALS_SEGMENT_TAG = "approvals-segment"

/**
 * The Token Approvals screen (#2762): the check in progress, the open approvals by wallet and account, the networks not fully checked, or no open
 * approval once every network was read in full, as [page] says. Each row leads with its token's logo ([iconOf]) and its network's logo as a badge
 * ([networkIconOf]); tapping one starts its revoke ([onRevoke]). [onCheckAgain] checks every network again, and [onRetry] one network not fully checked.
 * With nothing to check, the note's action opens the page that fixes it ([onOpen]: Networks or Wallets).
 */
@Composable
fun TokenApprovalsScreen(
    page: ApprovalsPage,
    iconOf: (ApprovalLine) -> AssetIconSpec,
    networkIconOf: (Long) -> AssetIconSpec,
    backLabel: String?,
    offline: String?,
    onRevoke: (ApprovalLine) -> Unit,
    onCheckAgain: () -> Unit,
    onRetry: (Long) -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onOpen: (UncheckedReason) -> Unit = {},
) {
    LumioPageScreen(title = APPROVALS_TITLE, backLabel = backLabel, offline = offline, onBack = onBack, onLock = onLock) {
        Column(modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            when (page) {
                is ApprovalsPage.Checking -> CheckingPage(page, iconOf, networkIconOf, onRevoke)
                is ApprovalsPage.Clear -> ClearPage(page, onCheckAgain)
                is ApprovalsPage.Listed -> ListedPage(page, iconOf, networkIconOf, onRevoke, onCheckAgain, onRetry)
                is ApprovalsPage.Unchecked -> ApprovalsNote(NOT_STARTED_TITLE, page.reason.body, page.reason.action) { onOpen(page.reason) }
                ApprovalsPage.NotStarted -> ApprovalsNote(NOT_STARTED_TITLE, NOT_STARTED_BODY, CHECK_AGAIN, onClick = onCheckAgain)
            }
            Spacer(Modifier.height(ClearAirSpacing.gutter))
        }
    }
}

@Composable
private fun CheckingPage(page: ApprovalsPage.Checking, iconOf: (ApprovalLine) -> AssetIconSpec, networkIconOf: (Long) -> AssetIconSpec, onRevoke: (ApprovalLine) -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(CARD_CORNER))
            .background(palette.raised)
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 14.dp),
    ) {
        // The count sits on the title's first baseline, as the frame aligns them, also when the title wraps at a large font.
        Row {
            Text(text = page.title, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.weight(1f).alignBy(FirstBaseline))
            Spacer(Modifier.width(10.dp))
            Text(text = page.progress, style = ClearAirType.rowValue, color = palette.ink2, modifier = Modifier.alignBy(FirstBaseline).semantics { liveRegion = LiveRegionMode.Polite })
        }
        Row(modifier = Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            repeat(page.total) { index ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (index < page.finished) palette.ink else palette.hairline)
                        .testTag(APPROVALS_SEGMENT_TAG),
                )
            }
        }
        Text(text = page.summary, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    Eyebrow(NETWORKS_EYEBROW, top = 20.dp, bottom = 0.dp)
    page.networks.forEachIndexed { index, line -> NetworkRow(line, networkIconOf, divider = index > 0) }
    Eyebrow(page.foundEyebrow, top = 22.dp)
    page.found.forEach { group -> AccountRows(group, iconOf, networkIconOf, onRevoke) }
}

@Composable
private fun NetworkRow(line: ApprovalNetworkLine, networkIconOf: (Long) -> AssetIconSpec, divider: Boolean) {
    val palette = LocalClearAirPalette.current
    ClearAirRow(
        title = line.network.name,
        // The row is one polite announcement, so a change of status says which network it is about (#4267).
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        description = line.description,
        leading = { AssetDisc(networkIconOf(line.network.chainId)) },
        trailing = {
            val color = when (line.check) {
                is ApprovalCheck.Done -> palette.ink
                is ApprovalCheck.Checking -> palette.sparkText
                ApprovalCheck.Waiting -> palette.ink2
                ApprovalCheck.Incomplete -> palette.rose
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = line.status, style = ClearAirType.rowValue, color = color)
                Spacer(Modifier.width(8.dp))
                CheckMark(line.check)
            }
        },
        divider = divider,
    )
}

/** The mark of a network's check, as the timeline draws its steps: an ink disc with a check when read, an amber diamond while read, a ring while waiting. */
@Composable
private fun CheckMark(check: ApprovalCheck) {
    val palette = LocalClearAirPalette.current
    val mark = Modifier.size(MARK)
    when (check) {
        is ApprovalCheck.Done -> Box(mark.clip(CircleShape).background(palette.ink), contentAlignment = Alignment.Center) {
            ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.background, size = 13.dp, stroke = 2.6f)
        }
        is ApprovalCheck.Checking -> Box(mark, contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.size(20.dp).rotate(45f).background(palette.spark.copy(alpha = 0.22f)))
            Box(modifier = Modifier.size(10.dp).rotate(45f).background(palette.spark))
        }
        ApprovalCheck.Waiting -> Box(mark.border(1.5.dp, palette.ink3, CircleShape))
        ApprovalCheck.Incomplete -> Box(mark.border(1.5.dp, palette.rose, CircleShape), contentAlignment = Alignment.Center) {
            ClearAirIcon(glyph = ClearAirGlyph.CLOSE, color = palette.rose, size = 11.dp, stroke = 2.4f)
        }
    }
}

@Composable
private fun ClearPage(page: ApprovalsPage.Clear, onCheckAgain: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 34.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ClearAirDisc(size = 64.dp) { ClearAirIcon(glyph = ClearAirGlyph.SHIELD, color = palette.gain, size = 28.dp) }
        Text(text = NO_OPEN_APPROVALS, style = ClearAirType.titleL, color = palette.ink, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
        Text(text = page.body, style = ClearAirType.body, color = palette.ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        page.checkedAt?.let {
            Text(text = checkedLine(it), style = ClearAirType.caption, color = palette.ink3, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
        }
        ClearAirTextAction(text = CHECK_AGAIN, onClick = onCheckAgain, icon = ClearAirGlyph.REFRESH, style = ClearAirType.button)
    }
    Footnote(page.footnote)
}

@Composable
private fun ListedPage(
    page: ApprovalsPage.Listed,
    iconOf: (ApprovalLine) -> AssetIconSpec,
    networkIconOf: (Long) -> AssetIconSpec,
    onRevoke: (ApprovalLine) -> Unit,
    onCheckAgain: () -> Unit,
    onRetry: (Long) -> Unit,
) {
    val palette = LocalClearAirPalette.current
    page.notes.forEach { note -> ApprovalsNote(note.title, note.body, note.action) { onRetry(note.chainId) } }
    Eyebrow(page.eyebrow, top = 6.dp)
    Text(text = page.count, style = ClearAirType.total, color = palette.ink, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
    Text(text = page.summary, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 2.dp))
    Row(modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text = page.checkedAt?.let(::checkedLine).orEmpty(), style = ClearAirType.caption, color = palette.ink3, modifier = Modifier.weight(1f))
        ClearAirTextAction(text = CHECK_AGAIN, onClick = onCheckAgain, icon = ClearAirGlyph.REFRESH, style = ClearAirType.button)
    }
    if (page.wallets.isNotEmpty()) {
        Text(text = APPROVALS_LEAD, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 4.dp))
    }
    page.wallets.forEach { wallet ->
        Eyebrow(wallet.eyebrow, top = 22.dp)
        wallet.accounts.forEach { group -> AccountRows(group, iconOf, networkIconOf, onRevoke) }
    }
    Footnote(page.footnote)
}

/**
 * The note of a check not done in full (a network not fully checked, a check that did not start, or nothing to check), or of a revoke that was not
 * built: what was not shown or done, and the [action] that does it again, when there is one. [inset] is the page's side margin around it.
 */
@Composable
internal fun ApprovalsNote(title: String, body: String, action: String?, inset: Dp = ClearAirSpacing.gutter, onClick: () -> Unit = {}) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier
            .padding(start = inset, end = inset, top = 4.dp, bottom = 10.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(NOTE_CORNER))
            .background(palette.raised)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.ALERT, color = palette.sparkText, size = 18.dp, modifier = Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            // One polite announcement for the title and body, so a screen reader says which network was not checked (#4267).
            Column(modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(text = title, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.padding(bottom = 3.dp))
                Text(text = body, style = ClearAirType.body, color = palette.ink)
            }
            action?.let { ClearAirTextAction(text = it, onClick = onClick, style = ClearAirType.button, modifier = Modifier.padding(top = 8.dp).labelBox()) }
        }
    }
}

/** An account's header, its name, number and address, then its rows. */
@Composable
private fun AccountRows(group: ApprovalAccountGroup, iconOf: (ApprovalLine) -> AssetIconSpec, networkIconOf: (Long) -> AssetIconSpec, onRevoke: (ApprovalLine) -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 6.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text = group.account.name, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.weight(1f, fill = false))
            group.account.index?.let { Text(text = "#$it", style = INDEX, color = palette.ink2, maxLines = 1, modifier = Modifier.padding(start = 6.dp)) }
        }
        // The Auto-Name stands in for a Display Name that looks like part of an address: the header says why (#3386).
        if (group.account.addressLikeName) {
            Text(text = ADDRESS_LIKE_NAME_REASON, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        }
        AddressLine(address = group.account.address, modifier = Modifier.padding(top = 2.dp))
    }
    group.lines.forEachIndexed { index, line -> ApprovalRowItem(line, iconOf, networkIconOf, onRevoke, divider = index > 0) }
}

@Composable
private fun ApprovalRowItem(line: ApprovalLine, iconOf: (ApprovalLine) -> AssetIconSpec, networkIconOf: (Long) -> AssetIconSpec, onRevoke: (ApprovalLine) -> Unit, divider: Boolean) {
    val palette = LocalClearAirPalette.current
    ClearAirRow(
        title = line.title,
        description = line.description,
        address = line.spenderAddress,
        leading = { BadgedDisc(iconOf(line), networkIconOf(line.chainId)) },
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                if (line.revoking) {
                    Text(text = REVOKING, style = ClearAirType.rowValue, color = palette.sparkText, textAlign = TextAlign.End, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Text(text = CONFIRMING, style = ROW_DESCRIPTION, color = palette.ink2, textAlign = TextAlign.End, modifier = Modifier.padding(top = 1.dp).semantics { liveRegion = LiveRegionMode.Polite })
                } else {
                    Text(text = line.value, style = ClearAirType.rowValue, color = if (line.unlimited) palette.rose else palette.ink, textAlign = TextAlign.End)
                    // A revoke that did not end with the allowance at 0 (frame list-failed): the row stays, with what happened under its value.
                    line.revoke?.words?.let {
                        Text(text = it, style = ClearAirType.caption, color = palette.sparkText, textAlign = TextAlign.End, modifier = Modifier.padding(top = 1.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        },
        // A row whose revoke is confirming has no action, so the press that merges its descendants is absent: the row merges them itself, and its title,
        // Revoking and spender read as one screen reader stop (#4229).
        modifier = if (line.revoking) Modifier.semantics(mergeDescendants = true) {} else Modifier,
        // A row whose revoke is confirming has no action: a second revoke would cost a second fee for nothing (Decision 2026-12-10). It keeps its chevron.
        onClick = if (line.revoking) null else ({ onRevoke(line) }),
        chevron = true,
        divider = divider,
    )
}

/** A row's token disc with its network's logo as a badge on every row (spec-round2 §5 deviation 2): a 19 dp disc of the page's colour hanging 4 dp past the disc, holding a 16 dp raised disc. */
@Composable
private fun BadgedDisc(icon: AssetIconSpec, badge: AssetIconSpec) {
    Box(modifier = Modifier.size(DISC)) {
        AssetDisc(icon)
        Box(
            modifier = Modifier.offset(BADGE_OFFSET, BADGE_OFFSET).size(BADGE).clip(CircleShape).background(LocalClearAirPalette.current.background),
            contentAlignment = Alignment.Center,
        ) {
            ClearAirDisc(size = BADGE_DISC) { AssetIcon(spec = badge, size = BADGE_LOGO) }
        }
    }
}

/** "What Lumio Checked" and its paragraphs, at the end of every page. */
@Composable
private fun Footnote(paragraphs: List<String>) {
    val palette = LocalClearAirPalette.current
    Eyebrow(WHAT_LUMIO_CHECKED, top = 26.dp, bottom = 6.dp)
    paragraphs.forEachIndexed { index, text ->
        Text(
            text = text,
            style = ClearAirType.small,
            color = palette.ink2,
            modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = if (index == 0) 0.dp else 8.dp),
        )
    }
}

@Composable
private fun Eyebrow(text: String, top: Dp, bottom: Dp = 2.dp) {
    ClearAirEyebrow(text = text, top = top, bottom = bottom, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
}

private val CARD_CORNER = 24.dp
private val NOTE_CORNER = 14.dp
private val MARK = 22.dp
private val DISC = 36.dp
private val BADGE = 19.dp
private val BADGE_DISC = 16.dp
private val BADGE_LOGO = 12.5.dp
private val BADGE_OFFSET = 21.dp

/** A text action is at least 48 dp tall, its 20 dp label centred: [labelBox] lays it out at the label's height, so the note's action sits 8 dp under the body as drawn, and its press target keeps its size. */
private val ACTION_INSET = 14.dp

private fun Modifier.labelBox(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val inset = ACTION_INSET.roundToPx()
    layout(placeable.width, (placeable.height - 2 * inset).coerceAtLeast(0)) { placeable.place(0, -inset) }
}

/** The account number after the name, "#5": mono 11.5 on 17, medium. */
private val INDEX = ClearAirType.address.copy(fontSize = 11.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
