package org.retrocs.retrohive.sync

import android.content.Context
import android.util.Base64
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import org.retrocs.retrohive.database.ItemEntity
import org.retrocs.retrohive.database.ItemDao
import org.retrocs.retrohive.database.PendingWrite
import org.retrocs.retrohive.database.PendingWriteDao
import org.retrocs.retrohive.database.SyncMetadata
import org.retrocs.retrohive.database.SyncMetadataDao
import org.retrocs.retrohive.net.ApiClient
import kotlin.math.pow

/**
 * SyncManager orchestrates offline-first sync with conflict resolution.
 *
 * Handles draining pending writes to the server, pulling delta updates,
 * and resolving conflicts using lastModified timestamps.
 */
class SyncManager(
    private val context: Context,
    private val initialApiClient: ApiClient?,
    private val itemDao: ItemDao,
    private val pendingWriteDao: PendingWriteDao,
    private val syncMetadataDao: SyncMetadataDao
) {
    
    companion object {
        private const val BASE_DELAY_SECONDS = 1L
        private const val MAX_DELAY_SECONDS = 3600L
        private const val MAX_RETRIES = 10
    }
    
    private val workManager = WorkManager.getInstance(context)
    /** Resolve the currently selected server at execution time. The app-level
     * SyncManager outlives server switches, so retaining the client from launch
     * would send later writes to the wrong RetroHive instance. */
    private fun activeSession() = org.retrocs.retrohive.data.Session(context)
    private fun activeClient(): ApiClient = activeSession().client() ?: initialApiClient
        ?: throw IllegalStateException("No signed-in instance configured")
    private fun activeInstanceId(): String = activeSession().currentServerId ?: "legacy"
    
    /**
     * Trigger a full sync: drain pending writes, then pull server deltas.
     */
    fun sync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        
        val syncWork = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .addTag("sync")
            .build()
        
        workManager.enqueue(syncWork)
    }
    
    /**
     * Trigger a lightweight delta sync (no pending write replay).
     */
    fun syncDeltas() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        
        val deltaWork = OneTimeWorkRequestBuilder<DeltaSyncWorker>()
            .setConstraints(constraints)
            .addTag("delta_sync")
            .build()
        
        workManager.enqueue(deltaWork)
    }
    
    /**
     * Queue a local change for sync to the server.
     *
     * Matches iOS `SyncService.queueWrite(entityType, operation, payload)`.
     * Tries the API call first if online; only queues on failure.
     */
    suspend fun queue(
        entityType: String,
        operation: String,
        payload: String
    ): Long? {
        return withContext(Dispatchers.IO) {
            // Every caller reaches this only after its foreground API request
            // failed. Queue durably instead of immediately retrying the same
            // mutation: a retry that succeeds here cannot return the created/
            // updated object to the screen and can lead to duplicate submissions.
            val write = PendingWrite(
                instanceId = activeInstanceId(),
                entityType = entityType,
                operation = operation,
                payload = payload
            )
            pendingWriteDao.enqueueWrite(write)
        }
    }
    
    /**
     * Process pending writes from the queue.
     *
      * Supports Item, Tag, Price, and PriceObservation entity types — matches iOS `executeWrite`.
     */
    suspend fun drainPendingWritesSync() {
        val instanceId = activeInstanceId()
        val pending = pendingWriteDao.getPendingWritesSync(instanceId)
        
        for (write in pending) {
            var success = false
            
            try {
                success = executeWrite(write.entityType, write.operation, write.payload)
            } catch (e: Exception) {
                success = false
            }
            
            if (success) {
                pendingWriteDao.deleteWrite(write)
            } else {
                markWriteFailed(write)
            }
        }
    }
    
    /**
       * Pull deltas from the server and resolve conflicts.
       */
    suspend fun pullDeltasSync() {
        val instanceId = activeInstanceId()
        val metadataKey = "items_collection:$instanceId"
        val syncMeta = syncMetadataDao.getMetadata(metadataKey)
        val cachedEtag = syncMeta?.etag
        val cachedLastModified = syncMeta?.lastModified
        
        val response = activeClient().getItemsConditional(cachedEtag, cachedLastModified)
        
        // 304 Not Modified
        if (response == null) {
            return
        }
        
        val items = response.items
        val newEtag = response.etag
        val newLastModified = response.lastModified
        
        // Update sync metadata with response headers
        if (newEtag != null || newLastModified != null) {
            syncMetadataDao.upsert(SyncMetadata(
                key = metadataKey,
                etag = newEtag,
                lastModified = newLastModified,
                lastSyncedAt = System.currentTimeMillis()
            ))
        }
        
        // Convert server Items to ItemEntities for database operations
        val serverEntities = items.map { item ->
            ItemEntity(
                instanceId = instanceId,
                serverId = item.id,
                title = item.title,
                subtitle = item.subtitle,
                releaseYear = item.releaseYear,
                kind = item.kind,
                domain = item.domain,
                condition = item.condition,
                status = item.status,
                syncState = "synced",
                notes = item.notes,
                tags = item.tags.joinToString(","),
                barcode = item.barcode,
                body = item.description,
                platformId = item.platform?.id,
                platformName = item.platform?.name,
                categoryId = item.category?.id,
                categoryName = item.category?.name,
                developerId = item.developer?.id,
                developerName = item.developer?.name,
                publisherId = item.publisher?.id,
                publisherName = item.publisher?.name,
                locationId = item.location?.id,
                locationName = item.location?.name,
                coverThumb = item.cover?.thumb,
                coverDisplay = item.cover?.display,
                coverSource = item.cover?.source,
                acquiredPrice = null,
                acquiredOn = null,
                currency = null,
                soldPrice = null,
                soldOn = null,
                soldCurrency = null,
                lastModified = item.lastModified,
                etag = newEtag,
                fetchedAt = System.currentTimeMillis()
            )
        }
        
        val serverIds = serverEntities.map { it.serverId }.toSet()
        val localItems = itemDao.getAllItems(instanceId).first()
        val localIds = localItems.map { it.serverId }.toSet()
        
        for (localItem in localItems) {
            if (!serverIds.contains(localItem.serverId)) {
                // Absence means deletion only when we know the server response
                // represented the complete collection.
                if (!response.complete) continue
                // Item deleted on server
                if (localItem.syncState == "pending_sync") {
                    // Keep local if has unsynced changes
                } else {
                    itemDao.removeItem(instanceId, localItem.serverId)
                }
            } else {
                // Item exists on both sides
                val serverItem = serverEntities.find { it.serverId == localItem.serverId }
                if (serverItem != null) {
                    val localChanged = localItem.syncState == "pending_sync"
                    val serverChanged = localItem.lastModified != serverItem.lastModified
                    
                    if (localChanged && serverChanged) {
                        // Conflict resolution: last-modified wins
                        if (localItem.lastModified != null && serverItem.lastModified != null) {
                            if (localItem.lastModified > serverItem.lastModified) {
                                // Local is newer - keep local
                                itemDao.cacheItem(localItem.copy(syncState = "synced"))
                            } else {
                                // Server is newer - apply server
                                itemDao.cacheItem(serverItem)
                            }
                        } else {
                            // Fallback: server wins
                            itemDao.cacheItem(serverItem)
                        }
                    } else if (serverChanged) {
                        // Only server changed
                        itemDao.cacheItem(serverItem)
                    } else if (localChanged) {
                        // Only local changed
                        itemDao.cacheItem(localItem.copy(syncState = "pending_sync"))
                    }
                }
            }
        }
        
        // Add new server items
        for (serverItem in serverEntities) {
            if (!localIds.contains(serverItem.serverId)) {
                itemDao.cacheItem(serverItem)
            }
        }
    }
    
    private suspend fun markWriteFailed(write: PendingWrite) {
        val newRetryCount = write.retryCount + 1
        
        if (newRetryCount >= MAX_RETRIES) {
            pendingWriteDao.markWriteAttempted(write.id, System.currentTimeMillis(), null, true)
        } else {
            val delay = BASE_DELAY_SECONDS * 2.0.pow(newRetryCount.toDouble()).toLong()
            val cappedDelay = minOf(delay, MAX_DELAY_SECONDS)
            pendingWriteDao.markWriteAttempted(
                write.id,
                System.currentTimeMillis(),
                System.currentTimeMillis() + cappedDelay * 1000,
                false
            )
        }
    }
    
    /**
     * Execute a write operation against the server.
     *
      * Supports Item, Tag, Price, and PriceObservation entity types — mirrors iOS `executeWrite`.
     */
    private suspend fun executeWrite(entityType: String, operation: String, payload: String): Boolean {
        return try {
            val json = ApiClient.json.parseToJsonElement(payload).jsonObject
            when (entityType) {
                "Item" -> executeItemWrite(json, operation)
                "Tag" -> executeTagWrite(json, operation)
                "Price" -> executePriceWrite(json, operation)
                "PriceObservation" -> executePriceWrite(json, operation)
                "Photo" -> executePhotoWrite(json, operation)
                "Metadata" -> executeMetadataWrite(json, operation)
                "Library" -> executeLibraryWrite(json, operation)
                "Settings" -> executeSettingsWrite(json, operation)
                "Notification" -> executeNotificationWrite(json, operation)
                "Category" -> executeCategoryWrite(json, operation)
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Execute an Item operation (create/update/delete). */
    private suspend fun executeItemWrite(json: JsonObject, operation: String): Boolean {
        return when (operation) {
            "create" -> {
                activeClient().createItem(json)
                true
            }
            "update" -> {
                val id = (json["id"] ?: json["itemId"]) as? JsonPrimitive
                if (id != null) {
                    val changes = JsonObject(json.filterKeys { it != "id" && it != "itemId" })
                    activeClient().updateItem(id.intOrNull ?: return false, changes)
                    true
                } else {
                    false
                }
            }
            "delete" -> {
                val id = (json["id"] ?: json["itemId"]) as? JsonPrimitive
                if (id != null) {
                    val itemId = id.intOrNull ?: return false
                    activeClient().deleteItem(itemId)
                    itemDao.removeItem(activeInstanceId(), itemId)
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    /** Execute a Tag operation (create/update/delete). */
    private suspend fun executeTagWrite(json: JsonObject, operation: String): Boolean {
        return when (operation) {
            "create" -> {
                val name = (json["name"] as? JsonPrimitive)?.contentOrNull
                if (name != null) {
                    activeClient().createTag(name)
                    true
                } else {
                    false
                }
            }
            "update" -> {
                val id = (json["id"] as? JsonPrimitive)?.intOrNull
                val name = (json["name"] as? JsonPrimitive)?.contentOrNull
                if (id != null && name != null) {
                    activeClient().updateTag(id, name)
                    true
                } else {
                    false
                }
            }
            "delete" -> {
                val id = (json["id"] as? JsonPrimitive)?.intOrNull
                if (id != null) {
                    activeClient().deleteTag(id)
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    /** Execute a Price operation (create). */
    private suspend fun executePriceWrite(json: JsonObject, operation: String): Boolean {
        return when (operation) {
            "create" -> {
                val itemId = (json["item_id"] ?: json["itemId"]) as? JsonPrimitive
                val amount = (json["amount"] as? JsonPrimitive)?.doubleOrNull
                if (itemId != null && amount != null) {
                    val currency = (json["currency"] as? JsonPrimitive)?.contentOrNull
                    val band = (json["band"] as? JsonPrimitive)?.contentOrNull
                    val observedOn = (json["observed_on"] ?: json["observedOn"]) as? JsonPrimitive
                    activeClient().addObservation(
                        itemId = itemId.intOrNull ?: return false,
                        amount = amount,
                        currency = currency,
                        band = band,
                        observedOn = observedOn?.contentOrNull
                    )
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    /** Execute a Photo operation (create/update/delete). */
    private suspend fun executePhotoWrite(json: JsonObject, operation: String): Boolean {
        return when (operation) {
            "create" -> {
                val itemId = (json["item_id"] ?: json["itemId"]) as? JsonPrimitive
                val kind = (json["kind"] as? JsonPrimitive)?.contentOrNull
                val caption = (json["caption"] as? JsonPrimitive)?.contentOrNull
                val data = (json["data"] as? JsonPrimitive)?.contentOrNull
                if (itemId != null && kind != null && data != null) {
                    val bytes = Base64.decode(data, Base64.NO_WRAP)
                    activeClient().uploadImage(
                        itemId = itemId.intOrNull ?: return false,
                        bytes = bytes,
                        filename = "photo-${System.currentTimeMillis()}.jpg",
                        kind = org.retrocs.retrohive.data.ImageKind.from(kind),
                        caption = caption ?: ""
                    )
                    true
                } else {
                    false
                }
            }
            "update" -> {
                val id = (json["id"] as? JsonPrimitive)?.intOrNull
                if (id != null) {
                    val changes = JsonObject(json.filterKeys { it != "id" })
                    activeClient().updateImage(id, changes)
                    true
                } else {
                    false
                }
            }
            "delete" -> {
                val id = (json["id"] as? JsonPrimitive)?.intOrNull
                if (id != null) {
                    activeClient().deleteImage(id)
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    /** Execute a Metadata apply operation. */
    private suspend fun executeMetadataWrite(json: JsonObject, operation: String): Boolean {
        return try {
            val itemId = json["itemId"]?.let { (it as? JsonPrimitive)?.intOrNull }
            val candidateId = json["candidateId"]?.let { (it as? JsonPrimitive)?.intOrNull }
            val fields = (json["fields"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
            val art = (json["art"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: emptyList()
            val prices = (json["prices"] as? JsonPrimitive)?.contentOrNull?.toBoolean() ?: false
            val kindsRaw = json["kinds"]
            val kinds: Map<Int, String> = when (kindsRaw) {
                is JsonArray -> kindsRaw.mapIndexedNotNull { i, e ->
                    (e as? JsonPrimitive)?.contentOrNull?.let { i to it }
                }.toMap()
                else -> emptyMap()
            }
            
            if (itemId != null && candidateId != null) {
                val candidate = org.retrocs.retrohive.data.MetadataCandidate(
                    raw = buildJsonObject {
                        json["candidateVersion"]?.let { put("version", it) }
                        json["candidateTitle"]?.let { put("title", it) }
                        fields.forEach { put(it, JsonPrimitive("")) }
                        if (art.isNotEmpty()) {
                            put("images", JsonArray(art.map { JsonArray(emptyList()) }))
                        }
                        if (prices) {
                            put("prices", JsonArray(emptyList()))
                        }
                    },
                    id = candidateId
                )
                activeClient().metadataApply(itemId, candidate, fields, art, prices = prices, kinds = kinds)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Execute a Library operation (update/invite). */
    private suspend fun executeLibraryWrite(json: JsonObject, operation: String): Boolean {
        return try {
            when (operation) {
                "update" -> {
                    val id = (json["id"] as? JsonPrimitive)?.intOrNull ?: (json["libraryId"] as? JsonPrimitive)?.intOrNull
                    if (id != null) {
                        activeClient().updateLibrary(id, json)
                        true
                    } else {
                        false
                    }
                }
                "invite" -> {
                    val libraryId = (json["libraryId"] as? JsonPrimitive)?.intOrNull
                    val userId = (json["userId"] as? JsonPrimitive)?.intOrNull
                    val level = (json["level"] as? JsonPrimitive)?.contentOrNull
                    if (libraryId != null && userId != null && level != null) {
                        activeClient().inviteToLibrary(libraryId, userId, level)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Execute a Settings update operation. */
    private suspend fun executeSettingsWrite(json: JsonObject, operation: String): Boolean {
        return try {
            activeClient().updateSettings(json)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Execute a Notification preferences update operation. */
    private suspend fun executeNotificationWrite(json: JsonObject, operation: String): Boolean {
        return try {
            activeClient().updateNotificationPrefs(json)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Execute a Category operation (create). */
    private suspend fun executeCategoryWrite(json: JsonObject, operation: String): Boolean {
        return try {
            val name = (json["name"] as? JsonPrimitive)?.contentOrNull
            val parentId = (json["parentId"] as? JsonPrimitive)?.intOrNull
            if (name != null) {
                val made = activeClient().createCategory(name, parentId ?: 0)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
    
    /**
     * Worker that drains pending writes and pulls deltas.
     */
    class SyncWorker(
        context: Context,
        params: WorkerParameters
    ) : CoroutineWorker(context, params) {
        
        override suspend fun doWork(): Result {
            return try {
                val db = org.retrocs.retrohive.database.RetroHiveDatabase.getDatabase(applicationContext)
                val session = org.retrocs.retrohive.data.Session(applicationContext)
                val apiClient = session.client()
                    ?: throw Exception("No signed-in instance configured")
                
                val syncManager = SyncManager(
                    applicationContext,
                    apiClient,
                    db.itemDao(),
                    db.pendingWriteDao(),
                    db.syncMetadataDao()
                )
                
                // Drain pending writes
                syncManager.drainPendingWritesSync()
                
                // Pull deltas
                syncManager.pullDeltasSync()
                
                Result.success()
            } catch (e: Exception) {
                Result.retry()
            }
        }
    }
    
    /**
     * Worker that pulls only server deltas.
     */
    class DeltaSyncWorker(
        context: Context,
        params: WorkerParameters
    ) : CoroutineWorker(context, params) {
        
        override suspend fun doWork(): Result {
            return try {
                val db = org.retrocs.retrohive.database.RetroHiveDatabase.getDatabase(applicationContext)
                val session = org.retrocs.retrohive.data.Session(applicationContext)
                val apiClient = session.client()
                    ?: throw Exception("No signed-in instance configured")
                
                val syncManager = SyncManager(
                    applicationContext,
                    apiClient,
                    db.itemDao(),
                    db.pendingWriteDao(),
                    db.syncMetadataDao()
                )
                
                syncManager.pullDeltasSync()
                
                Result.success()
            } catch (e: Exception) {
                Result.retry()
            }
        }
    }
    
    private fun jsonObjectsFromMap(map: Map<String, String>): JsonObject {
        return buildJsonObject {
            for ((key, value) in map) {
                put(key, JsonPrimitive(value))
            }
        }
    }
}
