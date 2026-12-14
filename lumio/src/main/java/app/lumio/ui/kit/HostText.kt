package app.lumio.ui.kit

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/** The zero-width space: a place where a line may break, which draws nothing. */
private const val BREAK = "\u200B"

/** The place after a dot or a hyphen inside a web host. */
private val HOST_BREAK = Regex("(?<=[.-])(?=[\\p{L}\\p{N}_-])")

/**
 * [this] with a break opportunity after each dot and hyphen, which Android does not break a host at. A long web host then breaks there, and inside a
 * label only when the label alone is wider than the line.
 */
internal fun String.breakableHost(): String = replace(HOST_BREAK, BREAK)

/** Makes [text] what is read and found, in place of the drawn text with its break opportunities. */
internal fun Modifier.saysWhole(text: String): Modifier = semantics { this[SemanticsProperties.Text] = listOf(AnnotatedString(text)) }

/** A text field's [breakableHost]. The field's text, its cursor and what it copies are the typed ones. */
internal val BreakableHost = VisualTransformation { text ->
    val breaks = HOST_BREAK.findAll(text.text).map { it.range.first }.toList()
    TransformedText(
        AnnotatedString(text.text.breakableHost()),
        object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + breaks.count { it < offset }

            override fun transformedToOriginal(offset: Int) = offset - breaks.withIndex().count { (index, at) -> at + index < offset }
        },
    )
}
