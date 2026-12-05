package org.retrocs.retrohive.data

import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.retrocs.retrohive.net.ApiClient

@Serializable
internal data class CatalogUpdate(
    @SerialName("server_time") val cursor: String,
    @SerialName("full_sync") val full: Boolean,
    val items: List<Item>,
    val libraries: List<Library>,
    val platforms: List<Platform>,
    val deleted: Deleted = Deleted(),
) {
    @Serializable
    data class Deleted(val items: List<Int> = emptyList())
}

@Serializable
internal data class CatalogSnapshot(
    val cursor: String,
    val libraries: List<Library>,
    val platforms: List<Platform>,
    val items: List<Item>,
) {
    fun browse(
        domain: Domain?, libraryId: Int?, query: String, status: Status?,
        sort: SortOrder, platform: String?,
    ): List<Item> {
        val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        val rows = items.filter { item ->
            (domain == null || item.domain == domain.slug) &&
                (libraryId == null || item.library?.id == libraryId) &&
                (platform == null || item.platform?.slug == platform) &&
                (status?.let { it == Status.from(item.status) }
                    ?: (Status.from(item.status) == Status.OWNED || Status.from(item.status) == Status.ORDERED)) &&
                terms.all { term ->
                    listOf(item.title, item.subtitle, item.barcode, item.platform?.name,
                        item.notes, item.publisher?.name, item.developer?.name).plus(item.tags)
                        .any { it?.contains(term, ignoreCase = true) == true }
                }
        }
        val byTitle = compareBy<Item> { (it.sortTitle ?: it.title).lowercase() }.thenBy { it.id }
        return when (sort) {
            SortOrder.TITLE -> rows.sortedWith(byTitle)
            SortOrder.ADDED -> rows.sortedWith(compareByDescending<Item> { it.createdAt }.then(byTitle))
            SortOrder.UPDATED -> rows.sortedWith(compareByDescending<Item> { it.updatedAt }.then(byTitle))
            SortOrder.YEAR -> rows.sortedWith(compareBy<Item> { it.releaseYear ?: Int.MAX_VALUE }.then(byTitle))
        }
    }

    companion object {
        fun merge(previous: CatalogSnapshot?, update: CatalogUpdate): CatalogSnapshot {
            val allowed = update.libraries.map { it.id }.toSet()
            val items = if (update.full) mutableMapOf() else
                previous?.items.orEmpty().associateBy(Item::id).toMutableMap()
            update.deleted.items.forEach(items::remove)
            update.items.forEach { items[it.id] = it }
            return CatalogSnapshot(update.cursor, update.libraries, update.platforms,
                items.values.filter { it.library?.id in allowed })
        }
    }
}

internal class LocalCatalog(directory: File) {
    private val path = File(directory, "catalogue.json")
    private val file = AtomicFile(path)
    private val lock = Mutex()

    private var current: CatalogSnapshot? = null

    @Synchronized
    fun read(): CatalogSnapshot? {
        current?.let { return it }
        return runCatching {
            ApiClient.json.decodeFromString(CatalogSnapshot.serializer(), file.readFully().decodeToString())
        }.getOrNull()?.also { current = it }
    }

    suspend fun refresh(client: ApiClient) = lock.withLock {
        val previous = read()
        var update = client.catalogUpdate(previous?.cursor)
        val oldLibraries = previous?.libraries.orEmpty().map { it.id to it.access }.toSet()
        if (!update.full && update.libraries.map { it.id to it.access }.toSet() != oldLibraries) {
            update = client.catalogUpdate(null)
        }
        val updated = CatalogSnapshot.merge(previous, update)
        persist(updated)
        updated
    }

    @Synchronized
    private fun persist(updated: CatalogSnapshot) {
        path.parentFile?.mkdirs()
        val stream = file.startWrite()
        try {
            stream.write(ApiClient.json.encodeToString(CatalogSnapshot.serializer(), updated).encodeToByteArray())
            file.finishWrite(stream)
            current = updated
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
