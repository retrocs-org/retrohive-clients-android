package org.retrocs.retrohive.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sync_metadata")
data class SyncMetadata(
    @PrimaryKey
    val key: String,
    val lastModified: String? = null,
    val etag: String? = null,
    val lastSyncedAt: Long = System.currentTimeMillis()
)
