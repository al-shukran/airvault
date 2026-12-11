package app.lensly.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lensly.shared.R

// The three faces the owner kept: Archivo at width 114 for headings, Archivo at width 92 for body text, and JetBrains Mono for numbers. The numbers
// use the same variable file as the Lumen theme, at weight 300 for the big figures.

/**
 * The font families of the scale. They live in an object of their own, so [ClearAirType] and [ClearAirTypography] never wait on each other when
 * the JVM initialises them: while [ClearAirType] reached back into the file's own statics, touching it first left [ClearAirTypography] built
 * from null styles (#1762). Nothing in [ClearAirType] may use a top-level member of this file, such as a private function.
 */
private object ClearAirFonts {
    @OptIn(ExperimentalTextApi::class)
    private fun archivo(width: Float) = FontFamily(
        Font(R.font.archivo_variable, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400), FontVariation.width(width))),
        Font(R.font.archivo_variable, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500), FontVariation.width(width))),
        Font(R.font.archivo_variable, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600), FontVariation.width(width))),
        Font(R.font.archivo_variable, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700), FontVariation.width(width))),
    )

    val HeadingFamily = archivo(width = 114f)
    val BodyFamily = archivo(width = 92f)

    // Every figure of JetBrains Mono has the same width, so an amount never moves the text around it.
    @OptIn(ExperimentalTextApi::class)
    val NumberFamily = FontFamily(
        Font(R.font.jetbrains_mono_variable, FontWeight.Light, variationSettings = FontVariation.Settings(FontVariation.weight(300))),
        Font(R.font.jetbrains_mono_variable, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
        Font(R.font.jetbrains_mono_variable, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    )

    // The one true Bold face of the mono type, for the Asset page's chosen range. It is a family of its own, so no other mono text changes its weight.
    @OptIn(ExperimentalTextApi::class)
    val NumberBoldFamily = FontFamily(
        Font(R.font.jetbrains_mono_variable, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    )
}

/** A size and a line height, in sp, and the letter spacing of the mock's CSS, in em. */
private class ClearAirStep(val size: Float, val line: Float, val tracking: Float = 0f)

/**
 * Every size of the Clear Air type scale, in sp, in one place. [ClearAirType] builds each style from one of these steps, so a revised scale is a
 * change to these lines and nothing else. The sizes are the approved mock's CSS, size, line height and letter spacing alike.
 */
private object ClearAirScale {
    /** The hero numeral of an overview, Home and Portfolio, and of the Asset page's price. */
    val hero = ClearAirStep(size = 50f, line = 56f, tracking = -0.06f)

    /** A page total, of a wallet or an account. It is left-aligned, under a small label. */
    val total = ClearAirStep(size = 28f, line = 34f, tracking = -0.04f)

    /** An amount in a flow, "Amount L". */
    val amountLarge = ClearAirStep(size = 38f, line = 44f, tracking = -0.05f)

    /** The question of a screen. */
    val titleXL = ClearAirStep(size = 26f, line = 30f, tracking = -0.025f)

    /** The title of a sheet or a pushed screen. */
    val titleL = ClearAirStep(size = 20f, line = 25f, tracking = -0.02f)

    /** The title of a top bar. */
    val topBar = ClearAirStep(size = 18f, line = 21f, tracking = -0.015f)

    /** A row's title, and the label of a small button. */
    val rowTitle = ClearAirStep(size = 15f, line = 20f)

    /** The label of the primary capsule. */
    val button = ClearAirStep(size = 15.5f, line = 20f)

    /** Running text. */
    val body = ClearAirStep(size = 15f, line = 22f)

    /** A row's value. */
    val rowValue = ClearAirStep(size = 14f, line = 20f, tracking = -0.02f)

    /** Secondary text of a screen. */
    val small = ClearAirStep(size = 13f, line = 18f)

    /** The line under a row's title. */
    val caption = ClearAirStep(size = 12.5f, line = 17f)

    /** An address, set in groups of four. */
    val address = ClearAirStep(size = 13.5f, line = 20f, tracking = -0.01f)

    /** A status in words, and the testnet band. */
    val label = ClearAirStep(size = 13f, line = 18f)

    /** The clock time of a timeline step. */
    val time = ClearAirStep(size = 12f, line = 17f)

    /** An eyebrow, which is the one ALL CAPS style. */
    val eyebrow = ClearAirStep(size = 11f, line = 14f, tracking = 0.09f)

    /** The size of a currency sign, as a share of the figures beside it. */
    const val CURRENCY_SIGN_SHARE = 0.46f
}

/** The Clear Air type scale: one style for each role of the proposal. The sizes come from [ClearAirScale]. */
object ClearAirType {
    private fun clearAirStyle(family: FontFamily, weight: FontWeight, step: ClearAirStep) = TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = step.size.sp,
        lineHeight = step.line.sp,
        letterSpacing = step.tracking.em,
    )

    /** The hero numeral of an overview: JetBrains Mono Light. */
    val hero = clearAirStyle(ClearAirFonts.NumberFamily, FontWeight.Light, ClearAirScale.hero)

    /** A page total, left-aligned: JetBrains Mono Light. */
    val total = clearAirStyle(ClearAirFonts.NumberFamily, FontWeight.Light, ClearAirScale.total)

    /** An amount in a flow: JetBrains Mono Light. */
    val amountLarge = clearAirStyle(ClearAirFonts.NumberFamily, FontWeight.Light, ClearAirScale.amountLarge)

    /** The question of a screen: Archivo 114 Bold. */
    val titleXL = clearAirStyle(ClearAirFonts.HeadingFamily, FontWeight.Bold, ClearAirScale.titleXL)

    /** The title of a sheet or a pushed screen: Archivo 114 Bold. */
    val titleL = clearAirStyle(ClearAirFonts.HeadingFamily, FontWeight.Bold, ClearAirScale.titleL)

    /** The title of a top bar: Archivo 114 Bold. */
    val topBar = clearAirStyle(ClearAirFonts.HeadingFamily, FontWeight.Bold, ClearAirScale.topBar)

    /** A row's title, and the label of a small button: Archivo 114 SemiBold. */
    val rowTitle = clearAirStyle(ClearAirFonts.HeadingFamily, FontWeight.SemiBold, ClearAirScale.rowTitle)

    /** The label of the primary capsule: Archivo 114 SemiBold. */
    val button = clearAirStyle(ClearAirFonts.HeadingFamily, FontWeight.SemiBold, ClearAirScale.button)

    /** Running text: Archivo 92 Regular. */
    val body = clearAirStyle(ClearAirFonts.BodyFamily, FontWeight.Normal, ClearAirScale.body)

    /** Secondary text of a screen: Archivo 92 Regular. */
    val small = clearAirStyle(ClearAirFonts.BodyFamily, FontWeight.Normal, ClearAirScale.small)

    /** The line under a row's title: Archivo 92 Regular. */
    val caption = clearAirStyle(ClearAirFonts.BodyFamily, FontWeight.Normal, ClearAirScale.caption)

    /** A row's value: JetBrains Mono Medium. */
    val rowValue = clearAirStyle(ClearAirFonts.NumberFamily, FontWeight.Medium, ClearAirScale.rowValue)

    /** An address, set in groups of four: JetBrains Mono Regular. */
    val address = clearAirStyle(ClearAirFonts.NumberFamily, FontWeight.Normal, ClearAirScale.address)

    /** The address style in JetBrains Mono Bold, which only the Asset page's chosen range uses. */
    val addressBold = clearAirStyle(ClearAirFonts.NumberBoldFamily, FontWeight.Bold, ClearAirScale.address)

    /** A status in words, and the testnet band: Archivo 92 SemiBold. */
    val label = clearAirStyle(ClearAirFonts.BodyFamily, FontWeight.SemiBold, ClearAirScale.label)

    /** The clock time of a timeline step: JetBrains Mono Medium. */
    val time = clearAirStyle(ClearAirFonts.NumberFamily, FontWeight.Medium, ClearAirScale.time)

    /** An eyebrow, which is the one ALL CAPS style: Archivo 92 SemiBold. */
    val eyebrow = clearAirStyle(ClearAirFonts.BodyFamily, FontWeight.SemiBold, ClearAirScale.eyebrow)

    /** The currency sign of an amount, raised like a superscript, so a mono sign never takes a whole column. */
    val currencySign = SpanStyle(
        fontFamily = ClearAirFonts.BodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = ClearAirScale.CURRENCY_SIGN_SHARE.em,
        baselineShift = BaselineShift.Superscript,
    )
}

/**
 * This style with the whole line box of the CSS of the approved frames. Compose's default trims the room a line height adds above the first line and
 * below the last, so the bounds of a text are shorter than its line and a neighbour aligned to the top of a row (an icon, a padding) lands off the text's
 * centre. With the whole line kept and the glyphs centred in it, a text's bounds are its line, so a box that pads or aligns to them centres the text.
 */
fun TextStyle.fullLine(): TextStyle = copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

/**
 * The Material typography of Clear Air. The roles the proposal does not list take the nearest listed style, so no text falls back to the system
 * face.
 */
val ClearAirTypography = Typography(
    displayLarge = ClearAirType.hero,
    displayMedium = ClearAirType.amountLarge,
    displaySmall = ClearAirType.total,
    headlineLarge = ClearAirType.titleXL,
    headlineMedium = ClearAirType.titleL,
    headlineSmall = ClearAirType.titleL,
    titleLarge = ClearAirType.titleL,
    titleMedium = ClearAirType.rowTitle,
    titleSmall = ClearAirType.rowTitle,
    bodyLarge = ClearAirType.body,
    bodyMedium = ClearAirType.body,
    bodySmall = ClearAirType.body,
    labelLarge = ClearAirType.rowTitle,
    labelMedium = ClearAirType.label,
    labelSmall = ClearAirType.eyebrow,
)
