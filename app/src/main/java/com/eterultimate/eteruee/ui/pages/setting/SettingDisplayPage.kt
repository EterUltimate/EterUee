package com.eterultimate.eteruee.ui.pages.setting

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.eterultimate.eteruee.data.datastore.ChatScrollMode
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.data.datastore.ChatFontFamily
import com.eterultimate.eteruee.data.datastore.DisplaySetting
import com.eterultimate.eteruee.ui.components.nav.BackButton
import com.eterultimate.eteruee.ui.components.richtext.MarkdownBlock
import com.eterultimate.eteruee.ui.components.ui.CardGroup
import com.eterultimate.eteruee.ui.components.ui.permission.PermissionManager
import com.eterultimate.eteruee.ui.components.ui.permission.PermissionNotification
import com.eterultimate.eteruee.ui.components.ui.permission.rememberPermissionState
import com.eterultimate.eteruee.ui.hooks.rememberAmoledDarkMode
import com.eterultimate.eteruee.ui.hooks.rememberColorMode
import com.eterultimate.eteruee.ui.hooks.rememberSharedPreferenceBoolean
import com.eterultimate.eteruee.IM_MODE_PREFERENCE
import com.eterultimate.eteruee.ui.context.LocalNavController
import com.eterultimate.eteruee.ui.pages.setting.components.PresetThemeButtonGroup
import com.eterultimate.eteruee.ui.theme.ColorMode
import com.eterultimate.eteruee.ui.theme.CustomColors
import com.eterultimate.eteruee.utils.plus
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingDisplayPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var displaySetting by remember(settings) { mutableStateOf(settings.displaySetting) }
    val navController = LocalNavController.current
    var imMode by rememberSharedPreferenceBoolean(IM_MODE_PREFERENCE, false)
    var colorMode by rememberColorMode()
    var amoledDarkMode by rememberAmoledDarkMode()

    fun updateDisplaySetting(setting: DisplaySetting) {
        displaySetting = setting
        vm.updateSettings { it.copy(displaySetting = setting) }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val permissionState = rememberPermissionState(
        permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setOf(
            PermissionNotification
        ) else emptySet(),
    )
    PermissionManager(permissionState = permissionState)
    val batteryOptimization = rememberBatteryOptimizationState()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(stringResource(R.string.setting_display_page_title))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                CardGroup(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    title = { Text(stringResource(R.string.setting_page_theme_setting)) },
                ) {
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_page_im_mode)) },
                        supportingContent = { Text(stringResource(R.string.setting_page_im_mode_desc)) },
                        trailingContent = {
                            Switch(checked = imMode, onCheckedChange = {
                                imMode = it
                                navController.applyImMode(it)
                            })
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_enable_quote_highlight_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_enable_quote_highlight_desc)) },
                        trailingContent = {
                            Switch(checked = displaySetting.enableQuoteHighlight, onCheckedChange = {
                                updateDisplaySetting(displaySetting.copy(enableQuoteHighlight = it))
                            })
                        }
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_split_assistant_bubble_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_split_assistant_bubble_desc)) },
                        trailingContent = {
                            Switch(checked = displaySetting.splitAssistantBubbles, onCheckedChange = {
                                updateDisplaySetting(displaySetting.copy(splitAssistantBubbles = it))
                            })
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_chain_of_thought_style_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_chain_of_thought_style_text)) },
                        trailingContent = {
                            Switch(checked = displaySetting.textThinkingStyle, onCheckedChange = {
                                updateDisplaySetting(displaySetting.copy(textThinkingStyle = it))
                            })
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_auto_compress_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_auto_compress_desc)) },
                        trailingContent = {
                            Switch(checked = displaySetting.enableAutoCompress, onCheckedChange = {
                                updateDisplaySetting(displaySetting.copy(enableAutoCompress = it))
                            })
                        }
                    )
                    if (displaySetting.enableAutoCompress) {
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_auto_compress_threshold_title)) },
                            supportingContent = {
                                Column {
                                    Text(stringResource(R.string.setting_display_page_auto_compress_threshold_desc))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Slider(
                                            value = displaySetting.autoCompressThreshold,
                                            onValueChange = {
                                                updateDisplaySetting(displaySetting.copy(autoCompressThreshold = it))
                                            },
                                            valueRange = 0.1f..1f,
                                            steps = 17,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text("${(displaySetting.autoCompressThreshold * 100).toInt()}%")
                                    }
                                }
                            }
                        )
                    }
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_swipe_to_conversation_map_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_swipe_to_conversation_map_desc)) },
                        trailingContent = {
                            Switch(checked = displaySetting.swipeToConversationMap, onCheckedChange = {
                                updateDisplaySetting(displaySetting.copy(swipeToConversationMap = it))
                            })
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_page_color_mode)) },
                        supportingContent = {
                            val colorModeOptions = listOf(
                                ColorMode.SYSTEM to stringResource(R.string.setting_page_color_mode_system),
                                ColorMode.LIGHT to stringResource(R.string.setting_page_color_mode_light),
                                ColorMode.DARK to stringResource(R.string.setting_page_color_mode_dark),
                            )
                            SingleChoiceSegmentedButtonRow(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .fillMaxWidth()
                            ) {
                                colorModeOptions.forEachIndexed { index, (mode, label) ->
                                    SegmentedButton(
                                        selected = colorMode == mode,
                                        onClick = { colorMode = mode },
                                        shape = SegmentedButtonDefaults.itemShape(index, colorModeOptions.size),
                                    ) {
                                        Text(text = label)
                                    }
                                }
                            }
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_page_dynamic_color)) },
                        supportingContent = { Text(stringResource(R.string.setting_page_dynamic_color_desc)) },
                        trailingContent = {
                            Switch(
                                checked = settings.dynamicColor,
                                onCheckedChange = { enabled ->
                                    vm.updateSettings { it.copy(dynamicColor = enabled) }
                                }
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_theme_preset_title)) },
                        supportingContent = {
                            PresetThemeButtonGroup(
                                themeId = settings.themeId,
                                modifier = Modifier.fillMaxWidth(),
                                onChangeTheme = { themeId ->
                                    vm.updateSettings { it.copy(dynamicColor = false, themeId = themeId) }
                                },
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_amoled_dark_mode_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_amoled_dark_mode_desc)) },
                        trailingContent = {
                            Switch(
                                checked = amoledDarkMode,
                                onCheckedChange = { amoledDarkMode = it }
                            )
                        },
                    )
                }
            }

            item {
                var createNewConversationOnStart by rememberSharedPreferenceBoolean(
                    "create_new_conversation_on_start",
                    true
                )
                CardGroup(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    title = { Text(stringResource(R.string.setting_page_general_settings)) },
                ) {
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_create_new_conversation_on_start_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_create_new_conversation_on_start_desc)) },
                        trailingContent = {
                            Switch(
                                checked = createNewConversationOnStart,
                                onCheckedChange = { createNewConversationOnStart = it }
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_show_updates_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_show_updates_desc)) },
                        trailingContent = {
                            Switch(
                                checked = displaySetting.showUpdates,
                                onCheckedChange = {
                                    updateDisplaySetting(displaySetting.copy(showUpdates = it))
                                }
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_notification_message_generated)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_notification_message_generated_desc)) },
                        trailingContent = {
                            Switch(
                                checked = displaySetting.enableNotificationOnMessageGeneration,
                                onCheckedChange = {
                                    if (it && !permissionState.allPermissionsGranted) {
                                        permissionState.requestPermissions()
                                    }
                                    updateDisplaySetting(displaySetting.copy(enableNotificationOnMessageGeneration = it))
                                }
                            )
                        },
                    )
                    batteryOptimizationItem(batteryOptimization)
                    if (displaySetting.enableNotificationOnMessageGeneration) {
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_live_update_notification)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_live_update_notification_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.enableLiveUpdateNotification,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(enableLiveUpdateNotification = it))
                                    }
                                )
                            },
                        )
                    }
                }
            }

            item {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    CardGroup(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        title = { Text(stringResource(R.string.setting_page_message_display_settings)) },
                    ) {
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_show_user_avatar_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_show_user_avatar_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showUserAvatar,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showUserAvatar = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_show_assistant_bubble_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_show_assistant_bubble_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showAssistantBubble,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showAssistantBubble = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_chat_list_model_icon_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_chat_list_model_icon_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showModelIcon,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showModelIcon = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_show_model_name_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_show_model_name_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showModelName,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showModelName = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_show_date_below_name_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_show_date_below_name_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showDateBelowName,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showDateBelowName = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_show_token_usage_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_show_token_usage_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showTokenUsage,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showTokenUsage = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_show_thinking_content_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_show_thinking_content_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showThinkingContent,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showThinkingContent = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_auto_collapse_thinking_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_auto_collapse_thinking_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.autoCloseThinking,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(autoCloseThinking = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_enable_latex_rendering_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_enable_latex_rendering_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.enableLatexRendering,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(enableLatexRendering = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_chat_font_family_title)) },
                            supportingContent = {
                                val chatFontFamilyOptions = listOf(
                                    ChatFontFamily.DEFAULT to stringResource(R.string.setting_display_page_chat_font_family_default),
                                    ChatFontFamily.SERIF to stringResource(R.string.setting_display_page_chat_font_family_serif),
                                    ChatFontFamily.MONOSPACE to stringResource(R.string.setting_display_page_chat_font_family_monospace),
                                )
                                SingleChoiceSegmentedButtonRow(
                                    modifier = Modifier
                                        .padding(top = 4.dp)
                                        .fillMaxWidth()
                                ) {
                                    chatFontFamilyOptions.forEachIndexed { index, (family, label) ->
                                        SegmentedButton(
                                            selected = displaySetting.chatFontFamily == family,
                                            onClick = { updateDisplaySetting(displaySetting.copy(chatFontFamily = family)) },
                                            shape = SegmentedButtonDefaults.itemShape(
                                                index,
                                                chatFontFamilyOptions.size
                                            ),
                                        ) {
                                            Text(
                                                text = label,
                                                fontFamily = when (family) {
                                                    ChatFontFamily.DEFAULT -> FontFamily.Default
                                                    ChatFontFamily.SERIF -> FontFamily.Serif
                                                    ChatFontFamily.MONOSPACE -> FontFamily.Monospace
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_font_size_title)) },
                            supportingContent = {
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Slider(
                                            value = displaySetting.fontSizeRatio,
                                            onValueChange = {
                                                updateDisplaySetting(displaySetting.copy(fontSizeRatio = it))
                                            },
                                            valueRange = 0.5f..2f,
                                            steps = 11,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(text = "${(displaySetting.fontSizeRatio * 100).toInt()}%")
                                    }
                                    MarkdownBlock(
                                        content = stringResource(R.string.setting_display_page_font_size_preview),
                                        style = LocalTextStyle.current.copy(
                                            fontSize = LocalTextStyle.current.fontSize * displaySetting.fontSizeRatio,
                                            lineHeight = LocalTextStyle.current.lineHeight * displaySetting.fontSizeRatio,
                                            fontFamily = when (displaySetting.chatFontFamily) {
                                                ChatFontFamily.DEFAULT -> FontFamily.Default
                                                ChatFontFamily.SERIF -> FontFamily.Serif
                                                ChatFontFamily.MONOSPACE -> FontFamily.Monospace
                                            }
                                        )
                                    )
                                }
                            }
                        )
                    }
                }
            }

            item {
                CardGroup(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    title = { Text(stringResource(R.string.setting_page_code_display_settings)) },
                ) {
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_code_block_auto_wrap_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_code_block_auto_wrap_desc)) },
                        trailingContent = {
                            Switch(
                                checked = displaySetting.codeBlockAutoWrap,
                                onCheckedChange = {
                                    updateDisplaySetting(displaySetting.copy(codeBlockAutoWrap = it))
                                }
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_code_block_auto_collapse_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_code_block_auto_collapse_desc)) },
                        trailingContent = {
                            Switch(
                                checked = displaySetting.codeBlockAutoCollapse,
                                onCheckedChange = {
                                    updateDisplaySetting(displaySetting.copy(codeBlockAutoCollapse = it))
                                }
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_show_line_numbers_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_show_line_numbers_desc)) },
                        trailingContent = {
                            Switch(
                                checked = displaySetting.showLineNumbers,
                                onCheckedChange = {
                                    updateDisplaySetting(displaySetting.copy(showLineNumbers = it))
                                }
                            )
                        },
                    )
                }
            }

            item {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    CardGroup(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        title = { Text(stringResource(R.string.setting_page_interaction_notification_settings)) },
                    ) {
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_send_on_enter_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_send_on_enter_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.sendOnEnter,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(sendOnEnter = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_show_message_jumper_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_show_message_jumper_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.showMessageJumper,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(showMessageJumper = it))
                                    }
                                )
                            },
                        )
                        if (displaySetting.showMessageJumper) {
                            item(
                                headlineContent = { Text(stringResource(R.string.setting_display_page_message_jumper_position_title)) },
                                supportingContent = { Text(stringResource(R.string.setting_display_page_message_jumper_position_desc)) },
                                trailingContent = {
                                    Switch(
                                        checked = displaySetting.messageJumperOnLeft,
                                        onCheckedChange = {
                                            updateDisplaySetting(displaySetting.copy(messageJumperOnLeft = it))
                                        }
                                    )
                                },
                            )
                        }
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_chat_scroll_mode_title)) },
                            supportingContent = {
                                Column {
                                    Text(stringResource(R.string.setting_display_page_chat_scroll_mode_desc))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ChatScrollMode.entries.forEach { mode ->
                                            androidx.compose.material3.FilterChip(
                                                selected = displaySetting.chatScrollMode == mode,
                                                onClick = { updateDisplaySetting(displaySetting.copy(chatScrollMode = mode)) },
                                                label = {
                                                    Text(stringResource(if (mode == ChatScrollMode.PIN_MESSAGE)
                                                        R.string.setting_display_page_chat_scroll_mode_pin
                                                    else R.string.setting_display_page_chat_scroll_mode_follow))
                                                }
                                            )
                                        }
                                    }
                                }
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_use_app_icon_style_loading_indicator_title)) },
                            supportingContent = {
                                Text(stringResource(R.string.setting_display_page_use_app_icon_style_loading_indicator_desc))
                            },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.useAppIconStyleLoadingIndicator,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(useAppIconStyleLoadingIndicator = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_enable_blur_effect_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_enable_blur_effect_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.enableBlurEffect,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(enableBlurEffect = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_enable_message_generation_haptic_effect_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_enable_message_generation_haptic_effect_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.enableMessageGenerationHapticEffect,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(enableMessageGenerationHapticEffect = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_skip_crop_image_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_skip_crop_image_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.skipCropImage,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(skipCropImage = it))
                                    }
                                )
                            },
                        )
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_paste_long_text_as_file_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_paste_long_text_as_file_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.pasteLongTextAsFile,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(pasteLongTextAsFile = it))
                                    }
                                )
                            },
                        )
                        if (displaySetting.pasteLongTextAsFile) {
                            item(
                                headlineContent = { Text(stringResource(R.string.setting_display_page_paste_long_text_threshold_title)) },
                                supportingContent = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Slider(
                                            value = displaySetting.pasteLongTextThreshold.toFloat(),
                                            onValueChange = {
                                                updateDisplaySetting(displaySetting.copy(pasteLongTextThreshold = it.toInt()))
                                            },
                                            valueRange = 100f..10000f,
                                            steps = 98,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(text = "${displaySetting.pasteLongTextThreshold}")
                                    }
                                },
                            )
                        }
                        item(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_volume_key_scroll_title)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_volume_key_scroll_desc)) },
                            trailingContent = {
                                Switch(
                                    checked = displaySetting.enableVolumeKeyScroll,
                                    onCheckedChange = {
                                        updateDisplaySetting(displaySetting.copy(enableVolumeKeyScroll = it))
                                    }
                                )
                            },
                        )
                        if (displaySetting.enableVolumeKeyScroll) {
                            item(
                                headlineContent = { Text(stringResource(R.string.setting_display_page_volume_key_scroll_ratio)) },
                                supportingContent = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Slider(
                                            value = displaySetting.volumeKeyScrollRatio,
                                            onValueChange = {
                                                updateDisplaySetting(displaySetting.copy(volumeKeyScrollRatio = it))
                                            },
                                            valueRange = 0.25f..1.0f,
                                            steps = 2,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(text = "${(displaySetting.volumeKeyScrollRatio * 100).toInt()}%")
                                    }
                                }
                            )
                        }
                    }
                }
            }

            item {
                CardGroup(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    title = { Text(stringResource(R.string.setting_page_tts_settings)) },
                ) {
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_tts_only_read_quoted_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_tts_only_read_quoted_desc)) },
                        trailingContent = {
                            Switch(
                                checked = displaySetting.ttsOnlyReadQuoted,
                                onCheckedChange = {
                                    updateDisplaySetting(displaySetting.copy(ttsOnlyReadQuoted = it))
                                }
                            )
                        },
                    )
                    item(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_auto_play_tts_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_auto_play_tts_desc)) },
                        trailingContent = {
                            Switch(
                                checked = displaySetting.autoPlayTTSAfterGeneration,
                                onCheckedChange = {
                                    updateDisplaySetting(displaySetting.copy(autoPlayTTSAfterGeneration = it))
                                }
                            )
                        },
                    )
                }
            }
        }
    }
}

