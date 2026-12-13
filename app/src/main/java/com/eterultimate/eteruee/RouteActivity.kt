package com.eterultimate.eteruee

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import com.eterultimate.eteruee.ui.pages.home.HomePage
import com.eterultimate.eteruee.ui.pages.home.ProfilePage
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import com.dokar.sonner.Toaster
import com.dokar.sonner.rememberToasterState
import kotlinx.serialization.Serializable
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.data.ai.mcp.McpServerConfig
import com.eterultimate.eteruee.highlight.Highlighter
import com.eterultimate.eteruee.highlight.LocalHighlighter
import com.eterultimate.eteruee.data.datastore.Settings
import com.eterultimate.eteruee.data.datastore.SettingsStore
import com.eterultimate.eteruee.data.datastore.getCurrentChatModel
import com.eterultimate.eteruee.data.db.DatabaseMigrationTracker
import com.eterultimate.eteruee.data.db.MigrationState
import com.eterultimate.eteruee.data.event.AppEvent
import com.eterultimate.eteruee.data.event.AppEventBus
import com.eterultimate.eteruee.ui.activity.SafeModeActivity
import com.eterultimate.eteruee.ui.components.ui.TTSController
import com.eterultimate.eteruee.ui.context.LocalNavController
import com.eterultimate.eteruee.ui.context.LocalSettings
import com.eterultimate.eteruee.ui.context.LocalSharedTransitionScope
import com.eterultimate.eteruee.ui.context.LocalTTSState
import com.eterultimate.eteruee.ui.context.LocalToaster
import com.eterultimate.eteruee.ui.context.Navigator
import com.eterultimate.eteruee.ui.hooks.readBooleanPreference
import com.eterultimate.eteruee.ui.hooks.readStringPreference
import com.eterultimate.eteruee.ui.hooks.rememberCustomTtsState
import com.eterultimate.eteruee.ui.pages.assistant.AssistantPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantBasicPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantDetailPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantExtensionsPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantLocalToolPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantMcpPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantMemoryPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantPromptPage
import com.eterultimate.eteruee.ui.pages.assistant.detail.AssistantRequestPage
import com.eterultimate.eteruee.ui.pages.backup.BackupPage
import com.eterultimate.eteruee.ui.pages.chat.ChatPage
import com.eterultimate.eteruee.ui.pages.debug.DebugPage
import com.eterultimate.eteruee.ui.pages.extensions.ExtensionsPage
import com.eterultimate.eteruee.ui.pages.extensions.PromptPage
import com.eterultimate.eteruee.ui.pages.extensions.QuickMessagesPage
import com.eterultimate.eteruee.ui.pages.extensions.SkillDetailPage
import com.eterultimate.eteruee.ui.pages.extensions.SkillsPage
import com.eterultimate.eteruee.ui.pages.favorite.FavoritePage
import com.eterultimate.eteruee.ui.pages.history.HistoryPage
import com.eterultimate.eteruee.ui.pages.imggen.ImageGenPage
import com.eterultimate.eteruee.ui.pages.log.LogPage
import com.eterultimate.eteruee.ui.pages.search.SearchPage
import com.eterultimate.eteruee.ui.pages.setting.SettingAboutPage
import com.eterultimate.eteruee.ui.pages.setting.SettingDisplayPage
import com.eterultimate.eteruee.ui.pages.setting.SettingDonatePage
import com.eterultimate.eteruee.ui.pages.setting.SettingFilesPage
import com.eterultimate.eteruee.ui.pages.setting.SettingMcpPage
import com.eterultimate.eteruee.ui.pages.setting.SettingModelPage
import com.eterultimate.eteruee.ui.pages.setting.SettingPage
import com.eterultimate.eteruee.ui.pages.setting.SettingProviderDetailPage
import com.eterultimate.eteruee.ui.pages.setting.SettingProviderPage
import com.eterultimate.eteruee.ui.pages.setting.SettingSearchDetailPage
import com.eterultimate.eteruee.ui.pages.setting.SettingSearchPage
import com.eterultimate.eteruee.ui.pages.setting.SettingPreferencesNetworkPage
import com.eterultimate.eteruee.ui.pages.setting.SettingThemePage
import com.eterultimate.eteruee.ui.pages.setting.SettingTTSPage
import com.eterultimate.eteruee.ui.pages.setting.SettingTrafficControlPage
import com.eterultimate.eteruee.ui.pages.setting.SettingWebPage
import com.eterultimate.eteruee.ui.pages.share.handler.ShareHandlerPage
import com.eterultimate.eteruee.ui.pages.shell.ShellPage
import com.eterultimate.eteruee.ui.pages.ssh.SshPage
import com.eterultimate.eteruee.ui.pages.stats.StatsPage
import com.eterultimate.eteruee.ui.pages.translator.TranslatorPage
import com.eterultimate.eteruee.ui.pages.webview.WebViewPage
import com.eterultimate.eteruee.roleplay.ui.pages.RolePlayMainPage
import com.eterultimate.eteruee.roleplay.ui.pages.character.CharacterEditPage
import com.eterultimate.eteruee.roleplay.ui.pages.chat.ChatPage as RpChatPage
import com.eterultimate.eteruee.roleplay.ui.pages.preset.PresetEditPage
import com.eterultimate.eteruee.roleplay.ui.pages.worldinfo.WorldInfoListPage
import com.eterultimate.eteruee.roleplay.ui.pages.worldinfo.WorldInfoEditPage
import com.eterultimate.eteruee.roleplay.ui.pages.group.GroupListPage
import com.eterultimate.eteruee.roleplay.ui.pages.group.GroupEditPage
import com.eterultimate.eteruee.roleplay.ui.pages.bookmark.BookmarkPage
import com.eterultimate.eteruee.ui.theme.LocalDarkMode
import com.eterultimate.eteruee.ui.theme.EterUeeTheme
import com.eterultimate.eteruee.utils.CrashHandler
import com.eterultimate.eteruee.utils.openUsageAccessSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.koin.android.ext.android.inject
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

private const val TAG = "RouteActivity"
private const val ACTION_TRANSLATE = "com.eterultimate.eteruee.action.TRANSLATE"
private const val LOCAL_NETWORK_PERMISSION_PREFS = "runtime_permissions"
private const val LOCAL_NETWORK_PERMISSION_REQUESTED = "local_network_requested"
private const val ACTION_IMAGE_GEN = "com.eterultimate.eteruee.action.IMAGE_GEN"

class RouteActivity : ComponentActivity() {
    private val highlighter by inject<Highlighter>()
    private val okHttpClient by inject<OkHttpClient>()
    private val settingsStore by inject<SettingsStore>()
    private var navStack: MutableList<NavKey>? = null
    private val pendingIntents = ArrayDeque<Intent>()
    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Log.i(TAG, "ACCESS_LOCAL_NETWORK permission granted: $granted")
    }

    // Volume key listener registry — last registered handler wins
    internal val volumeKeyListeners = mutableListOf<(isVolumeUp: Boolean) -> Boolean>()

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val isVolumeUp = when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> true
                KeyEvent.KEYCODE_VOLUME_DOWN -> false
                else -> return super.dispatchKeyEvent(event)
            }
            if (volumeKeyListeners.lastOrNull()?.invoke(isVolumeUp) == true) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        disableNavigationBarContrast()
        super.onCreate(savedInstanceState)
        if (CrashHandler.hasCrashed(this)) {
            startActivity(Intent(this, SafeModeActivity::class.java))
            finish()
            return
        }
        requestLocalNetworkPermissionForRuntimeAccess()
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        setContent {
            EterUeeTheme {
                setSingletonImageLoaderFactory { context ->
                    ImageLoader.Builder(context)
                        .crossfade(true)
                        .components {
                            add(OkHttpNetworkFetcherFactory(
                                callFactory = { okHttpClient },
                                cacheStrategy = { CacheControlCacheStrategy() },
                            ))
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                add(AnimatedImageDecoder.Factory())
                            } else {
                                add(GifDecoder.Factory())
                            }
                            add(SvgDecoder.Factory(scaleToDensity = true))
                        }
                        .build()
                }
                AppRoutes()
            }
        }
    }

    private fun disableNavigationBarContrast() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val backStack = navStack ?: run {
            // Compose 尚未创建导航栈，待就绪后处理。
            pendingIntents.addLast(intent)
            return
        }
        val destination = when (intent.action) {
            ACTION_TRANSLATE -> Screen.Translator
            ACTION_IMAGE_GEN -> Screen.ImageGen
            Intent.ACTION_SEND -> Screen.ShareHandler(
                text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                streamUri = intent.getStringExtra(Intent.EXTRA_STREAM),
            )
            Intent.ACTION_PROCESS_TEXT -> Screen.ShareHandler(
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty(),
            )
            else -> intent.getStringExtra("conversationId")?.let { Screen.Chat(it) }
        }
        if (destination != null && backStack.lastOrNull() != destination) {
            if (destination is Screen.Chat && backStack.firstOrNull() == Screen.Home) {
                Navigator(backStack).navigateToChat(destination)
            } else {
                backStack.add(destination)
            }
        }
    }

    private fun requestLocalNetworkPermissionForRuntimeAccess() {
        if (Build.VERSION.SDK_INT < 37) return
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_LOCAL_NETWORK,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val prefs = getSharedPreferences(LOCAL_NETWORK_PERMISSION_PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(LOCAL_NETWORK_PERMISSION_REQUESTED, false)) return

        lifecycleScope.launch {
            val settings = runCatching { settingsStore.settingsFlowRaw.first() }.getOrNull()
                ?: return@launch
            if (!settings.usesLocalNetworkRuntime()) return@launch

            prefs.edit().putBoolean(LOCAL_NETWORK_PERMISSION_REQUESTED, true).apply()
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }

    @Composable
    fun AppRoutes() {
        val toastState = rememberToasterState()
        val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
        val tts = rememberCustomTtsState()
        val eventBus = koinInject<AppEventBus>()
        LaunchedEffect(tts) {
            eventBus.events.collect { event ->
                when (event) {
                    is AppEvent.Speak -> tts.speak(event.text)
                    is AppEvent.OpenUsageAccessSettings -> this@RouteActivity.openUsageAccessSettings()
                    is AppEvent.McpOAuthCallback -> Unit
                }
            }
        }
        val migrationState by DatabaseMigrationTracker.state.collectAsStateWithLifecycle()

        val startScreen = if (readBooleanPreference(IM_MODE_PREFERENCE, false)) Screen.Home else Screen.Chat(
            id = if (readBooleanPreference("create_new_conversation_on_start", true)) {
                Uuid.random().toString()
            } else {
                readStringPreference(
                    "lastConversationId",
                    Uuid.random().toString()
                ) ?: Uuid.random().toString()
            }
        )

        val backStack = rememberNavBackStack(startScreen)
        SideEffect {
            navStack = backStack
            while (pendingIntents.isNotEmpty()) {
                handleIntent(pendingIntents.removeFirst())
            }
        }

        SharedTransitionLayout {
            CompositionLocalProvider(
                LocalNavController provides Navigator(backStack),
                LocalSharedTransitionScope provides this,
                LocalSettings provides settings,
                LocalHighlighter provides highlighter,
                LocalToaster provides toastState,
                LocalTTSState provides tts,
            ) {
                Toaster(
                    state = toastState,
                    darkTheme = LocalDarkMode.current,
                    richColors = true,
                    alignment = Alignment.TopCenter,
                    showCloseButton = true,
                )
                TTSController()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    NavDisplay(
                        backStack = backStack,
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(),
                        ),
                        modifier = Modifier.fillMaxSize(),
                        // 同一帧内连续两次返回时 NavDisplay 的返回状态还没更新，会多回调一次，不加判断会把栈弹空
                        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
                        transitionSpec = {
                            if (backStack.size == 1) fadeIn() togetherWith fadeOut()
                            else {
                                slideInHorizontally { it } togetherWith
                                    slideOutHorizontally { -it / 2 } + scaleOut(targetScale = 0.7f) + fadeOut()
                            }
                        },
                        popTransitionSpec = {
                            slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
                                slideOutHorizontally { it }
                        },
                        predictivePopTransitionSpec = {
                            slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
                                slideOutHorizontally { it }
                        },
                        entryProvider = entryProvider {
                            entry<Screen.QuickStart> { com.eterultimate.eteruee.ui.pages.quickstart.QuickStartPage() }
                            entry<Screen.Home> { HomePage() }
                            entry<Screen.Profile> { ProfilePage() }
                            entry<Screen.Chat>(
                                metadata = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() }
                                        + NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() }
                            ) { key ->
                                ChatPage(
                                    id = Uuid.parse(key.id),
                                    text = key.text,
                                    files = key.files.map { it.toUri() },
                                    nodeId = key.nodeId?.let { Uuid.parse(it) },
                                    assistantId = key.assistantId?.let { Uuid.parse(it) },
                                )
                            }

                            entry<Screen.ShareHandler> { key ->
                                ShareHandlerPage(
                                    text = key.text,
                                    image = key.streamUri
                                )
                            }

                            entry<Screen.History> {
                                HistoryPage()
                            }

                            entry<Screen.Favorite> {
                                FavoritePage()
                            }

                            entry<Screen.Assistant> {
                                AssistantPage()
                            }

                            entry<Screen.AssistantDetail> { key ->
                                AssistantDetailPage(key.id)
                            }

                            entry<Screen.AssistantBasic> { key ->
                                AssistantBasicPage(key.id)
                            }

                            entry<Screen.AssistantPrompt> { key ->
                                AssistantPromptPage(key.id)
                            }

                            entry<Screen.AssistantMemory> { key ->
                                AssistantMemoryPage(key.id)
                            }

                            entry<Screen.AssistantRequest> { key ->
                                AssistantRequestPage(key.id)
                            }

                            entry<Screen.AssistantMcp> { key ->
                                AssistantMcpPage(key.id)
                            }

                            entry<Screen.AssistantLocalTool> { key ->
                                AssistantLocalToolPage(key.id)
                            }

                            entry<Screen.AssistantInjections> { key ->
                                AssistantExtensionsPage(key.id)
                            }

                            entry<Screen.Translator> {
                                TranslatorPage()
                            }

                            entry<Screen.Setting> {
                                SettingPage()
                            }

                            entry<Screen.Backup> {
                                BackupPage()
                            }

                            entry<Screen.ImageGen> {
                                ImageGenPage()
                            }

                            entry<Screen.WebView> { key ->
                                WebViewPage(key.url, key.contentId)
                            }

                            entry<Screen.SettingNetwork> {
                                SettingPreferencesNetworkPage()
                            }

                            entry<Screen.SettingTheme> {
                                SettingThemePage()
                            }

                            entry<Screen.SettingDisplay> {
                                SettingDisplayPage()
                            }

                            entry<Screen.SettingProvider> {
                                SettingProviderPage()
                            }

                            entry<Screen.SettingProviderDetail> { key ->
                                val id = Uuid.parse(key.providerId)
                                SettingProviderDetailPage(id = id)
                            }

                            entry<Screen.SettingModels> {
                                SettingModelPage()
                            }

                            entry<Screen.SettingAbout> {
                                SettingAboutPage()
                            }

                            entry<Screen.SettingSearch> {
                                SettingSearchPage()
                            }

                            entry<Screen.SettingSearchDetail> { key ->
                                val id = Uuid.parse(key.serviceId)
                                SettingSearchDetailPage(id)
                            }

                            entry<Screen.SettingTTS> {
                                SettingTTSPage()
                            }

                            entry<Screen.SettingMcp> {
                                SettingMcpPage()
                            }

                            entry<Screen.SettingDonate> {
                                SettingDonatePage()
                            }

                            entry<Screen.SettingFiles> {
                                SettingFilesPage()
                            }

                            entry<Screen.SettingWeb> {
                                SettingWebPage()
                            }

                            entry<Screen.SettingTrafficControl> {
                                SettingTrafficControlPage()
                            }

                            entry<Screen.Debug> {
                                DebugPage()
                            }

                            entry<Screen.Log> {
                                LogPage()
                            }

                            entry<Screen.Extensions> {
                                ExtensionsPage()
                            }

                            entry<Screen.QuickMessages> {
                                QuickMessagesPage()
                            }

                            entry<Screen.Prompts> {
                                PromptPage()
                            }

                            entry<Screen.Skills> {
                                SkillsPage()
                            }

                            entry<Screen.SkillDetail> { key ->
                                SkillDetailPage(skillName = key.skillName)
                            }

                            entry<Screen.MessageSearch> {
                                SearchPage()
                            }

                            entry<Screen.Stats> {
                                StatsPage()
                            }

                            entry<Screen.Shell> {
                                ShellPage()
                            }

                            entry<Screen.Ssh> {
                                SshPage()
                            }

                            // RolePlay routes
                            entry<Screen.RolePlay> {
                                val navController = LocalNavController.current
                                RolePlayMainPage(
                                    onOpenChat = { chat ->
                                        navController.navigate(
                                            Screen.CharacterChat(chat.characterId.toString(), chat.chatId.toString())
                                        )
                                    },
                                    onCharacterClick = { character ->
                                        navController.navigate(Screen.CharacterEdit(character.id.toString()))
                                    },
                                    onCreateCharacter = {
                                        navController.navigate(Screen.CharacterEdit(null))
                                    },
                                    onWorldInfoClick = {
                                        navController.navigate(Screen.WorldInfoEdit(it.id.toString()))
                                    },
                                    onCreateWorldInfo = {
                                        navController.navigate(Screen.WorldInfoEdit(null))
                                    },
                                    onPresetClick = {
                                        navController.navigate(Screen.PresetEdit(it.id.toString()))
                                    },
                                    onCreatePreset = {
                                        navController.navigate(Screen.PresetEdit(null))
                                    },
                                    onGroupChatClick = {
                                        navController.navigate(Screen.GroupEdit(it.id.toString()))
                                    },
                                    onCreateGroup = {
                                        navController.navigate(Screen.GroupEdit(null))
                                    }
                                )
                            }

                            entry<Screen.CharacterEdit> { key ->
                                val navController = LocalNavController.current
                                CharacterEditPage(
                                    characterId = key.characterId?.let { kotlin.uuid.Uuid.parse(it) },
                                    onSaveSuccess = {
                                        navController.popBackStack()
                                    }
                                )
                            }

                            entry<Screen.CharacterChat> { key ->
                                val navController = LocalNavController.current
                                RpChatPage(
                                    defaultModel = settings.getCurrentChatModel(),
                                    availableModels = settings.providers.filter { it.enabled }.flatMap { it.models },
                                    chatId = kotlin.uuid.Uuid.parse(key.chatId ?: key.characterId),
                                    onBackClick = {
                                        navController.popBackStack()
                                    }
                                )
                            }

                            entry<Screen.WorldInfoEdit> { key ->
                                val navController = LocalNavController.current
                                WorldInfoEditPage(
                                    worldInfoId = key.worldInfoId?.let { kotlin.uuid.Uuid.parse(it) },
                                    onSaveSuccess = {
                                        navController.popBackStack()
                                    }
                                )
                            }

                            entry<Screen.PresetEdit> { key ->
                                val navController = LocalNavController.current
                                PresetEditPage(
                                    presetId = key.presetId?.let { kotlin.uuid.Uuid.parse(it) },
                                    onSaveSuccess = {
                                        navController.popBackStack()
                                    }
                                )
                            }

                            entry<Screen.GroupEdit> { key ->
                                val navController = LocalNavController.current
                                GroupEditPage(
                                    groupId = key.groupId?.let { kotlin.uuid.Uuid.parse(it) },
                                    onSaveSuccess = {
                                        navController.popBackStack()
                                    }
                                )
                            }

                            entry<Screen.GroupChat> { key ->
                                GroupListPage()
                            }

                            // Bookmark route
                            entry<Screen.Bookmark> { key ->
                                val navController = LocalNavController.current
                                BookmarkPage(
                                    chatId = kotlin.uuid.Uuid.parse(key.chatId),
                                    onBackClick = {
                                        navController.popBackStack()
                                    },
                                    onBookmarkClick = { messageIndex ->
                                        // 返回聊天页并传递消息索引（通过Intent或共享状态）
                                        // 注意：这里需要更复杂的逻辑来实现滚动定位
                                        // 当前简化实现：只返回聊天页
                                        navController.popBackStack()
                                    }
                                )
                            }
                        }
                    )
                    if (BuildConfig.DEBUG) {
                        Text(
                            text = "[开发模式]",
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                        )
                    }
                    AnimatedVisibility(
                        visible = migrationState is MigrationState.Migrating,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val state = migrationState as? MigrationState.Migrating
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = stringResource(R.string.db_migrating),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                if (state != null) {
                                    Text(
                                        text = "v${state.from} → v${state.to}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Settings.usesLocalNetworkRuntime(): Boolean {
    val hasLocalMcpServer = mcpServers.any { server ->
        server.commonOptions.enable && server.endpointUrl()?.isLocalNetworkEndpoint() == true
    }
    val hasLocalProvider = providers.any { provider ->
        provider.enabled && provider.endpointUrl()?.isLocalNetworkEndpoint() == true
    }
    return hasLocalMcpServer || hasLocalProvider
}

private fun McpServerConfig.endpointUrl(): String? = when (this) {
    is McpServerConfig.SseTransportServer -> url
    is McpServerConfig.StreamableHTTPServer -> url
    is McpServerConfig.StdioTransportServer -> null
}

private fun ProviderSetting.endpointUrl(): String? = when (this) {
    is ProviderSetting.OpenAI -> baseUrl
    is ProviderSetting.Google -> baseUrl
    is ProviderSetting.Claude -> baseUrl
}

private fun String.isLocalNetworkEndpoint(): Boolean {
    val host = runCatching { toUri().host?.lowercase() }.getOrNull() ?: return false
    if (host == "localhost" || host == "::1" || host.endsWith(".local")) return true
    if (host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) return true
    if (host.startsWith("169.254.")) return true
    val parts = host.split('.').mapNotNull { it.toIntOrNull() }
    return parts.size == 4 && parts[0] == 172 && parts[1] in 16..31
}

const val IM_MODE_PREFERENCE = "im_mode"

sealed interface Screen : NavKey {
    @Serializable
    data object Home : Screen

    @Serializable
    data object Profile : Screen

    @Serializable
    data object QuickStart : Screen

    @Serializable
    data class Chat(
        val id: String,
        val text: String? = null,
        val files: List<String> = emptyList(),
        val nodeId: String? = null,
        val assistantId: String? = null,
    ) : Screen

    @Serializable
    data class ShareHandler(val text: String, val streamUri: String? = null) : Screen

    @Serializable
    data object History : Screen

    @Serializable
    data object Favorite : Screen

    @Serializable
    data object Assistant : Screen

    @Serializable
    data class AssistantDetail(val id: String) : Screen

    @Serializable
    data class AssistantBasic(val id: String) : Screen

    @Serializable
    data class AssistantPrompt(val id: String) : Screen

    @Serializable
    data class AssistantMemory(val id: String) : Screen

    @Serializable
    data class AssistantRequest(val id: String) : Screen

    @Serializable
    data class AssistantMcp(val id: String) : Screen

    @Serializable
    data class AssistantLocalTool(val id: String) : Screen

    @Serializable
    data class AssistantInjections(val id: String) : Screen

    @Serializable
    data object Translator : Screen

    @Serializable
    data object Setting : Screen

    @Serializable
    data object Backup : Screen

    @Serializable
    data object ImageGen : Screen

    @Serializable
    data class WebView(val url: String = "", val contentId: String = "") : Screen

    @Serializable
    data object SettingNetwork : Screen

    @Serializable
    data object SettingTheme : Screen

    @Serializable
    data object SettingDisplay : Screen

    @Serializable
    data object SettingProvider : Screen

    @Serializable
    data class SettingProviderDetail(val providerId: String) : Screen

    @Serializable
    data object SettingModels : Screen

    @Serializable
    data object SettingAbout : Screen

    @Serializable
    data object SettingSearch : Screen

    @Serializable
    data class SettingSearchDetail(val serviceId: String) : Screen

    @Serializable
    data object SettingTTS : Screen

    @Serializable
    data object SettingMcp : Screen

    @Serializable
    data object SettingDonate : Screen

    @Serializable
    data object SettingFiles : Screen

    @Serializable
    data object SettingWeb : Screen

    @Serializable
    data object SettingTrafficControl : Screen

    @Serializable
    data object Debug : Screen

    @Serializable
    data object Log : Screen

    @Serializable
    data object Extensions : Screen

    @Serializable
    data object QuickMessages : Screen

    @Serializable
    data object Prompts : Screen

    @Serializable
    data object Skills : Screen

    @Serializable
    data class SkillDetail(val skillName: String) : Screen

    @Serializable
    data object MessageSearch : Screen

    @Serializable
    data object Stats : Screen

    @Serializable
    data object Shell : Screen

    @Serializable
    data object Ssh : Screen

    // RolePlay routes
    @Serializable
    data object RolePlay : Screen

    @Serializable
    data object CharacterList : Screen

    @Serializable
    data class CharacterEdit(val characterId: String? = null) : Screen

    @Serializable
    data class CharacterChat(val characterId: String, val chatId: String? = null) : Screen

    @Serializable
    data class WorldInfoEdit(val worldInfoId: String? = null) : Screen

    @Serializable
    data class PresetEdit(val presetId: String? = null) : Screen

    @Serializable
    data class GroupEdit(val groupId: String? = null) : Screen

    @Serializable
    data class GroupChat(val groupId: String) : Screen

    // Bookmark route
    @Serializable
    data class Bookmark(val chatId: String) : Screen
}
