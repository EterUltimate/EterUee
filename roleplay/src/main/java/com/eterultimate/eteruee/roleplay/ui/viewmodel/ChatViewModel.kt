package com.eterultimate.eteruee.roleplay.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.sdk.AISDK
import com.eterultimate.eteruee.ai.sdk.TextChunk
import com.eterultimate.eteruee.ai.sdk.streamTextWithSubagent
import com.eterultimate.eteruee.ai.subagent.SubagentTextChunk
import com.eterultimate.eteruee.roleplay.data.model.ChatMessage
import com.eterultimate.eteruee.roleplay.data.model.CompletionMode
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.data.model.GenerationSettings
import com.eterultimate.eteruee.roleplay.data.model.Preset
import com.eterultimate.eteruee.roleplay.data.model.WorldInfoSummary
import com.eterultimate.eteruee.roleplay.domain.subagent.RoleplaySubagentExecutor
import com.eterultimate.eteruee.roleplay.domain.service.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.TimeSource
import kotlin.uuid.Uuid

class ChatViewModel(
    private val chatService: ChatService,
    private val aiSDK: AISDK,
    private val tokenService: TokenService,
    private val bookmarkService: BookmarkService,
    private val subagentExecutor: RoleplaySubagentExecutor,
    private val composer: RoleplayComposer,
    private val presetService: PresetService,
    private val worldService: WorldInfoService
) : ViewModel() {
    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()
    private val _bookmarks = MutableStateFlow<List<com.eterultimate.eteruee.roleplay.data.model.Bookmark>>(emptyList())
    val bookmarks = _bookmarks.asStateFlow()
    private var currentGenerationJob: Job? = null
    private var bookmarkJob: Job? = null
    private var previewJob: Job? = null
    private var defaultModel: Model? = null
    private var availableModels: List<Model> = emptyList()
    private var window = 50

    fun setModels(default: Model?, choices: List<Model>) {
        defaultModel = default
        availableModels = choices
    }

    private fun model(chat: ChatMetadata): Model = chat.generation.modelId?.let { id ->
        requireNotNull(availableModels.find { it.id == id }) { "已选模型不可用，请重新选择" }
    } ?: requireNotNull(defaultModel) { "请先在助手中设置模型，或在聊天设置中选择模型" }

    fun initialize(chatId: Uuid) {
        if (_uiState.value.chat?.chatId == chatId) return
        currentGenerationJob?.cancel()
        previewJob?.cancel()
        bookmarkJob?.cancel()
        _uiState.value = ChatUiState(isLoading = true)
        window = 50
        viewModelScope.launch {
            try {
                reload(chatId)
                loadBookmarks(chatId)
                _uiState.value = _uiState.value.copy(
                    presets = presetService.getAllPresetsList(),
                    worlds = worldService.inventory()
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = error.message)
            }
        }
    }

    private suspend fun reload(chatId: Uuid) {
        val chat = requireNotNull(chatService.getChatById(chatId)) { "聊天不存在" }
        val messages = chatService.loadLatestMessages(chatId, window).asReversed()
        val total = withContext(Dispatchers.Default) { tokenService.calculateTotalTokens(messages.map { it.content }) }
        val branches = chatService.getBranches(chatId)
        _uiState.value = _uiState.value.copy(
            chat = chat, messages = messages, isLoading = false, totalTokens = total,
            activeBranchId = chat.activeBranchId ?: chat.chatId, branches = branches,
            currentMessageTokens = 0, editingMessageId = null, editContent = ""
        )
    }

    fun loadEarlier() = changeChat {
        window += 50
    }

    suspend fun checkConnection(settings: GenerationSettings) {
        val chat = requireNotNull(_uiState.value.chat)
        TextCompletion.checkConnection(aiSDK, model(chat.copy(generation = settings)), settings.completionMode)
    }

    fun saveSettings(settings: GenerationSettings) = changeChat {
        chatService.saveGenerationSettings(it.chatId, settings)
    }

    private fun changeChat(change: suspend (ChatMetadata) -> Unit) {
        val chat = _uiState.value.chat ?: return
        if (_uiState.value.isGenerating || _uiState.value.isLoading) return
        closePreview()
        _uiState.value = _uiState.value.copy(isLoading = true)
        viewModelScope.launch {
            try {
                change(chat)
                reload(chat.chatId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = error.message)
            }
        }
    }

    fun preview(input: String) {
        val state = _uiState.value
        val chat = state.chat ?: return
        if (state.isGenerating || state.isLoading || state.previewing) return
        _uiState.value = state.copy(previewing = true, previewError = null)
        previewJob = viewModelScope.launch {
            try {
                val next = state.messages.asReversed() + listOfNotNull(input.takeIf { it.isNotBlank() }?.let {
                    ChatMessage(role = MessageRole.USER, content = it)
                })
                val request = composer.compose(chat, next, model(chat))
                _uiState.value = _uiState.value.copy(preview = request, previewing = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(previewError = error.message ?: "预览失败", previewing = false)
            }
        }
    }

    fun closePreview() {
        previewJob?.cancel()
        _uiState.value = _uiState.value.copy(preview = null, previewError = null, previewing = false)
    }

    fun sendMessage(content: String) {
        if (content.isNotBlank()) generate(content, null)
    }

    fun regenerateMessage(messageId: Uuid) = generate(null, messageId)

    private fun generate(content: String?, replaceId: Uuid?) {
        val state = _uiState.value
        val chat = state.chat ?: return
        if (state.isGenerating || state.isLoading) return
        val previous = state.messages.asReversed()
        val target = previous.indexOfFirst { it.id == replaceId }
        if (replaceId != null && target < 0) return
        closePreview()
        cancelEdit()
        _uiState.value = _uiState.value.copy(isGenerating = true, errorMessage = null)
        currentGenerationJob = viewModelScope.launch {
            val buffer = StringBuilder()
            var writeAttempted = false
            var saved = false
            try {
                val userMessage = content?.let { ChatMessage(role = MessageRole.USER, content = it) }
                val history = if (replaceId == null) previous + listOfNotNull(userMessage) else previous.take(target)
                val assembled = composer.compose(chat, history, model(chat), regenerating = replaceId != null)
                val textCompletion = assembled.completionMode != CompletionMode.CHAT
                require(!textCompletion || !state.enableSubagent) { "文本补全不支持子代理，请先关闭子代理" }
                if (content != null) {
                    val user = chatService.appendUserMessage(chat.chatId, content).getOrThrow()
                    _uiState.value = _uiState.value.copy(messages = listOf(user) + state.messages)
                }
                _uiState.value = _uiState.value.copy(lastRequest = assembled)
                val request = assembled.request
                val streamMessage = ChatMessage(role = MessageRole.ASSISTANT, content = "", isStreaming = true)
                val base = _uiState.value.messages
                var lastFrame = TimeSource.Monotonic.markNow()
                fun delta(chunk: String) {
                    if (chunk.isEmpty()) return
                    val first = buffer.isEmpty()
                    buffer.append(chunk)
                    if (!first && lastFrame.elapsedNow().inWholeMilliseconds < 50) return
                    val partial = streamMessage.copy(content = buffer.toString())
                    _uiState.value = _uiState.value.copy(
                        messages = listOf(partial) + base,
                        currentMessageTokens = tokenService.estimateTokens(partial.content)
                    )
                    lastFrame = TimeSource.Monotonic.markNow()
                }
                if (state.enableSubagent) {
                    aiSDK.streamTextWithSubagent(request, subagentExecutor.createToolExecutor()).collect { chunk ->
                        ensureActive()
                        when (chunk) {
                            is SubagentTextChunk.PlanGenerating -> status(chunk.status)
                            is SubagentTextChunk.PlanGenerated -> status(chunk.plan.planText)
                            is SubagentTextChunk.Status -> status(chunk.status)
                            is SubagentTextChunk.StepExecuting -> status("执行工具 · ${chunk.toolName}")
                            is SubagentTextChunk.StepCompleted -> status(
                                (if (chunk.result.isError) "工具失败" else "工具完成") + " · ${chunk.result.stepId}"
                            )
                            is SubagentTextChunk.TextDelta -> delta(chunk.text)
                            is SubagentTextChunk.Error -> error("Subagent 执行失败 · ${chunk.error}")
                            else -> Unit
                        }
                    }
                } else {
                    val stream = if (textCompletion) TextCompletion.stream(aiSDK, assembled) else aiSDK.streamText(request)
                    stream.collect { chunk ->
                        ensureActive()
                        when (chunk) {
                            is TextChunk.TextDelta -> delta(chunk.text)
                            is TextChunk.ToolCall -> error("预设工具未绑定本地实现 · ${chunk.toolName}")
                            else -> Unit
                        }
                    }
                }
                ensureActive()
                check(buffer.isNotBlank()) { "模型未返回文本" }
                writeAttempted = true
                if (replaceId == null) {
                    chatService.appendAssistantMessage(chat.chatId, buffer.toString()).getOrThrow()
                } else {
                    val all = chatService.exportMessages(chat.chatId).getOrThrow()
                    val index = all.indexOfFirst { it.id == replaceId }
                    check(index >= 0) { "消息已不存在" }
                    chatService.addSwipeAlternative(chat.chatId, index, buffer.toString()).getOrThrow()
                }
                saved = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!writeAttempted && replaceId == null && buffer.isNotBlank()) {
                    chatService.appendAssistantMessage(chat.chatId, buffer.toString())
                }
                _uiState.value = _uiState.value.copy(errorMessage = "生成失败 · ${error.message}")
            } finally {
                if (_uiState.value.chat?.chatId == chat.chatId) {
                    withContext(NonCancellable) {
                        try {
                            reload(chat.chatId)
                        } catch (error: Exception) {
                            _uiState.value = _uiState.value.copy(errorMessage = error.message)
                        }
                        _uiState.value = _uiState.value.copy(
                            isGenerating = false, subagentStatus = null, currentMessageTokens = 0,
                            completed = state.completed + if (saved && chat.generation.notifications) 1 else 0
                        )
                    }
                }
            }
        }
    }

    private fun status(value: String?) {
        _uiState.value = _uiState.value.copy(subagentStatus = value)
    }

    fun deleteMessage(messageId: Uuid) = changeChat {
        chatService.deleteMessageById(it.chatId, messageId).getOrThrow()
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    fun stopGeneration() {
        currentGenerationJob?.cancel()
    }

    fun toggleSubagent() {
        _uiState.value = _uiState.value.copy(enableSubagent = !_uiState.value.enableSubagent)
    }

    fun clearAllMessages() = changeChat { chatService.clearAllMessages(it.chatId).getOrThrow() }

    fun createBranch(fromMessageIndex: Int) = changeChat {
        val index = chatService.getMessageCount(it.chatId) - 1 - fromMessageIndex
        chatService.createBranch(it.chatId, index).getOrThrow()
    }

    fun switchBranch(nodeId: Uuid) = changeChat { chatService.switchToBranch(it.chatId, nodeId).getOrThrow() }

    fun deleteBranch(nodeId: Uuid) = changeChat { chatService.deleteBranch(it.chatId, nodeId).getOrThrow() }

    fun swipe(index: Int, next: Boolean) = changeChat {
        val position = chatService.getMessageCount(it.chatId) - 1 - index
        if (next) chatService.nextSwipe(it.chatId, position).getOrThrow()
        else chatService.previousSwipe(it.chatId, position).getOrThrow()
    }

    fun startEditMessage(messageId: Uuid, currentContent: String) {
        if (_uiState.value.isGenerating || _uiState.value.messages.none { it.id == messageId }) return
        _uiState.value = _uiState.value.copy(editingMessageId = messageId, editContent = currentContent)
    }

    fun saveEditedMessage() {
        val state = _uiState.value
        val id = state.editingMessageId ?: return
        if (state.messages.none { it.id == id && !it.isStreaming }) return cancelEdit()
        changeChat { chatService.editMessageContent(it.chatId, id, state.editContent).getOrThrow() }
    }

    fun cancelEdit() {
        _uiState.value = _uiState.value.copy(editingMessageId = null, editContent = "")
    }

    fun updateEditContent(content: String) {
        _uiState.value = _uiState.value.copy(editContent = content)
    }

    // ==================== 书签管理 ====================

    /**
     * 加载书签列表
     */
    private fun loadBookmarks(chatId: Uuid) {
        bookmarkJob = viewModelScope.launch {
            bookmarkService.getBookmarksByChat(chatId).collect { bookmarks ->
                _bookmarks.value = bookmarks
            }
        }
    }

    /**
     * 添加书签
     */
    fun addBookmark(messageIndex: Int, title: String = "", note: String = "") {
        val chat = _uiState.value.chat ?: return

        viewModelScope.launch {
            val result = bookmarkService.addBookmark(
                chatId = chat.chatId,
                messageIndex = messageIndex,
                title = title,
                note = note
            )
            result.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = "添加书签失败: ${error.message}"
                )
            }
        }
    }

    /**
     * 删除书签
     */
    fun deleteBookmark(bookmarkId: Uuid) {
        viewModelScope.launch {
            val result = bookmarkService.deleteBookmark(bookmarkId)
            result.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = "删除书签失败: ${error.message}"
                )
            }
        }
    }

    /**
     * 更新书签
     */
    fun updateBookmark(bookmarkId: Uuid, title: String, note: String) {
        viewModelScope.launch {
            val result = bookmarkService.updateBookmark(
                bookmarkId = bookmarkId,
                title = title,
                note = note
            )
            result.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = "更新书签失败: ${error.message}"
                )
            }
        }
    }

    /**
     * 获取书签对应的消息索引（用于跳转）
     */
    fun getMessageIndexByBookmark(bookmark: com.eterultimate.eteruee.roleplay.data.model.Bookmark): Int? {
        val messages = _uiState.value.messages
        // 消息是反转的（最新消息在前），所以需要转换索引
        return if (bookmark.messageIndex >= 0 && bookmark.messageIndex < messages.size) {
            bookmark.messageIndex
        } else {
            null
        }
    }
}

/**
 * UI 状态
 */
data class ChatUiState(
    val chat: com.eterultimate.eteruee.roleplay.data.model.ChatMetadata? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isLoading: Boolean = false,
    val isGenerating: Boolean = false,
    val errorMessage: String? = null,
    // 分支管理
    val branches: List<com.eterultimate.eteruee.roleplay.data.model.MessageNode> = emptyList(),
    val activeBranchId: kotlin.uuid.Uuid? = null,
    // 消息编辑
    val editingMessageId: kotlin.uuid.Uuid? = null,
    val editContent: String = "",
    // 重新生成
    val presets: List<Preset> = emptyList(),
    val worlds: List<WorldInfoSummary> = emptyList(),
    val previewing: Boolean = false,
    val previewError: String? = null,
    val preview: RoleplayRequest? = null,
    val lastRequest: RoleplayRequest? = null,
    val completed: Int = 0,
    // Token 统计
    val totalTokens: Int = 0,
    val currentMessageTokens: Int = 0,
    val enableSubagent: Boolean = false,
    val subagentStatus: String? = null
)
