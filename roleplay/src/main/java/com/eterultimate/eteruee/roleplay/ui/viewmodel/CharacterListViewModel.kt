package com.eterultimate.eteruee.roleplay.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.domain.service.CharacterService
import com.eterultimate.eteruee.roleplay.domain.service.CharacterSortOption
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.domain.service.ChatService
import com.eterultimate.eteruee.roleplay.data.tavern.TavernExternalImport
import com.eterultimate.eteruee.roleplay.data.tavern.TavernPngCodec
import com.eterultimate.eteruee.roleplay.data.tavern.TavernAvatar
import com.eterultimate.eteruee.roleplay.domain.service.WorldInfoService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 角色列表页 ViewModel
 */
class CharacterListViewModel(
    private val worldInfoService: WorldInfoService,
    private val chatService: ChatService,
    private val characterService: CharacterService
) : ViewModel() {
    
    private val _uiState = MutableStateFlow(CharacterListUiState())
    val uiState: StateFlow<CharacterListUiState> = _uiState.asStateFlow()
    
    /**
     * 选中的角色ID列表（用于批量操作）
     */
    private val _selectedCharacterIds = MutableStateFlow<Set<kotlin.uuid.Uuid>>(emptySet())
    val selectedCharacterIds: StateFlow<Set<kotlin.uuid.Uuid>> = _selectedCharacterIds.asStateFlow()
    
    /**
     * 是否处于多选模式
     */
    private val _isMultiSelectMode = MutableStateFlow(false)
    val isMultiSelectMode: StateFlow<Boolean> = _isMultiSelectMode.asStateFlow()
    
    /**
     * 当前选中的标签列表
     */
    private val _selectedTags = MutableStateFlow<List<String>>(emptyList())
    val selectedTags: StateFlow<List<String>> = _selectedTags.asStateFlow()
    
    /**
     * 所有可用标签
     */
    private val _availableTags = MutableStateFlow<List<String>>(emptyList())
    val availableTags: StateFlow<List<String>> = _availableTags.asStateFlow()
    
    /**
     * 当前排序选项
     */
    private val _sortOption = MutableStateFlow(CharacterSortOption.LAST_CHAT_DESC)
    val sortOption: StateFlow<CharacterSortOption> = _sortOption.asStateFlow()
    
    /**
     * 是否只显示收藏
     */
    private val _favoriteOnly = MutableStateFlow(false)
    val favoriteOnly: StateFlow<Boolean> = _favoriteOnly.asStateFlow()
    
    /**
     * 获取所有角色(分页)
     */
    private val characters = characterService.getAllCharacters().cachedIn(viewModelScope)

    fun loadCharacters(): Flow<PagingData<Character>> = characters

    private var opening = false

    fun openChat(character: Character, onReady: (ChatMetadata) -> Unit) {
        if (opening) return
        opening = true
        viewModelScope.launch {
            try {
                val existing = chatService.getChatsByCharacter(character.id).first()
                    .filter { it.groupId == null && it.characterId == character.id }
                    .maxByOrNull { it.updatedAt }
                onReady(existing ?: chatService.createChat(
                    characterId = character.id,
                    title = character.getDisplayName()
                ).getOrThrow())
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = error.message)
            } finally {
                opening = false
            }
        }
    }

    /**
     * 搜索角色
     */
    fun searchCharacters(query: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSearching = true)
            
            val result = runCatching {
                characterService.searchCharacters(query)
            }
            
            result.onSuccess { characters ->
                _uiState.value = _uiState.value.copy(
                    searchResults = characters,
                    isSearching = false
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = error.message,
                    isSearching = false
                )
            }
        }
    }
    
    /**
     * 清除搜索结果
     */
    fun clearSearch() {
        _uiState.value = _uiState.value.copy(
            searchResults = emptyList(),
            isSearching = false
        )
    }
    
    /**
     * 切换收藏状态
     */
    fun toggleFavorite(characterId: kotlin.uuid.Uuid) {
        viewModelScope.launch {
            val result = characterService.toggleFavorite(characterId)
            result.onFailure { error ->
                _uiState.value = _uiState.value.copy(errorMessage = error.message)
            }
        }
    }
    
    /**
     * 删除角色
     */
    fun deleteCharacter(characterId: kotlin.uuid.Uuid) {
        viewModelScope.launch {
            val result = characterService.deleteCharacter(characterId)
            result.onFailure { error ->
                _uiState.value = _uiState.value.copy(errorMessage = error.message)
            }
        }
    }
    
    /**
     * 导入PNG角色卡
     */
    private var pendingLink = ""
    private val approvedOrigins = mutableSetOf<String>()

    fun importLink(input: String) {
        if (_uiState.value.isImporting) return
        pendingLink = input
        approvedOrigins.clear()
        downloadLink()
    }

    fun allowOrigin(allowed: Boolean) {
        val origin = _uiState.value.confirmOrigin ?: return
        _uiState.value = _uiState.value.copy(confirmOrigin = null)
        if (allowed) {
            approvedOrigins.add(origin)
            downloadLink()
        } else {
            pendingLink = ""
            approvedOrigins.clear()
        }
    }

    private fun downloadLink() {
        val input = pendingLink
        val origins = approvedOrigins.toSet()
        _uiState.value = _uiState.value.copy(isImporting = true, errorMessage = null, successMessage = null)
        viewModelScope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val result = TavernExternalImport.download(input, origins)
                    val bytes = result.bytes
                    when {
                        result.book != null ->
                            worldInfoService.importWorldInfo(bytes.decodeToString(), result.book).getOrThrow().name
                        result.cardJson != null -> {
                            val png = TavernPngCodec.writeCharacterJson(TavernAvatar.asPng(bytes), result.cardJson)
                            characterService.importPngCharacter(png).getOrThrow().name
                        }
                        bytes.firstOrNull() == 0x89.toByte() ->
                            characterService.importPngCharacter(bytes).getOrThrow().name
                        else -> characterService.importJsonCharacter(bytes.decodeToString()).getOrThrow().name
                    }
                }
                _uiState.value = _uiState.value.copy(successMessage = "导入成功 · $name")
            } catch (error: TavernExternalImport.ApprovalRequired) {
                _uiState.value = _uiState.value.copy(confirmOrigin = error.origin)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = "导入失败 · ${error.message}")
            } finally {
                if (_uiState.value.confirmOrigin == null) {
                    pendingLink = ""
                    approvedOrigins.clear()
                }
                _uiState.value = _uiState.value.copy(isImporting = false)
            }
        }
    }

    fun importPngCharacter(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isImporting = true)
            
            val result = characterService.importPngCharacter(uri)
            result.onSuccess {
                _uiState.value = _uiState.value.copy(
                    successMessage = "角色导入成功",
                    isImporting = false
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = error.message,
                    isImporting = false
                )
            }
        }
    }

    /**
     * 导入JSON角色卡
     */
    fun importJsonCharacter(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isImporting = true)

            val result = characterService.importJsonCharacter(uri)
            result.onSuccess {
                _uiState.value = _uiState.value.copy(
                    successMessage = "角色导入成功",
                    isImporting = false
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = error.message,
                    isImporting = false
                )
            }
        }
    }
    
    /**
     * 切换多选模式
     */
    fun toggleMultiSelectMode() {
        _isMultiSelectMode.value = !_isMultiSelectMode.value
        if (!_isMultiSelectMode.value) {
            // 退出多选模式时清空选择
            _selectedCharacterIds.value = emptySet()
        }
    }
    
    /**
     * 切换角色选中状态
     */
    fun toggleCharacterSelection(characterId: kotlin.uuid.Uuid) {
        val currentSet = _selectedCharacterIds.value.toMutableSet()
        if (currentSet.contains(characterId)) {
            currentSet.remove(characterId)
        } else {
            currentSet.add(characterId)
        }
        _selectedCharacterIds.value = currentSet
    }
    
    /**
     * 全选/取消全选
     */
    fun toggleSelectAll(characterIds: List<kotlin.uuid.Uuid>) {
        if (_selectedCharacterIds.value.size == characterIds.size) {
            // 已全选，取消全选
            _selectedCharacterIds.value = emptySet()
        } else {
            // 全选
            _selectedCharacterIds.value = characterIds.toSet()
        }
    }
    
    /**
     * 批量删除角色
     */
    fun batchDeleteCharacters() {
        viewModelScope.launch {
            val idsToDelete = _selectedCharacterIds.value.toList()
            var successCount = 0
            var failCount = 0
            
            idsToDelete.forEach { characterId ->
                val result = characterService.deleteCharacter(characterId)
                if (result.isSuccess) {
                    successCount++
                } else {
                    failCount++
                }
            }
            
            // 清空选择并退出多选模式
            _selectedCharacterIds.value = emptySet()
            _isMultiSelectMode.value = false
            
            // 显示结果
            if (failCount == 0) {
                _uiState.value = _uiState.value.copy(
                    successMessage = "成功删除 $successCount 个角色"
                )
            } else {
                _uiState.value = _uiState.value.copy(
                    errorMessage = "删除完成：成功 $successCount 个，失败 $failCount 个"
                )
            }
        }
    }
    
    /**
     * 批量导出角色为 JSON
     */
    fun batchExportCharacters(context: android.content.Context) {
        viewModelScope.launch {
            // TODO: 实现批量导出功能
            _uiState.value = _uiState.value.copy(
                successMessage = "批量导出功能开发中"
            )
        }
    }
    
    /**
     * 清除消息
     */
    fun clearMessage() {
        _uiState.value = _uiState.value.copy(
            errorMessage = null,
            successMessage = null
        )
    }
    
    // ==================== 标签过滤 ====================
    
    /**
     * 加载所有可用标签
     */
    fun loadAvailableTags() {
        viewModelScope.launch {
            try {
                val tags = characterService.getAllTags()
                _availableTags.value = tags
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = "加载标签失败: ${e.message}")
            }
        }
    }
    
    /**
     * 切换标签选中状态
     */
    fun toggleTag(tag: String) {
        val currentTags = _selectedTags.value.toMutableList()
        if (currentTags.contains(tag)) {
            currentTags.remove(tag)
        } else {
            currentTags.add(tag)
        }
        _selectedTags.value = currentTags
    }
    
    /**
     * 清除所有选中标签
     */
    fun clearSelectedTags() {
        _selectedTags.value = emptyList()
    }
    
    // ==================== 排序 ====================
    
    /**
     * 设置排序选项
     */
    fun setSortOption(option: CharacterSortOption) {
        _sortOption.value = option
    }
    
    /**
     * 切换收藏过滤
     */
    fun toggleFavoriteFilter() {
        _favoriteOnly.value = !_favoriteOnly.value
    }
}

/**
 * UI 状态
 */
data class CharacterListUiState(
    val searchResults: List<Character> = emptyList(),
    val isSearching: Boolean = false,
    val isImporting: Boolean = false,
    val confirmOrigin: String? = null,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    // 过滤和排序状态
    val selectedTags: List<String> = emptyList(),
    val availableTags: List<String> = emptyList(),
    val sortOption: CharacterSortOption = CharacterSortOption.LAST_CHAT_DESC,
    val favoriteOnly: Boolean = false
)
