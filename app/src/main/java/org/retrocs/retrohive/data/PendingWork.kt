package org.retrocs.retrohive.data

internal sealed interface PendingWork {
    data class NewItem(
        val domain: Domain,
        val libraryId: Int?,
        val barcode: String?,
        val title: String?,
    ) : PendingWork

    data class Edit(val itemId: Int, val title: String?) : PendingWork
    data class Photo(val itemId: Int, val failed: Boolean) : PendingWork
}
