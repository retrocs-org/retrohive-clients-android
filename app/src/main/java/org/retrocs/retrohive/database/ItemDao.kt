package org.retrocs.retrohive.database

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ItemDao {
    @Query("SELECT * FROM items ORDER BY title ASC")
    fun getAllItems(): Flow<List<ItemEntity>>
    
    @Query("SELECT * FROM items WHERE serverId = :serverId LIMIT 1")
    suspend fun getItemByServerId(serverId: Int): ItemEntity?
    
    @Query("SELECT EXISTS(SELECT 1 FROM items WHERE serverId = :serverId LIMIT 1)")
    suspend fun isCached(serverId: Int): Boolean
    
    @Upsert
    suspend fun cacheItem(item: ItemEntity)
    
    @Upsert
    suspend fun cacheItems(items: List<ItemEntity>)
    
    @Query("DELETE FROM items WHERE serverId = :serverId")
    suspend fun removeItem(serverId: Int)
    
    @Query("SELECT * FROM items WHERE lastModified > :since")
    fun getItemsModifiedSince(since: Long): Flow<List<ItemEntity>>
}
