package com.eterultimate.eteruee.ui.components.richtext

import android.content.ClipData
import com.eterultimate.eteruee.workspace.WORKSPACE_MOUNT_PATH
import com.eterultimate.eteruee.workspace.WorkspaceSandboxManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Download04
import com.eterultimate.eteruee.ui.context.LocalSettings
import com.eterultimate.eteruee.ui.modifier.onClick
import com.eterultimate.eteruee.ui.theme.JetbrainsMono
import me.rerere.bettertext.latex.LatexInline
import me.rerere.bettertext.markdown.InlineDecoration
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownComponents
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.bettertext.markdown.plainText
import me.rerere.bettertext.text.BetterInline
import me.rerere.bettertext.text.ComposableInline
import me.rerere.bettertext.text.DrawnInline
import me.rerere.bettertext.text.InlineAlign
import me.rerere.bettertext.text.InlineMetrics
import kotlin.time.Clock
import com.eterultimate.eteruee.R

/**
 * 应用内使用的 Markdown：在通用的 [Markdown] 组件上接入代码高亮、图片预览、LaTeX 渲染、
 * 表格工具栏和搜索引用角标这些和应用相关的能力。
 *
 * @param streaming 内容还在生成时为 true，末尾没写完的语法（如 `**加粗`、`$\frac{`）会被补全或隐藏
 */
@Composable
fun MarkdownBlock(
    content: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    streaming: Boolean = false,
    onClickCitation: (String) -> Unit = {}
) {
    // Keep EterUee's HTML progress indicators in documents that use this extension.
    if (content.contains("<progress", ignoreCase = true)) {
        MarkdownNew(content, modifier, style, onClickCitation)
        return
    }
    val enableLatexRendering = LocalSettings.current.displaySetting.enableLatexRendering
    val enableQuoteHighlight = LocalSettings.current.displaySetting.enableQuoteHighlight
    val fontSize = LocalTextStyle.current.merge(style).fontSize
    val density = LocalDensity.current
    val quoteColor = MaterialTheme.colorScheme.tertiary
    val defaultTheme = MaterialMarkdownDefaults.theme(style)
    val theme = remember(defaultTheme, fontSize, density, enableQuoteHighlight, quoteColor) {
        defaultTheme.copy(
            inlineCode = defaultTheme.inlineCode.copy(
                fontFamily = JetbrainsMono,
                fontFeatureSettings = "'calt' 0, 'liga' 0, 'clig' 0",
            ),
            // 段落间距跟随字号，调整字体大小时保持比例
            blockSpacing = if (fontSize.isSp) with(density) { fontSize.toDp() } else defaultTheme.blockSpacing,
            quotedText = SpanStyle(color = quoteColor).takeIf { enableQuoteHighlight },
        )
    }

    val currentOnClickCitation by rememberUpdatedState(onClickCitation)
    val components = remember(enableLatexRendering) {
        MarkdownComponents(
            codeBlock = { block ->
                HighlightCodeBlock(
                    code = block.code,
                    language = block.language ?: "plaintext",
                    modifier = Modifier.fillMaxWidth(),
                    completeCodeBlock = block.closed,
                )
            },
            image = { image, _ ->
                ZoomableAsyncImage(
                    model = rememberWorkspaceImageUrl(image.url),
                    contentDescription = image.alt,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .widthIn(min = 120.dp)
                        .heightIn(min = 120.dp),
                )
            },
            // 禁用 LaTeX 渲染时不注册公式组件，公式以等宽字体显示源码
            mathBlock = if (enableLatexRendering) {
                { formula -> MathBlock(latex = formula, modifier = Modifier.fillMaxWidth()) }
            } else {
                null
            },
            table = { table -> TableCard(table) },
            details = MaterialMarkdownDefaults.components.details,
            inlineMath = if (enableLatexRendering) {
                { formula -> LatexInline.cached(formula, context) }
            } else {
                null
            },
            inlineLink = { link -> citationWidget(link) { currentOnClickCitation(it) } },
            inlineCodePrefix = { code -> parseColorCode(code)?.let(::ColorSwatch) },
            textDecorations = { text ->
                TEXT_COLOR.findAll(text).mapNotNull { match ->
                    parseColorCode(match.value)?.let { InlineDecoration(match.range.first, ColorSwatch(it)) }
                }.toList()
            },
        )
    }

    SelectableContent {
        MaterialMarkdown(
            content = content,
            modifier = modifier.padding(horizontal = 4.dp),
            style = style,
            theme = theme,
            components = components,
            streaming = streaming,
        )
    }
}

/** Resolve only the sandbox mount. Encoded traversal and symlinks follow the same checks as file tools. */
@Composable
private fun rememberWorkspaceImageUrl(url: String): String? {
    if (!url.startsWith("$WORKSPACE_MOUNT_PATH/")) return url
    val context = LocalContext.current.applicationContext
    val resolved by produceState<String?>(null, context, url) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val path = url.toUri().path ?: return@runCatching null
                WorkspaceSandboxManager(context)
                    .resolveFilesPath(path.removePrefix("$WORKSPACE_MOUNT_PATH/"))
                    .takeIf { it.isFile }?.absolutePath
            }.getOrNull()
        }
    }
    return resolved
}

// 搜索引用在正文里写作 [citation,域名](引用id)，渲染成可点击的角标
private fun citationWidget(link: MarkdownInline.Link, onClick: (String) -> Unit): BetterInline? {
    val text = link.children.plainText()
    if (!text.startsWith("citation,")) return null
    val domain = text.substringAfter("citation,")
    val id = link.destination
    if (id.length != 6) {
        // id 不合法的引用没法跳转，不显示
        return ComposableInline {}
    }
    return ComposableInline(align = InlineAlign.Center) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable { onClick(id.trim()) }
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = domain,
                style = TextStyle(
                    fontSize = 10.sp,
                    lineHeight = 10.sp,
                    fontFamily = JetbrainsMono,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }
    }
}

// 颜色代码（#RGB、#RRGGBBAA、rgb()/rgba()）前面画一个该颜色的小方块，代码本身仍是可选择的文字
// 尺寸以周围文字字号为单位，描边用文字颜色，色块和背景同色时也能看清
private class ColorSwatch(color: Color) : DrawnInline() {
    private val argb = color.toArgb()

    override fun measure(segment: Int, paint: Paint, metrics: InlineMetrics) {
        val size = SWATCH_SIZE * paint.textSize
        val center = (paint.ascent() + paint.descent()) / 2f
        metrics.width = size + 2 * SWATCH_MARGIN * paint.textSize
        metrics.ascent = size / 2 - center
        metrics.descent = size / 2 + center
    }

    override fun draw(segment: Int, canvas: Canvas, x: Float, baseline: Float, paint: Paint) {
        val em = paint.textSize
        val size = SWATCH_SIZE * em
        val left = x + SWATCH_MARGIN * em
        val top = baseline + (paint.ascent() + paint.descent()) / 2f - size / 2
        val radius = size / 4
        val textColor = paint.color
        val oldStyle = paint.style
        val oldWidth = paint.strokeWidth
        paint.style = Paint.Style.FILL
        paint.color = argb
        canvas.drawRoundRect(left, top, left + size, top + size, radius, radius, paint)

        val stroke = maxOf(1f, em / 16f)
        val inset = stroke / 2
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = textColor and 0x00FFFFFF or (((textColor ushr 24) * 0.3f).toInt() shl 24)
        canvas.drawRoundRect(left + inset, top + inset, left + size - inset, top + size - inset, radius, radius, paint)
        paint.color = textColor
        paint.style = oldStyle
        paint.strokeWidth = oldWidth
    }
}

private const val SWATCH_SIZE = 0.8f
private const val SWATCH_MARGIN = 0.15f

// 表格卡片（工具栏 + 表格）
@Composable
private fun TableCard(table: MarkdownBlock.Table) {
    val clipboardManager = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val tableCsv = remember(table) { buildTableCsv(table) }
    // HTML 写出的表格没有 Markdown 源码，复制时退回到 CSV
    val tableText = table.source ?: tableCsv

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        uri?.let {
            scope.launch {
                try {
                    context.contentResolver.openOutputStream(it)?.use { outputStream ->
                        outputStream.write(tableCsv.toByteArray())
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .clip(MaterialTheme.shapes.large)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.markdown_table_title),
                fontSize = 12.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val iconSize = 16.dp
                val iconTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)

                Icon(
                    imageVector = HugeIcons.Copy01,
                    contentDescription = stringResource(R.string.copy),
                    tint = iconTint,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .onClick {
                            scope.launch {
                                clipboardManager.setClipEntry(ClipEntry(ClipData.newPlainText("table", tableText)))
                            }
                        }
                        .padding(4.dp)
                        .size(iconSize)
                )

                Icon(
                    imageVector = HugeIcons.Download04,
                    contentDescription = stringResource(R.string.download),
                    tint = iconTint,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .onClick {
                            createDocumentLauncher.launch(
                                "table_${
                                    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
                                }.csv"
                            )
                        }
                        .padding(4.dp)
                        .size(iconSize)
                )
            }
        }
        MaterialMarkdownDefaults.Table(
            table = table,
            outerBorder = null,
            shape = RectangleShape,
        )
    }
}

// 构建CSV内容，对包含逗号/引号/换行的字段进行转义
