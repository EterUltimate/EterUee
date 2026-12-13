package com.eterultimate.eteruee.ui.pages.chat

import android.app.Application
import androidx.compose.runtime.snapshotFlow
import com.eterultimate.eteruee.AppScope
import com.eterultimate.eteruee.data.files.ChatDraftStore
import com.eterultimate.eteruee.data.model.ChatDraft
import kotlinx.coroutines.flow.debounce
import java.io.IOException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.isEmptyInputMessage
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.data.datastore.Settings
import com.eterultimate.eteruee.data.datastore.SettingsStore
import com.eterultimate.eteruee.data.datastore.getAssistantById
import com.eterultimate.eteruee.data.datastore.findModelById
import com.eterultimate.eteruee.data.datastore.getCurrentChatModel
import com.eterultimate.eteruee.data.files.FilesManager
import com.eterultimate.eteruee.data.model.Assistant
import com.eterultimate.eteruee.data.model.Avatar
import com.eterultimate.eteruee.data.model.Conversation
import com.eterultimate.eteruee.data.model.MessageNode
import com.eterultimate.eteruee.data.model.NodeFavoriteTarget
import com.eterultimate.eteruee.data.repository.ConversationRepository
import com.eterultimate.eteruee.data.repository.FavoriteRepository
import com.eterultimate.eteruee.service.ChatError
import com.eterultimate.eteruee.service.ChatService
import com.eterultimate.eteruee.ui.hooks.writeStringPreference
import com.eterultimate.eteruee.ui.hooks.ChatInputState
import com.eterultimate.eteruee.utils.UiState
import com.eterultimate.eteruee.utils.UpdateInfo
import com.eterultimate.eteruee.utils.UpdateChecker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.uuid.Uuid

internal enum class ChatLoadState { Loading, Ready, Failed }

// A streaming reply changes the conversation on every chunk, but only a move changes its settings.
internal fun Flow<Settings>.forConversation(conversation: Flow<Conversation>): Flow<Settings> =
    combine(this, conversation.map { it.assistantId }.distinctUntilChanged()) { settings, assistantId ->
        if (settings.assistantId == assistantId) settings else settings.copy(assistantId = assistantId)
    }.distinctUntilChanged()

internal data class ChatTarget(val assistantId: Uuid, val modelId: Uuid?) {
    fun accepts(state: ChatLoadState, currentAssistantId: Uuid, settings: Settings, needsModel: Boolean): Boolean {
        if (state != ChatLoadState.Ready || settings.init || currentAssistantId != assistantId) return false
        val assistant = settings.getAssistantById(assistantId) ?: return false
        if (!needsModel) return true
        return modelId != null && modelId == (assistant.chatModelId ?: settings.chatModelId) &&
            settings.findModelById(modelId) != null
    }
}

internal fun ChatInputState.clearIfUnchanged(submitted: ChatDraft): Boolean {
    if (toDraft() != submitted) return false
    clearInput()
    return true
}

class ChatVM(
    id: String,
    private val context: Application,
    private val settingsStore: SettingsStore,
    private val conversationRepo: ConversationRepository,
    private val chatService: ChatService,
    val updateChecker: UpdateChecker,
    private val analytics: FirebaseAnalytics,
    private val filesManager: FilesManager,
    private val favoriteRepository: FavoriteRepository,
    private val draftStore: ChatDraftStore,
    private val appScope: AppScope,
    private val initialAssistantId: Uuid? = null,
) : ViewModel() {
    private val _conversationId: Uuid = Uuid.parse(id)
    val conversation: StateFlow<Conversation> = chatService.getConversationFlow(_conversationId)
    var chatListInitialized by mutableStateOf(false) // 聊天列表是否已经滚动到底部
    var regeneratingNodeId by mutableStateOf<Uuid?>(null)
        private set

    // 聊天输入状态 - 保存在 ViewModel 中避免 TransactionTooLargeException
    val inputState = ChatInputState()

    // 异步任务 (从ChatService获取，响应式)
    val conversationJob: StateFlow<Job?> =
        chatService
            .getGenerationJobStateFlow(_conversationId)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isLoading: StateFlow<Boolean> =
        conversationJob
            .map { it?.isActive == true }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val processingStatus: StateFlow<String?> =
        chatService
            .getProcessingStatusFlow(_conversationId)

    val conversationJobs = chatService
        .getConversationJobs()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    // MCP管理器
    val mcpManager = chatService.mcpManager


    internal var loadState by mutableStateOf(ChatLoadState.Loading)
        private set
    private var savedDraft = ChatDraft()
    private var finalDraftSave: Job? = null

    fun retryLoading() {
        if (loadState != ChatLoadState.Failed) return
        loadState = ChatLoadState.Loading
        syncDraft()
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun syncDraft() = viewModelScope.launch {
        val draft = try {
            chatService.initializeConversation(_conversationId, initialAssistantId, selectAssistant = true)
            draftStore.load(_conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            loadState = ChatLoadState.Failed
            chatService.addError(error, _conversationId)
            return@launch
        }
        if (draft != null) {
            savedDraft = draft
            if (inputState.isEmpty() && !inputState.isEditing()) {
                val id = draft.editingMessageId
                val stale = id != null && conversation.value.getMessageNodeByMessageId(id)
                    ?.messages?.firstOrNull { it.id == id }?.parts != draft.editingParts
                inputState.restoreDraft(if (stale) draft.withoutEditing() else draft)
            }
        }
        loadState = ChatLoadState.Ready
        launch {
            draftStore.deletions.collect {
                if (it == _conversationId) {
                    savedDraft = ChatDraft()
                    inputState.clearInput()
                }
            }
        }
        snapshotFlow { inputState.toDraft() }
            .debounce { if (it.isEmpty()) 0L else 300L }
            .collect { saveDraft(it) }
    }

    private suspend fun saveDraft(draft: ChatDraft) {
        if (draft == savedDraft) return
        try {
            draftStore.save(_conversationId, draft)
            savedDraft = draft
        } catch (error: IOException) {
            chatService.addError(error)
        }
    }

    init {
        // 添加对话引用
        chatService.addConversationReference(_conversationId)

        // 初始化对话
        syncDraft()

        // 记住对话ID, 方便下次启动恢复
        context.writeStringPreference("lastConversationId", _conversationId.toString())
    }

    override fun onCleared() {
        if (loadState == ChatLoadState.Ready) {
            val finalDraft = inputState.toDraft()
            finalDraftSave = appScope.launch { saveDraft(finalDraft) }
        }
        super.onCleared()
        // 移除对话引用
        chatService.removeConversationReference(_conversationId)
    }

    // 用户设置
    val settings: StateFlow<Settings> = settingsStore.settingsFlow
        .forConversation(conversation)
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings.dummy())

    // 错误状态
    val errors: StateFlow<List<ChatError>> = chatService.errors

    fun dismissError(id: Uuid) = chatService.dismissError(id)

    fun clearAllErrors() = chatService.clearAllErrors()

    // 生成完成
    val generationDoneFlow: SharedFlow<Uuid> = chatService.generationDoneFlow

    // 更新设置（基于最新设置做转换后写回，避免 UI 快照过期覆盖并发更新，rikkahub 3462d9ee1）
    fun updateSettings(transform: (Settings) -> Settings): Job {
        return viewModelScope.launch {
            settingsStore.update { current ->
                val newSettings = transform(current)
                checkUserAvatarDelete(current, newSettings)
                newSettings
            }
        }
    }

    // 检查用户头像删除
    private fun checkUserAvatarDelete(oldSettings: Settings, newSettings: Settings) {
        val oldAvatar = oldSettings.displaySetting.userAvatar
        val newAvatar = newSettings.displaySetting.userAvatar

        if (oldAvatar is Avatar.Image && oldAvatar != newAvatar) {
            filesManager.deleteChatFiles(listOf(oldAvatar.url.toUri()))
        }
    }

    // 设置聊天模型
    fun setChatModel(assistant: Assistant, model: Model) {
        viewModelScope.launch {
            settingsStore.update { settings ->
                settings.copy(
                    assistants = settings.assistants.map {
                        if (it.id == assistant.id) {
                            it.copy(
                                chatModelId = model.id
                            )
                        } else {
                            it
                        }
                    })
            }
        }
    }

    // Update checker
    private val _updateState = MutableStateFlow<UiState<UpdateInfo>>(UiState.Idle)
    val updateState = _updateState.asStateFlow()
    private var updateCheckJob: Job? = null

    fun checkForUpdatesIfNeeded() {
        if (_updateState.value is UiState.Success || updateCheckJob?.isActive == true) return
        updateCheckJob = viewModelScope.launch {
            updateChecker.checkUpdate().collect { state ->
                _updateState.value = state
            }
        }
    }

    private var editJob: Job? = null

    internal fun submitInput(target: ChatTarget, answer: Boolean): Boolean {
        val current = conversation.value
        val messageId = inputState.editingMessage
        val needsModel = answer && messageId == null
        if (!target.accepts(loadState, current.assistantId, settingsStore.settingsFlow.value, needsModel)) return false
        if (editJob?.isActive == true || conversationJob.value?.isActive == true) return false
        val content = inputState.getContents()
        if (content.isEmptyInputMessage()) return false
        val submitted = inputState.toDraft()
        if (messageId == null) {
            analytics.logEvent("ai_send_message", null)
            chatService.sendMessage(_conversationId, content, answer, onSaved = { clearSubmittedDraft(submitted) })
        } else {
            if (current.getMessageNodeByMessageId(messageId) == null) return false
            analytics.logEvent("ai_edit_message", null)
            editJob = viewModelScope.launch {
                try {
                    chatService.editMessage(_conversationId, messageId, content)
                    clearSubmittedDraft(submitted)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    chatService.addError(error, _conversationId)
                }
            }
        }
        return true
    }

    private fun clearSubmittedDraft(submitted: ChatDraft) {
        appScope.launch(Dispatchers.Main.immediate) {
            if (!inputState.clearIfUnchanged(submitted)) return@launch
            // A live page persists this change through snapshotFlow. A closed page has no collector.
            finalDraftSave?.let { save ->
                save.join()
                draftStore.clearIfMatches(_conversationId, submitted)
            }
        }
    }

    private fun canGenerate(): Boolean {
        val snapshot = settings.value
        if (snapshot.getAssistantById(snapshot.assistantId) == null) return false
        return ChatTarget(snapshot.assistantId, snapshot.getCurrentChatModel()?.id)
            .accepts(loadState, conversation.value.assistantId, settingsStore.settingsFlow.value, needsModel = true)
    }

    fun handleCompressContext(additionalPrompt: String, targetTokens: Int, keepRecentMessages: Int): Job =
        chatService.compressConversation(_conversationId, additionalPrompt, targetTokens, keepRecentMessages)

    suspend fun forkMessage(message: UIMessage): Conversation {
        return chatService.forkConversationAtMessage(_conversationId, message.id)
    }

    fun deleteMessage(message: UIMessage) {
        viewModelScope.launch {
            chatService.deleteMessage(_conversationId, message)
        }
    }

    fun showDeleteBlockedWhileGeneratingError() {
        chatService.addError(
            error = IllegalStateException("请先停止生成再删除消息"),
            conversationId = _conversationId,
            title = context.getString(R.string.error_title_operation)
        )
    }

    fun regenerateAtMessage(
        message: UIMessage,
        regenerateAssistantMsg: Boolean = true
    ) {
        if (!canGenerate()) return
        analytics.logEvent("ai_regenerate_at_message", null)
        regeneratingNodeId = if (message.role == com.eterultimate.eteruee.ai.core.MessageRole.ASSISTANT && regenerateAssistantMsg) {
            conversation.value.getMessageNodeByMessage(message)?.id
        } else {
            null
        }
        chatService.regenerateAtMessage(_conversationId, message, regenerateAssistantMsg)
    }

    fun clearRegeneratingNode() {
        regeneratingNodeId = null
    }

    fun handleToolApproval(
        toolCallId: String,
        approved: Boolean,
        reason: String = ""
    ) {
        if (!canGenerate()) return
        analytics.logEvent("ai_tool_approval", null)
        chatService.handleToolApproval(_conversationId, toolCallId, approved, reason)
    }

    fun handleToolAnswer(
        toolCallId: String,
        answer: String,
    ) {
        if (!canGenerate()) return
        analytics.logEvent("ai_tool_answer", null)
        chatService.handleToolApproval(_conversationId, toolCallId, approved = true, answer = answer)
    }

    fun stopGeneration() {
        viewModelScope.launch {
            chatService.stopGeneration(_conversationId)
        }
    }

    fun saveConversationAsync() {
        viewModelScope.launch {
            chatService.saveConversation(_conversationId, conversation.value)
        }
    }

    fun updateTitle(title: String) {
        viewModelScope.launch {
            val updatedConversation = conversation.value.copy(title = title)
            chatService.saveConversation(_conversationId, updatedConversation)
        }
    }

    fun deleteConversation(conversation: Conversation): Job =
        viewModelScope.launch {
            chatService.deleteConversation(conversation.id)
        }

    fun updatePinnedStatus(conversation: Conversation) {
        viewModelScope.launch {
            conversationRepo.togglePinStatus(conversation.id)
        }
    }

    // Drawer rows contain previews only. A failed full read must never become an empty conversation.
    private suspend fun readConversation(id: Uuid): Conversation? {
        return try {
            conversationRepo.getConversationById(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            chatService.addError(error, id)
            null
        }
    }

    fun moveConversationToAssistant(conversation: Conversation, targetAssistantId: Uuid) {
        viewModelScope.launch {
            if (loadState != ChatLoadState.Ready || conversationJobs.value[conversation.id]?.isActive == true ||
                settingsStore.settingsFlow.value.getAssistantById(targetAssistantId) == null) return@launch
            val conversationFull = if (conversation.id == _conversationId) {
                this@ChatVM.conversation.value
            } else {
                readConversation(conversation.id) ?: return@launch
            }
            // 文件夹是助手内分组，切换助手后原文件夹在新助手下不可见，需清空归属避免会话丢失
            val updatedConversation = conversationFull.copy(
                assistantId = targetAssistantId,
                folderId = null,
            )
            if (conversation.id == _conversationId) {
                if (updatedConversation.newConversation && updatedConversation.messageNodes.isEmpty()) {
                    chatService.updateConversationState(_conversationId) { updatedConversation }
                } else {
                    chatService.saveConversation(_conversationId, updatedConversation)
                }
                settingsStore.updateAssistant(targetAssistantId)
            } else {
                conversationRepo.updateConversation(updatedConversation)
            }
        }
    }

    fun translateMessage(message: UIMessage, targetLanguage: Locale) {
        chatService.translateMessage(_conversationId, message, targetLanguage)
    }

    fun generateTitle(conversation: Conversation, force: Boolean = false) {
        viewModelScope.launch {
            val conversationFull = readConversation(conversation.id) ?: return@launch
            chatService.generateTitle(conversation.id, conversationFull, force)
        }
    }

    fun generateSuggestion(conversation: Conversation) {
        viewModelScope.launch {
            chatService.generateSuggestion(conversation.id, conversation)
        }
    }

    fun clearTranslationField(messageId: Uuid) {
        chatService.clearTranslationField(_conversationId, messageId)
    }

    fun updateConversation(newConversation: Conversation) {
        chatService.updateConversationState(_conversationId) {
            newConversation
        }
    }

    fun toggleMessageFavorite(node: MessageNode) {
        viewModelScope.launch {
            val currentlyFavorited = favoriteRepository.isNodeFavorited(_conversationId, node.id)
            if (currentlyFavorited) {
                favoriteRepository.removeNodeFavorite(_conversationId, node.id)
            } else {
                favoriteRepository.addNodeFavorite(
                    NodeFavoriteTarget(
                        conversationId = _conversationId,
                        conversationTitle = conversation.value.title,
                        nodeId = node.id,
                        node = node
                    )
                )
            }

            chatService.updateConversationState(_conversationId) { currentConversation ->
                currentConversation.copy(
                    messageNodes = currentConversation.messageNodes.map { existingNode ->
                        if (existingNode.id == node.id) {
                            existingNode.copy(isFavorite = !currentlyFavorited)
                        } else {
                            existingNode
                        }
                    }
                )
            }
        }
    }

}
