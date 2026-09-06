package org.retrocs.retrohive.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "pending_writes")
data class PendingWrite(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(defaultValue = "'legacy'")
    val instanceId: String,
    val entityType: String,
    val operation: String,
    val payload: String,
    val retryCount: Int = 0,
    val lastAttemptedAt: Long? = null,
    val nextRetryAt: Long? = null,
    val failed: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)
