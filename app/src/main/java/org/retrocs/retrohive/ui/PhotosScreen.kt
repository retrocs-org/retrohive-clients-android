package org.retrocs.retrohive.ui

import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.retrocs.retrohive.data.*
import org.retrocs.retrohive.net.ApiClient

/**
 * The photographs on an entry: what is there, and adding one.
 *
 * Choosing from the gallery only, for now. A photograph taken with the camera
 * goes into the gallery anyway on every Android worth supporting, so the extra
 * path buys one tap and costs a file provider, a temporary file and a manifest
 * entry - which is a lot of surface for one tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosScreen(
    session: Session,
    itemId: Int,
    onDone: () -> Unit,
    onSignedOut: () -> Unit = {},
) {
    val context = LocalContext.current
    var images by remember(itemId) { mutableStateOf<List<ItemImage>>(emptyList()) }
    /** Whether a picture has been added, moved or removed since this opened. */
    var dirty by remember(itemId) { mutableStateOf(false) }
    // What kind of thing this is, which decides what the publisher's pictures
    // are called - a machine has stock photos and a record has sleeve art.
    //
    // Read here rather than passed in: this screen is reached by id from a route,
    // and threading a domain through the navigation to label two headings is more
    // to keep in step than one request costs.
    var domain by remember(itemId) { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }

    val draft = remember(session.localKey, itemId) { session.draft("photo:$itemId") }
    val photo = remember(session.localKey, itemId) { session.pendingPhoto(itemId) }
    val restored = remember(draft) { draft?.read().orEmpty() }
    var pending by remember(photo) { mutableStateOf(photo?.isFile == true) }
    var kind by remember(draft) { mutableStateOf(restored["kind"]?.let(ImageKind::from) ?: ImageKind.BOX_FRONT) }
    var caption by remember(draft) { mutableStateOf(restored["caption"].orEmpty()) }
    var failed by remember(draft) { mutableStateOf(restored["failed"] == "true") }
    var uploading by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var kindOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (pending) {
        val fields = mapOf("kind" to kind.slug, "caption" to caption, "failed" to failed.toString())
        SideEffect { draft?.write(fields) }
    }

    fun clearPending() {
        photo?.let { AtomicFile(it).delete() }
        draft?.write(emptyMap())
        pending = false
        caption = ""
        failed = false
    }

    /**
     * The first kind this entry has no photograph of.
     *
     * Somebody photographing a boxed release works through it in order - front,
     * back, spine, then what is inside - and the picker defaulted to Box front
     * every time, so two photographs in one sitting both arrived as Box front.
     *
     * Falls back to `OTHER` when every kind is taken rather than to `BOX_FRONT`:
     * an entry that has all nine is one where the next picture is genuinely
     * something else.
     */
    fun firstUnused(): ImageKind {
        val taken = images.mapNotNull { it.kind }.toSet()
        return ImageKind.entries.firstOrNull { it.slug !in taken } ?: ImageKind.OTHER
    }

    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && photo != null) {
            importing = true
            problem = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        photo.parentFile?.mkdirs()
                        val file = AtomicFile(photo)
                        val stream = file.startWrite()
                        try {
                            val source = context.contentResolver.openInputStream(uri)
                                ?: throw ApiClient.Failure("That photograph could not be read.")
                            source.use { it.copyTo(stream) }
                            file.finishWrite(stream)
                        } catch (e: Exception) {
                            file.failWrite(stream)
                            throw e
                        }
                    }
                    kind = firstUnused()
                    pending = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    problem = e.message ?: "Could not keep a copy of that photograph."
                } finally {
                    importing = false
                }
            }
        }
    }

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        // What is on disk for these addresses is no longer what is at them.
        //
        // A cover set, moved or removed changes which file an entry points at,
        // and the address of a file that was shown before is one the cache
        // already holds - so the browse row and the entry kept drawing the old
        // picture until the app was restarted, which is when the memory cache
        // went with it.
        //
        // Only after something changed, not on every visit: throwing away every
        // picture in the catalogue because somebody looked at this screen would
        // make the next list redraw itself over the network.
        if (dirty) {
            Coil.imageLoader(context).memoryCache?.clear()
            Coil.imageLoader(context).diskCache?.clear()
            dirty = false
        }
        images = runCatching {
            withContext(Dispatchers.IO) { client.images(itemId) }
        }.getOrDefault(emptyList())
        if (domain.isEmpty()) {
            domain = runCatching {
                withContext(Dispatchers.IO) { client.item(itemId).domain ?: "" }
            }.getOrDefault("")
        }
        loading = false
    }

    LaunchedEffect(itemId) { load() }

    fun upload() {
        if (!pending || uploading || photo == null) return
        val client = session.client() ?: return
        val selectedKind = kind
        val selectedCaption = caption
        uploading = true
        problem = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bytes = photo.readBytes()
                    try {
                        client.uploadImage(itemId, bytes, "retrohive-photo.jpg", selectedKind, selectedCaption)
                    } catch (e: ApiClient.Failure) {
                        // This retry can follow a successful upload whose response was lost.
                        if (e.code != 422 || e.message?.endsWith("is already attached to this entry.") != true) throw e
                        emptyList<ItemImage>()
                    }
                }
                clearPending()
                dirty = true
                load()
                kind = firstUnused()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                failed = true
                problem = e.message ?: "Could not upload the photograph."
            } finally {
                uploading = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Photos") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
                actions = {
                    // Hidden while a photograph is waiting, not shown greyed.
                    //
                    // A disabled + on a screen asking somebody to accept or
                    // discard reads as a control that has stopped working. The
                    // way to add another is to finish with this one, which the
                    // buttons below already say.
                    if (!pending && photo != null) {
                        IconButton(enabled = !importing, onClick = {
                            pick.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        }) {
                            Icon(Icons.Filled.Add, contentDescription = "Add a photo")
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (pending) {
                item {
                    Column(Modifier.padding(20.dp)) {
                        Text(if (failed) "Upload failed · Photo saved on this device" else "Photo saved on this device",
                            style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(8.dp))
                        AsyncImage(
                            model = photo,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)
                                .clip(RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.height(12.dp))
                        ExposedDropdownMenuBox(kindOpen, { if (!uploading) kindOpen = it }) {
                            OutlinedTextField(
                                value = kind.label,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("What it is") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(kindOpen) },
                                modifier = Modifier.menuAnchor().fillMaxWidth(),
                            )
                            ExposedDropdownMenu(kindOpen, { kindOpen = false }) {
                                ImageKind.entries.forEach { k ->
                                    DropdownMenuItem(
                                        text = { Text(k.label) },
                                        onClick = { kind = k; kindOpen = false },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = caption,
                            enabled = !uploading,
                            onValueChange = { caption = it },
                            label = { Text("Caption") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // Two full-width buttons at the end, in the order the
                        // decision is made.
                        //
                        // Discard was bare text beside a filled button, which
                        // reads as a link rather than as one of two answers - and
                        // both were squeezed into a row above the fields they
                        // confirm.
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = { upload() },
                            enabled = !uploading,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (uploading) "Uploading…" else if (failed) "Retry upload" else "Upload photo")
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { clearPending(); problem = null; kind = firstUnused() },
                            enabled = !uploading,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Discard", color = MaterialTheme.colorScheme.error)
                        }
                        HorizontalDivider(Modifier.padding(top = 16.dp))
                    }
                }
            }

            if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (images.isEmpty()) {
                item {
                    Text(
                        "No photographs yet.",
                        modifier = Modifier.padding(20.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // The publisher's, and yours, told apart - as the web client tells
            // them apart and as the engine has recorded them all along. A scan of
            // a box and a photograph of a worn copy in one strip look equally
            // authoritative and are not.
            //
            // A section with nothing in it is not drawn: a heading over an empty
            // list reads as a failure to load.
            listOf(
                officialLabel(domain) to images.filter { it.provenance == "official" },
                personalLabel(domain) to images.filter { it.provenance != "official" },
            ).forEach { (heading, shots) ->
                if (shots.isEmpty()) return@forEach
                item(key = "h-$heading") {
                    Text(
                        heading.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(shots, key = { it.id }) { image ->
                    PhotoRow(
                        image = image,
                        onCover = {
                            scope.launch {
                                val client = session.client() ?: return@launch
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        client.updateImage(image.id, buildJsonObject {
                                            put("is_primary", JsonPrimitive(true))
                                        })
                                    }
                                }
                                dirty = true
                load()
                            }
                        },
                        onDelete = {
                            scope.launch {
                                val client = session.client() ?: return@launch
                                runCatching {
                                    withContext(Dispatchers.IO) { client.deleteImage(image.id) }
                                }
                                dirty = true
                load()
                            }
                        },
                    )
                    HorizontalDivider(Modifier.padding(start = 84.dp))
                }
            }

            if (images.any { it.waiting }) {
                item {
                    // The engine decides this from the instance's setting, so the
                    // app reports what came back rather than predicting it.
                    Text(
                        "A photograph marked waiting is not visible to others until a " +
                            "curator approves it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }

            problem?.let {
                item {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * What the publisher's own pictures are called, and what somebody's own are.
 *
 * The same four names the web client and the iOS app use, from the same domain -
 * somebody moving between the three should meet one vocabulary, not three.
 *
 * Not private, because the entry screen draws the same two strips. Two copies of
 * four names is four chances for them to drift, and the drift would be silent:
 * both would look right on their own screen.
 */
internal fun officialLabel(domain: String): String = when (domain) {
    "hardware" -> "Stock photos"
    "video" -> "Cover art"
    "audio" -> "Sleeve art"
    else -> "Release artwork"
}

internal fun personalLabel(domain: String): String =
    if (domain == "hardware") "User photos" else "User photos and scans"

@Composable
private fun PhotoRow(image: ItemImage, onCover: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        // The picture itself, at the width it has.
        //
        // This was a 52dp square beside the text, which on a photograph of a box
        // is a thumbnail of a corner - somebody looking for "which one is the
        // spine" could not tell from it. A list of photographs should mostly be
        // photographs.
        //
        // `display` rather than `thumb`: the thumbnail is cropped square by the
        // engine, and a box is not square.
        AsyncImage(
            model = image.display ?: image.thumb,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(ImageKind.from(image.kind).label, style = MaterialTheme.typography.bodyLarge)
            image.caption?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (image.waiting) {
                Text(
                    "Waiting for approval",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        // A photograph waiting for approval cannot be the cover: nobody else can
        // see it yet, so making it the cover would show a gap where the picture
        // is.
        IconButton(onClick = onCover, enabled = !image.isPrimary && !image.waiting) {
            Icon(
                if (image.isPrimary) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "Make this the cover",
            )
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = "Delete")
        }
    }
    }
}
