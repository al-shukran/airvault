package app.lumio.ui.market

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.airvault.chains.evm.signer.ContractCall
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lensly.core.registry.Amounts
import app.lumio.market.sign.approval.Approval
import app.lumio.market.sign.approval.ApprovalDraft
import app.lumio.market.sign.approval.ApprovalToken
import app.lumio.tokens.Token
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRadio
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.decorativeMark
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.saysWhole
import java.math.BigInteger
import java.time.ZoneId

private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private val ROW_HEIGHT = 42.dp
private const val LARGE_TEXT = 1.5f

private const val SIGNING_NOTE =
    "Signing sends no transaction. The signature can be used until the Use By time, and what it allows can last longer."
private const val CHECK_NOTE = "Check the spender and the amount on Lensly before you approve."

internal const val APPROVAL_AMOUNT_TAG = "approval-amount"
internal const val APPROVAL_AMOUNT_FIELD_TAG = "approval-amount-field"

/** What an approval sheet shows that the approval itself does not say. */
internal class ApprovalFacts(
    val host: String,
    val account: String,
    val accountAddress: String,
    val network: String,
    /** The Token row, or null for a token that could not be read, whose row is its contract address. */
    val token: String?,
    val tokenIcon: AssetIconSpec,
    /** The Use By row of a permit, or null for a transaction. */
    val useBy: String?,
)

internal fun approvalFactsOf(
    approval: Approval,
    host: String,
    account: String,
    accountAddress: String,
    network: String,
    bundled: List<Token>,
    tokenIcon: AssetIconSpec,
    zone: ZoneId,
) = ApprovalFacts(
    host = host,
    account = account,
    accountAddress = accountAddress,
    network = network,
    token = approval.tokenValue(bundled).takeIf { approval.token != ApprovalToken.BaseUnits },
    tokenIcon = tokenIcon,
    useBy = if (approval.permit) approval.useByText(zone) else null,
)

/**
 * The approval sheet of [draft], with its amount choice. [onShow] goes on to Lensly with the amount the sheet shows, and [onRefuse] ends the
 * request, as closing the sheet does. [mark] is the listed app's logo.
 */
@Composable
internal fun ApprovalSheet(draft: ApprovalDraft, facts: ApprovalFacts, onShow: () -> Unit, onRefuse: () -> Unit, mark: (@Composable () -> Unit)? = null) {
    val top = if (LocalDensity.current.fontScale >= LARGE_TEXT) SHEET_TOP_LARGE_TEXT else SHEET_TOP
    ClearAirSheet(visible = true, onClose = onRefuse, top = top) {
        var choosing by remember(draft) { mutableStateOf(false) }
        if (choosing) {
            AmountContent(
                approval = draft.approval,
                host = facts.host,
                chosen = draft.choice.amount,
                mark = mark,
                onDone = {
                    draft.choose(it)
                    choosing = false
                },
                onBack = { choosing = false },
            )
        } else {
            ApprovalContent(draft, facts, mark, onChange = { choosing = true }, onShow = onShow, onRefuse = onRefuse)
        }
    }
}

@Composable
private fun ApprovalContent(
    draft: ApprovalDraft,
    facts: ApprovalFacts,
    mark: (@Composable () -> Unit)?,
    onChange: () -> Unit,
    onShow: () -> Unit,
    onRefuse: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    val approval = draft.approval
    val amount = draft.choice.amount
    val warnings = listOfNotNull(approval.warning(amount), approval.askedWarning(facts.host, amount), approval.note) + draft.choice.otherWarnings
    Column {
        SheetBody {
            SheetHead(approval.title, "Requested by ${facts.host}", facts.host, mark)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)) {
                warnings.forEach { Warning(it) }
            }
            AddressBlock("Spender", approval.spender)
            FactRow("Amount", large) {
                val unlimited = ContractCall.isUnlimited(amount)
                Text(
                    text = approval.amountText(amount),
                    style = if (unlimited) ClearAirType.rowTitle else ClearAirType.rowValue,
                    color = if (unlimited) palette.rose else palette.ink,
                    modifier = Modifier.weight(1f, fill = false).testTag(APPROVAL_AMOUNT_TAG),
                )
                if (approval.editable) {
                    Box(
                        contentAlignment = Alignment.CenterEnd,
                        modifier = Modifier
                            .heightIn(min = ClearAirSpacing.touchTarget)
                            .widthIn(min = ClearAirSpacing.touchTarget)
                            .clickable(role = Role.Button, onClick = onChange)
                            .padding(start = 12.dp),
                    ) { Text(text = "Change", style = ClearAirType.rowTitle, color = palette.vaultBlue) }
                }
            }
            facts.useBy?.let { useBy -> FactRow("Use By", large) { Text(text = useBy, style = ClearAirType.rowValue, color = palette.ink) } }
            if (approval.permit) {
                Text(text = SIGNING_NOTE, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(vertical = 10.dp))
            }
            FactRow("Account", large) { Value(facts.account) }
            AddressBlock("Account Address", facts.accountAddress)
            FactRow("Network", large) { Value(facts.network) }
            if (facts.token != null) {
                FactRow("Token", large) {
                    AssetIcon(spec = facts.tokenIcon, size = 22.dp)
                    Spacer(Modifier.width(ClearAirSpacing.xs))
                    Value(facts.token)
                }
                AddressBlock("Token Contract", approval.tokenContract)
            } else {
                AddressBlock("Token", approval.tokenContract)
            }
            if (large) FooterNote()
            Spacer(Modifier.height(8.dp))
        }
        SheetFooter {
            if (!large) FooterNote()
            ClearAirPrimaryButton(text = "Show to Lensly", onClick = onShow)
            ClearAirTextAction(text = "Refuse", onClick = onRefuse)
        }
    }
}

/** How Much Can It Spend? "Done" is off until the choice is Unlimited or an amount above zero that the token's decimals allow. */
@Composable
private fun AmountContent(
    approval: Approval,
    host: String,
    chosen: BigInteger,
    mark: (@Composable () -> Unit)?,
    onDone: (BigInteger) -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    val symbol = (approval.token as? ApprovalToken.Named)?.symbol
    val decimals = (approval.token as? ApprovalToken.Named)?.decimals ?: 0
    var unlimited by remember { mutableStateOf(ContractCall.isUnlimited(chosen)) }
    var text by remember { mutableStateOf(if (ContractCall.isUnlimited(chosen)) "" else Amounts.format(chosen, decimals)) }
    val amount = if (unlimited) approval.unlimitedAmount else approval.amountOf(text)
    BackHandler(onBack = onBack)
    Column {
        SheetBody {
            val line = if (symbol == null) "Requested by $host" else "Requested by $host · $symbol"
            SheetHead("How Much Can It Spend?", line, host, mark)
            Choice(
                title = "Unlimited",
                line = "The contract can spend all your ${symbol ?: "balance of this token"}",
                selected = unlimited,
                warns = true,
                onClick = { unlimited = true },
            )
            Spacer(Modifier.padding(start = 40.dp).fillMaxWidth().height(1.dp).background(palette.hairline))
            Choice(
                title = "Set an Amount",
                line = "Approve only what you plan to use",
                selected = !unlimited,
                warns = false,
                onClick = { unlimited = false },
            )
            if (!unlimited) AmountField(text, symbol ?: "base units", decimals > 0) { text = it }
            Spacer(Modifier.height(8.dp))
        }
        SheetFooter {
            ClearAirPrimaryButton(text = "Done", onClick = { amount?.let(onDone) }, enabled = amount != null)
            ClearAirTextAction(text = "Go Back", onClick = onBack)
        }
    }
}

@Composable
private fun AmountField(value: String, unit: String, fraction: Boolean, onChange: (String) -> Unit) {
    val palette = LocalClearAirPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .padding(start = 32.dp, top = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.raised)
            .heightIn(min = ClearAirSpacing.touchTarget)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            textStyle = ClearAirType.rowValue.copy(color = palette.ink),
            cursorBrush = SolidColor(palette.ink),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (fraction) KeyboardType.Decimal else KeyboardType.Number),
            modifier = Modifier.weight(1f).testTag(APPROVAL_AMOUNT_FIELD_TAG).semantics { contentDescription = "Amount" },
        )
        Text(text = unit, style = ClearAirType.label, color = palette.ink2)
    }
}

@Composable
private fun Choice(title: String, line: String, selected: Boolean, warns: Boolean, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 62.dp)
            .padding(vertical = 10.dp),
    ) {
        ClearAirRadio(selected = selected)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(text = title, style = ClearAirType.rowTitle, color = if (warns) palette.rose else palette.ink)
            Text(text = line, style = ClearAirType.caption, color = palette.ink2)
        }
    }
}

@Composable
private fun SheetHead(title: String, line: String, host: String, mark: (@Composable () -> Unit)?) {
    val palette = LocalClearAirPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp)) {
        ClearAirDisc { if (mark != null) mark() else Text(text = host.take(1).uppercase(), style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.decorativeMark()) }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(text = title, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() })
            Text(text = line.breakableHost(), style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.saysWhole(line))
        }
    }
}

@Composable
private fun Warning(text: String) {
    val palette = LocalClearAirPalette.current
    Row(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(text = "!", style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.width(16.dp).decorativeMark(), textAlign = TextAlign.Center)
        Spacer(Modifier.width(ClearAirSpacing.xs))
        Text(text = text, style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.testTag(SIGN_WARNING_TAG))
    }
}

/** One named value with the hairline under it; at large text the value goes under the name when the two do not fit on one line. They are read together. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactRow(name: String, large: Boolean, value: @Composable RowScope.() -> Unit) {
    val palette = LocalClearAirPalette.current
    val label: @Composable () -> Unit = { Text(text = name, style = ClearAirType.small, color = palette.ink2) }
    val merged = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.heightIn(min = ROW_HEIGHT)
    if (large) {
        FlowRow(modifier = merged.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.align(Alignment.CenterVertically)) { label() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.weight(1f).align(Alignment.CenterVertically).width(IntrinsicSize.Max),
                content = value,
            )
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = merged) {
            label()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.weight(1f).padding(start = 12.dp),
                content = value,
            )
        }
    }
    Rule()
}

@Composable
private fun Value(text: String) = Text(text = text, style = ClearAirType.rowTitle, color = LocalClearAirPalette.current.ink)

@Composable
private fun AddressBlock(name: String, address: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(text = name, style = ClearAirType.small, color = LocalClearAirPalette.current.ink2)
        GroupedAddress(address, Modifier.padding(top = 4.dp))
    }
    Rule()
}

@Composable
private fun FooterNote() {
    Text(
        text = CHECK_NOTE,
        style = ClearAirType.caption,
        color = LocalClearAirPalette.current.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 9.dp),
    )
}

@Composable
private fun Rule() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalClearAirPalette.current.hairline))

/** The part of a sheet that scrolls, above its pinned buttons. */
@Composable
private fun ColumnScope.SheetBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter),
        content = content,
    )
}

@Composable
private fun SheetFooter(content: @Composable ColumnScope.() -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 12.dp),
        content = content,
    )
}
