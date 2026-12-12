package com.eterultimate.eteruee.ui.pages.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.navigation3.runtime.NavKey
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.dokar.sonner.ToastType
import com.dokar.sonner.rememberToasterState
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.Screen
import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.ai.ui.isEmptyUIMessage
import com.eterultimate.eteruee.ai.util.encodeBase64
import com.eterultimate.eteruee.data.datastore.Settings
import com.eterultimate.eteruee.data.datastore.findModelById
import com.eterultimate.eteruee.data.model.Conversation
import com.eterultimate.eteruee.highlight.Highlighter
import com.eterultimate.eteruee.highlight.LocalHighlighter
import com.eterultimate.eteruee.ui.components.message.MessagePartBlock
import com.eterultimate.eteruee.ui.components.message.ThinkingStep
import com.eterultimate.eteruee.ui.components.message.groupMessageParts
import com.eterultimate.eteruee.ui.components.richtext.MarkdownBlock
import com.eterultimate.eteruee.ui.components.ui.AutoAIIcon
import com.eterultimate.eteruee.ui.components.ui.BitmapComposer
import com.eterultimate.eteruee.ui.components.ui.ChainOfThought
import com.eterultimate.eteruee.ui.components.ui.ChainOfThoughtScope
import com.eterultimate.eteruee.ui.context.LocalNavController
import com.eterultimate.eteruee.ui.context.LocalSettings
import com.eterultimate.eteruee.ui.context.LocalToaster
import com.eterultimate.eteruee.ui.context.Navigator
import com.eterultimate.eteruee.ui.theme.EterUeeTheme
import com.eterultimate.eteruee.utils.JsonInstantPretty
import com.eterultimate.eteruee.utils.appTempFolder
import com.eterultimate.eteruee.utils.exportImageFile
import com.eterultimate.eteruee.utils.getActivity
import com.eterultimate.eteruee.utils.jsonPrimitiveOrNull
import com.eterultimate.eteruee.utils.toLocalString
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Book02
import me.rerere.hugeicons.stroke.Book04
import me.rerere.hugeicons.stroke.Download04
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.Wrench01
import org.koin.compose.koinInject

private enum class ChatExportFormat(
    val extension: String,
    val mimeType: String,
) {
    Markdown("md", "text/markdown"),
    Html("html", "text/html"),
    Image("png", "image/png"),
}

private enum class ChatExportAction { Save, Share, Gallery }

/**
 * 先选格式和选项，再决定「保存」（系统另存为，用户挑位置）还是「分享」（系统分享面板）。
 * 两种都是先在临时目录生成文件；保存时等用户选完位置再把文件拷过去。
 */
@Composable
fun ChatExportSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    conversation: Conversation,
    selectedMessages: List<UIMessage>
) {
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val settings = LocalSettings.current
    var includeReasoning by rememberSaveable { mutableStateOf(true) }
    var expandReasoning by rememberSaveable { mutableStateOf(false) }
    var format by rememberSaveable { mutableStateOf(ChatExportFormat.Markdown) }
    var exporting by remember { mutableStateOf<ChatExportAction?>(null) }
    var pendingSaveName by rememberSaveable { mutableStateOf<String?>(null) }

    fun reportFailure(error: Throwable) {
        if (error is CancellationException) throw error
        toaster.show(resources.getString(R.string.chat_page_export_failed, error.message.orEmpty()), type = ToastType.Error)
    }

    fun onSaveDocumentResult(uri: Uri?) {
        val name = pendingSaveName ?: return
        pendingSaveName = null
        val source = context.appTempFolder.resolve(File(name).name)
        scope.launch {
            try {
                if (uri == null) return@launch
                val displayName = withContext(Dispatchers.IO) {
                    val output = checkNotNull(context.contentResolver.openOutputStream(uri))
                    output.use { out -> source.inputStream().use { it.copyTo(out) } }
                    uri.displayName(context) ?: source.name
                }
                toaster.show(resources.getString(R.string.chat_page_export_success, displayName), type = ToastType.Success)
            } catch (error: Exception) {
                reportFailure(error)
            } finally {
                source.delete()
            }
        }
    }

    val saveLaunchers = ChatExportFormat.entries.associateWith { type ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(type.mimeType)) {
            onSaveDocumentResult(it)
        }
    }

    fun export(action: ChatExportAction) {
        if (exporting != null || pendingSaveName != null) return
        val messages = selectedMessages.forExport(includeReasoning)
        val exportFormat = format
        val options = ImageExportOptions(expandReasoning && includeReasoning)
        exporting = action
        scope.launch {
            try {
                val file = when (exportFormat) {
                    ChatExportFormat.Image -> writeImageExport(
                        context, scope, density, conversation, messages, settings, options
                    )
                    ChatExportFormat.Markdown, ChatExportFormat.Html -> withContext(Dispatchers.IO) {
                        val text = if (exportFormat == ChatExportFormat.Markdown) {
                            buildMarkdownExport(conversation, messages)
                        } else {
                            buildChatExportHtml(conversation, messages)
                        }
                        context.appTempFolder.resolve(exportFileName(exportFormat)).apply { writeText(text) }
                    }
                }
                when (action) {
                    ChatExportAction.Save -> {
                        pendingSaveName = file.name
                        saveLaunchers.getValue(exportFormat).launch(file.name)
                    }
                    ChatExportAction.Share -> {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        shareFile(context, uri, exportFormat.mimeType)
                    }
                    ChatExportAction.Gallery -> {
                        val activity = checkNotNull(context.getActivity())
                        val saved = withContext(Dispatchers.IO) { context.exportImageFile(activity, file, file.name) }
                        file.delete()
                        check(saved) { resources.getString(R.string.media_creation_page_gallery_write_failed) }
                        toaster.show(resources.getString(R.string.chat_page_export_success, file.name), type = ToastType.Success)
                    }
                }
                onDismissRequest()
            } catch (error: Exception) {
                pendingSaveName = null
                reportFailure(error)
            } catch (error: OutOfMemoryError) {
                reportFailure(error)
            } finally {
                exporting = null
            }
        }
    }

    val requestGalleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && visible && format == ChatExportFormat.Image) export(ChatExportAction.Gallery)
    }
    if (visible) {
        ModalBottomSheet(
            onDismissRequest = { if (exporting == null) onDismissRequest() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.chat_page_export_format), style = MaterialTheme.typography.titleLarge)
                Column(Modifier.selectableGroup()) {
                    ChatExportFormat.entries.forEach { option ->
                        val (label, description) = when (option) {
                            ChatExportFormat.Markdown -> R.string.chat_page_export_markdown to R.string.chat_page_export_markdown_desc
                            ChatExportFormat.Html -> R.string.chat_page_export_html to R.string.chat_page_export_html_desc
                            ChatExportFormat.Image -> R.string.chat_page_export_image to R.string.chat_page_export_image_desc
                        }
                        ListItem(
                            modifier = Modifier.selectable(
                                selected = format == option,
                                enabled = exporting == null,
                                role = Role.RadioButton,
                                onClick = { format = option },
                            ),
                            headlineContent = { Text(stringResource(label)) },
                            supportingContent = { Text(stringResource(description)) },
                            leadingContent = {
                                Icon(if (option == ChatExportFormat.Image) HugeIcons.Image02 else HugeIcons.File02, null)
                            },
                            trailingContent = { RadioButton(selected = format == option, onClick = null) },
                        )
                    }
                }
                ListItem(
                    headlineContent = { Text(stringResource(R.string.chat_page_export_include_reasoning)) },
                    trailingContent = {
                        Switch(
                            checked = includeReasoning,
                            enabled = exporting == null,
                            onCheckedChange = { includeReasoning = it },
                        )
                    },
                )
                if (format == ChatExportFormat.Image) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.chat_page_export_image_expand_reasoning)) },
                        trailingContent = {
                            Switch(
                                checked = expandReasoning && includeReasoning,
                                enabled = includeReasoning && exporting == null,
                                onCheckedChange = { expandReasoning = it },
                            )
                        },
                    )
                    TextButton(
                        onClick = {
                            val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
                            ) {
                                requestGalleryPermission.launch(permission)
                            } else {
                                export(ChatExportAction.Gallery)
                            }
                        },
                        enabled = exporting == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (exporting == ChatExportAction.Gallery) LoadingIndicator(Modifier.size(22.dp))
                        Text(stringResource(R.string.media_creation_page_save_to_gallery))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChatExportButton(
                        text = stringResource(R.string.common_save),
                        icon = HugeIcons.Download04,
                        loading = exporting == ChatExportAction.Save,
                        enabled = exporting == null,
                        tonal = true,
                        onClick = { export(ChatExportAction.Save) },
                        modifier = Modifier.weight(1f),
                    )
                    ChatExportButton(
                        text = stringResource(R.string.export_share),
                        icon = HugeIcons.Share04,
                        loading = exporting == ChatExportAction.Share,
                        enabled = exporting == null,
                        tonal = false,
                        onClick = { export(ChatExportAction.Share) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatExportButton(
    text: String,
    icon: ImageVector,
    loading: Boolean,
    enabled: Boolean,
    tonal: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val height = ButtonDefaults.MediumContainerHeight
    val content: @Composable RowScope.() -> Unit = {
        if (loading) {
            LoadingIndicator(modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)))
        } else {
            Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)))
        }
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text, style = ButtonDefaults.textStyleFor(height))
    }
    val buttonModifier = modifier.heightIn(min = height)
    val contentPadding = ButtonDefaults.contentPaddingFor(height)
    if (tonal) {
        FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            contentPadding = contentPadding,
            modifier = buttonModifier,
            content = content,
        )
    } else {
        Button(
            onClick = onClick,
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            contentPadding = contentPadding,
            modifier = buttonModifier,
            content = content,
        )
    }
}

private fun exportFileName(format: ChatExportFormat): String {
    val time = LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss_SSS"))
    return "chat-export-$time.${format.extension}"
}

private fun Uri.displayName(context: Context): String? = runCatching {
    context.contentResolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()

/** Apply the same privacy option to Markdown, HTML, images and nested tool results. */
internal fun List<UIMessage>.forExport(includeReasoning: Boolean): List<UIMessage> {
    if (includeReasoning) return this
    fun filter(parts: List<UIMessagePart>): List<UIMessagePart> = parts.mapNotNull { part ->
        when (part) {
            is UIMessagePart.Reasoning -> null
            is UIMessagePart.Tool -> part.copy(output = filter(part.output))
            else -> part
        }
    }
    return mapNotNull { message ->
        val parts = filter(message.parts)
        if (parts.isEmptyUIMessage()) null else message.copy(parts = parts)
    }
}

internal fun buildMarkdownExport(
    conversation: Conversation,
    messages: List<UIMessage>,
): String = buildString {
    append("# ${conversation.title}\n\n")
    append("*Exported on ${LocalDateTime.now().toLocalString()}*\n\n")

    messages.forEach { message ->
        val role = if (message.role == MessageRole.USER) "**User**" else "**Assistant**"
        append("$role · *${message.createdAt.toJavaLocalDateTime().toLocalString()}*:\n\n")
        message.parts.forEach { part ->
            when (part) {
                is UIMessagePart.Text -> {
                    append(part.text)
                    appendLine()
                }

                is UIMessagePart.Image -> {
                    append("![Image](${part.encodeBase64().getOrNull()?.base64})")
                    appendLine()
                }

                is UIMessagePart.Reasoning -> {
                    part.reasoning.lines()
                        .filter { it.isNotBlank() }
                        .forEach { appendLine("> $it") }
                    appendLine()
                    appendLine()
                }

                is UIMessagePart.Tool -> {
                    append("**Tool**: `${part.toolName}`")
                    appendLine()
                    if (part.toolCallId.isNotBlank()) {
                        append("- Call ID: `${part.toolCallId}`")
                        appendLine()
                    }

                    append("Input:")
                    appendLine()
                    append("```json")
                    appendLine()
                    append(JsonInstantPretty.encodeToString(part.inputAsJson()))
                    appendLine()
                    append("```")
                    appendLine()

                    if (part.output.isNotEmpty()) {
                        append("Output:")
                        appendLine()
                        part.output.forEach { outputPart ->
                            when (outputPart) {
                                is UIMessagePart.Text -> {
                                    append("```text")
                                    appendLine()
                                    append(outputPart.text)
                                    appendLine()
                                    append("```")
                                    appendLine()
                                }

                                is UIMessagePart.Reasoning -> {
                                    outputPart.reasoning.lines()
                                        .filter { it.isNotBlank() }
                                        .forEach {
                                            append("> $it")
                                            appendLine()
                                        }
                                }

                                is UIMessagePart.Image -> {
                                    append("![Tool Image](${outputPart.encodeBase64().getOrNull()?.base64})")
                                    appendLine()
                                }

                                is UIMessagePart.Document -> {
                                    append("[Document: ${outputPart.fileName}](${outputPart.url})")
                                    appendLine()
                                }

                                is UIMessagePart.Video -> {
                                    append("[Video](${outputPart.url})")
                                    appendLine()
                                }

                                is UIMessagePart.Audio -> {
                                    append("[Audio](${outputPart.url})")
                                    appendLine()
                                }

                                else -> {}
                            }
                        }
                    }
                    appendLine()
                }

                else -> {}
            }
        }
        appendLine()
        append("---")
        appendLine()
    }
}

internal fun buildChatExportHtml(
    conversation: Conversation,
    messages: List<UIMessage>
): String = buildString {
    appendLine("<!DOCTYPE html>")
    appendLine("<html lang=\"en\">")
    appendLine("<head>")
    appendLine("  <meta charset=\"utf-8\">")
    appendLine("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    appendLine("  <title>${conversation.title.escapeHtml()}</title>")
    appendLine("  <style>")
    appendLine(
        """
        :root {
          color-scheme: light dark;
          --bg: #f7f7f8;
          --surface: #ffffff;
          --surface-soft: #f1f3f5;
          --text: #1f2328;
          --muted: #687076;
          --border: #d8dee4;
          --accent: #2563eb;
        }
        @media (prefers-color-scheme: dark) {
          :root {
            --bg: #101113;
            --surface: #181a1f;
            --surface-soft: #23262d;
            --text: #eceff4;
            --muted: #a1a8b3;
            --border: #343841;
            --accent: #7aa2ff;
          }
        }
        * { box-sizing: border-box; }
        body {
          margin: 0;
          padding: 24px;
          background: var(--bg);
          color: var(--text);
          font: 16px/1.6 -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
        }
        main {
          max-width: 920px;
          margin: 0 auto;
        }
        header {
          margin-bottom: 24px;
          padding-bottom: 16px;
          border-bottom: 1px solid var(--border);
        }
        h1 {
          margin: 0 0 8px;
          font-size: 28px;
          line-height: 1.25;
        }
        .meta {
          color: var(--muted);
          font-size: 14px;
        }
        .message {
          margin: 16px 0;
          padding: 16px;
          border: 1px solid var(--border);
          border-radius: 10px;
          background: var(--surface);
        }
        .message.user {
          border-color: var(--accent);
        }
        .role {
          margin-bottom: 12px;
          color: var(--muted);
          font-size: 13px;
          font-weight: 700;
          letter-spacing: .04em;
          text-transform: uppercase;
        }
        .text,
        blockquote,
        pre {
          margin: 12px 0;
          white-space: pre-wrap;
          overflow-wrap: anywhere;
        }
        img {
          display: block;
          max-width: 100%;
          max-height: 70vh;
          margin: 12px 0;
          border-radius: 8px;
          border: 1px solid var(--border);
          object-fit: contain;
        }
        blockquote {
          padding: 10px 12px;
          border-left: 4px solid var(--accent);
          border-radius: 6px;
          background: var(--surface-soft);
          color: var(--muted);
        }
        pre {
          padding: 12px;
          border-radius: 8px;
          background: var(--surface-soft);
          overflow-x: auto;
        }
        code {
          font-family: "SFMono-Regular", Consolas, "Liberation Mono", monospace;
          font-size: 0.9em;
        }
        .attachment {
          display: inline-block;
          margin: 8px 0;
          color: var(--accent);
          word-break: break-all;
        }
        """.trimIndent()
    )
    appendLine("  </style>")
    appendLine("</head>")
    appendLine("<body>")
    appendLine("<main>")
    appendLine("<header>")
    appendLine("  <h1>${conversation.title.escapeHtml()}</h1>")
    appendLine("  <div class=\"meta\">Exported on ${LocalDateTime.now().toLocalString().escapeHtml()}</div>")
    appendLine("</header>")

    messages.forEach { message ->
        if (message.parts.isEmptyUIMessage()) return@forEach
        val roleLabel = if (message.role == MessageRole.USER) "User" else "Assistant"
        val roleClass = if (message.role == MessageRole.USER) "user" else "assistant"
        appendLine("<section class=\"message $roleClass\">")
        appendLine("  <div class=\"role\">$roleLabel</div>")
        appendMessagePartsAsHtml(message.parts)
        appendLine("</section>")
    }

    appendLine("</main>")
    appendLine("</body>")
    appendLine("</html>")
}

private fun StringBuilder.appendMessagePartsAsHtml(parts: List<UIMessagePart>) {
    parts.forEach { part ->
        when (part) {
            is UIMessagePart.Text -> {
                if (part.text.isNotBlank()) {
                    appendLine("  <div class=\"text\">${part.text.escapeHtml()}</div>")
                }
            }

            is UIMessagePart.Image -> {
                val src = part.encodeBase64().getOrNull()?.base64 ?: part.url
                appendLine("  <img src=\"${src.escapeHtmlAttribute()}\" alt=\"Image\">")
            }

            is UIMessagePart.Reasoning -> {
                if (part.reasoning.isNotBlank()) {
                    appendLine("  <blockquote>${part.reasoning.escapeHtml()}</blockquote>")
                }
            }

            is UIMessagePart.Tool -> appendToolPartAsHtml(part)

            is UIMessagePart.Document -> {
                appendLine(
                    "  <a class=\"attachment\" href=\"${part.url.escapeHtmlAttribute()}\">Document: ${part.fileName.escapeHtml()}</a>"
                )
            }

            is UIMessagePart.Video -> {
                appendLine("  <a class=\"attachment\" href=\"${part.url.escapeHtmlAttribute()}\">Video</a>")
            }

            is UIMessagePart.Audio -> {
                appendLine("  <a class=\"attachment\" href=\"${part.url.escapeHtmlAttribute()}\">Audio</a>")
            }

            else -> {}
        }
    }
}

private fun StringBuilder.appendToolPartAsHtml(tool: UIMessagePart.Tool) {
    appendLine("  <div class=\"text\"><strong>Tool:</strong> <code>${tool.toolName.escapeHtml()}</code></div>")
    if (tool.toolCallId.isNotBlank()) {
        appendLine("  <div class=\"text\"><strong>Call ID:</strong> <code>${tool.toolCallId.escapeHtml()}</code></div>")
    }
    appendLine("  <pre><code>${JsonInstantPretty.encodeToString(tool.inputAsJson()).escapeHtml()}</code></pre>")
    if (tool.output.isNotEmpty()) {
        appendLine("  <div class=\"text\"><strong>Output:</strong></div>")
        appendMessagePartsAsHtml(tool.output)
    }
}

private fun String.escapeHtml(): String = buildString(length) {
    this@escapeHtml.forEach { char ->
        when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(char)
        }
    }
}

private fun String.escapeHtmlAttribute(): String = escapeHtml()

private suspend fun writeImageExport(
    context: Context,
    scope: CoroutineScope,
    density: Density,
    conversation: Conversation,
    messages: List<UIMessage>,
    settings: Settings,
    options: ImageExportOptions = ImageExportOptions()
): File {
    val composer = BitmapComposer(scope)
    val activity = context.getActivity() ?: error("Failed to get activity")

    val bitmap = composer.composableToBitmap(
        activity = activity,
        width = 540.dp,
        screenDensity = density,
        content = {
            CompositionLocalProvider(LocalSettings provides settings) {
                ExportedChatImage(
                    conversation = conversation,
                    messages = messages,
                    options = options
                )
            }
        }
    )

    try {
        return withContext(Dispatchers.IO) {
            val file = context.appTempFolder.resolve(exportFileName(ChatExportFormat.Image))
            FileOutputStream(file).use { fos ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 90, fos)) { "Failed to encode image" }
            }
            file
        }
    } finally {
        bitmap.recycle()
    }
}

data class ImageExportOptions(val expandReasoning: Boolean = false)

@Composable
private fun ExportedChatImage(
    conversation: Conversation,
    messages: List<UIMessage>,
    options: ImageExportOptions = ImageExportOptions()
) {
    val navBackStack = remember { mutableStateListOf<NavKey>() }
    val navigator = Navigator(navBackStack)
    val highlighter = koinInject<Highlighter>()
    val toasterState = rememberToasterState()
    EterUeeTheme {
        CompositionLocalProvider(
            LocalNavController provides navigator,
            LocalHighlighter provides highlighter,
            LocalToaster provides toasterState
        ) {
            Surface(
                modifier = Modifier.width(540.dp) // like 1080p but with density independence
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Text(
                                text = conversation.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                            )
                            Text(
                                text = "${LocalDateTime.now().toLocalString()}  github.com/EterUltimate/EterUee",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        // Use painterResource for the logo
                        val painter = painterResource(id = R.mipmap.ic_launcher_foreground)
                        Image(
                            painter = painter,
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier.size(60.dp)
                        )
                    }

                    // Messages
                    messages.forEachIndexed { index, message ->
                        ExportedChatMessage(
                            message = message,
                            options = options,
                            prevMessage = messages.getOrNull(index - 1)
                        )
                    }

                    // Watermark
                    Column {
                        Text(
                            text = stringResource(R.string.export_image_warning),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ExportedChatMessage(
    message: UIMessage,
    prevMessage: UIMessage? = null,
    options: ImageExportOptions = ImageExportOptions()
) {
    if (message.parts.isEmptyUIMessage()) return
    val context = LocalContext.current
    val settings = LocalSettings.current
    val model = message.modelId?.let { settings.findModelById(it) }
    // Always show model icon for assistant messages in exported images
    val showModelIcon = message.role == MessageRole.ASSISTANT && prevMessage?.role == MessageRole.USER
    val iconLabel = when {
        model?.modelId?.isNotBlank() == true -> model.modelId
        model?.displayName?.isNotBlank() == true -> model.displayName
        else -> "AI"
    }
    val groupedParts = remember(message.parts) { message.parts.groupMessageParts() }
    val messageContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .widthIn(max = (540 * 0.9).dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = if (message.role == MessageRole.USER) Alignment.End else Alignment.Start
        ) {
            groupedParts.forEach { block ->
                when (block) {
                    is MessagePartBlock.ThinkingBlock -> {
                        if (block.steps.isNotEmpty()) {
                            ChainOfThought(
                                steps = block.steps,
                                collapsedVisibleCount = block.steps.size
                            ) { step ->
                                when (step) {
                                    is ThinkingStep.ReasoningStep -> {
                                        ExportedReasoningStep(
                                            reasoning = step.reasoning,
                                            expanded = options.expandReasoning
                                        )
                                    }

                                    is ThinkingStep.ToolStep -> {
                                        ExportedToolStep(
                                            tool = step.tool
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is MessagePartBlock.ContentBlock -> {
                        when (val part = block.part) {
                            is UIMessagePart.Text -> {
                                if (part.text.isNotBlank()) {
                                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                                        if (message.role == MessageRole.USER) {
                                            Card(
                                                shape = MaterialTheme.shapes.medium,
                                            ) {
                                                MarkdownBlock(
                                                    content = part.text,
                                                    modifier = Modifier.padding(8.dp)
                                                )
                                            }
                                        } else {
                                            if (settings.displaySetting.showAssistantBubble) {
                                                Card(
                                                    shape = MaterialTheme.shapes.medium,
                                                    colors = CardDefaults.cardColors(
                                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                                    )
                                                ) {
                                                    MarkdownBlock(
                                                        content = part.text,
                                                        modifier = Modifier.padding(8.dp)
                                                    )
                                                }
                                            } else {
                                                MarkdownBlock(
                                                    content = part.text,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            is UIMessagePart.Image -> {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(part.url)
                                        .allowHardware(false)
                                        .crossfade(false)
                                        .build(),
                                    contentDescription = "Image",
                                    modifier = Modifier
                                        .sizeIn(maxHeight = 300.dp)
                                        .clip(RoundedCornerShape(0.dp)),
                                )
                            }

                            else -> {
                                // Other parts are not rendered in image export for now
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModelIcon) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 8.dp)
        ) {
            AutoAIIcon(
                name = iconLabel,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .size(36.dp)
            )

            Text(
                text = iconLabel,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
    messageContent()
}

@Composable
private fun ChainOfThoughtScope.ExportedReasoningStep(
    reasoning: UIMessagePart.Reasoning,
    expanded: Boolean
) {
    val duration = reasoning.finishedAt?.let { endTime ->
        endTime - reasoning.createdAt
    } ?: (kotlin.time.Clock.System.now() - reasoning.createdAt)

    ControlledChainOfThoughtStep(
        expanded = expanded,
        onExpandedChange = {},
        icon = {
            Icon(
                painter = painterResource(R.drawable.deepthink),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.secondary
            )
        },
        label = {
            Text(
                text = stringResource(R.string.deep_thinking),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.secondary
            )
        },
        extra = if (duration > 0.seconds) {
            {
                Text(
                    text = duration.toString(DurationUnit.SECONDS, 1),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        } else {
            null
        },
        contentVisible = expanded,
        content = {
            MarkdownBlock(
                content = reasoning.reasoning,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    )
}

@Composable
private fun ChainOfThoughtScope.ExportedToolStep(
    tool: UIMessagePart.Tool
) {
    val memoryAction = runCatching {
        tool.inputAsJson().jsonObject["action"]?.jsonPrimitiveOrNull?.contentOrNull
    }.getOrNull()
    val title = when (tool.toolName) {
        "memory_tool" -> when (memoryAction) {
            "create" -> stringResource(R.string.chat_message_tool_create_memory)
            "edit" -> stringResource(R.string.chat_message_tool_edit_memory)
            "delete" -> stringResource(R.string.chat_message_tool_delete_memory)
            else -> stringResource(R.string.chat_message_tool_call_generic, tool.toolName)
        }

        "search_web" -> {
            val query = runCatching {
                tool.inputAsJson().jsonObject["query"]?.jsonPrimitiveOrNull?.contentOrNull ?: ""
            }.getOrDefault("")
            stringResource(R.string.chat_message_tool_search_web, query)
        }

        "scrape_web" -> stringResource(R.string.chat_message_tool_scrape_web)
        else -> stringResource(R.string.chat_message_tool_call_generic, tool.toolName)
    }
    ControlledChainOfThoughtStep(
        expanded = true,
        onExpandedChange = {},
        icon = {
            Icon(
                imageVector = when (tool.toolName) {
                    "memory_tool" -> when (memoryAction) {
                        "create", "edit" -> HugeIcons.Book04
                        "delete" -> HugeIcons.Book02
                        else -> HugeIcons.Wrench01
                    }

                    "search_web" -> HugeIcons.Search01
                    "scrape_web" -> HugeIcons.Earth
                    else -> HugeIcons.Wrench01
                },
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.secondary
            )
        },
        label = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        contentVisible = false,
        content = null,
    )
}

private fun shareFile(context: Context, uri: Uri, mimeType: String) {
    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(
        android.content.Intent.createChooser(
            intent,
            context.getString(R.string.chat_page_export_share_via)
        )
    )
}

