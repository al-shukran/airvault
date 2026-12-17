package app.lumio.ui.receive

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.app.withAddressLikeReason
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.receive.ReceiveAccount
import app.lumio.receive.ReceiveAnswers
import app.lumio.receive.ReceiveCoin
import app.lumio.receive.ReceiveFlow
import app.lumio.receive.ReceiveNetwork
import app.lumio.receive.ReceiveStep
import app.lumio.receive.monogramOf
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.compactAddressText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import app.lumio.ui.kit.spokenFullAddress
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.uppercaseKeepingMints
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirRadio
import app.lumio.ui.kit.ROW_DESCRIPTION
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.RowStack

/** The logo of a row of the Receive sheet, drawn in the row's 36 dp disc. */
private val LOGO_IN_DISC = 21.dp

/** The line under a row's name sits 4 dp lower than the line box puts it, as the frames set it. */
private val DESCRIPTION_LIFT = (-4).dp

/** The eyebrow of a step sits 5 dp higher than its line box puts it, as the frames set it. */
private val EYEBROW_LIFT = (-5).dp

/**
 * The body heights of the sheets, as the frames draw them: the frame's sheet is these plus the 14 dp handle above the body, from the sheet's top to
 * the page's bottom. The coin and network steps are 594 dp tall in their frames, the account step 442 dp, and the code sheet 664 dp.
 */
private val CHOICE_SHEET_HEIGHT = 580.dp
private val ACCOUNT_SHEET_HEIGHT = 428.dp
internal val RECEIVE_CODE_SHEET_HEIGHT = 650.dp

/** The height and corner of the search field, the proposal's capsule-like field. */
private val SEARCH_HEIGHT = 48.dp
private val SEARCH_CORNER = 24.dp

/** The inset of a step's back arrow, whose 48 dp target starts here. */
private val BACK_INSET = 6.dp

/** The box of a step's back arrow, as the icon button lays it out. */
private val BACK_BOX = 44.dp

/** The space above a step's label, as the eyebrow sets it. */
private val EYEBROW_TOP = 18.dp

/**
 * The split back arrow is raised this far above where the layout centres it on the label's first line: at 130% and 200% text, without the rise the arrow's
 * centre sits about 2 dp below the first line's centre (ReceiveStepHeaderTest measures it).
 */
private val ARROW_RISE = 2.dp

/** The no-break space that keeps "step 3 of 3" on one line. */
private const val NO_BREAK_SPACE = '\u00A0'

/** The initials of an account: the label face, bold, at 12.5 dp, as the frame sets them. Their size is not scaled by the system font scale (see [Monogram]). */
private val MONOGRAM = ClearAirType.label.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold)

/**
 * The Receive sheet: the one short task of receiving, asked one question at a time in the same sheet. [start] holds what the Receive already knows, so a
 * Receive opened from an account or an asset skips the questions it can answer. The steps are Choose Asset (only when no coin is known), Choose Network
 * and Choose Account (each only when more than one choice is left), and the Receive sheet itself. [opening] changes each time the sheet opens, so each
 * opening starts from [start] and no earlier answer. [optedIn] and [onOptIn] are for an Algorand asset: see [receiveCapsuleOf].
 */
@Composable
internal fun ReceiveFlowSheet(
    visible: Boolean,
    opening: Int,
    start: ReceiveAnswers,
    assets: List<ReceiveCoin>,
    optedIn: Boolean? = null,
    onOptIn: (ULong) -> Unit = {},
    onClose: () -> Unit,
) {
    val flow = remember(opening) { ReceiveFlow(assets, start) }
    // The eyebrows count the steps this Receive shows, decided as receiveStep decides them: the asset step when no coin is known and the picker lists more
    // than one coin, the network step when no network is known and the coin has more than one, and the account step when no account is known. The account
    // step is always the last one.
    val assetSteps = if (start.coin == null && assets.singleOrNull() == null) 1 else 0
    val accountSteps = if (start.account == null) 1 else 0
    ClearAirSheet(visible = visible, onClose = onClose) {
        when (val step = flow.step) {
            is ReceiveStep.ChooseAsset -> ReceiveAssetStep(
                assets = step.assets,
                onPick = { coin -> flow.choose(flow.answers.copy(coin = coin)) },
            )

            is ReceiveStep.ChooseNetwork -> ReceiveNetworkStep(
                coin = step.coin,
                context = "Receive ${step.coin.symbol}",
                position = "Step ${assetSteps + 1} of ${assetSteps + 1 + accountSteps}",
                onBack = if (flow.canGoBack) flow::back else null,
                onPick = { network -> flow.choose(flow.answers.copy(network = network)) },
            )

            is ReceiveStep.ChooseAccount -> {
                // The network step is shown only when no network is known and the coin has more than one.
                val networkSteps = if (start.network == null && step.coin.networks.singleOrNull() == null) 1 else 0
                val number = assetSteps + networkSteps + 1
                ReceiveAccountStep(
                    network = step.network,
                    context = "Receive ${step.coin.symbol} on ${step.network.label}",
                    position = "Step ${number} of ${number}",
                    onBack = if (flow.canGoBack) flow::back else null,
                    onPick = { account -> flow.choose(flow.answers.copy(account = account)) },
                )
            }

            is ReceiveStep.Receive -> ReceiveSheetStep(
                step = step,
                optedIn = optedIn,
                onOptIn = onOptIn,
                onBack = if (flow.canGoBack) flow::back else null,
            )
        }
    }
}

/**
 * The body of one step of the Receive sheet, [height] tall as its frame draws it: the step's [content] in rows that scroll, each at its designed height, and the
 * step's [bottom] action pinned to the foot. The content carries its own gutter, so a choice row sits full width as a kit row does, and every heading and note
 * pads itself to the same gutter.
 */
@Composable
internal fun ReceiveSheetFrame(
    height: Dp,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().height(height).windowInsetsPadding(WindowInsets.navigationBars)) {
        RowStack(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            content = content,
        )
        if (bottom != null) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.sm),
                content = bottom,
            )
        }
    }
}

/** The first step of a Receive from the global entry: the coin to receive. Each coin is one row, and the held ones come first. */
@Composable
private fun ReceiveAssetStep(assets: List<ReceiveCoin>, onPick: (ReceiveCoin) -> Unit) {
    val palette = LocalClearAirPalette.current
    var query by remember { mutableStateOf("") }
    val shown = assets.filter { it.matches(query) }
    ReceiveSheetFrame(height = CHOICE_SHEET_HEIGHT) {
        Text(
            text = "Receive What?",
            style = ClearAirType.titleL,
            color = palette.ink,
            modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, end = ClearAirSpacing.gutter),
        )
        Spacer(Modifier.height(13.dp))
        ReceiveSearchField(query = query, onQueryChange = { query = it })
        val held = shown.filter { it.held }
        if (held.isNotEmpty()) {
            ClearAirEyebrow(text = "Your Assets", modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter).offset(y = (-3).dp))
            held.forEachIndexed { index, coin -> CoinRow(coin = coin, divider = index > 0, onPick = onPick, modifier = Modifier.offset(y = (-4).dp)) }
        }
        val other = shown.filterNot { it.held }
        if (other.isNotEmpty()) {
            ClearAirEyebrow(text = "Other Assets", modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter).offset(y = (-2).dp))
            other.forEachIndexed { index, coin -> CoinRow(coin = coin, divider = index > 0, onPick = onPick, modifier = Modifier.offset(y = (-2).dp)) }
        }
    }
}

/** The search field of the asset step. It filters the coins by name and by symbol, and says what it searches when it is empty. */
@Composable
private fun ReceiveSearchField(query: String, onQueryChange: (String) -> Unit) {
    val palette = LocalClearAirPalette.current
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = ClearAirType.body.copy(color = palette.ink),
        cursorBrush = SolidColor(palette.ink),
        modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.md).semantics { contentDescription = "Search assets" },
        decorationBox = { field ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SEARCH_HEIGHT)
                    .clip(RoundedCornerShape(SEARCH_CORNER))
                    .background(palette.raised)
                    .padding(horizontal = ClearAirSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // As the approved frame sets them: a 20 dp glyph, and the text 10 dp after it, so the text starts at 62 dp.
                ClearAirIcon(glyph = ClearAirGlyph.SEARCH, color = palette.ink2, size = 20.dp)
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(text = "Search assets", style = ClearAirType.body, color = palette.ink2, maxLines = 1)
                    }
                    field()
                }
            }
        },
    )
}

/** The tag of a receive row's logo disc, for the layout tests. */
internal const val RECEIVE_LOGO_TAG = "receive-row-logo"

/** One coin of the asset step: its logo in a disc, its name, and its line of networks or accounts. */
@Composable
private fun CoinRow(coin: ReceiveCoin, divider: Boolean, onPick: (ReceiveCoin) -> Unit, modifier: Modifier = Modifier) {
    ClearAirRow(
        modifier = modifier,
        title = coin.name,
        description = coin.subtitle,
        leading = { LogoDisc(spec = coin.icon) },
        onClick = { onPick(coin) },
        divider = divider,
        descriptionLift = DESCRIPTION_LIFT,
        // As the approved frame sets them: the chevron on the logo's centre, and the rule 2 dp lower, one pixel thick.
        chevronDrop = 2.dp,
        dividerDrop = 2.dp,
        dividerFromEdge = true,
    )
}

/**
 * The network step: the networks [coin] is native on, each with its name and what it is under that, and the bridged-asset note under them. Each network
 * is a radio row, and a tap picks it and goes on to the next step.
 */
@Composable
private fun ReceiveNetworkStep(
    coin: ReceiveCoin,
    context: String,
    position: String,
    onBack: (() -> Unit)?,
    onPick: (ReceiveNetwork) -> Unit,
) {
    val palette = LocalClearAirPalette.current
    ReceiveSheetFrame(height = CHOICE_SHEET_HEIGHT) {
        StepHeader(context = context, position = position, onBack = onBack)
        Text(
            text = "On Which Network?",
            style = ClearAirType.titleL,
            color = palette.ink,
            modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = 3.dp, end = ClearAirSpacing.gutter, bottom = 4.dp),
        )
        coin.networks.forEachIndexed { index, network ->
            RadioRow(
                title = network.label,
                detail = networkDetail(network),
                leading = { LogoDisc(spec = network.icon) },
                divider = index > 0,
                onPick = { onPick(network) },
            )
        }
        coin.networkNote?.let { FootNote(text = it) }
    }
}

/** The account step: the accounts that can take the coin on [network], each with its name and index, its label, group and short address. */
@Composable
private fun ReceiveAccountStep(
    network: ReceiveNetwork,
    context: String,
    position: String,
    onBack: (() -> Unit)?,
    onPick: (ReceiveAccount) -> Unit,
) {
    val palette = LocalClearAirPalette.current
    ReceiveSheetFrame(height = ACCOUNT_SHEET_HEIGHT) {
        StepHeader(context = context, position = position, onBack = onBack)
        Text(
            text = "Into Which Account?",
            style = ClearAirType.titleL,
            color = palette.ink,
            modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = 3.dp, end = ClearAirSpacing.gutter, bottom = 4.dp),
        )
        network.accounts.forEachIndexed { index, account ->
            RadioRow(
                title = account.name,
                index = account.index?.let { "#$it" },
                detail = accountDetail(account),
                address = account.address,
                leading = { Monogram(initials = monogramOf(account.name)) },
                divider = index > 0,
                onPick = { onPick(account) },
            )
        }
        network.accountNote?.let { FootNote(text = it) }
    }
}

/**
 * One choice of the network and account steps, as the mock draws it: its logo or monogram in a disc, its name with a line under it, and a radio at its
 * end. A tap picks it, and the step goes on, so the radio is never filled here.
 */
@Composable
private fun RadioRow(
    title: String,
    detail: String?,
    leading: @Composable () -> Unit,
    divider: Boolean,
    onPick: () -> Unit,
    index: String? = null,
    address: String? = null,
) {
    ClearAirRow(
        title = title,
        index = index,
        description = detail,
        descriptionLine = address?.let { accountDetailLine(text = detail.orEmpty(), address = it) },
        leading = leading,
        trailing = { ClearAirRadio(selected = false, modifier = Modifier.offset(y = 2.dp)) },
        onClick = onPick,
        chevron = false,
        divider = divider,
        descriptionLift = DESCRIPTION_LIFT,
        dividerDrop = 2.dp,
        dividerFromEdge = true,
    )
}

/**
 * The eyebrow of a step, with a back arrow in front of it when the step has one to go back to. The label is one line while all of it fits beside the arrow.
 * Otherwise [position] moves to a line of its own, with no break inside it and without the dot, and [context] wraps only between words. The arrow is centred
 * on the label's first line, and TalkBack reads the same label in both forms.
 */
@Composable
private fun StepHeader(context: String, position: String, onBack: (() -> Unit)?) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // The style the label is drawn in, so the layout measured here is the one on screen.
    val textStyle = LocalTextStyle.current.merge(ClearAirType.eyebrow)
    val spoken = "$context, ${position.replaceFirstChar { it.lowercaseChar() }}"
    BoxWithConstraints(
        modifier = Modifier.padding(start = if (onBack != null) BACK_INSET else ClearAirSpacing.gutter, end = ClearAirSpacing.gutter).offset(y = EYEBROW_LIFT),
    ) {
        val whole = "$context · $position"
        val beside = (constraints.maxWidth - (if (onBack != null) with(density) { BACK_BOX.roundToPx() } else 0)).coerceAtLeast(0)
        val fit = measurer.measure(text = uppercaseKeepingMints(whole), style = textStyle, constraints = Constraints(maxWidth = beside))
        val oneLine = fit.lineCount == 1
        // At one line the label is centred in the row, and the arrow keeps its 100% drop of half a line. Split, the label starts at the top of the row,
        // and the arrow is centred on the label's first line.
        val label = if (oneLine) whole else context + "\n" + position.replace(' ', NO_BREAK_SPACE)
        val shown = if (oneLine) fit else measurer.measure(text = uppercaseKeepingMints(label), style = textStyle, constraints = Constraints(maxWidth = beside))
        val arrowDrop = if (oneLine) {
            with(density) { ClearAirType.eyebrow.lineHeight.toDp() / 2 }
        } else {
            with(density) { ((shown.getLineTop(0) + shown.getLineBottom(0)) / 2f).toDp() } + EYEBROW_TOP - BACK_BOX / 2 - ARROW_RISE
        }
        Row(verticalAlignment = if (oneLine) Alignment.CenterVertically else Alignment.Top) {
            if (onBack != null) {
                ClearAirIconButton(glyph = ClearAirGlyph.BACK, label = "Back", onClick = onBack, modifier = Modifier.offset(y = arrowDrop))
            }
            ClearAirEyebrow(
                text = label,
                top = 0.dp,
                modifier = Modifier.padding(top = EYEBROW_TOP).semantics(mergeDescendants = true) {
                    contentDescription = spoken
                },
            )
        }
    }
}

/** A line under the choices of a step, in the secondary ink, at the label size the frames set. */
@Composable
private fun FootNote(text: String) {
    val palette = LocalClearAirPalette.current
    Text(
        text = text,
        style = ClearAirType.label.copy(fontWeight = FontWeight.Normal),
        color = palette.ink2,
        modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = 12.dp, end = ClearAirSpacing.gutter),
    )
}

/** The logo of a coin or network in its disc, as a row of the Receive sheet leads with it. */
@Composable
private fun LogoDisc(spec: AssetIconSpec) {
    ClearAirDisc(modifier = Modifier.offset(y = 2.dp).testTag(RECEIVE_LOGO_TAG)) { AssetIcon(spec = spec, size = LOGO_IN_DISC) }
}

/**
 * The initials of an account, in its disc, where a logo would be. The letters are sized in the disc's own pixels, not the system font scale, so they stay
 * 12.5 dp at a large font scale (#1779, as the shared monogram does).
 */
@Composable
private fun Monogram(initials: String) {
    val palette = LocalClearAirPalette.current
    val density = LocalDensity.current
    ClearAirDisc(modifier = Modifier.offset(y = 2.dp)) {
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
            Text(text = initials, style = MONOGRAM, color = palette.ink)
        }
    }
}

/**
 * The line under a network's name: what the network is beyond its short name, such as "L2 on Ethereum" for Base. A network whose name is only its short
 * name has no line.
 */
private fun networkDetail(network: ReceiveNetwork): String? = network.name.removePrefix(network.label).trim().ifEmpty { null }

/**
 * The line under an account's name: its label and its group, as in "Trading · Group DeFi". An account with no label says "No label", and one with no group has no
 * group part. Its address follows on the same line, in [accountDetailLine]. An account whose name or label looks like part of an address says why it is
 * not shown, on a line above (#3386).
 */
internal fun accountDetail(account: ReceiveAccount): String =
    withAddressLikeReason(listOfNotNull(account.label ?: "No label", account.group?.let { "Group $it" }).joinToString(" · "), account.addressLikeName)

/**
 * The detail line of an account: its [text], then its address in the address face, on one line as the frame sets it, such as "Trading · Group DeFi · 0x1020…122b".
 * A screen reader says the whole address, every group of it, with [spokenFullAddress].
 */
private fun accountDetailLine(text: String, address: String): @Composable RowScope.() -> Unit = {
    val palette = LocalClearAirPalette.current
    val shown = buildAnnotatedString {
        append("$text · ")
        withStyle(SpanStyle(fontFamily = ClearAirType.address.fontFamily)) { append(compactAddressText(address)) }
    }
    val spoken = buildAnnotatedString {
        append("$text · ")
        append(spokenFullAddress(address))
    }
    Text(
        text = shown,
        style = ROW_DESCRIPTION,
        color = palette.ink2,
        modifier = Modifier.semantics { this[SemanticsProperties.Text] = listOf(spoken, shown) },
    )
}

private fun ReceiveCoin.matches(query: String): Boolean {
    val needle = query.trim()
    return needle.isEmpty() || name.contains(needle, ignoreCase = true) || symbol.contains(needle, ignoreCase = true)
}
