package com.eterultimate.eteruee.roleplay.data.local.dao

import androidx.paging.PagingSource
import androidx.room.*
import com.eterultimate.eteruee.roleplay.data.local.entity.CharacterEntity
import kotlinx.coroutines.flow.Flow
import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.serialization.RoleplayJson
import java.time.Instant
import kotlin.uuid.Uuid

/** A list item never loads a card's full prompt, greeting variants or embedded world book. */
data class CharacterSummary(
    val id: String,
    val name: String,
    val avatarUrl: String?,
    val favorite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val tagsJson: String?,
    val chatCount: Int,
    val lastChatAt: Long?
) {
    fun toCharacter() = Character(
        id = Uuid.parse(id),
        name = name,
        avatarUrl = avatarUrl,
        favorite = favorite,
        createdAt = Instant.ofEpochMilli(createdAt),
        updatedAt = Instant.ofEpochMilli(updatedAt),
        chatCount = chatCount,
        lastChatAt = lastChatAt?.let { Instant.ofEpochMilli(it) },
        tags = tagsJson?.let { RoleplayJson.decodeFromString<List<String>>(it) }.orEmpty()
    )
}

/**
 * 角色卡数据访问对象
 */
@Dao
interface CharacterDAO {
    /**
     * 获取所有角色(分页)
     */
    @Query("""
        SELECT c.id, c.name, c.avatarUrl, c.favorite, c.createdAt, c.updatedAt,
               json_extract(c.jsonData, '$.tags') AS tagsJson, count(h.id) AS chatCount,
               max(h.updatedAt) AS lastChatAt
        FROM rp_characters c
        LEFT JOIN rp_chats h ON h.characterId = c.id AND h.groupId IS NULL
        GROUP BY c.id ORDER BY c.updatedAt DESC
    """)
    fun getAllCharacters(): PagingSource<Int, CharacterSummary>

    @Query("SELECT json_extract(jsonData, '$.tags') FROM rp_characters")
    suspend fun getTagLists(): List<String?>
    
    /**
     * 获取所有角色(Flow)
     */
    @Query("SELECT * FROM rp_characters ORDER BY updatedAt DESC")
    fun getAllCharactersFlow(): Flow<List<CharacterEntity>>
    
    /**
     * 根据ID获取角色
     */
    @Query("SELECT * FROM rp_characters WHERE id = :id")
    suspend fun getCharacterById(id: String): CharacterEntity?
    
    /**
     * 插入或更新角色
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCharacter(entity: CharacterEntity)
    
    /**
     * 批量插入角色
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCharacters(entities: List<CharacterEntity>)
    
    /**
     * 删除角色
     */
    @Delete
    suspend fun deleteCharacter(entity: CharacterEntity)
    
    /**
     * 根据ID删除角色
     */
    @Query("DELETE FROM rp_characters WHERE id = :id")
    suspend fun deleteCharacterById(id: String)
    
    /**
     * 搜索角色(按名称)
     */
    @Query("SELECT * FROM rp_characters WHERE name LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    suspend fun searchCharacters(query: String): List<CharacterEntity>
    
    /**
     * 获取收藏的角色
     */
    @Query("SELECT * FROM rp_characters WHERE favorite = 1 ORDER BY updatedAt DESC")
    fun getFavoriteCharacters(): Flow<List<CharacterEntity>>
    
    /**
     * 更新角色的聊天计数
     */
    @Query("UPDATE rp_characters SET chatCount = :count, lastChatAt = :lastChatAt, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateChatCount(id: String, count: Int, lastChatAt: Long?, updatedAt: Long)
}
