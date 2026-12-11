package app.lensly.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle

/**
 * The Clear Air palette of the Lensly vault while [LenslyClearTheme] is in composition, and null under [LumenTheme] and [CoverTheme]. The shared
 * components that take the approved 2026-12-11 Lensly look read it, and keep their earlier look where it is null.
 */
val LocalLenslyClearPalette = staticCompositionLocalOf<ClearAirPalette?> { null }

/**
 * This style with its full line box, as the approved frames lay text out: Compose trims the first and last line of a text to the font's own
 * height, so a block of text is a few dp shorter than a frame's unless its style asks for the whole line.
 */
fun TextStyle.fullLine(): TextStyle =
    copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

/** The Clear Air palette of [LenslyClearTheme]. Only a component that is never drawn outside that theme reads it. */
@Composable
fun lenslyClearPalette(): ClearAirPalette = LocalLenslyClearPalette.current ?: error("No LenslyClearTheme is in composition")

/**
 * The Material type roles of the Lensly vault, from the type roles of the 2026-12-11 Lensly foundation: titleXL, titleL, topBar, rowTitle,
 * button, body, small, caption, label and eyebrow. The roles the foundation does not list take the nearest listed style.
 */
val LenslyClearTypography = Typography(
    displayLarge = ClearAirType.titleXL,
    displayMedium = ClearAirType.titleXL,
    displaySmall = ClearAirType.titleXL,
    headlineLarge = ClearAirType.titleXL,
    headlineMedium = ClearAirType.titleL,
    headlineSmall = ClearAirType.titleL,
    titleLarge = ClearAirType.topBar,
    titleMedium = ClearAirType.rowTitle,
    titleSmall = ClearAirType.rowTitle,
    bodyLarge = ClearAirType.body,
    bodyMedium = ClearAirType.small,
    bodySmall = ClearAirType.caption,
    labelLarge = ClearAirType.button,
    labelMedium = ClearAirType.label,
    labelSmall = ClearAirType.eyebrow,
)

/** The Lumen roles in Clear Air colours, so a shared component that reads [LocalLumenPalette] takes the Lensly look. Clear Air has no glow. */
internal fun ClearAirPalette.lumenRoles() = LumenPalette(
    accentInk = ink,
    ring = ink,
    testnet = sparkText,
    positive = gain,
    warning = sparkText,
    info = vaultBlue,
    chipEdge = ink3,
    glowCore = Color.Transparent,
    glowEdge = Color.Transparent,
)

private val LenslyPaperLumen = ClearAirPaperPalette.lumenRoles()
private val LenslyInkLumen = ClearAirInkPalette.lumenRoles()

/**
 * The look of the Lensly vault approved on 2026-12-11: Clear Air Paper in the light theme and Ink in the dark one, as the system chooses, or Ink
 * whatever the system setting when [forceDark] is true, as the password gate is. Labels are sentence case, addresses are set in JetBrains Mono,
 * and the status and navigation bar icons follow the page colour. [LumenTheme] and Lumio's [ClearAirTheme] are unchanged.
 */
@Composable
fun LenslyClearTheme(forceDark: Boolean = false, content: @Composable () -> Unit) {
    val dark = forceDark || isSystemInDarkTheme()
    SystemBarIcons(lightBackground = !dark)
    CompositionLocalProvider(
        LocalLenslyClearPalette provides if (dark) ClearAirInkPalette else ClearAirPaperPalette,
        LocalLumenPalette provides if (dark) LenslyInkLumen else LenslyPaperLumen,
        LocalReducedMotion provides rememberReducedMotion(),
        LocalUppercaseLabels provides false,
        LocalMonoFamily provides LumenMonoFamily,
    ) {
        MaterialTheme(
            colorScheme = if (dark) ClearAirInkScheme else ClearAirPaperScheme,
            typography = LenslyClearTypography,
            shapes = ClearAirShapes,
            content = content,
        )
    }
}
