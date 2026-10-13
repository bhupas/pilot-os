package dev.omalauncher.ui

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test
    fun splitsCodeListsAndHeadings() {
        val md = "# Done\n\nI ran:\n```sh\nls -la\n```\n- one\n2. two\n\n"
        assertEquals(
            listOf(
                MdBlock.Line("Done", heading = true),
                MdBlock.Gap,
                MdBlock.Line("I ran:"),
                MdBlock.Code("ls -la"),
                MdBlock.Line("one", marker = "•"),
                MdBlock.Line("two", marker = "2."),
            ),
            markdownBlocks(md),
        )
    }

    @Test
    fun unclosedFenceIsCodeToTheEnd() {
        assertEquals(listOf(MdBlock.Code("a\nb")), markdownBlocks("```\na\nb"))
    }

    @Test
    fun boldAndCodeAreStyledAndUnclosedMarkersStay() {
        val code = SpanStyle(fontWeight = FontWeight.Light)
        val s = inlineMarkdown("a **b** `c` 2 * 3 and snake_case", code)
        assertEquals("a b c 2 * 3 and snake_case", s.text)
        assertEquals(FontWeight.Bold, s.spanStyles.single { s.text.substring(it.start, it.end) == "b" }.item.fontWeight)
        assertEquals(code, s.spanStyles.single { s.text.substring(it.start, it.end) == "c" }.item)
    }

    @Test
    fun globStarsStayPlainButStarredWordsAreItalic() {
        val code = SpanStyle(fontWeight = FontWeight.Light)
        assertEquals(0, inlineMarkdown("edit *.kt and *.md files", code).spanStyles.size)
        val s = inlineMarkdown("a *word* here", code)
        assertEquals("a word here", s.text)
        assertEquals(androidx.compose.ui.text.font.FontStyle.Italic, s.spanStyles.single().item.fontStyle)
    }
}
