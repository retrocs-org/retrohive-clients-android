package org.retrocs.retrohive.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.ExperimentalComposeUiApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.retrocs.retrohive.data.*
import org.retrocs.retrohive.net.ApiClient
import org.retrocs.retrohive.sync.SyncManager

/**
 * The four things somebody changes standing in front of a shelf.
 *
 * Condition, where it is, what they think of it, and whether they still have it.
 * The same four as the iOS client, deliberately - two apps that do the same thing
 * should not be two things to learn.
 *
 * Only what was touched is sent. Posting the whole entry back would mean this app
 * deciding the value of every field it does not show, and the first time the
 * server grew one, a save from a phone would quietly clear it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditItemScreen(
    session: Session,
    itemId: Int,
    /** The library in front, owned by the activity - see NewItemScreen. */
    libraryId: Int?,
    onDone: () -> Unit,
    /** Told when the entry is gone, so the screens behind stop showing it. */
    onRemoved: () -> Unit = {},
    onSignedOut: () -> Unit = {},
    syncManager: SyncManager? = null,
) {
    var item by remember(itemId) { mutableStateOf<Item?>(null) }
    var condition by remember(itemId) { mutableStateOf(Condition.UNKNOWN) }
    var status by remember(itemId) { mutableStateOf(Status.OWNED) }
    var locationId by remember(itemId) { mutableStateOf<Int?>(null) }
    var makingLocation by remember { mutableStateOf(false) }
    var notes by remember(itemId) { mutableStateOf("") }
    /**
     * Tags as one comma-separated line.
     *
     * A field somebody types into rather than a picker: the engine takes names
     * and makes any that do not exist, so requiring a tag to be created first
     * would add a step the server does not.
     */
    var tags by remember(itemId) { mutableStateOf("") }
    var selectedTags by remember(itemId) { mutableStateOf<List<Tag>>(emptyList()) }
    var tagSearch by remember { mutableStateOf("") }
    var tagDropdownOpen by remember { mutableStateOf(false) }
    var allTags by remember { mutableStateOf<List<Tag>>(emptyList()) }
    /**
     * What was paid, and in what money.
     *
     * A string rather than a number: an empty box is "not recorded", and a
     * Double has no way to say that without a second flag beside it.
     */
    var acquiredPrice by remember(itemId) { mutableStateOf("") }
    /**
     * What it went for, and when.
     *
     * Strings for the same reason as the purchase: an empty box is "not
     * recorded", which a Double cannot say without a flag beside it. The date is
     * a string too - the engine takes plain YYYY-MM-DD.
     */
    var soldPrice by remember(itemId) { mutableStateOf("") }
    var soldOn by remember(itemId) { mutableStateOf("") }
    /**
     * When it was bought.
     *
     * The price has been on this screen since it existed and the *day* had
     * nowhere to go, so a purchase could be recorded and never dated - and an
     * undated purchase is the one thing the price chart cannot place, which is
     * why entries showed a figure and no line.
     */
    var acquiredOn by remember(itemId) { mutableStateOf("") }
    var soldCurrency by remember(itemId) { mutableStateOf("") }
    var acquiredCurrency by remember(itemId) { mutableStateOf("SEK") }
    /** What the instance can convert to. Empty until the engine answers. */
    var currencies by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var places by remember { mutableStateOf<List<Place>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var conditionOpen by remember { mutableStateOf(false) }
    var placeOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(itemId) {
        val client = session.client() ?: return@LaunchedEffect
        try {
            val fetched = withContext(Dispatchers.IO) { client.item(itemId) }
            item = fetched
            // From the entry, not from a default. A form that opens on "Not
            // graded" over something graded Mint is one save away from losing
            // the grade.
            condition = Condition.from(fetched.condition)
            status = Status.from(fetched.status)
            locationId = fetched.location?.id
            notes = fetched.notes.orEmpty()
            tags = fetched.tags.joinToString(", ")
            acquiredPrice = fetched.acquiredPrice?.let { "%.2f".format(it) }.orEmpty()
            soldPrice = fetched.soldPrice?.let { "%.2f".format(it) }.orEmpty()
            soldOn = fetched.soldOn.orEmpty()
            acquiredOn = fetched.acquiredOn.orEmpty()
            // The sale's own currency, falling back to the entry's: a sale with
            // nothing said was made in the money the copy was bought in, which is
            // the rule the engine applies too.
            soldCurrency = fetched.soldCurrency ?: fetched.currency ?: "SEK"
            acquiredCurrency = fetched.currency ?: "SEK"
            // A failure leaves the list empty and the field keeps the entry's own
            // value, which is better than a picker with nothing in it.
            currencies = runCatching {
                withContext(Dispatchers.IO) { client.currencies() }
            }.getOrDefault(emptyList())
            places = withContext(Dispatchers.IO) { client.locations(libraryId) }
            allTags = runCatching {
                withContext(Dispatchers.IO) { client.tags(libraryId) }
            }.getOrDefault(emptyList())
            selectedTags = fetched.tags.map { tagSlug ->
                allTags.firstOrNull { it.name == tagSlug || it.slug == tagSlug }
                    ?: Tag(0, tagSlug)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiClient.SignedOut) {
            session.signedOutByServer(e.message ?: "That session has ended.")
            onSignedOut()
        } catch (e: Exception) {
            problem = e.message ?: "That did not work."
        }
    }

    val current = item
    val changed = current != null && (
        condition.slug != (current.condition ?: "unknown") ||
        status.slug != (current.status ?: "owned") ||
        locationId != current.location?.id ||
        notes.trim() != current.notes.orEmpty()
    )

    fun remove() {
        val client = session.client() ?: return
        deleting = true
        problem = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client.deleteItem(itemId) }
                onRemoved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                syncManager?.queue("Item", "delete", buildJsonObject { put("id", JsonPrimitive(itemId)) }.toString())
                problem = e.message ?: "That did not work."
            }
            deleting = false
        }
    }

    fun save() {
        val existing = current ?: return
        val client = session.client() ?: return
        val body = buildJsonObject {
            if (condition.slug != (existing.condition ?: "unknown")) {
                put("condition", JsonPrimitive(condition.slug))
            }
            if (status.slug != (existing.status ?: "owned")) {
                put("status", JsonPrimitive(status.slug))
            }
            if (locationId != existing.location?.id) {
                // JsonNull, not an omitted key: omitted means "leave it alone",
                // which is not what somebody who cleared it meant.
                put("location_id", locationId?.let { JsonPrimitive(it) } ?: JsonNull)
            }
            if (notes.trim() != existing.notes.orEmpty()) {
                put("notes", JsonPrimitive(notes.trim()))
            }
            // Split on commas, blanks dropped, and sent only when the set has
            // actually changed - comparing the parsed lists rather than the two
            // strings, so "a, b" and "a,b" are the same edit and neither is a
            // reason to write.
            val wantedTags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (wantedTags != existing.tags) {
                put("tags", buildJsonArray { wantedTags.forEach { add(JsonPrimitive(it)) } })
            }
            // What was paid. Empty is "not recorded", which is null rather than
            // zero - zero is a real price somebody may have paid.
            // What it sold for. The status is not sent with it: the engine
            // settles that from either half of a sale - a price or a date - so a
            // client that also decided would be a second opinion on one fact,
            // and the one that is wrong whenever they disagree.
            val soldTyped = soldPrice.trim().replace(',', '.')
            val soldAsked = soldTyped.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
            if (soldAsked != existing.soldPrice) {
                put("sold_price", soldAsked?.let { JsonPrimitive(it) } ?: JsonNull)
            }
            val bought = acquiredOn.trim()
            if (bought != existing.acquiredOn.orEmpty()) {
                put("acquired_on", if (bought.isEmpty()) JsonNull else JsonPrimitive(bought))
            }

            val when_ = soldOn.trim()
            if (when_ != existing.soldOn.orEmpty()) {
                put("sold_on", if (when_.isEmpty()) JsonNull else JsonPrimitive(when_))
            }
            if (soldAsked != null && soldCurrency.isNotEmpty()
                && soldCurrency != existing.soldCurrency) {
                put("sold_currency", JsonPrimitive(soldCurrency))
            }

            val typed = acquiredPrice.trim().replace(',', '.')
            val asked = if (typed.isEmpty()) null else typed.toDoubleOrNull()
            if (asked != existing.acquiredPrice) {
                put("acquired_price", asked?.let { JsonPrimitive(it) } ?: JsonNull)
            }
            if (acquiredCurrency.isNotEmpty() && acquiredCurrency != existing.currency.orEmpty()) {
                put("currency", JsonPrimitive(acquiredCurrency))
            }
        }
        if (body.isEmpty()) return
        saving = true
        problem = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client.updateItem(itemId, body) }
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                syncManager?.queue("Item", "update", buildJsonObject {
                    put("id", JsonPrimitive(itemId))
                    body.forEach { (key, value) -> put(key, value) }
                }.toString())
                // The server's own words. It knows whether this was a read-only
                // token, a library this account may not write to, or a value it
                // would not take - three different things to do next.
                problem = e.message ?: "That did not work."
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(current?.title ?: "Edit") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Cancel") } },
                actions = {
                    TextButton(onClick = { save() }, enabled = changed && !saving) {
                        Text(if (saving) "Saving…" else "Save")
                    }
                },
            )
        },
    ) { padding ->
        if (current == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (problem != null) {
                    Text(problem!!, color = MaterialTheme.colorScheme.error)
                } else {
                    CircularProgressIndicator()
                }
            }
            return@Scaffold
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Text("Condition", style = MaterialTheme.typography.labelLarge)
            ExposedDropdownMenuBox(
                expanded = conditionOpen,
                onExpandedChange = { conditionOpen = it },
            ) {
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

            Spacer(Modifier.height(20.dp))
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

            Spacer(Modifier.height(20.dp))
            Text("Where it is", style = MaterialTheme.typography.labelLarge)
            ExposedDropdownMenuBox(expanded = placeOpen, onExpandedChange = { placeOpen = it }) {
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
            if (places.isEmpty()) {
                // Said rather than left as an empty picker: locations are per
                // library and a shelf with none is ordinary, not broken.
                Text(
                    "No locations in this library yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Making one from here.
            //
            // This used to say places "are made on the web client" - and a shelf
            // is the thing somebody is most likely to be standing in front of
            // when they notice it is missing.
            TextButton(onClick = { makingLocation = true }) { Text("New location…") }

            Spacer(Modifier.height(20.dp))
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
                    supportingText = {
                        Text("Separated by commas. New ones are made as you use them.")
                    },
                    trailingIcon = {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Tags")
                    },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        autoCorrect = false,
                    ),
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

            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            // Money, at the foot.
            //
            // What a copy is and where it lives are what somebody opens this
            // screen to change; what it cost and what it fetched are recorded
            // once and rarely touched again. They sat above the notes, so the
            // common edits were below the rare ones. The same order as iOS
            // build 92.
            Spacer(Modifier.height(20.dp))
            Text("Acquired", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            DayField("Bought on", acquiredOn) { acquiredOn = it }
            Text(
                "A purchase with a day on it is a point on the price chart. " +
                    "Without one there is nowhere to put it.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            // What it cost, in the money it was paid in.
            //
            // The currency is the entry's own rather than the instance's:
            // somebody who paid in kronor recorded kronor, and the page that
            // reads it converts. Rewriting it here would change what was paid to
            // suit how it is shown.
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = acquiredPrice,
                    onValueChange = { acquiredPrice = it },
                    label = { Text("What it cost") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                var currencyOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { currencyOpen = true }) {
                        Text(acquiredCurrency.ifEmpty { "SEK" })
                    }
                    DropdownMenu(expanded = currencyOpen, onDismissRequest = { currencyOpen = false }) {
                        // The entry's own value is always in the list: a price
                        // recorded in something is a fact about what was paid,
                        // and a picker that silently changed it because the
                        // instance no longer offers that currency would rewrite
                        // history to suit its options.
                        val choices = if (currencies.any { it.first == acquiredCurrency })
                            currencies
                        else
                            listOf(acquiredCurrency to acquiredCurrency) + currencies
                        choices.forEach { (code, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { acquiredCurrency = code; currencyOpen = false },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Text("Sold", style = MaterialTheme.typography.titleSmall)
            Text(
                "Filling either of these marks the entry as sold.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = soldPrice,
                    onValueChange = { soldPrice = it },
                    label = { Text("What it fetched") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                var soldCurrencyOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { soldCurrencyOpen = true }) {
                        Text(soldCurrency.ifEmpty { "SEK" })
                    }
                    DropdownMenu(expanded = soldCurrencyOpen,
                                 onDismissRequest = { soldCurrencyOpen = false }) {
                        val soldChoices = if (currencies.any { it.first == soldCurrency })
                            currencies
                        else
                            listOf(soldCurrency to soldCurrency) + currencies
                        soldChoices.forEach { (code, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { soldCurrency = code; soldCurrencyOpen = false },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            DayField("Sold on", soldOn) { soldOn = it }

            problem?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error,
                     style = MaterialTheme.typography.bodySmall)
            }

            // Removing an entry, at the bottom of the editor.
            //
            // Not a swipe on the list: a phone is where a mistaken tap happens,
            // and a gesture that removes something without opening it is one
            // nobody can check first. Getting here means having opened the entry,
            // chosen Edit, and scrolled past everything else.
            Spacer(Modifier.height(28.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            TextButton(
                onClick = { confirmingDelete = true },
                enabled = !deleting && !saving,
            ) {
                Text(
                    if (deleting) "Removing…" else "Remove this entry",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "The photographs go with it. This cannot be undone from here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            // Named in the question, because "are you sure" answers nothing -
            // the thing worth checking is *which* entry, and a title is the only
            // part of this a person can verify.
            title = { Text("Remove “${item?.title ?: "this entry"}”?") },
            text = { Text("The photographs go with it. This cannot be undone from here.") },
            confirmButton = {
                TextButton(onClick = { confirmingDelete = false; remove() }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") }
            },
        )
    }

    if (makingLocation) {
        NewLocationDialog(
            places = places,
            onDismiss = { makingLocation = false },
            onCreate = { name, parentId ->
                // `session.client()` here rather than a `client` from further up:
                // every one of those is a local inside a LaunchedEffect or inside
                // save(), so the name is not in scope at this point. It reads as
                // though it is, which is what caught me on the category dialog.
                val lib = libraryId ?: return@NewLocationDialog
                val client = session.client() ?: return@NewLocationDialog
                val made = withContext(Dispatchers.IO) {
                    client.createLocation(name, lib, parentId)
                }
                places = places + made
                locationId = made.id
                makingLocation = false
            },
        )
    }
}

/**
 * Making a place to put something, from the screen that needed one.
 *
 * **A parent is optional here, unlike a category.** The engine allows a top-level
 * location because a room is a thing in its own right; a top-level *category*
 * would be a machine and belongs to /platforms. So "Nowhere in particular" is a
 * real answer rather than an empty state.
 *
 * The save runs in the caller's scope, because the caller is what has to still be
 * alive to receive the result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewLocationDialog(
    places: List<Place>,
    onDismiss: () -> Unit,
    onCreate: suspend (String, Int?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf<Place?>(null) }
    var parentOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("New location") },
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

                ExposedDropdownMenuBox(parentOpen, { parentOpen = it }) {
                    OutlinedTextField(
                        value = parent?.label ?: "Nowhere in particular",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Inside") },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(parentOpen, { parentOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Nowhere in particular") },
                            onClick = { parent = null; parentOpen = false },
                        )
                        places.forEach { place ->
                            DropdownMenuItem(
                                text = { Text(place.label) },
                                onClick = { parent = place; parentOpen = false },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "A room, a shelf, or a box inside one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                problem?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !saving,
                onClick = {
                    saving = true
                    problem = null
                    scope.launch {
                        try {
                            onCreate(name.trim(), parent?.id)
                        } catch (e: Exception) {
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

/**
 * A day, as a calendar rather than as typing.
 *
 * The engine takes plain `YYYY-MM-DD` and this app passes dates around as strings
 * throughout - which is right, because an empty string is "not recorded" and a
 * date type has no way to say that without a second flag beside it. What was
 * wrong was making somebody *type* it on a phone, digit by digit, with no way to
 * know what day last Tuesday was.
 *
 * So: a string outside, a `DatePicker` inside, and one place that converts. The
 * same shape as iOS build 92, and the same formatter reasoning as `PricePoint.day`
 * - `LocalDate` with no zone in it at all, because a device formatter reads
 * against whatever locale and calendar the phone is set to, and a date that
 * changes meaning with a system setting is not a date.
 *
 * A switch rather than a blank field, because "no day" has to stay sayable: an
 * entry bought at a boot sale years ago may genuinely have no date, and a picker
 * that always holds *some* day would invent one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayField(label: String, day: String, onDayChange: (String) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val known = day.trim().isNotEmpty()

    // The date, always reachable. There was a switch here and the day only
    // appeared once it was on - two taps to record one, on a screen where
    // somebody is already typing a price.
    //
    // Clearing is still possible and still deliberate: the cross beside a set
    // day puts it back to nothing, which the engine reads as forgetting it.
    // That is the rarer action, so it is the one that costs a tap.
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        if (known) {
            TextButton(onClick = { picking = true }) { Text(day) }
            IconButton(onClick = { onDayChange("") }) {
                Icon(Icons.Filled.Close, contentDescription = "Clear $label")
            }
        } else {
            TextButton(onClick = {
                // Today, so the picker opens somewhere sensible rather than in
                // 1970, and one more tap adjusts it.
                onDayChange(java.time.LocalDate.now().toString())
                picking = true
            }) { Text("Not recorded") }
        }
    }

    if (picking) {
        val start = runCatching { java.time.LocalDate.parse(day) }.getOrNull()
            ?: java.time.LocalDate.now()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = start.toEpochDay() * 86_400_000L,
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        // Back to a day the same way it was sent: epoch days, no
                        // zone. Dividing rather than formatting keeps the phone's
                        // own calendar out of it.
                        onDayChange(java.time.LocalDate.ofEpochDay(millis / 86_400_000L).toString())
                    }
                    picking = false
                }) { Text("Use it") }
            },
            dismissButton = {
                TextButton(onClick = { picking = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(state = state)
        }
    }
}
