package org.retrocs.retrohive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.*
import org.retrocs.retrohive.net.ApiClient

/**
 * One section of one library, read only.
 *
 * Laid out to match the iOS client: a rounded search field with the magnifier
 * inside it, rows that are a cover, two lines and a chevron, and dividers that
 * start where the text does. The two apps are the same app on two phones, and a
 * person carrying both should not have to learn the second one.
 *
 * The library is chosen above this, in the bar, and arrives as a parameter -
 * every tab was fetching the same list of libraries for itself, which is three
 * requests for an answer that does not differ between them.
 */
@Composable
fun BrowseScreen(
    session: Session,
    domain: Domain,
    libraryId: Int?,
    onOpen: (Int) -> Unit,
    // Called when the engine rejects the credential, so the shell can go back to
    // the sign-in screen. A callback rather than this screen navigating: the
    // list does not own the shell and should not decide what replaces it.
    onSignedOut: () -> Unit = {},
    // Bumped when an edit is saved, so the list asks again rather than showing
    // the row as it was drawn.
    refreshKey: Int = 0,
    /**
     * Showing what is wanted rather than what is owned.
     *
     * A filter rather than a fifth tab: the wishlist is the same four sections
     * seen differently, and a tab would ask somebody to leave Software to find
     * the Amiga game they are hunting for.
     *
     * Owned by the activity, because the control for it lives in the bar - the
     * same shape as the library, and the same reason.
     */
    wishlist: Boolean = false,
    /**
     * Showing what has been sold rather than what is on the shelf.
     *
     * Sold entries are kept - what a copy fetched and when is the point of
     * recording a sale - and they are not on the shelf, so the engine leaves
     * them out of a browse that does not ask for a status. Which left them
     * reachable from nowhere on a phone: no filter here offered it, so a sold
     * entry could be found only by searching for it by name.
     */
    sold: Boolean = false,
    /**
     * How the list is ordered. Owned by the activity, because the menu for it
     * lives in the bar - the same shape as the library and the wishlist, and the
     * same reason: four tabs holding four copies would disagree.
     */
    sort: SortOrder = SortOrder.TITLE,
    onSortChange: (SortOrder) -> Unit = {},
    onWishlistChange: (Boolean) -> Unit = {},
    onSoldChange: (Boolean) -> Unit = {},
    /**
     * The platform being shown, by slug, or every one.
     *
     * Owned by the activity because the control for it lives in the bar - the
     * same shape as the library and the wishlist. Reset per section there, not
     * carried: "Amiga" means nothing on the Video tab.
     */
    platform: String? = null,
    /// Told what this section has, so the bar can offer them.
    onPlatformsLoaded: (List<Platform>) -> Unit = {},
    /// A code the scanner read, or null. Passed in rather than scanned here: the
    /// scanner is a destination the shell navigates to, and a list does not own
    /// what replaces it.
    scannedCode: String? = null,
    onScanRequested: () -> Unit = {},
    onScanHandled: () -> Unit = {},
    onAddBarcode: (String) -> Unit,
    onOpenScan: (Int) -> Unit,
    onScanNext: () -> Unit,
) {
    var items by remember(domain) { mutableStateOf<List<Item>>(emptyList()) }
    var search by remember(domain) { mutableStateOf("") }
    var page by remember(domain) { mutableStateOf(1) }
    var pages by remember(domain) { mutableStateOf(1) }
    var loading by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var scanChoices by remember { mutableStateOf<List<Item>>(emptyList()) }
    var offlineScan by remember { mutableStateOf<String?>(null) }
    var offlineCursor by remember { mutableStateOf<String?>(null) }
    val catalog = session.catalog()
    val status = if (wishlist) Status.WISHLIST else if (sold) Status.SOLD else null
    var request by remember { mutableStateOf(0) }

    LaunchedEffect(catalog, refreshKey) {
        val client = session.client() ?: return@LaunchedEffect
        if (catalog == null) return@LaunchedEffect
        try {
            withContext(Dispatchers.IO) { catalog.refresh(client) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Live browsing remains available if an instance lacks sync.
        }
    }
    var sortOpen by remember { mutableStateOf(false) }
    // Whether a search looks in every section or only this one.
    //
    // Everywhere by default, because that is what somebody typing a name wants:
    // "Superfrog" is a question about a shelf rather than about the Software
    // tab, and a search that silently excludes three quarters of a catalogue
    // answers it wrongly without saying so.
    var everywhere by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    suspend fun fetch(replacing: Boolean, reconnect: Boolean = false) {
        val client = session.client() ?: return
        val sequence = ++request
        val query = search
        val section = if (query.isNotBlank() && everywhere) null else domain
        val nextPage = if (replacing || offlineCursor != null) 1 else page + 1
        loading = true
        problem = null
        try {
            if (offlineCursor != null && !reconnect) {
                val cached = withContext(Dispatchers.IO) {
                    catalog?.read()?.browse(section, libraryId, query, status, sort, platform)
                }
                if (cached != null) {
                    if (sequence == request) items = cached
                    return
                }
            }
            val (rows, total) = withContext(Dispatchers.IO) {
                client.items(section, libraryId, query, nextPage, status, sort, platform)
            }
            if (sequence != request) return
            items = if (nextPage == 1) rows else (items + rows).distinctBy(Item::id)
            page = nextPage
            pages = total
            offlineCursor = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiClient.SignedOut) {
            session.signedOutByServer(e.message ?: "That session has ended.")
            onSignedOut()
        } catch (e: Exception) {
            val cached = if (e is ApiClient.Failure && e.code == 0) {
                withContext(Dispatchers.IO) {
                    catalog?.read()?.let { it.cursor to it.browse(section, libraryId, query, status, sort, platform) }
                }
            } else null
            if (sequence != request) return
            if (cached != null) {
                offlineCursor = cached.first
                items = cached.second
                page = 1
                pages = 1
            } else {
                if (replacing) items = emptyList()
                offlineCursor = null
                problem = e.message ?: "Could not load the catalogue."
            }
        } finally {
            if (sequence == request) loading = false
        }
    }

    fun reload(reconnect: Boolean = false) = scope.launch {
        fetch(replacing = true, reconnect = reconnect)
        if (reconnect && offlineCursor == null) {
            val client = session.client() ?: return@launch
            try {
                withContext(Dispatchers.IO) { catalog?.refresh(client) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed refresh leaves the previous complete snapshot in place.
            }
        }
    }

    fun showMatches(matches: List<Item>) {
        if (matches.size == 1) onOpenScan(matches.single().id)
        else scanChoices = matches
    }

    suspend fun lookUp(code: String) {
        problem = null
        scanChoices = emptyList()
        val saved = withContext(Dispatchers.IO) {
            catalog?.read()?.items.orEmpty().filter { it.barcode == code }
        }
        if (saved.isNotEmpty()) {
            showMatches(saved)
            return
        }
        if (offlineCursor != null) {
            offlineScan = code
            return
        }
        val client = session.client() ?: return
        try {
            val result = withContext(Dispatchers.IO) { client.barcode(code) }
            if (result.items.isEmpty()) onAddBarcode(result.barcode) else showMatches(result.items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiClient.SignedOut) {
            session.signedOutByServer(e.message ?: "That session has ended.")
            onSignedOut()
        } catch (e: Exception) {
            if (e is ApiClient.Failure && e.code == 0) offlineScan = code
            else problem = e.message ?: "Could not look up the barcode."
        }
    }

    LaunchedEffect(domain, libraryId, refreshKey, everywhere, wishlist, sold, sort, platform, catalog) {
        if (scannedCode == null) fetch(replacing = true)
    }

    // The machines this section has, for the filter. Scoped to the section and
    // the library, so the Video tab is not offered the Amiga.
    //
    // Fetched here and handed up: the list knows its own section, and the bar
    // that draws the menu does not.
    LaunchedEffect(domain, libraryId) {
        val client = session.client() ?: return@LaunchedEffect
        onPlatformsLoaded(try {
            // Only what this section actually holds. A filter offering a machine
            // with nothing on it is a filter that empties the page.
            withContext(Dispatchers.IO) { client.platforms(domain, libraryId, nonEmpty = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiClient.Failure && e.code == 0) withContext(Dispatchers.IO) {
                val snapshot = catalog?.read()
                val ids = snapshot?.items.orEmpty().filter {
                    it.domain == domain.slug && (libraryId == null || it.library?.id == libraryId)
                }.mapNotNull { it.platform?.id }.toSet()
                snapshot?.platforms.orEmpty().filter { it.id in ids }
            } else emptyList()
        })
    }

    // A scan arrives as a value rather than an event, so this consumes it and
    // says so - otherwise coming back to this screen would look it up again.
    LaunchedEffect(scannedCode) {
        val code = scannedCode
        if (code != null) {
            lookUp(code)
            onScanHandled()
        }
    }

    Column(Modifier.fillMaxSize()) {
        // The four things that act on this list, on the row it starts at.
        //
        // Sorting, the wishlist and the platform filter all change what the list
        // shows; the scanner changes what somebody is looking at. Grouping them
        // beside the field puts every control for this list in one place rather
        // than splitting them between here and the navigation bar.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                SearchField(
                    value = search,
                    placeholder = if (everywhere) "Search everything"
                                  else "Search ${domain.title.lowercase()}",
                    onValueChange = {
                        search = it
                        // Clearing goes straight back rather than waiting for a
                        // submit on an empty field.
                        if (it.isEmpty()) reload()
                    },
                    onSubmit = { reload() },
                )
            }

            IconButton(onClick = onScanRequested) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = "Scan a barcode",
                     tint = MaterialTheme.colorScheme.primary)
            }

            // Beside the scanner rather than in the bar.
            //
            // Sorting changes the order of the list rather than what is in it,
            // which makes it the odd one out among the filters - and this row is
            // where the controls that act on the contents already are.
            IconButton(onClick = { sortOpen = true }) {
                Icon(Icons.Filled.SwapVert, contentDescription = "Sort",
                     tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(sortOpen, onDismissRequest = { sortOpen = false }) {
                SortOrder.entries.forEach { order ->
                    DropdownMenuItem(
                        text = { Text(order.label) },
                        leadingIcon = {
                            if (order == sort) Icon(Icons.Filled.Check, contentDescription = null)
                        },
                        onClick = { onSortChange(order); sortOpen = false },
                    )
                }
            }
        }

        // The code, because the next thing somebody does is check they scanned
        // the right box - and a scanner that says only "no" gives them nothing
        // to check against.
        if (scanChoices.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { scanChoices = emptyList() },
                title = { Text("Choose a copy") },
                text = {
                    LazyColumn {
                        items(scanChoices, key = { it.id }) { item ->
                            ItemRow(item, showsDomain = true, offline = offlineCursor != null) { onOpenScan(item.id) }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { scanChoices = emptyList(); onScanNext() }) { Text("Scan next") }
                },
                dismissButton = { TextButton(onClick = { scanChoices = emptyList() }) { Text("Close") } },
            )
        }

        offlineScan?.let { code ->
            AlertDialog(
                onDismissRequest = { offlineScan = null },
                title = { Text("Couldn’t check the server") },
                text = { Text("No saved entry matches $code. You can start a draft for this barcode.") },
                confirmButton = { TextButton(onClick = { offlineScan = null; onAddBarcode(code) }) { Text("Start draft") } },
                dismissButton = { TextButton(onClick = { offlineScan = null }) { Text("Cancel") } },
            )
        }

        offlineCursor?.let { cursor ->
            Text("Offline catalogue · Last synced ${cursor.replace('T', ' ').removeSuffix("Z")} UTC",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { reload(reconnect = true) }) { Text("Reconnect") }
        }

        problem?.let {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Text(it, color = MaterialTheme.colorScheme.error,
                     style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { reload() }, contentPadding = PaddingValues(0.dp)) {
                    Text("Try again")
                }
            }
        }

        if (loading && items.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        if (items.isEmpty() && !loading && problem == null) {
            // Told apart on purpose: an empty shelf and a search that matched
            // nothing are different situations, and "nothing here" against a
            // full library reads as a broken app.
            Text(
                // "Nothing here" against a wishlist is good news and against a
                // shelf is a gap; a search that matched nothing is neither.
                // Saying the wrong one makes a working list look broken.
                //
                // Sold is a fourth: nothing sold is a fact about the shelf
                // rather than a gap in it, and "nothing here yet" would read as
                // the list being broken while a filter was on.
                when {
                    search.isNotEmpty() -> "Nothing matches “$search”."
                    wishlist -> "Nothing on the wishlist in ${domain.title.lowercase()}."
                    sold -> "Nothing in ${domain.title.lowercase()} has been sold."
                    else -> "Nothing in ${domain.title.lowercase()} on this shelf yet."
                },
                modifier = Modifier.padding(20.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (search.isNotBlank()) {
            // The scope, and a way to narrow it. A search that quietly spanned
            // everything would be as wrong as one that quietly did not - what
            // matters is that the list says which.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Search every section",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = everywhere, onCheckedChange = { everywhere = it })
            }
        }

        LazyColumn(Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                ItemRow(item, showsDomain = search.isNotBlank() && everywhere, offline = offlineCursor != null) { onOpen(item.id) }
                // Inset to where the text starts, as on iOS. A rule under the
                // artwork as well makes the covers look like cells in a table.
                HorizontalDivider(Modifier.padding(start = 78.dp))
            }
            if (page < pages) {
                item {
                    TextButton(
                        onClick = { scope.launch { fetch(replacing = false) } },
                        enabled = !loading,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    ) {
                        Text(if (loading) "Loading…" else "Show more")
                    }
                }
            }
        }
    }
}

/**
 * The search field.
 *
 * A filled, fully rounded field with the magnifier inside it, rather than an
 * outlined box with a Go button beside it. The keyboard's own search key
 * submits, which is where a phone expects to find it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SearchField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear")
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            // No underline. It is the one part of a filled field that stops it
            // reading as a rounded pill.
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // Hidden on search, and on clear.
        //
        // Submitting left the keyboard up over the results it had just fetched,
        // which is half the screen on a phone and no obvious way to get rid of -
        // Android's back gesture does it, but nothing on screen says so.
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); onSubmit() }),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

@Composable
private fun ItemRow(item: Item, showsDomain: Boolean = false, offline: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverThumb(item.cover, offline = offline)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            item.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val second = listOfNotNull(
                // Told rather than worked out: a row cannot know whether its
                // list crosses sections, and a badge on every row of the
                // Software tab would repeat the heading above it.
                if (showsDomain) Domain.entries.firstOrNull { it.slug == item.domain }?.title else null,
                item.platform?.name,
                item.releaseYear?.toString(),
                item.conditionLabel,
            ).joinToString(" · ")
            if (second.isNotEmpty()) {
                Text(second, style = MaterialTheme.typography.bodyMedium,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            Icons.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

/**
 * The cover, at list size.
 *
 * A stock picture is dimmed, so a shelf of them does not read as a shelf of
 * photographs. The web client says the same thing in words; there is no room for
 * words here.
 */
@Composable
fun CoverThumb(cover: Cover?, size: Dp = 46.dp, offline: Boolean = false) {
    val shape = RoundedCornerShape(8.dp)
    // Which way round the page is. Read from the scheme rather than passed in,
    // so a row does not need to know about flavours to draw a cover correctly.
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .then(
                if (cover?.thumb == null)
                    Modifier.background(MaterialTheme.colorScheme.surfaceVariant, shape)
                else Modifier
            )
    ) {
        cover?.thumb?.let { url ->
            val context = LocalContext.current
            val model = remember(context, url, offline) {
                if (offline) ImageRequest.Builder(context).data(url)
                    .networkCachePolicy(CachePolicy.DISABLED).build() else url
            }
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (cover.isStock && !isLight) 0.55f else 1f),
                // Desaturated rather than dimmed on a light page.
                //
                // Lowering opacity sets a picture back against a dark
                // background and washes it out against a near-white one - it
                // reads as faded rather than as secondary. Draining the colour
                // recedes either way, and is a colour filter rather than a
                // modifier because Compose has no saturation modifier.
                colorFilter = if (cover.isStock && isLight) {
                    ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.35f) })
                } else null,
            )
        }
    }
}
