package org.retrocs.retrohive.database

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(tableName = "items", primaryKeys = ["instanceId", "serverId"])
data class ItemEntity(
    val instanceId: String,
    val serverId: Int,
    val title: String,
    val subtitle: String? = null,
    val releaseYear: Int? = null,
    val kind: String? = null,
    val domain: String? = null,
    val condition: String? = null,
    val status: String? = null,
    @ColumnInfo(defaultValue = "'synced'")
    val syncState: String = "synced",
    val notes: String? = null,
    val tags: String? = null,
    val barcode: String? = null,
    val body: String? = null,
    val platformId: Int? = null,
    val platformName: String? = null,
    val categoryId: Int? = null,
    val categoryName: String? = null,
    val developerId: Int? = null,
    val developerName: String? = null,
    val publisherId: Int? = null,
    val publisherName: String? = null,
    val locationId: Int? = null,
    val locationName: String? = null,
    val coverThumb: String? = null,
    val coverDisplay: String? = null,
    val coverSource: String? = null,
    val acquiredPrice: Double? = null,
    val acquiredOn: String? = null,
    val currency: String? = null,
    val soldPrice: Double? = null,
    val soldOn: String? = null,
    val soldCurrency: String? = null,
    val lastModified: String? = null,
    val etag: String? = null,
    val fetchedAt: Long = System.currentTimeMillis()
)
