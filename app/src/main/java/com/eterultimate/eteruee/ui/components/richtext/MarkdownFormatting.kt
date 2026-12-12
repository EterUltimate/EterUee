package com.eterultimate.eteruee.ui.components.richtext

import androidx.compose.ui.graphics.Color
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.plainText
import kotlin.math.roundToInt

// 正文里只认 6 位和 8 位十六进制，避免把 #123 这类 issue 编号当成颜色；前面是字母数字或 & 时不算（锚点、HTML 实体）
internal val TEXT_COLOR = Regex("""(?<![\w&])#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6})(?!\w)|rgba?\([^()]*\)""")
private val HEX_COLOR = Regex("#([0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
private val RGB_COLOR = Regex("""rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,\s*(\d*\.?\d+)\s*)?\)""")

internal fun parseColorCode(code: String): Color? {
    val text = code.trim()
    HEX_COLOR.matchEntire(text)?.let { match ->
        var hex = match.groupValues[1]
        // 简写形式每位重复一次：#F80 -> #FF8800
        if (hex.length <= 4) hex = hex.map { "$it$it" }.joinToString("")
        if (hex.length == 6) hex += "FF"
        // CSS 的透明度在末尾（RRGGBBAA）
        val rgba = hex.toLong(16)
        return Color(
            red = ((rgba shr 24) and 0xFF).toInt(),
            green = ((rgba shr 16) and 0xFF).toInt(),
            blue = ((rgba shr 8) and 0xFF).toInt(),
            alpha = (rgba and 0xFF).toInt(),
        )
    }
    RGB_COLOR.matchEntire(text)?.let { match ->
        val (r, g, b) = match.groupValues.drop(1).take(3).map { it.toInt() }
        if (r > 255 || g > 255 || b > 255) return null
        val alpha = match.groupValues[4].takeIf { it.isNotEmpty() }?.toFloat() ?: 1f
        if (alpha > 1f) return null
        return Color(red = r, green = g, blue = b, alpha = (alpha * 255).roundToInt())
    }
    return null
}

internal fun buildTableCsv(table: MarkdownBlock.Table): String {
    fun escape(field: String): String {
        return if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"${field.replace("\"", "\"\"")}\""
        } else {
            field
        }
    }
    return buildString {
        appendLine(table.header.joinToString(",") { escape(it.content.plainText()) })
        table.rows.forEach { row ->
            appendLine(row.joinToString(",") { escape(it.content.plainText()) })
        }
    }
}
