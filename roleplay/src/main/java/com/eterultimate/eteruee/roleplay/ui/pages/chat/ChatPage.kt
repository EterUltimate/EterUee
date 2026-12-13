package com.eterultimate.eteruee.roleplay.ui.pages.chat

import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalContext
import com.eterultimate.eteruee.ai.provider.Model
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.eterultimate.eteruee.roleplay.data.model.ChatMessage
import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.roleplay.ui.viewmodel.ChatViewModel
import com.eterultimate.eteruee.roleplay.ui.components.MarkdownText
import com.eterultimate.eteruee.roleplay.ui.components.ChatSettingsDialog
import com.eterultimate.eteruee.roleplay.ui.components.ChatSettings
import org.koin.androidx.compose.koinViewModel
import kotlin.uuid.Uuid

/**
 * 聊天页
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatPage(
    chatId: Uuid,
    onBackClick: () -> Unit,
    onRegenerate: (Int) -> Unit = {},
    onShowBookmarks: () -> Unit = {},  // 新增：显示书签页面回调
    scrollToMessageIndex: Int? = null,  // 新增：滚动到指定消息索引
    defaultModel: Model? = null,
    availableModels: List<Model> = emptyList(),
    viewModel: ChatViewModel = koinViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()

    // 输入框状态
    var inputText by remember { mutableStateOf("") }

    // 设置对话框状态
    var showSettingsDialog by remember { mutableStateOf(false) }

    // 分支选择器状态
    var showBranchMenu by remember { mutableStateOf(false) }

    // 添加书签对话框状态
    var showAddBookmarkDialog by remember { mutableStateOf(false) }
    var bookmarkMessageIndex by remember { mutableStateOf(-1) }
    var bookmarkTitle by remember { mutableStateOf("") }
    var bookmarkNote by remember { mutableStateOf("") }

    // 高亮消息索引（用于书签跳转后的高亮效果）
    var highlightedMessageIndex by remember { mutableStateOf<Int?>(null) }

    // 初始化
    LaunchedEffect(chatId) {
        viewModel.initialize(chatId)
    }

    LaunchedEffect(defaultModel, availableModels) { viewModel.setModels(defaultModel, availableModels.filter { it.type == com.eterultimate.eteruee.ai.provider.ModelType.CHAT }) }
    val context = LocalContext.current
    LaunchedEffect(uiState.completed) {
        if (uiState.completed > 0) {
            android.widget.Toast.makeText(context, "回复已生成", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // Follow the newest item, without forcing a reader back when they load older turns.
    LaunchedEffect(uiState.messages.firstOrNull()?.id) {
        if (uiState.messages.isNotEmpty() && listState.firstVisibleItemIndex <= 1 && scrollToMessageIndex == null) {
            listState.scrollToItem(0)
        }
    }

    // 滚动到指定消息（从书签跳转）
    LaunchedEffect(scrollToMessageIndex) {
        if (scrollToMessageIndex != null && scrollToMessageIndex >= 0 && scrollToMessageIndex < uiState.messages.size) {
            // 设置高亮
            highlightedMessageIndex = scrollToMessageIndex

            // 延迟一下确保列表已渲染
            kotlinx.coroutines.delay(100)
            listState.animateScrollToItem(scrollToMessageIndex)

            // 3秒后取消高亮
            kotlinx.coroutines.delay(3000)
            highlightedMessageIndex = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(uiState.chat?.title ?: "聊天")
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // 分支选择器
                    if (uiState.branches.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { showBranchMenu = true }) {
                                Icon(Icons.Default.AccountTree, contentDescription = "分支")
                            }

                            DropdownMenu(
                                expanded = showBranchMenu,
                                onDismissRequest = { showBranchMenu = false }
                            ) {
                                uiState.branches.forEachIndexed { index, branch ->
                                    val isActive = branch.id == uiState.activeBranchId
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("分支 ${index + 1}")
                                                if (isActive) {
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Icon(
                                                        Icons.Default.Check,
                                                        contentDescription = "当前分支",
                                                        tint = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            viewModel.switchBranch(branch.id)
                                            showBranchMenu = false
                                        }
                                    )
                                }

                                HorizontalDivider()

                                DropdownMenuItem(
                                    text = { Text("新建分支") },
                                    onClick = {
                                        // 从最后一条消息创建新分支
                                        if (uiState.messages.isNotEmpty()) {
                                            viewModel.createBranch(0)
                                        }
                                        showBranchMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // 设置按钮
                    IconButton(onClick = {
                        viewModel.toggleSubagent()
                    }) {
                        Icon(
                            Icons.Default.Bolt,
                            contentDescription = "Subagent",
                            tint = if (uiState.enableSubagent) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                LocalContentColor.current
                            }
                        )
                    }

                    // 设置按钮
                    IconButton(onClick = {
                        showSettingsDialog = true
                    }) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }

                    // 清空对话按钮
                    IconButton(onClick = {
                        viewModel.clearAllMessages()
                    }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "清空对话")
                    }

                    // 书签按钮
                    Box {
                        IconButton(onClick = onShowBookmarks) {
                            Icon(Icons.Default.Bookmark, contentDescription = "书签")
                        }

                        // 书签数量 Badge
                        val bookmarks by viewModel.bookmarks.collectAsState()
                        if (bookmarks.isNotEmpty()) {
                            Text(
                                text = if (bookmarks.size > 99) "99+" else bookmarks.size.toString(),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-4).dp, y = 4.dp)
                                    .background(
                                        MaterialTheme.colorScheme.primary,
                                        shape = androidx.compose.foundation.shape.CircleShape
                                    )
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                // Token 统计显示
                if (uiState.subagentStatus != null) {
                    Text(
                        text = uiState.subagentStatus!!,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                // 输入框
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "约 ${uiState.totalTokens + uiState.currentMessageTokens} tokens",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall
                            )
                            TextButton(
                                onClick = { viewModel.preview(inputText) },
                                enabled = !uiState.isGenerating && !uiState.isLoading
                            ) { Text("预览请求") }
                        }

                        // 输入框行
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("输入消息...") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        if (inputText.isNotBlank() && !uiState.isLoading && !uiState.isGenerating) {
                                            viewModel.sendMessage(inputText)
                                            inputText = ""
                                        }
                                    }
                                ),
                                maxLines = 4,
                                enabled = !uiState.isGenerating && !uiState.isLoading
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            // 发送/停止按钮
                            IconButton(
                                onClick = {
                                    if (uiState.isGenerating) {
                                        // 停止生成
                                        viewModel.stopGeneration()
                                    } else if (inputText.isNotBlank()) {
                                        viewModel.sendMessage(inputText)
                                        inputText = ""
                                    }
                                },
                                enabled = !uiState.isLoading && (inputText.isNotBlank() || uiState.isGenerating)
                            ) {
                                if (uiState.isGenerating) {
                                    Icon(Icons.Default.Stop, contentDescription = "停止")
                                } else {
                                    Icon(Icons.Default.Send, contentDescription = "发送")
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when {
                uiState.isLoading -> {
                    // 加载状态
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                uiState.errorMessage != null -> {
                    // 错误提示
                    Snackbar(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(16.dp),
                        action = {
                            TextButton(onClick = { viewModel.clearError() }) {
                                Text("关闭")
                            }
                        }
                    ) {
                        Text(uiState.errorMessage!!)
                    }
                }
            }

            // 消息列表
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                reverseLayout = true, // 反转布局,最新消息在底部
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(uiState.messages, key = { _, item -> item.id.toString() }) { index, message ->
                    MessageBubble(
                        message = message,
                        messageIndex = index,
                        isStreaming = message.isStreaming,
                        onDelete = { viewModel.deleteMessage(message.id) },
                        onRegenerate = { idx ->
                            // 重新生成消息
                            viewModel.regenerateMessage(message.id)
                        },
                        onEdit = { msgId, content ->
                            viewModel.startEditMessage(msgId, content)
                        },
                        onCreateBranch = { fromIndex ->
                            viewModel.createBranch(fromIndex)
                        },
                        onAddBookmark = { msgIndex ->
                            bookmarkMessageIndex = msgIndex
                            bookmarkTitle = ""
                            bookmarkNote = ""
                            showAddBookmarkDialog = true
                        },
                        onSwipe = { next -> viewModel.swipe(index, next) },
                        highlighted = (index == highlightedMessageIndex)
                    )
                }
                if ((uiState.chat?.messageCount ?: 0) > uiState.messages.size) {
                    item {
                        TextButton(onClick = viewModel::loadEarlier, enabled = !uiState.isLoading && !uiState.isGenerating) {
                            Text("加载更早的消息")
                        }
                    }
                }
            }
        }
    }

    if (uiState.previewing || uiState.previewError != null || uiState.preview != null) {
        RequestInspector(uiState.preview, uiState.lastRequest, uiState.previewError, viewModel::closePreview)
    }

    // 设置对话框
    if (showSettingsDialog) {
        ChatSettingsDialog(
            onDismiss = { showSettingsDialog = false },
            onSave = { settings ->
                viewModel.saveSettings(settings)
                showSettingsDialog = false
            },
            initialSettings = uiState.chat?.generation ?: ChatSettings(),
            availableModels = availableModels.filter { it.type == com.eterultimate.eteruee.ai.provider.ModelType.CHAT },
            checkConnection = viewModel::checkConnection,
            worlds = uiState.worlds,
            presets = uiState.presets
        )
    }

    // 消息编辑对话框
    if (uiState.editingMessageId != null) {
        AlertDialog(
            onDismissRequest = {
                viewModel.cancelEdit()
            },
            title = { Text("编辑消息") },
            text = {
                OutlinedTextField(
                    value = uiState.editContent,
                    onValueChange = viewModel::updateEditContent,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 10,
                    placeholder = { Text("输入消息内容...") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveEditedMessage()
                }) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.cancelEdit()
                }) {
                    Text("取消")
                }
            }
        )
    }

    // 添加书签对话框
    if (showAddBookmarkDialog) {
        AlertDialog(
            onDismissRequest = {
                showAddBookmarkDialog = false
                bookmarkTitle = ""
                bookmarkNote = ""
            },
            title = { Text("添加书签") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = bookmarkTitle,
                        onValueChange = { bookmarkTitle = it },
                        label = { Text("标题（可选）") },
                        placeholder = { Text("输入书签标题") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = bookmarkNote,
                        onValueChange = { bookmarkNote = it },
                        label = { Text("备注（可选）") },
                        placeholder = { Text("输入备注说明") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.addBookmark(bookmarkMessageIndex, bookmarkTitle, bookmarkNote)
                    showAddBookmarkDialog = false
                    bookmarkTitle = ""
                    bookmarkNote = ""
                }) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddBookmarkDialog = false
                    bookmarkTitle = ""
                    bookmarkNote = ""
                }) {
                    Text("取消")
                }
            }
        )
    }
}

/**
 * 消息气泡
 */
@Composable
fun MessageBubble(
    message: ChatMessage,
    messageIndex: Int,
    isStreaming: Boolean,
    onDelete: () -> Unit,
    onRegenerate: (Int) -> Unit = {},
    onEdit: (kotlin.uuid.Uuid, String) -> Unit = { _, _ -> },
    onCreateBranch: (Int) -> Unit = {},
    onAddBookmark: (Int) -> Unit = {},
    onSwipe: (Boolean) -> Unit = {},
    highlighted: Boolean = false  // 新增：高亮状态
) {
    val isUser = message.role == MessageRole.USER
    var showMenu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Card(
            colors = if (highlighted) {
                // 高亮状态：使用黄色边框和背景
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.3f)
                )
            } else if (isUser) {
                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            } else {
                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            },
            border = if (highlighted) {
                androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            } else null,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .pointerInput(message.id, isStreaming) {
                    // 长按显示菜单
                    if (!isStreaming) detectTapGestures(
                        onLongPress = { showMenu = true }
                    )
                }
        ) {
            Column(
                modifier = Modifier.padding(12.dp)
            ) {
                // 消息内容 - 使用 Markdown 渲染
                MarkdownText(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    enableCodeHighlight = true,
                    showCopyButton = !isUser // 仅助手消息显示复制按钮
                )

                // 流式指示器
                if (isStreaming) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "生成中...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }

                if (message.swipeAlternatives.isNotEmpty() && !isStreaming) {
                    Row {
                        TextButton(onClick = { onSwipe(false) }) { Text("上一条") }
                        TextButton(onClick = { onSwipe(true) }) { Text("下一条") }
                    }
                }

                // 消息操作(仅助手消息)
                if (!isUser && !isStreaming) {
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(onClick = { onRegenerate(messageIndex) }) {
                            Icon(Icons.Default.Refresh, contentDescription = "重新生成", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("重新生成", style = MaterialTheme.typography.labelSmall)
                        }

                        TextButton(onClick = onDelete) {
                            Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("删除", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // 消息操作菜单（长按触发）
        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false }
        ) {
            // 编辑消息（所有消息都可编辑）
            DropdownMenuItem(
                text = { Text("编辑") },
                onClick = {
                    showMenu = false
                    onEdit(message.id, message.content)
                },
                leadingIcon = {
                    Icon(Icons.Default.Edit, contentDescription = null)
                }
            )

            // 从此处新建分支
            DropdownMenuItem(
                text = { Text("从此处新建分支") },
                onClick = {
                    showMenu = false
                    onCreateBranch(messageIndex)
                },
                leadingIcon = {
                    Icon(Icons.Default.AccountTree, contentDescription = null)
                }
            )

            // 添加书签
            DropdownMenuItem(
                text = { Text("添加书签") },
                onClick = {
                    showMenu = false
                    onAddBookmark(messageIndex)
                },
                leadingIcon = {
                    Icon(Icons.Default.Bookmark, contentDescription = null)
                }
            )

            // 重新生成（仅助手消息）
            if (!isUser && !isStreaming) {
                DropdownMenuItem(
                    text = { Text("重新生成") },
                    onClick = {
                        showMenu = false
                        onRegenerate(messageIndex)
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                    }
                )
            }

            HorizontalDivider()

            // 删除消息
            DropdownMenuItem(
                text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                onClick = {
                    showMenu = false
                    onDelete()
                },
                leadingIcon = {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                }
            )
        }
    }
}
