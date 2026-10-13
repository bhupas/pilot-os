package dev.omalauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/** A piece of an agent's reply, as [markdownBlocks] splits it. */
internal sealed interface MdBlock {
    /** A line of prose; [marker] is a list item's bullet or number. */
    data class Line(
        val text: String,
        val heading: Boolean = false,
        val marker: String? = null,
    ) : MdBlock

    /** A fenced code block, shown as it is. */
    data class Code(
        val code: String,
    ) : MdBlock

    /** A blank line between paragraphs. */
    data object Gap : MdBlock
}

private val LIST_ITEM = Regex("""^([-*+]|\d+[.)])\s+(.*)""")

/**
 * The markdown agents write, in blocks: fenced code, headings, list items and lines of prose. Enough to read a reply,
 * not all of CommonMark. shortcut: no tables, quotes, links or nesting; add them if replies show them raw often.
 */
internal fun markdownBlocks(md: String): List<MdBlock> {
    val out = ArrayList<MdBlock>()
    val lines = md.lines()
    var i = 0
    while (i < lines.size) {
        val t = lines[i].trim()
        when {
            // Unclosed while it streams in: the rest is code until the fence arrives.
            t.startsWith("```") -> {
                val code = ArrayList<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) code += lines[i++]
                out += MdBlock.Code(code.joinToString("\n").trimEnd())
            }
            t.isEmpty() -> if (out.isNotEmpty() && out.last() != MdBlock.Gap) out += MdBlock.Gap
            t.startsWith("#") && t.trimStart('#').startsWith(" ") -> out += MdBlock.Line(t.trimStart('#').trim(), heading = true)
            else -> {
                val item = LIST_ITEM.find(t)
                out +=
                    if (item != null) {
                        val m = item.groupValues[1]
                        MdBlock.Line(item.groupValues[2], marker = if (m[0].isDigit()) m else "•")
                    } else {
                        MdBlock.Line(t)
                    }
            }
        }
        i++
    }
    return if (out.lastOrNull() == MdBlock.Gap) out.dropLast(1) else out
}

/** **bold**, *italic* and `code` in a line; a marker without its closing one stays as typed. */
internal fun inlineMarkdown(
    s: String,
    code: SpanStyle,
): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        while (i < s.length) {
            if (s.startsWith("**", i)) {
                val end = s.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(inlineMarkdown(s.substring(i + 2, end), code)) }
                    i = end + 2
                    continue
                }
            } else if (s[i] == '`') {
                val end = s.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(code) { append(s.substring(i + 1, end)) }
                    i = end + 1
                    continue
                }
            } else if (s[i] == '*' && i + 1 < s.length && s[i + 1] != ' ' && (i == 0 || !s[i - 1].isLetterOrDigit())) {
                // *word*, not the stars in "*.kt and *.md".
                val end = s.indexOf('*', i + 1)
                if (end > i + 1 && s[end - 1] != ' ' && (end + 1 == s.length || !s[end + 1].isLetterOrDigit()) && s[i + 1] != '.') {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.substring(i + 1, end)) }
                    i = end + 1
                    continue
                }
            }
            append(s[i])
            i++
        }
    }

/** An agent's reply, its markdown shown as formatting. */
@Composable
internal fun Markdown(
    text: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(text) { markdownBlocks(text) }
    val code = SpanStyle(fontFamily = AdwaitaMono, background = Palette.surface)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (b in blocks) {
            when (b) {
                MdBlock.Gap -> Spacer(Modifier.height(4.dp))
                is MdBlock.Code ->
                    BasicText(
                        b.code,
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Palette.surface)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        style = Mono.copy(fontFamily = AdwaitaMono, fontSize = TextSize.Small),
                    )
                is MdBlock.Line -> {
                    val style = if (b.heading) Mono.copy(fontSize = TextSize.Large, fontWeight = FontWeight.Bold) else Mono.copy(fontSize = TextSize.Item)
                    if (b.marker == null) {
                        BasicText(inlineMarkdown(b.text, code), style = style)
                    } else {
                        Row {
                            BasicText(b.marker + " ", style = style.copy(color = Palette.muted))
                            BasicText(inlineMarkdown(b.text, code), style = style)
                        }
                    }
                }
            }
        }
    }
}
