package org.retrocs.retrohive.database

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ItemDao {
    @Query("SELECT * FROM items WHERE instanceId = :instanceId ORDER BY title ASC")
    fun getAllItems(instanceId: String): Flow<List<ItemEntity>>

    @Query("SELECT * FROM items WHERE instanceId = :instanceId AND serverId = :serverId LIMIT 1")
    suspend fun getItemByServerId(instanceId: String, serverId: Int): ItemEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM items WHERE instanceId = :instanceId AND serverId = :serverId LIMIT 1)")
    suspend fun isCached(instanceId: String, serverId: Int): Boolean

    @Upsert
    suspend fun cacheItem(item: ItemEntity)

    @Upsert
    suspend fun cacheItems(items: List<ItemEntity>)

    @Query("DELETE FROM items WHERE instanceId = :instanceId AND serverId = :serverId")
    suspend fun removeItem(instanceId: String, serverId: Int)

    @Query("SELECT * FROM items WHERE instanceId = :instanceId AND lastModified > :since")
    fun getItemsModifiedSince(instanceId: String, since: Long): Flow<List<ItemEntity>>
}
