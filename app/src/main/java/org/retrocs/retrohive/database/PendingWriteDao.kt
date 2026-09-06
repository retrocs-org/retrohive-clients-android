package org.retrocs.retrohive.database

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingWriteDao {
    @Query("SELECT * FROM pending_writes WHERE (instanceId = :instanceId OR instanceId = 'legacy') AND failed = 0 AND (nextRetryAt IS NULL OR nextRetryAt <= :now) ORDER BY createdAt ASC LIMIT 10")
    fun getPendingWrites(instanceId: String, now: Long = System.currentTimeMillis()): Flow<List<PendingWrite>>
    
    @Query("SELECT * FROM pending_writes WHERE (instanceId = :instanceId OR instanceId = 'legacy') AND failed = 0 AND (nextRetryAt IS NULL OR nextRetryAt <= :now) ORDER BY createdAt ASC LIMIT 10")
    suspend fun getPendingWritesSync(instanceId: String, now: Long = System.currentTimeMillis()): List<PendingWrite>
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueueWrite(write: PendingWrite): Long
    
    @Delete
    suspend fun deleteWrite(write: PendingWrite)
    
    @Query("UPDATE pending_writes SET retryCount = retryCount + 1, lastAttemptedAt = :attemptedAt, nextRetryAt = :nextRetryAt, failed = :failed WHERE id = :id")
    suspend fun markWriteAttempted(id: Long, attemptedAt: Long, nextRetryAt: Long?, failed: Boolean)
}
