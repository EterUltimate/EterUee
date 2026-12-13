package com.eterultimate.eteruee.ui.pages.home

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.insertSeparators
import androidx.paging.map
import com.eterultimate.eteruee.AppScope
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.Screen
import com.eterultimate.eteruee.data.datastore.findModelById
import com.eterultimate.eteruee.data.model.Assistant
import com.eterultimate.eteruee.data.model.Avatar
import com.eterultimate.eteruee.data.model.Conversation
import com.eterultimate.eteruee.data.model.Tag
import com.eterultimate.eteruee.data.repository.ConversationRepository
import com.eterultimate.eteruee.service.ChatService
import com.eterultimate.eteruee.ui.components.nav.BackButton
import com.eterultimate.eteruee.ui.components.ui.EterUeeConfirmDialog
import com.eterultimate.eteruee.ui.components.ui.UIAvatar
import com.eterultimate.eteruee.ui.context.LocalNavController
import com.eterultimate.eteruee.ui.context.LocalSettings
import com.eterultimate.eteruee.ui.pages.chat.ConversationListItem
import com.eterultimate.eteruee.utils.navigateToChatPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.BubbleChat
import me.rerere.hugeicons.stroke.Edit03
import me.rerere.hugeicons.stroke.GlobalSearch
import me.rerere.hugeicons.stroke.LookTop
import me.rerere.hugeicons.stroke.Pin
import me.rerere.hugeicons.stroke.Settings03
import org.koin.compose.koinInject

@Composable
fun HomePage(modifier: Modifier = Modifier) {
    // ChatPage already gives us a 340 dp drawer when a chat is open.
    // Match its width when showing the wide-screen empty detail pane.
    BoxWithConstraints(modifier.fillMaxSize()) {
        val showPlaceholder = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize()) {
            HomeList(if (showPlaceholder) Modifier.width(340.dp) else Modifier.fillMaxWidth())
            if (showPlaceholder) {
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.home_page_detail_placeholder),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeList(modifier: Modifier) {
    val nav = LocalNavController.current
    val settings = LocalSettings.current
    val repository = koinInject<ConversationRepository>()
    val service = koinInject<ChatService>()
    val appScope = koinInject<AppScope>()
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    val today by produceState(LocalDate.now(zone), zone) {
        while (true) {
            val now = ZonedDateTime.now(zone)
            value = now.toLocalDate()
            delay(Duration.between(now, value.plusDays(1).atStartOfDay(zone)).toMillis().coerceAtLeast(1))
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    val use24Hours = DateFormat.is24HourFormat(LocalContext.current)
    val time = remember(locale, use24Hours) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (use24Hours) "Hm" else "hm"), locale)
    }
    val monthDay = remember(locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)
    }
    val fullDate = remember(locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMd"), locale)
    }
    val chats = remember(repository, zone, locale, today.year) {
        repository.getAllConversationsPaging().map { page ->
            page.map { ConversationListItem.Item(it) }
                .insertSeparators<ConversationListItem.Item, ConversationListItem> { before, after ->
                    val next = after?.conversation ?: return@insertSeparators null
                    if (next.isPinned) {
                        return@insertSeparators if (before == null) ConversationListItem.PinnedHeader else null
                    }
                    val date = next.updateAt.atZone(zone).toLocalDate()
                    val previous = before?.conversation
                    if (previous == null || previous.isPinned || previous.updateAt.atZone(zone).toLocalDate() != date) {
                        ConversationListItem.DateHeader(date, date.format(if (date.year == today.year) monthDay else fullDate))
                    } else null
                }
        }
    }.collectAsLazyPagingItems()
    val jobs by remember(service) { service.getConversationJobs() }.collectAsStateWithLifecycle(emptyMap())
    val assistants = remember(settings.assistants) { settings.assistants.associateBy { it.id } }
    val chatList = rememberLazyListState()
    val assistantGrid = rememberLazyGridState()
    var selectedTags by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val visibleAssistants = remember(settings.assistants, selectedTags) {
        settings.assistants.filterByTags(selectedTags)
    }
    LaunchedEffect(settings.assistantTags) {
        val ids = settings.assistantTags.mapTo(mutableSetOf()) { it.id.toString() }
        selectedTags = selectedTags.filter { it in ids }
    }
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
            LazyVerticalGrid(
                columns = GridCells.Adaptive(148.dp),
                state = assistantGrid,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "assistant-settings", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        TextButton(onClick = { nav.navigate(Screen.Assistant) }) {
                            Text(stringResource(R.string.assistant_page_title))
                        }
                        AssistantTagFilter(settings.assistantTags, selectedTags) {
                            selectedTags = it
                            assistantGrid.requestScrollToItem(0)
                        }
                    }
                }
                gridItems(visibleAssistants, key = { it.id.toString() }) { assistant ->
                    AssistantCard(
                        assistant = assistant,
                        onClick = { navigateToChatPage(nav, assistantId = assistant.id) },
                        onEdit = { nav.navigate(Screen.AssistantDetail(assistant.id.toString())) },
                        modifier = Modifier.animateItem(),
                    )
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
                items(chats.itemCount, key = chats.itemKey {
                    when (it) {
                        is ConversationListItem.DateHeader -> "date_${it.date}"
                        is ConversationListItem.PinnedHeader -> "pinned"
                        is ConversationListItem.Item -> it.conversation.id.toString()
                    }
                }) { index ->
                    val chat = when (val row = chats[index]) {
                        is ConversationListItem.Item -> row.conversation
                        is ConversationListItem.PinnedHeader -> {
                            GroupHeader(stringResource(R.string.pinned_chats), pinned = true)
                            return@items
                        }
                        is ConversationListItem.DateHeader -> {
                            GroupHeader(
                                when (row.date) {
                                    today -> stringResource(R.string.chat_page_today)
                                    today.minusDays(1) -> stringResource(R.string.chat_page_yesterday)
                                    else -> row.label
                                }
                            )
                            return@items
                        }
                        null -> return@items
                    }
                    val assistant = assistants[chat.assistantId]
                    val name = assistant?.name?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.assistant_page_default_assistant)
                    var showMenu by remember { mutableStateOf(false) }
                    val isSelected = nav.currentChat?.id == chat.id.toString()
                    val replying = chat.id in jobs
                    val openChat = { if (!isSelected) navigateToChatPage(nav, chat.id) }
                    Box {
                        ListItem(
                            modifier = Modifier.semantics { selected = isSelected }.combinedClickable(
                                onClick = openChat,
                                onLongClick = { showMenu = true }
                            ),
                            colors = ListItemDefaults.colors(
                                containerColor = when {
                                    isSelected -> MaterialTheme.colorScheme.secondaryContainer
                                    chat.isPinned -> MaterialTheme.colorScheme.surfaceContainerLow
                                    else -> MaterialTheme.colorScheme.surface
                                }
                            ),
                            leadingContent = {
                                UIAvatar(name, assistant?.avatar ?: Avatar.Dummy, Modifier.size(48.dp),
                                    loading = replying, onClick = openChat)
                            },
                            headlineContent = {
                                Text(
                                    chat.title.ifBlank { name },
                                    fontWeight = if (replying) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                val preview = if (replying) stringResource(R.string.home_page_replying)
                                else chat.preview
                                Text(listOf(name, preview).filter { it.isNotBlank() }.joinToString(" · "),
                                    color = if (replying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = {
                                Column(horizontalAlignment = Alignment.End) {
                                    val timestamp = chat.updateAt.atZone(zone)
                                    val date = timestamp.toLocalDate()
                                    val format = if (chat.isPinned && date != today) {
                                        if (date.year == today.year) monthDay else fullDate
                                    } else time
                                    Text(timestamp.format(format), style = MaterialTheme.typography.labelSmall)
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
                when (chats.loadState.append) {
                    is LoadState.Error -> item {
                        TextButton(onClick = { chats.retry() }) { Text(stringResource(R.string.chat_page_voice_retry)) }
                    }
                    is LoadState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else -> Unit
                }
            }
        }
    }
    if (picking) {
        var pickerTags by rememberSaveable { mutableStateOf(emptyList<String>()) }
        val choices = remember(settings.assistants, settings.assistantId, pickerTags) {
            settings.assistants.filterByTags(pickerTags).sortedByDescending { it.id == settings.assistantId }
        }
        ModalBottomSheet(onDismissRequest = { picking = false }) {
            Text(stringResource(R.string.home_page_choose_assistant), Modifier.padding(16.dp),
                style = MaterialTheme.typography.titleMedium)
            AssistantTagFilter(settings.assistantTags, pickerTags, Modifier.padding(horizontal = 16.dp)) {
                pickerTags = it
            }
            LazyColumn {
                items(choices, key = { it.id.toString() }) { assistant ->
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
                // The wide-screen list is owned by ChatPage. Switching the right pane
                // must neither cancel a confirmed delete nor pop a different chat.
                appScope.launch {
                    try {
                        service.deleteConversation(chat.id)
                        if (nav.isImMode && nav.currentChat?.id == chat.id.toString()) nav.popBackStack()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        service.addError(error, chat.id)
                    }
                }
            }
        ) { Text(chat.title.ifBlank { chat.preview }) }
    }
}

@Composable
private fun GroupHeader(label: String, pinned: Boolean = false) {
    Row(
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (pinned) Icon(HugeIcons.Pin, null, Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun List<Assistant>.filterByTags(ids: List<String>): List<Assistant> =
    if (ids.isEmpty()) this else filter { assistant -> assistant.tags.any { it.toString() in ids } }

@Composable
private fun AssistantTagFilter(
    tags: List<Tag>,
    selected: List<String>,
    modifier: Modifier = Modifier,
    onChange: (List<String>) -> Unit,
) {
    if (tags.isEmpty()) return
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(tags, key = { it.id.toString() }) { tag ->
            val id = tag.id.toString()
            FilterChip(
                selected = id in selected,
                onClick = { onChange(if (id in selected) selected - id else selected + id) },
                label = { Text(tag.name) },
            )
        }
    }
}

@Composable
private fun AssistantCard(
    assistant: Assistant,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = LocalSettings.current
    val name = assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }
    val model = settings.findModelById(assistant.chatModelId ?: settings.chatModelId)
    Surface(
        modifier = modifier,
        onClick = onClick,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Box {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UIAvatar(name, assistant.avatar, Modifier.size(78.dp), onClick = onClick)
                Spacer(Modifier.height(12.dp))
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                if (model != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(model.displayName, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(HugeIcons.Edit03, stringResource(R.string.edit), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun AssistantRow(assistant: Assistant, onClick: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    val name = assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { UIAvatar(name, assistant.avatar, Modifier.size(42.dp), onClick = onClick) },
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
