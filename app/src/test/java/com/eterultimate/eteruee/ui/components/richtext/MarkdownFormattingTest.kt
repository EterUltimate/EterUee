package com.eterultimate.eteruee.ui.components.richtext

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextDecoration
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.bettertext.markdown.parseMarkdown
import me.rerere.bettertext.markdown.plainText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownFormattingTest {
    @Test
    fun shortAndLongCssHexPutAlphaLast() {
        assertEquals(0xffff8800.toInt(), parseColorCode("#F80")?.toArgb())
        assertEquals(0x44ff8800, parseColorCode("#F804")?.toArgb())
        assertEquals(0x80aa33cc.toInt(), parseColorCode(" #AA33cc80 ")?.toArgb())
    }

    @Test
    fun functionalColorsValidateChannelsAndAlpha() {
        assertEquals(0xff0000ff.toInt(), parseColorCode("rgb(0,0,255)")?.toArgb())
        assertEquals(0x80ff0000.toInt(), parseColorCode("rgba(255, 0, 0, .5)")?.toArgb())
        listOf("rgba(10,20,30,1.1)", "rgb(256,0,0)", "#01234", "#GGG", "abc#ffeedd").forEach {
            assertNull(it, parseColorCode(it))
        }
    }

    @Test
    fun plainTextDoesNotDecorateIssueNumbersFragmentsOrEntities() {
        val matches = TEXT_COLOR.findAll("#123 #abcd doc#012345 &#123456; #2345678 #Ff8000 #01234567")
        assertEquals(listOf("#Ff8000", "#01234567"), matches.map { it.value }.toList())
    }

    @Test
    fun strikethroughRetainsTextAndDecoration() {
        listOf("~old~", "~~old~~").forEach { source ->
            val styled = paragraph(source).single() as MarkdownInline.Styled
            assertEquals(TextDecoration.LineThrough, styled.style.textDecoration)
            assertEquals("old", styled.children.plainText())
        }
    }

    @Test
    fun mathDelimitersCanTouchPunctuation() {
        listOf("(\$x\$)", "：\$x\$。", "「\$x\$」！", "设\$x\$为").forEach { source ->
            val math = paragraph(source).filterIsInstance<MarkdownInline.Math>().single()
            assertEquals(source, "x", math.formula)
        }
    }

    @Test
    fun copyTableAsCsvEscapesQuotesAndCommas() {
        val markdown = "| Name | Value |\n| --- | --- |\n| **A** | x, \"y\" |"
        val table = parseMarkdown(markdown).blocks.single() as MarkdownBlock.Table
        assertEquals("Name,Value\nA,\"x, \"\"y\"\"\"\n", buildTableCsv(table))
    }

    private fun paragraph(markdown: String): List<MarkdownInline> =
        (parseMarkdown(markdown).blocks.single() as MarkdownBlock.Paragraph).content
}
