package org.retrocs.retrohive.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import coil.compose.AsyncImage
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.retrocs.retrohive.data.ImageKind
import org.retrocs.retrohive.data.MetadataImage
import org.retrocs.retrohive.data.MetadataCandidate
import org.retrocs.retrohive.data.MetadataField
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient
import org.retrocs.retrohive.sync.SyncManager

/**
 * Asking the instance's metadata sources about an entry.
 *
 * Three steps, because that is what the decision is: which release this is, then
 * which of its fields to take, then take them. Collapsing the middle step would
 * mean a lookup that silently overwrote a year somebody had typed by hand.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookupScreen(
    session: Session,
    itemId: Int,
    onApplied: () -> Unit,
    onCancel: () -> Unit,
    onSignedOut: () -> Unit = {},
    /**
     * Which question this is: `details` or `prices`.
     *
     * The screen is the same either way - a list of candidates and what each
     * would give - and the difference is which sources are asked.
     */
    kind: String = "details",
    syncManager: SyncManager? = null,
) {
    var candidates by remember(itemId) { mutableStateOf<List<MetadataCandidate>>(emptyList()) }
    /**
     * How many sources were asked. Zero is a different answer from "asked and
     * found nothing" - the engine reports it separately for that reason, and a
     * client that conflates them tells somebody their film does not exist when
     * nobody looked.
     */
    var consulted by remember(itemId) { mutableStateOf<Int?>(null) }
    /**
     * Why a source that ran found nothing, keyed on its name.
     *
     * Shown only when there is nothing else to show: a list of results is the
     * answer, and what the sources that missed were looking for is noise beside
     * it.
     */
    var notes by remember(itemId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var searching by remember(itemId) { mutableStateOf(true) }
    // Read here rather than passed in. The list's copy may be stale - somebody
    // may have corrected the title before looking it up - and the search is run
    // against whatever the entry says now, so the heading should say the same.
    var itemTitle by remember(itemId) { mutableStateOf("") }

    var chosen by remember { mutableStateOf<MetadataCandidate?>(null) }
    var fields by remember { mutableStateOf<List<MetadataField>>(emptyList()) }
    var take by remember { mutableStateOf<Set<String>>(emptySet()) }
    var images by remember { mutableStateOf<List<MetadataImage>>(emptyList()) }
    var takeArt by remember { mutableStateOf<Set<Int>>(emptySet()) }
    /**
     * What each chosen picture is, when somebody has said.
     *
     * Only the ones changed: a source's own guess is right more often than not,
     * and overriding every one by default would replace a good guess with this
     * app's.
     */
    var artKind by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var loadingFields by remember { mutableStateOf(false) }
    /**
     * Whether to keep the prices. On by default: somebody who opened a valuation
     * lookup and chose a result has already said what they want.
     */
    var takePrices by remember { mutableStateOf(true) }
    /**
     * The prices the chosen candidate carries, if it is a valuation.
     *
     * Read off the raw object like everything else here: a candidate is whatever
     * the source returned and the engine wants it back verbatim, so decoding it
     * into a class and re-encoding would be two chances to change it.
     */
    val prices: List<JsonObject> = (chosen?.raw?.get("prices") as? JsonArray)
        ?.mapNotNull { it as? JsonObject } ?: emptyList()
    var applying by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun <T> guarded(block: suspend () -> T, forQueue: String? = null): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ApiClient.SignedOut) {
        session.signedOutByServer(e.message ?: "That session has ended.")
        onSignedOut()
        null
    } catch (e: Exception) {
        if (forQueue != null) {
            syncManager?.queue(forQueue, "apply", buildJsonObject {
                put("itemId", JsonPrimitive(itemId))
                put("candidateId", JsonPrimitive(chosen?.id ?: 0))
                put("candidateVersion", JsonPrimitive(chosen?.id ?: 0))
                put("fields", JsonArray(take.toList().map { JsonPrimitive(it) }))
                put("art", JsonArray(takeArt.toList().map { JsonPrimitive(it) }))
                put("prices", JsonPrimitive(takePrices && prices.isNotEmpty()))
                put("kinds", JsonObject(artKind.mapKeys { it.key.toString() }.mapValues { JsonPrimitive(it.value) }))
            }.toString())
        }
        problem = e.message ?: "That did not work."
        null
    }

    LaunchedEffect(itemId) {
        val client = session.client()
        if (client != null) {
            itemTitle = runCatching {
                withContext(Dispatchers.IO) { client.item(itemId).title }
            }.getOrDefault("")
            val answer = guarded(block = { withContext(Dispatchers.IO) { client.metadataSearch(itemId, kind) } })
            if (answer != null) {
                candidates = answer.results
                consulted = answer.consulted
                notes = answer.notes
            }
        }
        searching = false
    }

    fun pick(candidate: MetadataCandidate) {
        chosen = candidate
        loadingFields = true
        problem = null
        scope.launch {
            val client = session.client()
            if (client != null) {
                val answer = guarded(block = {
                    withContext(Dispatchers.IO) { client.metadataPreview(itemId, candidate) }
                })
                if (answer != null) {
                    val rows = answer.first
                    val imgs = answer.second
                    fields = rows
                    images = imgs
                    // Everything not already here, because somebody looking up a
                    // release wants its artwork - that is most of why they are
                    // here.
                    takeArt = imgs.filter { !it.alreadyHere }.map { it.index }.toSet()
                    // Everything that fills a blank, and nothing that overwrites.
                    // The common case is an entry typed in a hurry, and the
                    // fields worth taking are the ones nobody got to - while
                    // replacing what somebody wrote should be asked for.
                    take = rows.filter { !it.wouldReplace && !it.value.isNullOrBlank() }
                               .map { it.field }.toSet()
                }
            }
            loadingFields = false
        }
    }

    fun apply() {
        val candidate = chosen ?: return
        val client = session.client() ?: return
        applying = true
        problem = null
        scope.launch {
            val done = guarded({
                withContext(Dispatchers.IO) {
                    // Named, not positional.
                    //
                    // `prices` was added to the signature before `kinds`, and
                    // this call still passed them in the old order - so a map
                    // went where a boolean belonged and back again. Naming them
                    // means the next parameter added anywhere in the list cannot
                    // do that.
                    client.metadataApply(
                        itemId, candidate, take.toList(), takeArt.toList(),
                        prices = takePrices && prices.isNotEmpty(),
                        kinds = artKind,
                    )
                }
                true
            }, "Metadata")
            if (done == true) onApplied()
            applying = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // Which question this screen is answering, since the two look
                // alike.
                title = { Text(if (kind == "prices") "Valuation" else "Look up details") },
                navigationIcon = { TextButton(onClick = onCancel) { Text("Cancel") } },
                actions = {
                    if (chosen != null) {
                        // A picture with no fields is a real thing to want: the
                        // entry is right and only its artwork is missing.
                        TextButton(
                            onClick = { apply() },
                            // Prices count as a choice. A valuation ticks no
                            // field and no picture, so without this the button
                            // stayed dead on the one kind of candidate that has
                            // nothing else to offer.
                            enabled = !applying && (take.isNotEmpty() || takeArt.isNotEmpty()
                                || (takePrices && prices.isNotEmpty())),
                        ) {
                            Text(if (applying) "Taking…" else "Take")
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            val picked = chosen
            if (picked != null) {
                item {
                    Column(Modifier.padding(20.dp)) {
                        Text("FROM", style = MaterialTheme.typography.labelSmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(picked.title, style = MaterialTheme.typography.bodyLarge)
                        picked.providerLabel?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(
                            onClick = {
                                chosen = null; fields = emptyList(); take = emptySet()
                                images = emptyList(); takeArt = emptySet(); artKind = emptyMap()
                            },
                            enabled = !applying,
                        ) { Text("Choose a different one") }
                        HorizontalDivider()
                    }
                }
                if (loadingFields) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }

                // Prices, which are not fields and never go on the entry.
                //
                // A valuation candidate has no fields at all, so without this it
                // fell through to "nothing this entry does not already have" -
                // true, and useless. One decision for the set: half a market is
                // not half a fact.
                if (prices.isNotEmpty()) {
                    item {
                        Text(
                            // As published: what the source quoted before
                            // anything is recorded, so not converted. The entry
                            // converts them once they are kept.
                            "WHAT IT FETCHES, AS PUBLISHED",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(prices) { price ->
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth()) {
                                Text(priceBandLabel(price))
                                Spacer(Modifier.weight(1f))
                                Text(priceAmount(price))
                            }
                            priceVolume(price)?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall,
                                     color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = takePrices, onCheckedChange = { takePrices = it })
                            Text("Record these")
                        }
                    }
                }

                // Only when there is nothing of either kind. A valuation has no
                // fields and is not empty.
                if (fields.isEmpty() && prices.isEmpty() && !loadingFields) {
                    item {
                        Text(
                            "That result has nothing this entry does not already have.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                } else {
                    items(fields, key = { it.field }) { field ->
                        FieldRow(field, take.contains(field.field)) {
                            take = if (take.contains(field.field)) take - field.field
                                   else take + field.field
                        }
                    }
                    if (images.isNotEmpty()) {
                        item {
                            // Seen rather than counted. A lookup saying "3 images"
                            // asks somebody to trust a source they have not
                            // looked at - and the reason to take artwork from
                            // TMDB rather than photograph a box is that it is
                            // better, which you can only tell by looking.
                            Text("PICTURES", style = MaterialTheme.typography.labelSmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant,
                                 modifier = Modifier.padding(start = 20.dp, top = 16.dp))
                            LazyRow(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(images, key = { it.index }) { picture ->
                                    ArtworkTile(
                                        picture,
                                        chosen = takeArt.contains(picture.index),
                                        kind = artKind[picture.index] ?: picture.kind ?: "other",
                                        onToggle = {
                                            if (!picture.alreadyHere) {
                                                takeArt = if (takeArt.contains(picture.index))
                                                    takeArt - picture.index
                                                else takeArt + picture.index
                                            }
                                        },
                                        onKind = { artKind = artKind + (picture.index to it) },
                                    )
                                }
                            }
                            if (images.any { it.alreadyHere }) {
                                Text(
                                    "A picture marked as here is already on this entry.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 20.dp),
                                )
                            }
                        }
                    }
                    if (fields.any { it.wouldReplace }) {
                        item {
                            // Named rather than blocked. Overwriting a year
                            // somebody typed is sometimes exactly right - what
                            // matters is that it is not done quietly.
                            Text(
                                "A field marked “replaces” has something in it already.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(20.dp),
                            )
                        }
                    }
                }
            } else {
                item {
                    Text(
                        "RESULTS FOR “$itemTitle”",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp),
                    )
                }
                if (searching) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (candidates.isEmpty()) {
                    item {
                        Text(
                            // Nothing found means several things, and they are
                            // not the same: nobody was asked, somebody was asked
                            // and had nothing, or somebody looked in particular
                            // places and they were empty. Only the last says the
                            // title is not in that catalogue under that name,
                            // and only the source knows which it was.
                            if (consulted == 0)
                                "No metadata source is switched on for this kind of entry. " +
                                    "They are set up on the web client."
                            else (listOf("Nothing found for “$itemTitle”.") +
                                  notes.toSortedMap().map { "${it.key}: ${it.value}" })
                                .joinToString("\n\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                } else {
                    items(candidates, key = { it.id }) { candidate ->
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable { pick(candidate) }
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            Text(candidate.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                listOfNotNull(candidate.year, candidate.providerLabel).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            // What this result is carrying, before opening it.
                            //
                            // Two sources can name the same film and one have a
                            // poster and eight facts while the other has a title
                            // and a year.
                            Text(
                                buildString {
                                    append("${candidate.factCount} details")
                                    if (candidate.imageCount > 0) {
                                        append(" · ${candidate.imageCount} pictures")
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (candidate.imageCount > 0)
                                    MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }

            problem?.let {
                item {
                    Text(it, color = MaterialTheme.colorScheme.error,
                         style = MaterialTheme.typography.bodySmall,
                         modifier = Modifier.padding(20.dp))
                }
            }
        }
    }
}

/** One offered picture, and whether it is being taken. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArtworkTile(
    image: MetadataImage,
    chosen: Boolean,
    kind: String,
    onToggle: () -> Unit,
    onKind: (String) -> Unit,
) {
    var kindOpen by remember { mutableStateOf(false) }
    Column(
        Modifier.width(92.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AsyncImage(
            model = image.url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(width = 92.dp, height = 128.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable { onToggle() }
                .border(
                    if (chosen) 2.dp else 1.dp,
                    if (chosen) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline,
                    RoundedCornerShape(6.dp),
                )
                .alpha(if (image.alreadyHere) 0.45f else 1f),
        )
        // The kind is a picker once this one is being taken, and a label
        // otherwise - a question about a picture nobody is importing is a
        // question about nothing.
        if (image.alreadyHere) {
            Text("Here", style = MaterialTheme.typography.labelSmall,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (chosen) {
            TextButton(onClick = { kindOpen = true }, contentPadding = PaddingValues(2.dp)) {
                Text(ImageKind.from(kind).label,
                     style = MaterialTheme.typography.labelSmall, maxLines = 1)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(kindOpen, onDismissRequest = { kindOpen = false }) {
                ImageKind.entries.forEach { k ->
                    DropdownMenuItem(
                        text = { Text(k.label) },
                        leadingIcon = {
                            if (ImageKind.from(kind) == k) {
                                Icon(Icons.Filled.Check, contentDescription = null)
                            }
                        },
                        onClick = { onKind(k.slug); kindOpen = false },
                    )
                }
            }
        } else {
            Text(ImageKind.from(image.kind).label,
                 style = MaterialTheme.typography.labelSmall,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A band in words. `cib` is the only one whose slug is not the word. */
private fun priceBandLabel(price: JsonObject): String {
    val band = (price["band"] as? JsonPrimitive)?.content ?: ""
    return if (band == "cib") "complete" else band.replace('_', ' ')
}

private fun priceAmount(price: JsonObject): String {
    val amount = (price["amount"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
    val currency = (price["currency"] as? JsonPrimitive)?.content ?: "USD"
    return if (currency == "USD") "$" + "%.2f".format(amount) else "$currency %.2f".format(amount)
}

/**
 * How often one changes hands, and how many sales the figure was drawn from.
 *
 * Nothing when the source said neither - a blank line is better than a bullet
 * with nothing after it.
 */
private fun priceVolume(price: JsonObject): String? {
    val parts = mutableListOf<String>()
    (price["volume_note"] as? JsonPrimitive)?.content
        ?.takeIf { it.isNotBlank() && it != "null" }?.let { parts.add(it) }
    (price["sales_count"] as? JsonPrimitive)?.content?.toIntOrNull()?.let {
        parts.add("$it sale${if (it == 1) "" else "s"} seen")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun FieldRow(field: MetadataField, chosen: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle() }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            if (chosen) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
            contentDescription = null,
            tint = if (chosen) MaterialTheme.colorScheme.primary
                   else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(field.label, style = MaterialTheme.typography.bodyMedium)
                if (field.wouldReplace) {
                    Spacer(Modifier.width(6.dp))
                    Text("replaces", style = MaterialTheme.typography.labelSmall,
                         color = MaterialTheme.colorScheme.tertiary)
                }
            }
            Text(
                field.value ?: "—",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
            )
        }
    }
}
