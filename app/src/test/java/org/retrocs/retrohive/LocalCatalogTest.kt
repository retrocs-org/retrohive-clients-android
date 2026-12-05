package org.retrocs.retrohive

import org.junit.Assert.assertEquals
import org.junit.Test
import org.retrocs.retrohive.data.*

class LocalCatalogTest {
    private val firstLibrary = Library(1, "Home")
    private val secondLibrary = Library(2, "Club")
    private val home = Ref(id = firstLibrary.id)
    private val club = Ref(id = secondLibrary.id)
    private val amiga = Ref(id = 3, name = "Amiga", slug = "amiga")

    @Test
    fun incrementalSyncReplacesChangedRowsAndRemovesDeletedAndInaccessibleRows() {
        val original = CatalogSnapshot("first", listOf(firstLibrary, secondLibrary), emptyList(), listOf(
            Item(1, "Old title", library = home),
            Item(2, "Deleted entry", library = home),
            Item(3, "Private club entry", library = club),
        ))
        val update = CatalogUpdate("next", false, listOf(Item(1, "New title", library = home)),
            listOf(firstLibrary), emptyList(), CatalogUpdate.Deleted(listOf(2)))
        val snapshot = CatalogSnapshot.merge(original, update)
        assertEquals("next", snapshot.cursor)
        assertEquals(listOf("New title"), snapshot.items.map(Item::title))
    }

    @Test
    fun offlineSearchRespectsLibrarySectionPlatformAndStatus() {
        val snapshot = CatalogSnapshot("now", listOf(firstLibrary, secondLibrary), emptyList(), listOf(
            Item(1, "Superfrog", library = home, domain = Domain.SOFTWARE.slug,
                barcode = "0001234567890", platform = amiga, status = Status.OWNED.slug),
            Item(2, "Superfrog", library = home, domain = Domain.SOFTWARE.slug,
                platform = amiga, status = Status.WISHLIST.slug),
            Item(3, "Superfrog", library = club, domain = Domain.SOFTWARE.slug,
                platform = amiga, status = Status.OWNED.slug),
        ))
        assertEquals(listOf(1), snapshot.browse(Domain.SOFTWARE, 1, "amiga 000123",
            null, SortOrder.TITLE, "amiga").map(Item::id))
        assertEquals(listOf(2), snapshot.browse(null, 1, "superfrog",
            Status.WISHLIST, SortOrder.ADDED, null).map(Item::id))
        assertEquals(emptyList<Item>(), snapshot.browse(Domain.HARDWARE, 1, "superfrog",
            null, SortOrder.TITLE, null))
    }
}
