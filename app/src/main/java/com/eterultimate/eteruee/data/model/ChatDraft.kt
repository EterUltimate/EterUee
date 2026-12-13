package com.eterultimate.eteruee.data.model

import kotlinx.serialization.Serializable
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import kotlin.uuid.Uuid

/**
 * 聊天输入框的草稿，按会话保存在本地，切换会话或进程被杀后恢复（#2393）。
 * 编辑已发送的消息时 [editingMessageId] 不为空，[editingParts] 是被编辑消息的原内容。
 */
@Serializable
data class ChatDraft(
    val text: String = "",
    val parts: List<UIMessagePart> = emptyList(),
    val editingMessageId: Uuid? = null,
    val editingParts: List<UIMessagePart>? = null,
) {
    fun isEmpty(): Boolean = text.isBlank() && parts.isEmpty() && editingMessageId == null

    /** 草稿里新加的本地附件；编辑中原消息带的附件归会话所有，不算在内 */
    fun ownedFileUrls(): Set<String> = parts.localFileUrls() - editingParts.orEmpty().localFileUrls()

    /** 被编辑的消息已经不在了：保留输入的文字和新加的附件，退出编辑 */
    fun withoutEditing(): ChatDraft {
        val original = editingParts.orEmpty()
        return ChatDraft(text = text, parts = parts.filter { it !in original })
    }
}

private fun List<UIMessagePart>.localFileUrls(): Set<String> = mapNotNull { part ->
    when (part) {
        is UIMessagePart.Image -> part.url
        is UIMessagePart.Video -> part.url
        is UIMessagePart.Audio -> part.url
        is UIMessagePart.Document -> part.url
        else -> null
    }?.takeIf { it.startsWith("file:") }
}.toSet()
