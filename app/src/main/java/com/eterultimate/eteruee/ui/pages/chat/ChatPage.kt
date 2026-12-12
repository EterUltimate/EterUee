package com.eterultimate.eteruee.ui.pages.chat

import android.net.Uri
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.eterultimate.eteruee.data.datastore.ChatScrollMode
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.width
import com.eterultimate.eteruee.ui.pages.home.HomePage
import com.eterultimate.eteruee.ui.components.nav.BackButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.currentWindowDpSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dokar.sonner.ToastType
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.LeftToRightListBullet
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.hugeicons.stroke.MessageAdd01
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.data.datastore.Settings
import com.eterultimate.eteruee.data.datastore.findProvider
import com.eterultimate.eteruee.data.datastore.getAssistantById
import com.eterultimate.eteruee.data.datastore.getCurrentChatModel
import com.eterultimate.eteruee.data.files.FilesManager
import com.eterultimate.eteruee.data.model.Conversation
import com.eterultimate.eteruee.service.ChatError
import com.eterultimate.eteruee.ui.components.ai.ChatInput
import com.eterultimate.eteruee.ui.context.LocalNavController
import com.eterultimate.eteruee.ui.context.LocalSettings
import com.eterultimate.eteruee.ui.context.LocalToaster
import com.eterultimate.eteruee.ui.context.Navigator
import com.eterultimate.eteruee.ui.hooks.ChatInputState
import com.eterultimate.eteruee.ui.hooks.EditStateContent
import com.eterultimate.eteruee.ui.hooks.useEditState
import com.eterultimate.eteruee.utils.base64Decode
import com.eterultimate.eteruee.utils.navigateToChatPage
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.uuid.Uuid

@Composable
fun ChatPage(id: Uuid, text: String?, files: List<Uri>, nodeId: Uuid? = null, assistantId: Uuid? = null) {
    val vm: ChatVM = koinViewModel(
        parameters = {
            parametersOf(id.toString(), assistantId)
        }
    )
    val filesManager: FilesManager = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()

    val scopedSettings by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    if (vm.loadState != ChatLoadState.Ready || scopedSettings.init) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (vm.loadState == ChatLoadState.Failed) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("会话加载失败，消息和草稿已保留")
                    TextButton(onClick = vm::retryLoading) { Text("重试") }
                    TextButton(onClick = { navigateToChatPage(navController) }) {
                        Text(stringResource(R.string.chat_page_new_conversation))
                    }
                }
            } else {
                CircularProgressIndicator()
            }
        }
        return
    }
    // The two StateFlows may be collected one frame apart when moving a conversation.
    val setting = if (scopedSettings.assistantId == conversation.assistantId) {
        scopedSettings
    } else {
        scopedSettings.copy(assistantId = conversation.assistantId)
    }
    val drawerSettings = if (setting.getAssistantById(conversation.assistantId) == null) {
        LocalSettings.current
    } else setting
    val isLoading by vm.isLoading.collectAsStateWithLifecycle()
    val regeneratingNodeId = vm.regeneratingNodeId
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
    val errors by vm.errors.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    // Handle back press when drawer is open
    BackHandler(enabled = drawerState.isOpen) {
        scope.launch {
            drawerState.close()
        }
    }

    // Clear input focus so popup transitions cannot reopen the keyboard.
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            focusManager.clearFocus(force = true)
            softwareKeyboardController?.hide()
        }
    }

    LaunchedEffect(isLoading) {
        if (!isLoading) {
            vm.clearRegeneratingNode()
        }
    }

    val windowAdaptiveInfo = currentWindowDpSize()
    val isBigScreen =
        if (navController.isImMode) windowAdaptiveInfo.width >= 840.dp
        else windowAdaptiveInfo.width > windowAdaptiveInfo.height && windowAdaptiveInfo.width >= 1100.dp

    // 进入大屏（永久抽屉）模式时重置抽屉状态为关闭，
    // 避免从横屏旋转回竖屏后，模态抽屉残留为打开状态且无法关闭（#1304）
    LaunchedEffect(isBigScreen) {
        if (isBigScreen && drawerState.isOpen) {
            drawerState.close()
        }
    }

    val inputState = vm.inputState

    // 初始化输入状态（处理传入的 files 和 text 参数）
    var sharedContentApplied by rememberSaveable(id.toString(), files, text) { mutableStateOf(false) }
    LaunchedEffect(id, files, text) {
        if (sharedContentApplied) return@LaunchedEffect
        if (files.isNotEmpty()) {
            val localFiles = filesManager.createChatFilesByContents(files)
            val contentTypes = files.mapNotNull { file ->
                filesManager.getFileMimeType(file)
            }
            val parts = buildList {
                localFiles.forEachIndexed { index, file ->
                    val type = contentTypes.getOrNull(index)
                    if (type?.startsWith("image/") == true) {
                        add(UIMessagePart.Image(url = file.toString()))
                    } else if (type?.startsWith("video/") == true) {
                        add(UIMessagePart.Video(url = file.toString()))
                    } else if (type?.startsWith("audio/") == true) {
                        add(UIMessagePart.Audio(url = file.toString()))
                    }
                }
            }
            inputState.messageContent = inputState.messageContent + parts
        }
        text?.base64Decode()?.let { decodedText ->
            if (decodedText.isNotEmpty()) {
                inputState.appendText(decodedText)
            }
        }
        sharedContentApplied = true
    }

    val chatListState = rememberLazyListState()
    LaunchedEffect(nodeId, conversation.messageNodes.size) {
        if (!vm.chatListInitialized && conversation.messageNodes.isNotEmpty()) {
            if (nodeId != null) {
                val index = conversation.messageNodes.indexOfFirst { it.id == nodeId }
                if (index >= 0) {
                    chatListState.scrollToItem(index)
                }
            } else {
                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
            }
            vm.chatListInitialized = true
        }
    }

    when {
        isBigScreen -> {
            PermanentNavigationDrawer(
                drawerContent = {
                    if (navController.isImMode) HomePage(Modifier.width(340.dp)) else ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = drawerSettings
                    )
                }
            ) {
                ChatPageContent(
                    inputState = inputState,
                    isLoading = isLoading,
                    regeneratingNodeId = regeneratingNodeId,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    bigScreen = true,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
        }

        else -> {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = !navController.isImMode,
                drawerContent = {
                    if (!navController.isImMode) ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = drawerSettings
                    )
                }
            ) {
                ChatPageContent(
                    inputState = inputState,
                    isLoading = isLoading,
                    regeneratingNodeId = regeneratingNodeId,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    bigScreen = false,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
            BackHandler(drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }
        }
    }
}

@Composable
private fun ChatPageContent(
    inputState: ChatInputState,
    isLoading: Boolean,
    regeneratingNodeId: Uuid?,
    processingStatus: String? = null,
    setting: Settings,
    bigScreen: Boolean,
    conversation: Conversation,
    drawerState: DrawerState,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
    errors: List<ChatError>,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
) = CompositionLocalProvider(LocalSettings provides setting) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val assistant = setting.getAssistantById(conversation.assistantId)
    val currentChatModel = assistant?.let { setting.getCurrentChatModel() }
    var previewMode by rememberSaveable(conversation.id) { mutableStateOf(false) }
    var exportRequested by remember(conversation.id) { mutableStateOf(false) }
    val scrollAnchor = remember(conversation.id, setting.displaySetting.chatScrollMode) {
        ChatScrollAnchorState(followReply = setting.displaySetting.chatScrollMode == ChatScrollMode.FOLLOW_REPLY)
    }
    BackHandler(enabled = previewMode) { previewMode = false }
    val hazeState = rememberHazeState()

    fun submitInput(answer: Boolean) {
        val editing = inputState.isEditing()
        if (answer && !editing && currentChatModel == null) {
            toaster.show("请先选择模型", type = ToastType.Error)
            return
        }
        val target = ChatTarget(conversation.assistantId, currentChatModel?.id)
        if (!vm.submitInput(target, answer)) return
        if (!editing) {
            previewMode = false
            scrollAnchor.anchorNextUserMessage(conversation.messageNodes)
        }
    }

    if (assistant != null) TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        if (assistant != null) AssistantBackground(setting = setting)
        Scaffold(
            topBar = {
                TopBar(
                    settings = setting,
                    conversation = conversation,
                    bigScreen = bigScreen,
                    drawerState = drawerState,
                    previewMode = previewMode,
                    navController = navController,
                    onNewChat = {
                        navigateToChatPage(navController, assistantId = assistant?.id)
                    },
                    onClickMenu = {
                        previewMode = !previewMode
                    },
                    onExport = {
                        previewMode = false
                        exportRequested = true
                    },
                    onUpdateTitle = {
                        vm.updateTitle(it)
                    }
                )
            },
            bottomBar = {
                if (assistant == null) {
                    MissingAssistantBar(setting, isLoading) { vm.moveConversationToAssistant(conversation, it) }
                } else ChatInput(
                    state = inputState,
                    loading = isLoading,
                    settings = setting,
                    conversation = conversation,
                    mcpManager = vm.mcpManager,
                    hazeState = hazeState,
                    onCancelClick = {
                        vm.stopGeneration()
                    },
                    enableSearch = assistant.enableWebSearch,
                    onToggleSearch = {
                        vm.updateSettings { settings ->
                            settings.copy(
                                assistants = settings.assistants.map { assistant ->
                                    if (assistant.id == conversation.assistantId) {
                                        assistant.copy(enableWebSearch = !assistant.enableWebSearch)
                                    } else {
                                        assistant
                                    }
                                }
                            )
                        }
                    },
                    enableSubagent = setting.enableSubagent,
                    onToggleSubagent = { enabled ->
                        vm.updateSettings { settings ->
                            settings.copy(enableSubagent = enabled)
                        }
                    },
                    onSendClick = { submitInput(answer = true) },
                    onLongSendClick = { submitInput(answer = false) },
                    onUpdateChatModel = {
                        vm.setChatModel(assistant = assistant, model = it)
                    },
                    onUpdateAssistant = {
                        vm.updateSettings { settings ->
                            settings.copy(
                                assistants = settings.assistants.map { assistant ->
                                    if (assistant.id == it.id) {
                                        it
                                    } else {
                                        assistant
                                    }
                                }
                            )
                        }
                    },
                    onUpdateConversation = {
                        vm.updateConversation(it)
                        vm.saveConversationAsync()
                    },
                    onUpdateSearchService = { index ->
                        vm.updateSettings { it.copy(
                                searchServiceSelected = index
                            ) }
                    },
                    onCompressContext = { additionalPrompt, targetTokens, keepRecentMessages ->
                        vm.handleCompressContext(additionalPrompt, targetTokens, keepRecentMessages)
                    },
                )
            },
            containerColor = Color.Transparent,
        ) { innerPadding ->
            ChatList(
                innerPadding = innerPadding,
                conversation = conversation,
                state = chatListState,
                onPreviewModeChange = { previewMode = it },
                scrollAnchor = scrollAnchor,
                exportRequested = exportRequested,
                onExportHandled = { exportRequested = false },
                loading = isLoading,
                loadingNodeId = regeneratingNodeId,
                processingStatus = processingStatus,
                previewMode = previewMode,
                settings = setting,
                hazeState = hazeState,
                errors = errors,
                onDismissError = onDismissError,
                onClearAllErrors = onClearAllErrors,
                onRegenerate = {
                    if (assistant == null) return@ChatList
                    scrollAnchor.anchorTurnOf(conversation.messageNodes, it.id)
                    vm.regenerateAtMessage(it)
                },
                onEdit = {
                    if (assistant == null) return@ChatList
                    inputState.editingMessage = it.id
                    inputState.setContents(it.parts)
                },
                onForkMessage = {
                    scope.launch {
                        val fork = vm.forkMessage(message = it)
                        navigateToChatPage(navController, chatId = fork.id)
                    }
                },
                onDelete = {
                    if (isLoading) {
                        vm.showDeleteBlockedWhileGeneratingError()
                    } else {
                        vm.deleteMessage(it)
                    }
                },
                onUpdateMessage = { newNode ->
                    vm.updateConversation(
                        conversation.copy(
                            messageNodes = conversation.messageNodes.map { node ->
                                if (node.id == newNode.id) {
                                    newNode
                                } else {
                                    node
                                }
                            }
                        ))
                    vm.saveConversationAsync()
                },
                onClickSuggestion = { suggestion ->
                    if (assistant == null) return@ChatList
                    inputState.editingMessage = null
                    inputState.setMessageText(suggestion)
                },
                onTranslate = { message, locale ->
                    vm.translateMessage(message, locale)
                },
                onClearTranslation = { message ->
                    vm.clearTranslationField(message.id)
                },
                onJumpToMessage = { index ->
                    previewMode = false
                    scope.launch {
                        chatListState.requestScrollToItem(index)
                    }
                },
                onToolApproval = { toolCallId, approved, reason ->
                    vm.handleToolApproval(toolCallId, approved, reason)
                },
                onToolAnswer = { toolCallId, answer ->
                    vm.handleToolAnswer(toolCallId, answer)
                },
                onToggleFavorite = { node ->
                    vm.toggleMessageFavorite(node)
                },
                onConversationSystemPromptChange = { newPrompt ->
                    vm.updateConversation(conversation.copy(customSystemPrompt = newPrompt))
                    vm.saveConversationAsync()
                },
            )
        }
    }
}

@Composable
private fun MissingAssistantBar(settings: Settings, loading: Boolean, move: (Uuid) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("原助手已不存在。请选择其他助手后继续对话。")
            Box {
                TextButton(onClick = { expanded = true }, enabled = !loading) {
                    Text(stringResource(R.string.chat_page_move_to_assistant))
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    settings.assistants.forEach { assistant ->
                        DropdownMenuItem(
                            text = { Text(assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }) },
                            onClick = { expanded = false; move(assistant.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    settings: Settings,
    conversation: Conversation,
    drawerState: DrawerState,
    bigScreen: Boolean,
    previewMode: Boolean,
    navController: Navigator,
    onClickMenu: () -> Unit,
    onNewChat: () -> Unit,
    onExport: () -> Unit,
    onUpdateTitle: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val titleState = useEditState<String> {
        onUpdateTitle(it)
    }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            if (!bigScreen && LocalNavController.current.isImMode) {
                BackButton()
            } else if (!bigScreen) {
                IconButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        keyboard?.hide()
                        scope.launch { drawerState.open() }
                    }
                ) {
                    Icon(HugeIcons.Menu03, stringResource(R.string.chat_page_open_conversation_list))
                }
            }
        },
        title = {
            val editTitleWarning = stringResource(R.string.chat_page_edit_title_warning)
            Surface(
                onClick = {
                    if (conversation.messageNodes.isNotEmpty()) {
                        titleState.open(conversation.title)
                    } else {
                        toaster.show(editTitleWarning, type = ToastType.Warning)
                    }
                },
                color = Color.Transparent,
            ) {
                Column {
                    val assistant = settings.getAssistantById(conversation.assistantId)
                    val model = assistant?.let { settings.getCurrentChatModel() }
                    val provider = model?.findProvider(providers = settings.providers, checkOverwrite = false)
                    Text(
                        text = conversation.title.ifBlank { stringResource(R.string.chat_page_new_chat) },
                        maxLines = 1,
                        style = MaterialTheme.typography.bodyMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (assistant != null && model != null && provider != null) {
                        Text(
                            text = "${assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }} / ${model.displayName} (${provider.name})",
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                            color = LocalContentColor.current.copy(0.65f),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 8.sp,
                            )
                        )
                    }
                }
            }
        },
        actions = {
            var menuOpen by remember { mutableStateOf(false) }
            Surface(
                modifier = Modifier.padding(end = 8.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 2.dp,
            ) {
                Row {
                    IconButton(onClick = onNewChat) {
                        Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_conversation))
                    }
                    Box {
                        IconButton(onClick = { if (previewMode) onClickMenu() else menuOpen = true }) {
                            Icon(if (previewMode) HugeIcons.Cancel01 else HugeIcons.LeftToRightListBullet,
                                stringResource(if (previewMode) R.string.cancel else R.string.more_options))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_page_conversation_map)) },
                                enabled = conversation.messageNodes.isNotEmpty(),
                                onClick = { menuOpen = false; onClickMenu() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.export_title)) },
                                enabled = conversation.messageNodes.isNotEmpty(),
                                onClick = { menuOpen = false; onExport() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_roleplay)) },
                                onClick = {
                                    menuOpen = false
                                    navController.navigate(com.eterultimate.eteruee.Screen.RolePlay)
                                },
                            )
                        }
                    }
                }
            }
        },
    )
    titleState.EditStateContent { title, onUpdate ->
        AlertDialog(
            onDismissRequest = {
                titleState.dismiss()
            },
            title = {
                Text(stringResource(R.string.chat_page_edit_title))
            },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = onUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        titleState.confirm()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        titleState.dismiss()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_cancel))
                }
            }
        )
    }
}
