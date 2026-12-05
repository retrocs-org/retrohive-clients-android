package org.retrocs.retrohive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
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
@OptIn(ExperimentalMaterial3Api::class)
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
    onCreated: (Item, Boolean) -> Unit,
    onCancel: () -> Unit,
    onSignedOut: () -> Unit = {},
    initialBarcode: String? = null,
    scannedCode: String? = null,
    onScanRequested: () -> Unit = {},
    onScanHandled: () -> Unit = {},
) {
    val draft = remember(session.localKey, domain, libraryId, initialBarcode) {
        session.draft("new:${domain.slug}:$libraryId:${initialBarcode.orEmpty()}")
    }
    val restored = remember(draft) { draft?.read().orEmpty() }
    var title by remember(draft) { mutableStateOf(restored["title"].orEmpty()) }
    var barcode by remember(draft) { mutableStateOf(restored["barcode"] ?: initialBarcode.orEmpty()) }
    var platform by remember(draft) { mutableStateOf(restored["platform"]?.let {
        runCatching { ApiClient.json.decodeFromString(Platform.serializer(), it) }.getOrNull()
    }) }
    var category by remember(draft) { mutableStateOf(restored["category"]?.let {
        runCatching { ApiClient.json.decodeFromString(Category.serializer(), it) }.getOrNull()
    }) }
    var condition by remember(draft) { mutableStateOf(Condition.from(restored["condition"])) }
    var status by remember(draft) { mutableStateOf(restored["status"]?.let(Status::from) ?: initialStatus) }
    var locationId by remember(draft) { mutableStateOf(restored["location"]?.toIntOrNull()) }
    var notes by remember(draft) { mutableStateOf(restored["notes"].orEmpty()) }
    var lookupCode by remember(draft) { mutableStateOf(initialBarcode?.takeIf { it == barcode && title.isBlank() }) }
    var lookingUp by remember { mutableStateOf(false) }
    var completed by remember(draft) { mutableStateOf(false) }
    var discardDraft by remember { mutableStateOf(false) }
    var chosePlatform by remember(draft) { mutableStateOf(restored["platform"] != null) }

    if (draft != null && !completed) {
        val fields = buildMap {
            if (title.isNotEmpty()) put("title", title)
            if (barcode != initialBarcode.orEmpty() || initialBarcode != null) put("barcode", barcode)
            if (condition != Condition.UNKNOWN) put("condition", condition.slug)
            put("status", status.slug)
            if (notes.isNotEmpty()) put("notes", notes)
            locationId?.let { put("location", it.toString()) }
            category?.let { put("category", ApiClient.json.encodeToString(Category.serializer(), it)) }
            if (chosePlatform || keys.any { it != "status" }) {
                platform?.let { put("platform", ApiClient.json.encodeToString(Platform.serializer(), it)) }
            }
        }
        SideEffect { draft.write(if (fields.keys == setOf("status") && status == initialStatus) emptyMap() else fields) }
    }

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
        if (platform == null && platforms.size == 1) platform = platforms[0]
        categoryBranches = runCatching {
            withContext(Dispatchers.IO) { client.categoryBranches(domain, libraryId) }
        }.getOrDefault(emptyList())
        categories = runCatching {
            withContext(Dispatchers.IO) { client.categories(domain, libraryId) }
        }.getOrDefault(emptyList())
        places = runCatching {
            withContext(Dispatchers.IO) { client.locations(libraryId) }
        }.getOrDefault(emptyList())
        loading = false
    }

    // A scan arrives as a value rather than an event, so this consumes it and
    // says so - otherwise returning to this form would refill the box after
    // somebody had cleared it.
    LaunchedEffect(scannedCode) {
        if (scannedCode != null) {
            barcode = scannedCode
            lookupCode = scannedCode
            onScanHandled()
        }
    }

    LaunchedEffect(lookupCode) {
        val code = lookupCode ?: return@LaunchedEffect
        val client = session.client() ?: return@LaunchedEffect
        if (title.isNotBlank()) return@LaunchedEffect
        lookingUp = true
        try {
            val suggestion = withContext(Dispatchers.IO) { client.barcodeTitle(code) }
            if (barcode == code && title.isBlank() && suggestion != null) title = suggestion
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiClient.SignedOut) {
            session.signedOutByServer(e.message ?: "That session has ended.")
            onSignedOut()
        } catch (_: Exception) {
            // The barcode stays in the form for manual entry.
        } finally {
            lookingUp = false
        }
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

    val canSave = !saving && title.isNotBlank() &&
        platform != null && category != null && libraryId != null

    fun save(scanNext: Boolean = false) {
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
        }
        saving = true
        problem = null
        scope.launch {
            try {
                val made = withContext(Dispatchers.IO) { client.createItem(body) }
                completed = true
                draft?.write(emptyMap())
                onCreated(made, scanNext)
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

    if (discardDraft) {
        AlertDialog(
            onDismissRequest = { discardDraft = false },
            title = { Text("Discard this draft?") },
            confirmButton = {
                TextButton(onClick = {
                    completed = true
                    draft?.write(emptyMap())
                    onCancel()
                }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { discardDraft = false }) { Text("Keep editing") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New ${domain.title.lowercase()}") },
                navigationIcon = { TextButton(onClick = onCancel, enabled = !saving) { Text("Back") } },
                actions = {
                    if (initialBarcode != null && canSave) {
                        TextButton(onClick = { save(scanNext = true) }) { Text("Add & scan next") }
                    }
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
                                onClick = {
                                    if (platform?.id != p.id) category = null
                                    platform = p
                                    chosePlatform = true
                                    platformOpen = false
                                },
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

            if (draft != null) {
                TextButton(onClick = { discardDraft = true }, enabled = !saving) { Text("Discard draft") }
            }
            if (lookingUp) Text("Looking up the barcode…", style = MaterialTheme.typography.bodySmall)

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
