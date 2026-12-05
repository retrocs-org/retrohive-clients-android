package org.retrocs.retrohive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.request.ImageRequest
import coil.request.CachePolicy
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.CatalogSnapshot
import org.retrocs.retrohive.data.PendingWork
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PendingWorkScreen(session: Session, onBack: () -> Unit, onOpen: (PendingWork) -> Unit) {
    var work by remember(session.localKey) { mutableStateOf<List<PendingWork>?>(null) }
    var snapshot by remember(session.localKey) { mutableStateOf<CatalogSnapshot?>(null) }
    val catalog = session.catalog()
    LaunchedEffect(session.localKey) {
        withContext(Dispatchers.IO) { session.pendingWork() to catalog?.read() }.let { (rows, saved) ->
            work = rows
            snapshot = saved
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Pending work") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
    }) { padding ->
        val rows = work
        if (rows == null || rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (rows == null) CircularProgressIndicator()
                else Text("No drafts or pending uploads")
            }
        } else {
            val titles = snapshot?.items.orEmpty().associate { it.id to it.title }
            val libraries = snapshot?.libraries.orEmpty().associate { it.id to it.name }
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(rows) { row ->
                    val (title, detail) = when (row) {
                        is PendingWork.NewItem -> {
                            val title = row.title?.takeIf(String::isNotBlank) ?: row.barcode ?: "Untitled item"
                            val detail = listOfNotNull("New item", row.domain.title, libraries[row.libraryId])
                            title to detail.joinToString(" · ")
                        }
                        is PendingWork.Edit ->
                            (row.title?.takeIf(String::isNotBlank) ?: titles[row.itemId] ?: "Item #${row.itemId}") to "Unsaved edits"
                        is PendingWork.Photo ->
                            (titles[row.itemId] ?: "Item #${row.itemId}") to
                                if (row.failed) "Failed photo upload" else "Photo ready to upload"
                    }
                    ListItem(
                        headlineContent = { Text(title) },
                        supportingContent = { Text(detail) },
                        modifier = Modifier.clickable { onOpen(row) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineDownloadScreen(
    session: Session, libraryId: Int?, onBack: () -> Unit, onSignedOut: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val catalog = session.catalog()
    var snapshot by remember(catalog) { mutableStateOf<CatalogSnapshot?>(null) }
    var includeCovers by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(catalog) { snapshot = withContext(Dispatchers.IO) { catalog?.read() } }

    fun download() {
        val client = session.client() ?: return
        if (catalog == null || downloading) return
        downloading = true
        progress = "Downloading catalogue…"
        problem = null
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { catalog.refresh(client) }
                snapshot = saved
                progress = "Catalogue saved on this device."
                if (includeCovers) {
                    val covers = saved.items.asSequence()
                        .filter { libraryId == null || it.library?.id == libraryId }
                        .mapNotNull { it.cover?.thumb }
                        .distinct().toList()
                    val loader = Coil.imageLoader(context)
                    var loaded = 0
                    covers.forEachIndexed { index, url ->
                        progress = "Caching covers ${index + 1} of ${covers.size}…"
                        val result = loader.execute(ImageRequest.Builder(context).data(url).size(192)
                            .memoryCachePolicy(CachePolicy.DISABLED).build())
                        if (result is SuccessResult && result.diskCacheKey != null) loaded++
                    }
                    progress = when {
                        covers.isEmpty() -> "Catalogue saved. There are no covers to cache."
                        loaded == 1 && covers.size == 1 -> "Catalogue saved. Cached 1 cover thumbnail."
                        loaded == covers.size -> "Catalogue saved. Cached $loaded cover thumbnails."
                        else -> "Catalogue saved. Cached $loaded of ${covers.size} cover thumbnails."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                progress = null
                problem = e.message ?: "Could not download the catalogue."
            } finally {
                downloading = false
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Download for offline use") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
    }) { padding ->
        Column(Modifier.fillMaxWidth().padding(padding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Save the catalogue from every library this account can read.")
            val library = snapshot?.libraries?.firstOrNull { it.id == libraryId }?.name
            val coverLabel = library?.let { "Cache cover thumbnails for $it" }
                ?: if (libraryId == null) "Cache cover thumbnails for all libraries"
                else "Cache cover thumbnails for the selected library"
            Row(
                Modifier.fillMaxWidth().toggleable(includeCovers, enabled = !downloading, role = Role.Checkbox,
                    onValueChange = { includeCovers = it }).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(checked = includeCovers, onCheckedChange = null, enabled = !downloading)
                Text(coverLabel)
            }
            if (includeCovers) Text("Android may evict cached covers to free space.",
                style = MaterialTheme.typography.bodySmall)
            snapshot?.let {
                Text("${it.items.size} saved entries · Last synced ${it.cursor.replace('T', ' ').removeSuffix("Z")} UTC")
            }
            if (downloading) LinearProgressIndicator(Modifier.fillMaxWidth())
            progress?.let { Text(it) }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = ::download, enabled = !downloading && catalog != null) { Text("Download") }
        }
    }
}
