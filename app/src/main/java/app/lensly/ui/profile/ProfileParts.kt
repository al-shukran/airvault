package app.lensly.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.app.ProfileColour
import app.lensly.app.ProfileIcon
import app.lensly.app.VisualIdentity
import app.lensly.ui.components.LenslyTextField
import app.lensly.ui.components.ProfileIcons
import app.lensly.ui.components.profileIconSections
import app.lensly.ui.theme.LenslyProfileBlue
import app.lensly.ui.theme.LenslyProfileGreen
import app.lensly.ui.theme.LenslyProfileOrange
import app.lensly.ui.theme.LenslyProfilePink
import app.lensly.ui.theme.LenslyProfileRed
import app.lensly.ui.theme.LenslyProfileTeal
import app.lensly.ui.theme.LenslyProfileViolet
import app.lensly.ui.theme.LenslyProfileYellow
import app.lensly.ui.home.ClearText
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.lenslyClearPalette
import app.lensly.ui.wallet.WalletEyebrow

/**
 * The second half of the profile palette: eight colours between and beside the theme's eight, each light enough that a black
 * icon reads on it and each at least 25 apart from every other in R, G and B. They live here rather than in the theme because
 * only a profile uses them.
 */
private val ProfileLime = Color(0xFFB4E052)
private val ProfileMint = Color(0xFF5FE8B0)
private val ProfileCyan = Color(0xFF3FC9F5)
private val ProfileIndigo = Color(0xFF7A7BFF)
private val ProfileMagenta = Color(0xFFE879F9)
private val ProfileApricot = Color(0xFFFFB067)
private val ProfileRose = Color(0xFFFF9AC4)
private val ProfilePlum = Color(0xFFB06BFF)

/** The swatch of a palette colour. */
internal fun ProfileColour.swatch(): Color = when (this) {
    ProfileColour.RED -> LenslyProfileRed
    ProfileColour.ORANGE -> LenslyProfileOrange
    ProfileColour.YELLOW -> LenslyProfileYellow
    ProfileColour.GREEN -> LenslyProfileGreen
    ProfileColour.TEAL -> LenslyProfileTeal
    ProfileColour.BLUE -> LenslyProfileBlue
    ProfileColour.VIOLET -> LenslyProfileViolet
    ProfileColour.PINK -> LenslyProfilePink
    ProfileColour.LIME -> ProfileLime
    ProfileColour.MINT -> ProfileMint
    ProfileColour.CYAN -> ProfileCyan
    ProfileColour.INDIGO -> ProfileIndigo
    ProfileColour.MAGENTA -> ProfileMagenta
    ProfileColour.APRICOT -> ProfileApricot
    ProfileColour.ROSE -> ProfileRose
    ProfileColour.PLUM -> ProfilePlum
}

/**
 * The glyph of an icon: the twelve of the Material core set, in their outlined style so they match the drawn ones, and the
 * drawn ones for the rest.
 */
internal fun ProfileIcon.glyph(): ImageVector = when (this) {
    ProfileIcon.STAR -> ProfileIcons.Star
    ProfileIcon.HEART -> ProfileIcons.Heart
    ProfileIcon.HOME -> Icons.Outlined.Home
    ProfileIcon.PERSON -> Icons.Outlined.Person
    ProfileIcon.PIN -> Icons.Outlined.Place
    ProfileIcon.WRENCH -> Icons.Outlined.Build
    ProfileIcon.SEND -> Icons.AutoMirrored.Outlined.Send
    ProfileIcon.THUMB_UP -> Icons.Outlined.ThumbUp
    ProfileIcon.BELL -> Icons.Outlined.Notifications
    ProfileIcon.CART -> Icons.Outlined.ShoppingCart
    ProfileIcon.CALENDAR -> Icons.Outlined.DateRange
    ProfileIcon.PHONE -> Icons.Outlined.Phone
    ProfileIcon.COIN -> ProfileIcons.Coin
    ProfileIcon.COINS -> ProfileIcons.Coins
    ProfileIcon.VAULT -> ProfileIcons.Vault
    ProfileIcon.BANK -> ProfileIcons.Bank
    ProfileIcon.CARD -> ProfileIcons.Card
    ProfileIcon.BANKNOTE -> ProfileIcons.Banknote
    ProfileIcon.CHART_UP -> ProfileIcons.ChartUp
    ProfileIcon.PIE_CHART -> ProfileIcons.PieChart
    ProfileIcon.RECEIPT -> ProfileIcons.Receipt
    ProfileIcon.PURSE -> ProfileIcons.Purse
    ProfileIcon.SCALE -> ProfileIcons.Scale
    ProfileIcon.TAG -> ProfileIcons.Tag
    ProfileIcon.GEM -> ProfileIcons.Gem
    ProfileIcon.ROCKET -> ProfileIcons.Rocket
    ProfileIcon.SHIELD -> ProfileIcons.Shield
    ProfileIcon.LANTERN -> ProfileIcons.Lantern
    ProfileIcon.LINK -> ProfileIcons.Link
    ProfileIcon.NODE -> ProfileIcons.Node
    ProfileIcon.CUBE -> ProfileIcons.Cube
    ProfileIcon.SPARK -> ProfileIcons.Spark
    ProfileIcon.SWAP -> ProfileIcons.Swap
    ProfileIcon.CHIP -> ProfileIcons.Chip
    ProfileIcon.GLOBE -> ProfileIcons.Globe
    ProfileIcon.WAVES -> ProfileIcons.Waves
    ProfileIcon.LEAF -> ProfileIcons.Leaf
    ProfileIcon.TREE -> ProfileIcons.Tree
    ProfileIcon.FLOWER -> ProfileIcons.Flower
    ProfileIcon.SUN -> ProfileIcons.Sun
    ProfileIcon.MOON -> ProfileIcons.Moon
    ProfileIcon.FLAME -> ProfileIcons.Flame
    ProfileIcon.DROP -> ProfileIcons.Drop
    ProfileIcon.BOOK -> ProfileIcons.Book
    ProfileIcon.COFFEE -> ProfileIcons.Coffee
    ProfileIcon.BRIEFCASE -> ProfileIcons.Briefcase
    ProfileIcon.LAMP -> ProfileIcons.Lamp
    ProfileIcon.BED -> ProfileIcons.Bed
    ProfileIcon.DICE -> ProfileIcons.Dice
    ProfileIcon.MUSIC -> ProfileIcons.Music
    ProfileIcon.PLANE -> ProfileIcons.Plane
    ProfileIcon.CAR -> ProfileIcons.Car
    ProfileIcon.GIFT -> ProfileIcons.Gift
    ProfileIcon.CAMERA -> ProfileIcons.Camera
    ProfileIcon.TROPHY -> ProfileIcons.Trophy
    ProfileIcon.BICYCLE -> ProfileIcons.Bicycle
    ProfileIcon.TENT -> ProfileIcons.Tent
    ProfileIcon.BALL -> ProfileIcons.Ball
    ProfileIcon.HEADPHONES -> ProfileIcons.Headphones
    ProfileIcon.TICKET -> ProfileIcons.Ticket
}

/** The name a screen reader says for a colour, such as "Teal". */
internal val ProfileColour.spokenName: String
    get() = name.lowercase().replaceFirstChar { it.uppercase() }

/** The name a screen reader says for an icon, such as "Thumb up". */
internal val ProfileIcon.spokenName: String
    get() = name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

/** A coloured disc with its icon in black: the Visual Identity of one account or wallet. It is decorative, so the name beside it is read. */
@Composable
internal fun ProfileAvatar(identity: VisualIdentity, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(identity.colour.swatch()),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = identity.icon.glyph(),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.background,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

/** The colours that fit on one line of the picker: eight, so sixteen wrap into two lines at the narrowest phone width. */
private const val COLOURS_PER_LINE = 8

/** The icons that fit on one line of the picker: six 44 dp tiles. */
private const val ICONS_PER_LINE = 6

/** The Android minimum touch target. A picker control is pressed at this size whatever its drawn size. */
private val TOUCH_TARGET = 48.dp

/** Whole pixels from the edge of the [TOUCH_TARGET] to a control drawn [visual] square, on each side. */
private fun Density.touchInset(visual: Dp): Int = (TOUCH_TARGET.roundToPx() - visual.roundToPx()) / 2

/**
 * Lays a control out at [visual] square, so its row keeps the drawn pitch, but gives its press the [TOUCH_TARGET] centred on it.
 * The press overlaps the space around the control by a few dp, which a row gap absorbs. The control moves to the centre of the
 * press with [centredInTouchTarget], so the two offsets cancel to the pixel.
 */
private fun Modifier.touchTarget(visual: Dp): Modifier = layout { measurable, _ ->
    val target = TOUCH_TARGET.roundToPx()
    val inset = touchInset(visual)
    val placeable = measurable.measure(Constraints.fixed(target, target))
    val size = visual.roundToPx()
    layout(size, size) { placeable.place(-inset, -inset) }
}

/** Moves a control drawn [visual] square to the centre of its [touchTarget] press, where the press's own layout centres it. */
private fun Modifier.centredInTouchTarget(visual: Dp): Modifier = offset {
    val inset = touchInset(visual)
    IntOffset(inset, inset)
}

/**
 * Lays a control out [visual] high, so a wrapped line of them keeps the drawn gap, and gives its press the [TOUCH_TARGET] height, centred
 * on it.
 */
private fun Modifier.tallTouchTarget(visual: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = TOUCH_TARGET.roundToPx()))
    val height = visual.roundToPx()
    layout(placeable.width, height) { placeable.place(0, (height - placeable.height) / 2) }
}

/**
 * The sixteen colours in two rows of eight, each in its own column, the chosen one ringed in ink with a gap of the page colour inside the
 * ring. [selected] is null while no colour is chosen, as in a batch that keeps each account's colour. A tap calls [onPick].
 */
@Composable
internal fun ProfileColourRow(selected: ProfileColour?, onPick: (ProfileColour) -> Unit, modifier: Modifier = Modifier) {
    val ring = MaterialTheme.colorScheme.onSurface
    val page = MaterialTheme.colorScheme.background
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
    ) {
        ProfileColour.entries.chunked(COLOURS_PER_LINE).forEach { line ->
            Row(modifier = Modifier.fillMaxWidth()) {
                line.forEach { colour ->
                    val isSelected = colour == selected
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .touchTarget(visual = 36.dp)
                                .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onPick(colour) })
                                .semantics { contentDescription = colour.spokenName },
                        ) {
                            Box(
                                modifier = Modifier
                                    .centredInTouchTarget(36.dp)
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(colour.swatch())
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(3.dp, ring, CircleShape).padding(3.dp).border(2.dp, page, CircleShape)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The corner of an icon tile. */
private val IconTileShape = RoundedCornerShape(12.dp)

/**
 * Every icon, in six labelled sections of a grid of six columns, each tile on the raised fill and the chosen one edged in ink. The sections
 * keep the set readable once it is long, and the page scrolls, so all of them are reachable. [selected] is null while none is chosen. A
 * tap calls [onPick].
 */
@Composable
internal fun ProfileIconRow(selected: ProfileIcon?, onPick: (ProfileIcon) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        profileIconSections.forEach { section ->
            WalletEyebrow(section.label, modifier = Modifier.padding(top = LenslySpacing.sm))
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = LenslySpacing.xs),
                verticalArrangement = Arrangement.spacedBy(LenslySpacing.xs),
            ) {
                section.icons.chunked(ICONS_PER_LINE).forEach { line ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        line.forEach { icon ->
                            val isSelected = icon == selected
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Box(
                                    modifier = Modifier
                                        .touchTarget(visual = 44.dp)
                                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onPick(icon) })
                                        .semantics { contentDescription = icon.spokenName },
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .centredInTouchTarget(44.dp)
                                            .size(44.dp)
                                            .clip(IconTileShape)
                                            .background(colors.surfaceContainerHigh)
                                            .then(if (isSelected) Modifier.border(2.dp, colors.onSurface, IconTileShape) else Modifier),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = icon.glyph(),
                                            contentDescription = null,
                                            tint = colors.onSurface,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                        }
                        // A last line of fewer icons keeps the columns of the lines above.
                        repeat(ICONS_PER_LINE - line.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/**
 * One text field of a profile editor, as the kit's text field: its name above in the eyebrow style, the count of its characters at the end of
 * that line while it takes the keys, and its value in a 52 dp box. The box is edged in ink while it takes the keys, and empty text shows
 * [placeholder] in the secondary colour, unless the field takes the keys. A tap on the box calls [onFocus], which makes it the field the
 * keyboard types into. A field that takes the keys scrolls into view, so the keyboard does not cover it. The field has 12 dp above it.
 */
@Composable
internal fun ProfileFieldRow(
    label: String,
    value: String,
    placeholder: String,
    focused: Boolean,
    maxLength: Int,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) scrollIntoView.bringIntoView() }
    LenslyTextField(
        value = value,
        modifier = modifier.padding(top = LenslySpacing.sm).bringIntoViewRequester(scrollIntoView),
        label = label,
        placeholder = if (focused) "" else placeholder,
        focused = focused,
        counter = if (focused) "${value.length}/$maxLength" else "",
        onClick = onFocus,
    )
}

/** A chip of a profile editor: a group to pick or to take away. A 40 dp capsule with a hairline edge, pressed in a 48 dp target. */
@Composable
internal fun ProfileChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    Box(
        modifier = modifier
            .tallTouchTarget(visual = 40.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .clip(LenslyPillShape)
                .border(1.dp, palette.hairline, LenslyPillShape)
                .padding(horizontal = 14.dp, vertical = LenslySpacing.xxs),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = text, style = ClearText.label, color = palette.ink)
        }
    }
}
