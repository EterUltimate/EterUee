package com.eterultimate.eteruee.ui.pages.home

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.Screen
import com.eterultimate.eteruee.data.model.Assistant
import com.eterultimate.eteruee.data.model.Conversation
import com.eterultimate.eteruee.data.repository.ConversationRepository
import com.eterultimate.eteruee.service.ChatService
import com.eterultimate.eteruee.ui.components.nav.BackButton
import com.eterultimate.eteruee.ui.components.ui.EterUeeConfirmDialog
import com.eterultimate.eteruee.ui.components.ui.UIAvatar
import com.eterultimate.eteruee.ui.context.LocalNavController
import com.eterultimate.eteruee.ui.context.LocalSettings
import com.eterultimate.eteruee.utils.navigateToChatPage
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.BubbleChat
import me.rerere.hugeicons.stroke.GlobalSearch
import me.rerere.hugeicons.stroke.LookTop
import me.rerere.hugeicons.stroke.Pin
import me.rerere.hugeicons.stroke.Settings03
import org.koin.compose.koinInject

@Composable
fun HomePage(modifier: Modifier = Modifier) {
    val nav = LocalNavController.current
    val settings = LocalSettings.current
    val repository = koinInject<ConversationRepository>()
    val service = koinInject<ChatService>()
    val scope = rememberCoroutineScope()
    val chats = remember(repository) { repository.getAllConversationsPaging() }.collectAsLazyPagingItems()
    val jobs by remember(service) { service.getConversationJobs() }.collectAsStateWithLifecycle(emptyMap())
    val assistants = remember(settings.assistants) { settings.assistants.associateBy { it.id } }
    val chatList = rememberLazyListState()
    val assistantList = rememberLazyListState()
    var assistantTab by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var deletion by remember { mutableStateOf<Conversation?>(null) }
    val chatsLabel = stringResource(R.string.home_page_tab_conversations)
    val assistantsLabel = stringResource(R.string.home_page_tab_assistants)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(if (assistantTab) assistantsLabel else chatsLabel) },
                actions = {
                    IconButton(onClick = { nav.navigate(Screen.MessageSearch) }) {
                        Icon(HugeIcons.GlobalSearch, stringResource(R.string.history_page_search_messages))
                    }
                    IconButton(onClick = { nav.navigate(Screen.Profile) }) {
                        Icon(HugeIcons.Settings03, stringResource(R.string.profile_page_tools))
                    }
                }
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(shape = CircleShape, tonalElevation = 4.dp) {
                    Row(Modifier.padding(4.dp)) {
                        FilledTonalIconToggleButton(checked = !assistantTab, onCheckedChange = { assistantTab = false }) {
                            BadgedBox(badge = { if (jobs.isNotEmpty()) Badge { Text(jobs.size.toString()) } }) {
                                Icon(HugeIcons.BubbleChat, chatsLabel)
                            }
                        }
                        FilledTonalIconToggleButton(checked = assistantTab, onCheckedChange = { assistantTab = true }) {
                            Icon(HugeIcons.LookTop, assistantsLabel)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                FloatingActionButton(onClick = { picking = true }) {
                    Icon(HugeIcons.Add01, stringResource(R.string.chat_page_new_chat))
                }
            }
        }
    ) { padding ->
        if (assistantTab) {
            LazyColumn(Modifier.padding(padding), state = assistantList) {
                item {
                    TextButton(onClick = { nav.navigate(Screen.Assistant) }) {
                        Text(stringResource(R.string.assistant_page_title))
                    }
                }
                items(settings.assistants, key = { it.id.toString() }) { assistant ->
                    AssistantRow(assistant, onClick = { navigateToChatPage(nav, assistantId = assistant.id) }) {
                        IconButton(onClick = { nav.navigate(Screen.AssistantDetail(assistant.id.toString())) }) {
                            Icon(HugeIcons.Settings03, stringResource(R.string.assistant_page_title))
                        }
                    }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding), state = chatList) {
                when (chats.loadState.refresh) {
                    is LoadState.Error -> item {
                        TextButton(onClick = { chats.retry() }) { Text(stringResource(R.string.chat_page_voice_retry)) }
                    }
                    is LoadState.Loading -> if (chats.itemCount == 0) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else -> if (chats.itemCount == 0) item {
                        Text(stringResource(R.string.home_page_empty_hint), Modifier.padding(24.dp))
                    }
                }
                items(chats.itemCount, key = chats.itemKey { it.id.toString() }) { index ->
                    val chat = chats[index] ?: return@items
                    val assistant = assistants[chat.assistantId]
                    val name = assistant?.name?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.assistant_page_default_assistant)
                    var showMenu by remember { mutableStateOf(false) }
                    val selected = nav.currentChat?.id == chat.id.toString()
                    Box {
                        ListItem(
                            modifier = Modifier.combinedClickable(
                                onClick = { if (!selected) navigateToChatPage(nav, chat.id) },
                                onLongClick = { showMenu = true }
                            ),
                            colors = ListItemDefaults.colors(
                                containerColor = when {
                                    selected -> MaterialTheme.colorScheme.secondaryContainer
                                    chat.isPinned -> MaterialTheme.colorScheme.surfaceContainerLow
                                    else -> MaterialTheme.colorScheme.surface
                                }
                            ),
                            leadingContent = {
                                if (assistant != null) UIAvatar(name, assistant.avatar, Modifier.size(42.dp))
                            },
                            headlineContent = {
                                Text(chat.title.ifBlank { name }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                val preview = if (chat.id in jobs) stringResource(R.string.home_page_replying)
                                else chat.preview
                                Text(listOf(name, preview).filter { it.isNotBlank() }.joinToString(" · "),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        DateUtils.getRelativeTimeSpanString(chat.updateAt.toEpochMilli()).toString(),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    if (chat.isPinned) Icon(HugeIcons.Pin, null, Modifier.size(14.dp))
                                }
                            }
                        )
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(if (chat.isPinned) R.string.history_page_unpin else R.string.history_page_pin)) },
                                onClick = {
                                    showMenu = false
                                    scope.launch { repository.togglePinStatus(chat.id) }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_page_regenerate_title)) },
                                onClick = {
                                    showMenu = false
                                    scope.launch {
                                        repository.getConversationById(chat.id)?.let {
                                            service.generateTitle(it.id, it, force = true)
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.delete)) },
                                onClick = { showMenu = false; deletion = chat }
                            )
                        }
                    }
                }
            }
        }
    }
    if (picking) {
        ModalBottomSheet(onDismissRequest = { picking = false }) {
            Text(stringResource(R.string.home_page_choose_assistant), Modifier.padding(16.dp),
                style = MaterialTheme.typography.titleMedium)
            LazyColumn {
                items(settings.assistants, key = { it.id.toString() }) { assistant ->
                    AssistantRow(assistant, onClick = {
                        picking = false
                        navigateToChatPage(nav, assistantId = assistant.id)
                    })
                }
            }
        }
    }
    deletion?.let { chat ->
        EterUeeConfirmDialog(
            show = true,
            title = stringResource(R.string.confirm_delete),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onDismiss = { deletion = null },
            onConfirm = {
                deletion = null
                scope.launch {
                    service.deleteConversation(chat.id)
                    if (nav.currentChat?.id == chat.id.toString()) nav.popBackStack()
                }
            }
        ) { Text(chat.title.ifBlank { chat.preview }) }
    }
}

@Composable
private fun AssistantRow(assistant: Assistant, onClick: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    val name = assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { UIAvatar(name, assistant.avatar, Modifier.size(42.dp)) },
        headlineContent = { Text(name) },
        trailingContent = trailing
    )
}

@Composable
fun ProfilePage() {
    val nav = LocalNavController.current
    val display = LocalSettings.current.displaySetting
    val options = listOf(
        R.string.history_page_title to Screen.History,
        R.string.favorite_page_title to Screen.Favorite,
        R.string.stats_page_title to Screen.Stats,
        R.string.backup_page_title to Screen.Backup,
        R.string.imggen_page_title to Screen.ImageGen,
        R.string.translator_page_title to Screen.Translator,
        R.string.assistant_page_title to Screen.Assistant,
        R.string.home_roleplay to Screen.RolePlay,
        R.string.settings to Screen.Setting,
    )
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.profile_page_tools)) }, navigationIcon = { BackButton() })
    }) { padding ->
        LazyColumn(contentPadding = padding) {
            item {
                ListItem(
                    leadingContent = { UIAvatar(display.userNickname, display.userAvatar, Modifier.size(52.dp)) },
                    headlineContent = { Text(display.userNickname.ifBlank { "EterUee" }) }
                )
            }
            items(options) { (label, screen) ->
                ListItem(
                    headlineContent = { Text(stringResource(label)) },
                    modifier = Modifier.clickable { nav.navigate(screen) }
                )
            }
        }
    }
}
