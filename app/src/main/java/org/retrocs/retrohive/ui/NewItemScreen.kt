package org.retrocs.retrohive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import org.retrocs.retrohive.data.*
import org.retrocs.retrohive.net.ApiClient

/**
 * Adding an entry from a phone.
 *
 * Four things are required - a title, a library, a machine and a branch of the
 * tree - and the second and third are answered without being asked. The library
 * is the one being browsed; the machine comes with the branch, because a
 * category carries its own `platform_id` and "PC › Software › Games › Action"
 * has already said which machine it is about.
 *
 * That is the whole reason this fits on a phone. The web form asks platform,
 * category and title separately because it can afford three pickers side by
 * side; here one picker answers two of them and cannot give an inconsistent
 * pair.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewItemScreen(
    session: Session,
    domain: Domain,
    // Handed down rather than read off the session.
    //
    // The library in front is held by the activity here - the browser has taken
    // it as a parameter since the picker moved into the bar - and this asked
    // `libraryId`, which is the iOS shape and has never existed on this
    // client. One place owns it, and everything that needs it is given it.
    libraryId: Int?,
    /** What the list somebody came from was showing - owned, or wanted. */
    initialStatus: Status = Status.OWNED,
    /**
     * Handed the entry that was made, so the caller can open it.
     *
     * It took no argument and the caller only knew that *something* had been
     * saved - which is enough to refetch a list and not enough to show what was
     * added. `createItem()` answers with the whole entry; throwing it away and
     * then asking again would be a second request for something already in hand.
     */
    onCreated: (Item) -> Unit,
    onCancel: () -> Unit,
    onSignedOut: () -> Unit = {},
    scannedCode: String? = null,
    onScanRequested: () -> Unit = {},
    onScanHandled: () -> Unit = {},
) {
    var title by remember { mutableStateOf("") }
    var barcode by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf<Platform?>(null) }
    var category by remember { mutableStateOf<Category?>(null) }
    var condition by remember { mutableStateOf(Condition.UNKNOWN) }
    var status by remember { mutableStateOf(initialStatus) }
    var locationId by remember { mutableStateOf<Int?>(null) }
    var notes by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var selectedTags by remember { mutableStateOf<List<Tag>>(emptyList()) }
    var tagSearch by remember { mutableStateOf("") }
    var tagDropdownOpen by remember { mutableStateOf(false) }
    var allTags by remember { mutableStateOf<List<Tag>>(emptyList()) }

    var platforms by remember { mutableStateOf<List<Platform>>(emptyList()) }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    /** The headings a new category can hang under - the same request, opposite filter. */
    var categoryBranches by remember { mutableStateOf<List<Category>>(emptyList()) }
    var makingCategory by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf<List<Place>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var platformOpen by remember { mutableStateOf(false) }
    var categoryOpen by remember { mutableStateOf(false) }
    var conditionOpen by remember { mutableStateOf(false) }
    var placeOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(domain, libraryId) {
        val client = session.client() ?: return@LaunchedEffect
        platforms = runCatching {
            withContext(Dispatchers.IO) { client.platforms(domain, libraryId) }
        }.getOrDefault(emptyList())
        // One machine means no choice to make. Chosen for somebody rather than
        // asked: a shelf of Amiga software has one platform, and a picker with
        // one row is a question with one answer.
        if (platforms.size == 1) platform = platforms[0]
        categoryBranches = runCatching {
            withContext(Dispatchers.IO) { client.categoryBranches(domain, libraryId) }
        }.getOrDefault(emptyList())
        categories = runCatching {
            withContext(Dispatchers.IO) { client.categories(domain, libraryId) }
        }.getOrDefault(emptyList())
        places = runCatching {
            withContext(Dispatchers.IO) { client.locations(libraryId) }
        }.getOrDefault(emptyList())
        allTags = runCatching {
            withContext(Dispatchers.IO) { client.tags(libraryId) }
        }.getOrDefault(emptyList())
        loading = false
    }

    // A scan arrives as a value rather than an event, so this consumes it and
    // says so - otherwise returning to this form would refill the box after
    // somebody had cleared it.
    LaunchedEffect(scannedCode) {
        val code = scannedCode
        if (code != null) { barcode = code; onScanHandled() }
    }

    /**
     * The branches that belong to the chosen machine.
     *
     * A category carries its own `platformId`, so this is a filter rather than a
     * second request - and it is what makes the two pickers agree: an Amiga
     * entry cannot be filed under a PC branch because the PC branches are not
     * offered.
     */
    val branches = platform?.let { p -> categories.filter { it.platformId == p.id } } ?: emptyList()

    // A different machine means different branches, so a category chosen under
    // the old one has to go - left in place it would be filed against a platform
    // it does not belong to, which the engine refuses at save time with an error
    // about a field the form no longer shows.
    LaunchedEffect(platform) { category = null }

    val canSave = !saving && title.isNotBlank() &&
        platform != null && category != null && libraryId != null

    fun save() {
        val branch = category ?: return
        // From the picker rather than from the branch. They agree - the branches
        // offered are the ones on this machine - but the picker is what somebody
        // chose, and taking it from the branch would mean a mismatch could only
        // be found by the server.
        val platformId = platform?.id ?: return
        val libraryId = libraryId ?: return
        val client = session.client() ?: return
        val body = buildJsonObject {
            put("title", JsonPrimitive(title.trim()))
            put("library_id", JsonPrimitive(libraryId))
            put("platform_id", JsonPrimitive(platformId))
            put("category_id", JsonPrimitive(branch.id))
            put("condition", JsonPrimitive(condition.slug))
            put("status", JsonPrimitive(status.slug))
            // Only what was filled in. An empty note and no note are the same
            // thing to a person and would be two different values in a database.
            barcode.trim().takeIf { it.isNotEmpty() }?.let { put("barcode", JsonPrimitive(it)) }
            locationId?.let { put("location_id", JsonPrimitive(it)) }
            notes.trim().takeIf { it.isNotEmpty() }?.let { put("notes", JsonPrimitive(it)) }
            tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                .takeIf { it.isNotEmpty() }?.let {
                    put("tags", buildJsonArray { it.forEach { add(JsonPrimitive(it)) } })
                }
        }
        saving = true
        problem = null
        scope.launch {
            try {
                val made = withContext(Dispatchers.IO) { client.createItem(body) }
                onCreated(made)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                problem = e.message ?: "That did not work."
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New ${domain.title.lowercase()}") },
                navigationIcon = { TextButton(onClick = onCancel) { Text("Cancel") } },
                actions = {
                    TextButton(onClick = { save() }, enabled = canSave) {
                        Text(if (saving) "Adding…" else "Add")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Title") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(12.dp))
            // Scanned rather than typed: thirteen digits read off a box by hand
            // is where the mistakes come from, and the phone has a camera
            // pointed at the box already.
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = barcode,
                    onValueChange = { barcode = it },
                    label = { Text("Barcode") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = onScanRequested) {
                    Icon(Icons.Filled.QrCodeScanner, contentDescription = "Scan a barcode")
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("Platform", style = MaterialTheme.typography.labelLarge)
            if (!loading && platforms.isEmpty()) {
                Text(
                    "No ${domain.title.lowercase()} platforms in this library. " +
                        "They are made on the web client.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ExposedDropdownMenuBox(platformOpen, { platformOpen = it }) {
                    OutlinedTextField(
                        value = platform?.name ?: "Choose one",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(platformOpen) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(platformOpen, { platformOpen = false }) {
                        platforms.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(p.name) },
                                onClick = { platform = p; platformOpen = false },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("Category", style = MaterialTheme.typography.labelLarge)
            if (loading) {
                Row(Modifier.padding(vertical = 8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Loading the tree…", style = MaterialTheme.typography.bodySmall)
                }
            } else if (platform == null) {
                Text(
                    "Choose a platform first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (branches.isEmpty()) {
                // A machine with no branches is a real state - somebody has added
                // the platform and not yet given it a tree.
                Text(
                    "That platform has no categories yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ExposedDropdownMenuBox(categoryOpen, { categoryOpen = it }) {
                    OutlinedTextField(
                        value = category?.label ?: "Choose one",
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(categoryOpen) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(categoryOpen, { categoryOpen = false }) {
                        branches.forEach { branch ->
                            DropdownMenuItem(
                                text = { Text(branch.label) },
                                onClick = { category = branch; categoryOpen = false },
                            )
                        }
                    }
                }
            }

            // A way out of the dead end.
            //
            // This screen used to say categories "are made on the web client",
            // which is not somewhere somebody at a fair with a box in their hand
            // can go. They filed it under the nearest wrong thing and meant to
            // come back to it.
            //
            // Offered whenever a platform is chosen rather than only when the
            // tree is empty: the missing category is usually missing from a tree
            // with plenty of others in it.
            if (platform != null && !loading) {
                TextButton(onClick = { makingCategory = true }) { Text("New category…") }
            }

            Spacer(Modifier.height(16.dp))
            Text("Condition", style = MaterialTheme.typography.labelLarge)
            ExposedDropdownMenuBox(conditionOpen, { conditionOpen = it }) {
                OutlinedTextField(
                    value = condition.label,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(conditionOpen) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                )
                ExposedDropdownMenu(conditionOpen, { conditionOpen = false }) {
                    Condition.entries.forEach { c ->
                        DropdownMenuItem(
                            text = { Text(c.label) },
                            onClick = { condition = c; conditionOpen = false },
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("Status", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Status.entries.forEachIndexed { i, st ->
                    SegmentedButton(
                        selected = status == st,
                        onClick = { status = st },
                        shape = SegmentedButtonDefaults.itemShape(i, Status.entries.size),
                    ) { Text(st.label) }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("Where it is", style = MaterialTheme.typography.labelLarge)
            ExposedDropdownMenuBox(placeOpen, { placeOpen = it }) {
                OutlinedTextField(
                    value = places.firstOrNull { it.id == locationId }?.label ?: "Not set",
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(placeOpen) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                )
                ExposedDropdownMenu(placeOpen, { placeOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Not set") },
                        onClick = { locationId = null; placeOpen = false },
                    )
                    places.forEach { place ->
                        DropdownMenuItem(
                            text = { Text(place.label) },
                            onClick = { locationId = place.id; placeOpen = false },
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(16.dp))
            Text("Tags", style = MaterialTheme.typography.labelLarge)
            if (selectedTags.isNotEmpty()) {
                FlowRow(Modifier.fillMaxWidth()) {
                    selectedTags.forEach { tag ->
                        AssistChip(
                            onClick = {
                                selectedTags = selectedTags - tag
                                tags = selectedTags.joinToString(", ") { it.name }
                            },
                            label = { Text(tag.name) },
                            leadingIcon = {
                                Icon(Icons.Default.Close, contentDescription = "Remove ${tag.name}",
                                    modifier = Modifier.size(16.dp))
                            },
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            ExposedDropdownMenuBox(tagDropdownOpen, { tagDropdownOpen = it }) {
                OutlinedTextField(
                    value = tagSearch,
                    onValueChange = {
                        tagSearch = it
                        tagDropdownOpen = it.isNotEmpty() || tagDropdownOpen
                    },
                    placeholder = { Text("Search or add tags") },
                    trailingIcon = {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Tags")
                    },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                        .offset { IntOffset(0, 0) },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrect = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        if (tagSearch.trim().isNotEmpty()) {
                            val filtered = allTags.filter {
                                it.name.equals(tagSearch.trim(), ignoreCase = true)
                            }
                            if (filtered.isNotEmpty() && filtered[0] !in selectedTags) {
                                selectedTags = selectedTags + filtered[0]
                                tags = selectedTags.joinToString(", ") { it.name }
                            } else if (tagSearch.trim().isNotEmpty() && tagSearch.trim() !in selectedTags.map { it.name }) {
                                selectedTags = selectedTags + Tag(0, tagSearch.trim())
                                tags = selectedTags.joinToString(", ") { it.name }
                            }
                            tagSearch = ""
                        }
                        tagDropdownOpen = false
                    }),
                )
                if (tagSearch.isNotEmpty() || tagDropdownOpen) {
                    val filtered = allTags.filter {
                        tagSearch.isEmpty() || it.name.contains(tagSearch, ignoreCase = true)
                    }.filter { it !in selectedTags }
                    ExposedDropdownMenu(
                        expanded = tagDropdownOpen,
                        onDismissRequest = {
                            tagDropdownOpen = false
                            if (tagSearch.trim().isNotEmpty() && tagSearch.trim() !in selectedTags.map { it.name }) {
                                selectedTags = selectedTags + Tag(0, tagSearch.trim())
                                tags = selectedTags.joinToString(", ") { it.name }
                                tagSearch = ""
                            }
                        },
                    ) {
                        if (filtered.isEmpty()) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (allTags.isNotEmpty()) "No matching tags"
                                        else "No tags yet — type to create",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {},
                            )
                        } else {
                            for (tag in filtered) {
                                DropdownMenuItem(
                                    text = { Text(tag.name) },
                                    onClick = {
                                        selectedTags = selectedTags + tag
                                        tags = selectedTags.joinToString(", ") { it.name }
                                        tagSearch = ""
                                        tagDropdownOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            problem?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error,
                     style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (makingCategory) {
        NewCategoryDialog(
            branches = categoryBranches.filter { it.platformId == platform?.id },
            onDismiss = { makingCategory = false },
            onCreate = { name, parentId ->
                // The session's client, fetched here: every other `client` in
                // this file is a local inside a LaunchedEffect or inside save(),
                // so the name is not in scope at this point in the composable.
                // It reads as though it is, which is the sort of thing a symbol
                // check cannot see and a compiler catches instantly.
                val client = session.client() ?: return@NewCategoryDialog
                val made = withContext(Dispatchers.IO) { client.createCategory(name, parentId) }
                // Straight into the picker, selected. Somebody who has just said
                // what the category is called should not then have to find it in
                // a list. The new one is a leaf under an existing heading, so the
                // headings themselves are unchanged.
                categories = categories + made
                category = made
                makingCategory = false
            },
        )
    }
}

/**
 * Making a category, from the screen that needed one.
 *
 * **Under a heading, never at the top.** The engine refuses a top-level category
 * and says why: a top-level branch is a machine, and machines are made through
 * /platforms. So this asks for a parent and offers only headings.
 *
 * The save runs in the caller's scope rather than this dialog's, because the
 * caller is what has to still be alive to receive the result - a dialog that
 * dismisses itself mid-request would cancel the very call it is waiting for.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewCategoryDialog(
    branches: List<Category>,
    onDismiss: () -> Unit,
    onCreate: suspend (String, Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf<Category?>(null) }
    var parentOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("New category") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(12.dp))

                if (branches.isEmpty()) {
                    // Nothing to hang it on, which beats an empty picker that
                    // looks broken.
                    Text(
                        "This machine has no headings to file under yet. Its tree is made on a desk, once.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ExposedDropdownMenuBox(parentOpen, { parentOpen = it }) {
                        OutlinedTextField(
                            value = parent?.label ?: "Choose a heading",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Under") },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                        )
                        ExposedDropdownMenu(parentOpen, { parentOpen = false }) {
                            branches.forEach { branch ->
                                DropdownMenuItem(
                                    text = { Text(branch.label) },
                                    onClick = { parent = branch; parentOpen = false },
                                )
                            }
                        }
                    }
                }

                problem?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && parent != null && !saving,
                onClick = {
                    val chosen = parent ?: return@TextButton
                    saving = true
                    problem = null
                    scope.launch {
                        try {
                            onCreate(name.trim(), chosen.id)
                        } catch (e: Exception) {
                            // The engine's own words: it knows the name is taken
                            // under that heading, or that this account may not
                            // write to that library, and a friendlier sentence
                            // invented here would lose which.
                            problem = e.message ?: "That did not work."
                        }
                        saving = false
                    }
                },
            ) { Text("Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        },
    )
}
