package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.lenslyClearPalette

// The shared kit of the Lensly look approved on 2026-12-11 (design/approved/2026-12-11-lensly/foundation/delta-2026-12-11.md): sheet, dialog,
// filter chips, text field, checkbox, scan frame and QR card. The primary, tonal and destructive capsules are PillButton and DestructiveButton,
// the notes are InlineBanner, the password variant is PasswordField, the hold fill is HoldToSignButton and the wallet avatar is ProfileAvatar.
// Each component here is drawn only under LenslyClearTheme.

/** The veil under a sheet or a dialog: black at 45%. */
val LenslyScrim: Color = Color.Black.copy(alpha = 0.45f)

private val SheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
private val DialogShape = RoundedCornerShape(24.dp)
private val FieldShape = RoundedCornerShape(16.dp)
private val ViewportShape = RoundedCornerShape(24.dp)
private val CheckboxShape = RoundedCornerShape(5.dp)

/** The kit's outline icons: a 24 dp view box, a 1.6 stroke and round caps, so they tint like any icon. */
object KitIcons {
    private fun outline(name: String, path: String, stroke: Float = 1.6f, mirror: Boolean = false): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirror)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    val Info: ImageVector by lazy { outline("KitInfo", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5M12 8v.1") }
    val Warning: ImageVector by lazy { outline("KitWarning", "M12 4l9 16H3zM12 10v4M12 17.2v.1") }
    val Cross: ImageVector by lazy { outline("KitCross", "M7 7l10 10M17 7L7 17") }
    val Check: ImageVector by lazy { outline("KitCheck", "M5 12.5l4.5 4.5L19 7.5", stroke = 2.4f) }
    val Arrow: ImageVector by lazy { outline("KitArrow", "M5 12h14M13 6l6 6-6 6", mirror = true) }
}

/**
 * The panel of a bottom sheet: the sheet colour with 24 dp top corners, a 32 by 4 dp handle, and [content], which scrolls when it is taller than
 * the screen. [LenslySheet] shows it in a sheet window; a screenshot test draws it in place.
 */
@Composable
fun LenslySheetPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val palette = lenslyClearPalette()
    Column(modifier = modifier.fillMaxWidth().clip(SheetShape).background(palette.sheet)) {
        Box(modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(palette.ink3))
        }
        Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
    }
}

/** A bottom sheet over [LenslyScrim] with [LenslySheetPanel] as its face. A swipe down, a tap on the scrim or Back calls [onDismiss]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LenslySheet(onDismiss: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        // Like the options sheets before it, the sheet opens at its full height, so a tall one is not half hidden on a small screen.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = SheetShape,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        scrimColor = LenslyScrim,
        dragHandle = null,
    ) {
        LenslySheetPanel(content = content)
    }
}

/** How a dialog's confirm action is drawn: a text action, a text action in the refusal colour, or the red destructive button. */
enum class DialogConfirm { Text, RoseText, RedButton }

/**
 * The face of a dialog: the sheet colour with 24 dp corners, [title] and [body], then [content] if any (option rows, for example), which scroll
 * together, and the actions, which wrap onto a second line when they do not fit beside each other. An empty [body] leaves the body out, and an empty
 * [confirmLabel] leaves the confirm action out (a dialog of options that apply when chosen). [LenslyDialog] shows it in a dialog window.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LenslyDialogPanel(
    title: String,
    body: String,
    dismissLabel: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    confirm: DialogConfirm = DialogConfirm.Text,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val palette = lenslyClearPalette()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(DialogShape)
            .background(palette.sheet)
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp),
    ) {
        Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(text = title, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() })
            if (body.isNotEmpty()) Text(text = body, style = ClearAirType.body, color = palette.ink2, modifier = Modifier.padding(top = 12.dp))
            content?.invoke(this)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DialogAction(dismissLabel, palette.ink, onDismiss, Modifier.align(Alignment.CenterVertically))
            if (confirmLabel.isNotEmpty()) when (confirm) {
                DialogConfirm.Text -> DialogAction(confirmLabel, palette.ink, onConfirm, Modifier.align(Alignment.CenterVertically))
                DialogConfirm.RoseText -> DialogAction(confirmLabel, palette.rose, onConfirm, Modifier.align(Alignment.CenterVertically))
                DialogConfirm.RedButton -> DestructiveButton(text = confirmLabel, onClick = onConfirm)
            }
        }
    }
}

@Composable
private fun DialogAction(label: String, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .heightIn(min = ClearAirSpacing.touchTarget)
            .clip(ClearAirCapsule)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = ClearAirType.rowTitle, color = color)
    }
}

/**
 * A dialog of the kit: [LenslyDialogPanel], 24 dp from the screen's sides, over the window's black 45% dim. A tap outside or Back calls
 * [onDismiss].
 */
@Composable
fun LenslyDialog(
    title: String,
    body: String,
    dismissLabel: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirm: DialogConfirm = DialogConfirm.Text,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(LenslyScrim.alpha) }
        LenslyDialogPanel(
            title = title,
            body = body,
            dismissLabel = dismissLabel,
            confirmLabel = confirmLabel,
            onDismiss = onDismiss,
            onConfirm = onConfirm,
            confirm = confirm,
            content = content,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 24.dp),
        )
    }
}

/**
 * Filter chips in one row that scrolls sideways, 20 dp in from the page edges: each a 36 dp capsule in a 48 dp touch target, the chosen one
 * filled with the primary colour. A tap calls [onSelect] with the chip's index.
 */
@Composable
fun FilterChips(items: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    FilterChips(count = items.size, selected = selected, onSelect = onSelect, modifier = modifier) { index, chosen ->
        Text(text = items[index], style = ClearAirType.label, color = if (chosen) colors.onPrimary else colors.onSurface, maxLines = 1)
    }
}

/**
 * [FilterChips] whose chips hold [chip] (a logo, for example) in place of a text. [chip] gets the index of the chip and whether it is the chosen
 * one. A chip with no text names itself for a screen reader with a content description of its own.
 */
@Composable
fun FilterChips(count: Int, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, chip: @Composable (index: Int, chosen: Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = ClearAirSpacing.gutter)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
    ) {
        repeat(count) { index ->
            val chosen = index == selected
            Box(
                modifier = Modifier
                    .heightIn(min = ClearAirSpacing.touchTarget)
                    .selectable(selected = chosen, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(ClearAirCapsule)
                        .background(if (chosen) colors.primary else Color.Transparent)
                        .border(1.dp, if (chosen) colors.primary else colors.outlineVariant, ClearAirCapsule)
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    chip(index, chosen)
                }
            }
        }
    }
}

/**
 * An outlined text field of the kit, which shows text the secure keyboard types: 52 dp high with 16 dp corners, a hairline edge, a 2 dp ink edge
 * while [focused] (with an amber cursor), and a 2 dp refusal-colour edge with [error] under it. [label] sits above as an eyebrow, with
 * [counter] at its end; [placeholder] shows while [value] is empty; [suffix] ends the line; [helper] sits under it; [mono] sets [value] as an
 * address. A disabled field is drawn at 40%. With [onClick] set, a tap calls it, which is how a screen brings its keyboard back.
 */
@Composable
fun LenslyTextField(
    value: String,
    modifier: Modifier = Modifier,
    label: String = "",
    placeholder: String = "",
    focused: Boolean = false,
    counter: String = "",
    mono: Boolean = false,
    error: String = "",
    suffix: String = "",
    enabled: Boolean = true,
    helper: String = "",
    onClick: (() -> Unit)? = null,
) {
    val palette = lenslyClearPalette()
    val edge = when {
        error.isNotEmpty() -> palette.rose
        focused -> palette.ink
        else -> palette.ink3
    }
    val shown = buildAnnotatedString {
        val cursor = { if (focused) withStyle(SpanStyle(color = palette.sparkText)) { append("_") } }
        if (value.isNotEmpty()) {
            append(value)
            cursor()
        } else {
            cursor()
            append(placeholder)
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        if (label.isNotEmpty() || counter.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Text(text = label.uppercase(), style = ClearAirType.eyebrow, color = palette.ink2, modifier = Modifier.weight(1f, fill = false))
                if (counter.isNotEmpty()) Text(text = counter, style = ClearAirType.caption, color = palette.ink2)
            }
            Spacer(Modifier.height(6.dp))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .alpha(if (enabled) 1f else DISABLED_FIELD_ALPHA)
                .clip(FieldShape)
                .border(if (focused || error.isNotEmpty()) 2.dp else 1.dp, edge, FieldShape)
                .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
                // One field for a screen reader: the label is its name and the value its state. The cursor is not spoken.
                .clearAndSetSemantics {
                    if (label.isNotEmpty()) contentDescription = label
                    // An empty field speaks its placeholder: the placeholder is the only text that says what an empty field means (#4238).
                    val spoken = if (value.isNotEmpty()) "$value $suffix".trim() else placeholder
                    if (spoken.isNotEmpty()) stateDescription = spoken
                }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
        ) {
            Text(
                text = shown,
                style = if (mono) ClearAirType.address.copy(letterSpacing = 0.sp) else ClearAirType.rowTitle,
                color = if (value.isNotEmpty()) palette.ink else palette.ink2,
                modifier = Modifier.weight(1f),
            )
            if (suffix.isNotEmpty()) Text(text = suffix, style = ClearAirType.small, color = palette.ink2)
        }
        if (error.isNotEmpty()) {
            Text(
                text = error,
                style = ClearAirType.caption,
                color = palette.rose,
                modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (helper.isNotEmpty()) Text(text = helper, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 4.dp))
    }
}

private const val DISABLED_FIELD_ALPHA = 0.4f

/** A checkbox row of the kit: a 20 dp box with 5 dp corners, filled with the primary colour and a tick when [checked], in a 48 dp row. */
@Composable
fun LenslyCheckbox(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val palette = lenslyClearPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ClearAirSpacing.touchTarget)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CheckboxShape)
                .then(if (checked) Modifier.background(palette.primary) else Modifier.border(2.dp, palette.ink2, CheckboxShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(imageVector = KitIcons.Check, contentDescription = null, tint = palette.onPrimary, modifier = Modifier.size(16.dp))
        }
        Text(text = label, style = ClearAirType.small, color = palette.ink, modifier = Modifier.weight(1f))
    }
}

/**
 * The camera viewport of the kit: black with 24 dp corners, at least 200 dp high, around [content] (the camera preview). [failure], when set,
 * sits at the bottom on a sheet-coloured capsule and is announced. The viewport has no text of its own.
 */
@Composable
fun ScanFrame(modifier: Modifier = Modifier, failure: String? = null, content: @Composable BoxScope.() -> Unit = {}) {
    val palette = lenslyClearPalette()
    Box(modifier = modifier.heightIn(min = 200.dp).clip(ViewportShape).background(Color.Black)) {
        content()
        if (failure != null) {
            Text(
                text = failure,
                style = ClearAirType.small,
                color = palette.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(ClearAirSpacing.md)
                    .clip(ClearAirCapsule)
                    .background(palette.sheet)
                    .padding(horizontal = ClearAirSpacing.md, vertical = ClearAirSpacing.sm)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** The white card a QR code sits on in both themes: 16 dp corners and 16 dp of white around [content], so the code keeps its quiet zone. */
@Composable
fun QrCard(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier = modifier.clip(FieldShape).background(Color.White).padding(ClearAirSpacing.md), content = content)
}
