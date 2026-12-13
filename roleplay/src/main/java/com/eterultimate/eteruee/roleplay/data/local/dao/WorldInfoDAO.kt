package com.eterultimate.eteruee.roleplay.data.local.dao

import androidx.room.*
import com.eterultimate.eteruee.roleplay.data.local.entity.WorldInfoEntity
import kotlinx.coroutines.flow.Flow

data class WorldInfoInventoryRow(val id: String, val name: String, val extensionsJson: String?)

/**
 * 世界书数据访问对象
 */
@Dao
interface WorldInfoDAO {
    @Query("""
        SELECT id, name, CASE WHEN json_valid(jsonData)
        THEN json_extract(jsonData, '$.extensions') END AS extensionsJson
        FROM rp_world_infos ORDER BY updatedAt DESC
    """)
    suspend fun inventory(): List<WorldInfoInventoryRow>

    /**
     * 获取所有世界书
     */
    @Query("SELECT * FROM rp_world_infos ORDER BY updatedAt DESC")
    fun getAllWorldInfos(): Flow<List<WorldInfoEntity>>
    
    /**
     * 根据ID获取世界书
     */
    @Query("SELECT * FROM rp_world_infos WHERE id = :id")
    suspend fun getWorldInfoById(id: String): WorldInfoEntity?
    
    /**
     * 插入或更新世界书
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorldInfo(entity: WorldInfoEntity)
    
    /**
     * 删除世界书
     */
    @Delete
    suspend fun deleteWorldInfo(entity: WorldInfoEntity)
    
    /**
     * 根据ID删除世界书
     */
    @Query("DELETE FROM rp_world_infos WHERE id = :id")
    suspend fun deleteWorldInfoById(id: String)
    
    /**
     * 搜索世界书(按名称)
     */
    @Query("SELECT * FROM rp_world_infos WHERE name LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    suspend fun searchWorldInfos(query: String): List<WorldInfoEntity>
}
