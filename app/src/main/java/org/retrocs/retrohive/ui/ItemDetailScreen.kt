package org.retrocs.retrohive.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.Item
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import org.retrocs.retrohive.data.ItemImage
import org.retrocs.retrohive.data.ItemLink
import org.retrocs.retrohive.data.ItemLinks
import org.retrocs.retrohive.data.PricePoint
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * One entry, read only.
 *
 * Nothing here can be changed: this app holds a read-only token, and offering an
 * edit the server would refuse is worse than not offering one.
 */
@Composable
fun ItemDetailScreen(
    session: Session,
    itemId: Int,
    onEdit: () -> Unit = {},
    onPhotos: () -> Unit = {},
    onLookup: () -> Unit = {},
    onValuation: () -> Unit = {},
    onFitted: () -> Unit = {},
    onSignedOut: () -> Unit = {},
    onScanNext: (() -> Unit)? = null,
    // Changes when the edit screen saves, so this refetches.
    //
    // `LaunchedEffect(itemId)` alone does not run again on the way back from the
    // editor - the id has not changed - so returning showed the entry as it was
    // before the edit, and the save looked to have been lost. A counter is the
    // smallest thing that makes "come back and ask again" a state change.
    refreshKey: Int = 0,
) {
    var item by remember(itemId) { mutableStateOf<Item?>(null) }
    var problem by remember(itemId) { mutableStateOf<String?>(null) }
    var links by remember(itemId) { mutableStateOf<ItemLinks?>(null) }
    // The pictures, for the strips below the facts.
    //
    // Fetched here rather than only inside the photo screen: the web client and
    // the iOS app both show both sections on the entry itself, and somebody
    // moving between them should not find the pictures only behind a button on
    // one of the three.
    var images by remember(itemId) { mutableStateOf<List<ItemImage>>(emptyList()) }
    // Which set is open, and at which picture. One value rather than two flags,
    // so the two strips cannot both think they are showing.
    var viewing by remember(itemId) { mutableStateOf<Pair<List<ItemImage>, Int>?>(null) }
    /** The dialog for recording a price somebody has just seen. */
    var addingPrice by remember(itemId) { mutableStateOf(false) }
    /** What this entry has been worth, per band. Empty until fetched. */
    var history by remember(itemId) { mutableStateOf<Map<String, List<PricePoint>>>(emptyMap()) }

    val catalog = session.catalog()
    var showingCached by remember(itemId) { mutableStateOf(false) }

    LaunchedEffect(itemId, refreshKey) {
        val client = session.client() ?: return@LaunchedEffect
        if (onScanNext != null && item == null) {
            item = withContext(Dispatchers.IO) { catalog?.read()?.items?.firstOrNull { it.id == itemId } }
            showingCached = item != null
        }
        try {
            item = withContext(Dispatchers.IO) { client.item(itemId) }
            showingCached = false
            problem = null
            // After the entry rather than beside it: the page can draw without
            // the fittings, and a failure to read them should not stop it.
            links = runCatching {
                withContext(Dispatchers.IO) { client.links(itemId) }
            }.getOrNull()
            images = runCatching {
                withContext(Dispatchers.IO) { client.images(itemId) }
            }.getOrDefault(emptyList())
            // Only when this entry has a price at all - one that nobody has
            // valued would otherwise cost a request on every visit for an answer
            // that is always empty.
            if (item?.valuation != null) {
                history = runCatching {
                    withContext(Dispatchers.IO) { client.priceHistory(itemId) }
                }.getOrDefault(emptyMap())
            }
        } catch (e: CancellationException) {
            // Leaving this screen while the request is in flight is not an
            // error, and `catch (e: Exception)` would have shown it as one.
            throw e
        } catch (e: ApiClient.SignedOut) {
            session.signedOutByServer(e.message ?: "That session has ended.")
            onSignedOut()
        } catch (e: Exception) {
            val cached = if (e is ApiClient.Failure && e.code == 0) withContext(Dispatchers.IO) {
                catalog?.read()?.items?.firstOrNull { it.id == itemId }
            } else null
            showingCached = cached != null
            item = cached
            problem = if (cached == null) e.message ?: "Could not load this entry." else null
        }
    }

    viewing?.let { (shots, at) ->
        ImageViewer(images = shots, startAt = at, onClose = { viewing = null })
    }

    val shown = item
    when {
        problem != null -> Text(
            problem!!,
            modifier = Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.error,
        )
        shown == null -> Box(
            Modifier.fillMaxSize(), contentAlignment = Alignment.Center
        ) { CircularProgressIndicator() }
        else -> Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            if (onScanNext != null) TextButton(onClick = onScanNext) { Text("Scan next") }
            if (showingCached) Text(if (onScanNext != null) "Saved entry" else "Offline · Saved entry",
                style = MaterialTheme.typography.bodySmall)
            val cover = shown.cover?.display ?: shown.cover?.thumb
            if (cover != null) {
                AsyncImage(
                    model = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                if (shown.cover?.isStock == true) {
                    // Said out loud here, where there is room: a blank mock-up of
                    // a case is convincing enough at a glance to be taken for a
                    // photograph of this copy.
                    Text(
                        "Standard picture",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(shown.title, style = MaterialTheme.typography.headlineSmall,
                     modifier = Modifier.weight(1f))
                // Only where the server said this account may.
                //
                // `can_edit` comes down with the entry and is the library's own
                // answer - offering an Edit button the save then refuses is
                // worse than not offering one.
                if (shown.canEdit) {
                    // Two questions, two entries.
                    //
                    // "What is this release" and "what is a copy worth" are
                    // answered by different sources and their answers do not
                    // mix - one offers fields to copy onto the entry, the other
                    // offers numbers that are not fields at all.
                    //
                    // The second only when a source can answer it, which the
                    // engine says on the entry.
                    //
                    // And the first only when somebody would answer: sources are
                    // switched on per branch of the category tree, so an entry
                    // filed where none is asked led to a screen that could only
                    // come back empty. `canLookUp` is the engine asking about
                    // this entry's own branch, and defaults to true so an older
                    // engine that does not send it still offers the button.
                    if (shown.canLookUp) {
                        TextButton(onClick = onLookup) { Text("Details") }
                    }
                    if (shown.canValue) {
                        TextButton(onClick = onValuation) { Text("Valuation") }
                    }
                    // Only for a machine. A card is fitted *into* something,
                    // which is the other side of the same table.
                    if (shown.kind == "machine") {
                        TextButton(onClick = onFitted) { Text("Fitted") }
                    }
                    TextButton(onClick = onPhotos) { Text("Photos") }
                    TextButton(onClick = onEdit) { Text("Edit") }
                }
            }
            shown.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.titleSmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val makers = listOfNotNull(
                shown.developer?.name,
                shown.publisher?.name?.takeIf { it != shown.developer?.name },
            ).joinToString(" / ")
            if (makers.isNotEmpty()) {
                Text(makers, style = MaterialTheme.typography.bodyMedium,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(16.dp))
            Row2("Platform", shown.platform?.name)
            Row2("Category", shown.category?.name)
            Row2("Kind", shown.kindLabel)
            Row2("Year", shown.releaseYear?.toString())
            Row2("Condition", shown.conditionLabel)
            Row2("Where", shown.location?.path ?: shown.location?.name)
            // Joined rather than drawn as chips: a row of pills would be the
            // only one on this screen, and the labels read perfectly well as a
            // list. `takeIf` so an entry with none shows no row at all, like
            // every other field here.
            Row2("Tags", shown.tags.takeIf { it.isNotEmpty() }?.joinToString(", "))

            // What is in this machine, and what this card is in.
            //
            // Both directions, because they are the same fact read two ways and
            // a machine's page listing its cards while a card's page says
            // nothing is half a feature.
            links?.let { l ->
                // "Installed peripherals" when that is what these are, which on
                // a machine it almost always is - a card in a slot, and the word
                // somebody uses for it.
                //
                // Not unconditionally: this list carries four relations, and a
                // bundled manual or a spare is contained without being installed.
                // So the heading follows the rows.
                val allInstalled = l.contains.isNotEmpty()
                    && l.contains.all { it.relation == "installed_in" }
                Fitted(if (allInstalled) "Installed peripherals" else "Contains", l.contains)
                Fitted("Installed in", l.inside)
            }

            // What a copy in this state fetches, when anybody has said.
            //
            // The band the engine matched to this entry's own completeness, not
            // six numbers: a loose disc and a boxed copy are worth very
            // different money and the one that matters is the one on the shelf.
            shown.valuation?.let { v ->
                Text(
                    // "Price", as the web calls it.
                    "PRICE AND VALUATION",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(v.display, style = MaterialTheme.typography.titleMedium)
                // What the source published, when it is not what is being shown.
                //
                // Kept rather than replaced: it is the number the market
                // actually quoted, and a converted figure with no original
                // beside it cannot be checked against anything.
                v.published?.let {
                    Text(
                        "$it as published",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // How much the number is worth believing. A price with no volume
                // beside it is a guess wearing a decimal point.
                Text(
                    listOfNotNull(
                        v.bandLabel,
                        v.volumeNote?.takeIf { it.isNotBlank() },
                        v.salesCount?.let { "$it sale${if (it == 1) "" else "s"} seen" },
                        // No "as of" here.
                        //
                        // The date the figure was true is beside the figure
                        // itself in the rows under the chart, which is where
                        // somebody comparing it with the purchase date is
                        // already looking. On the end of this line it was the
                        // same date a second time, in a sentence about something
                        // else.
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // What it has been doing, when there are two points to draw a
                // line between.
                //
                // One observation is not a trend, and a flat line implies a
                // steadiness nobody measured - but a purchase with a date *is* a
                // second point, and "paid 100 then, worth 1039 now" is the answer
                // somebody is looking for. Requiring two market observations
                // refused to draw the commonest case there is: a copy bought
                // once, valued once. The web has drawn it this way for a while.
                val series = history[v.band].orEmpty()
                val purchasePoint = shown.acquiredOn
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { day ->
                        runCatching { java.time.LocalDate.parse(day) }.getOrNull()
                            ?.let { PricePoint(shown.acquiredShown?.amount ?: shown.acquiredPrice ?: 0.0, day) }
                    }
                if (series.size > 1 || (series.size == 1 && purchasePoint != null
                                        && shown.acquiredPrice != null)) {
                    // What was paid, when it is in the same money as the line.
                    //
                    // A second line at a number in a different currency is worse
                    // than no line: it is the right shape and the wrong scale,
                    // and nothing about it looks wrong.
                    val lineCurrency = v.shown?.currency ?: v.currency
                    val paidCurrency = shown.acquiredShown?.currency ?: shown.currency ?: ""
                    val paid = if (shown.acquiredPrice != null && paidCurrency == lineCurrency)
                        shown.acquiredShown?.amount ?: shown.acquiredPrice
                    else null
                    // And what it sold for, by the same rule. Left out rather
                    // than converted at today's rate, which would be a third
                    // number nobody recorded.
                    val soldCurrency = shown.soldCurrency ?: shown.currency ?: ""
                    val sold = if (shown.status == "sold" && shown.soldPrice != null &&
                        soldCurrency == lineCurrency) shown.soldPrice else null
                    val soldDay = shown.soldOn?.let {
                        try {
                            java.time.LocalDate.parse(it).toEpochDay()
                        } catch (_: java.time.format.DateTimeParseException) {
                            null
                        }
                    }

                    // The purchase joins the line as a dated point when it is
                    // the only thing keeping the line from being one dot;
                    // otherwise it stays the flat reference it has always been.
                    val drawn = if (series.size > 1 || purchasePoint == null || paid == null) series
                                else (listOf(purchasePoint) + series).sortedBy { it.day ?: Long.MIN_VALUE }

                    ValueHistoryChart(
                        series = drawn,
                        paid = paid,
                        sold = sold,
                        soldDay = soldDay,
                        axisLabel = { amount ->
                            if (lineCurrency == "USD") "$" + "%.0f".format(amount)
                            else "%.0f".format(amount)
                        },
                    )
                    ValueHistoryKey(
                        showsPaid = paid != null,
                        showsSold = sold != null && soldDay != null,
                    )

                    // Which way it has gone, and by how much.
                    //
                    // This was the low, the high, the count and the purchase
                    // joined by middots - four facts wrapping mid-phrase in a
                    // column this narrow. The direction is the one somebody is
                    // looking for and the reason two lines are drawn.
                    //
                    // Against what was paid, always: the market's own
                    // first-to-last drift is a different question and would put
                    // a different number under the same words depending on what
                    // happened to have been recorded.
                    val money = { amount: Double ->
                        if (lineCurrency == "USD") "$" + "%.2f".format(amount)
                        else lineCurrency + " " + "%.2f".format(amount)
                    }
                    if (paid != null) {
                        val closing = sold ?: series.last().amount
                        val change = closing - paid
                        val up = change >= 0
                        // A sale is settled; a valuation is not. "Profit" on
                        // something still on the shelf reports a quote as a
                        // result.
                        val word = if (sold != null) {
                            if (up) "Profit" else "Loss"
                        } else {
                            if (up) "Value increase" else "Value depreciation"
                        }
                        val percent = if (paid > 0)
                            " (%+.0f%%)".format((change / paid) * 100) else ""
                        Text(
                            (if (sold != null) "Sold · " else "") +
                                word + " " + money(kotlin.math.abs(change)) + percent,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (up) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    } else if (sold != null) {
                        // Sold with no purchase price recorded. There is no
                        // profit to state, and taking the market's own quote as
                        // the other half would report a guess as a result.
                        Text(
                            "Sold",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }

                    // The figures with the dates they belong to, which the line
                    // above has no room for - the same three rows the web
                    // client's table shows, in the same order.
                    ValueHistoryRows(
                        rows = buildList {
                            paid?.let {
                                add(ValueHistoryRow("Paid", money(it),
                                    shown.acquiredOn ?: "", good = true))
                            }
                            add(ValueHistoryRow("Worth", money(series.last().amount),
                                series.last().observedOn, good = false))
                            sold?.let {
                                add(ValueHistoryRow("Sold", money(it),
                                    shown.soldOn ?: "", good = true))
                            }
                        },
                    )
                }

                // Recording one, which is the thing a phone is for.
                //
                // Both apps have drawn this chart for months and neither could
                // add a point to it. A price seen at a fair is worthless an hour
                // later when it has been forgotten, and the engine has taken
                // manual observations since the chart was built.
                TextButton(onClick = { addingPrice = true }) { Text("Add a price…") }
            }

            // The publisher's, and yours - the same two sections the web client
            // and the iOS app show, with the same names. Each drawn only when it
            // has something: a heading over an empty strip reads as a failure to
            // load.
            val official = images.filter { it.provenance == "official" }
            val personal = images.filter { it.provenance != "official" }
            listOf(
                officialLabel(shown.domain ?: "") to official,
                personalLabel(shown.domain ?: "") to personal,
            ).forEach { (heading, shots) ->
                if (shots.isEmpty()) return@forEach
                Text(
                    heading.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(shots) { at, image ->
                        AsyncImage(
                            model = image.urls?.thumb,
                            contentDescription = image.caption,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(84.dp)
                                .clip(RoundedCornerShape(8.dp))
                                // A tap carries its own list rather than an index
                                // into a shared one, so the two sections cannot
                                // page into each other.
                                .clickable { viewing = shots to at },
                        )
                    }
                }
            }

            shown.description?.takeIf { it.isNotBlank() }?.let { Block("About", it) }
            shown.notes?.takeIf { it.isNotBlank() }?.let { Block("Notes", it) }
        }
    }

    if (addingPrice) {
        AddPriceDialog(
            defaultCurrency = item?.valuation?.shown?.currency ?: item?.valuation?.currency,
            onDismiss = { addingPrice = false },
            onAdd = { value, currency, band, day ->
                // `session.client()` here: every other `client` in this file is a
                // local inside a LaunchedEffect, so the name is not in scope at
                // this point in the composable.
                val client = session.client() ?: return@AddPriceDialog
                withContext(Dispatchers.IO) {
                    client.addObservation(itemId, value, currency, band, day)
                }
                // Re-read so the new point is on the chart straight away, which
                // is the whole reason for typing it in.
                history = runCatching {
                    withContext(Dispatchers.IO) { client.priceHistory(itemId) }
                }.getOrDefault(history)
                item = runCatching {
                    withContext(Dispatchers.IO) { client.item(itemId) }
                }.getOrDefault(item)
                addingPrice = false
            },
        )
    }
}

/**
 * Recording a price somebody has just seen.
 *
 * One field is required and the rest are optional on purpose: the engine fills
 * them sensibly - today, the instance's currency, and the band this copy's
 * completeness implies - so a form that asks four questions when somebody wants
 * to type one number is a form nobody uses standing at a stall.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPriceDialog(
    defaultCurrency: String?,
    onDismiss: () -> Unit,
    onAdd: suspend (Double, String?, String?, String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var amount by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("") }
    var band by remember { mutableStateOf("") }
    var day by remember { mutableStateOf("") }
    var bandOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    // The bands the engine records prices for, in the order it lists them. An
    // empty value means "as this copy is", which is what the engine assumes.
    val bands = listOf(
        "" to "As this copy is",
        "loose" to "Loose",
        "cib" to "Complete in box",
        "new" to "Sealed",
        "graded" to "Graded",
        "box_only" to "Box only",
        "manual_only" to "Manual only",
    )

    // A comma is a decimal point here: a Swedish keyboard gives a comma, and
    // "400,50" typed at a fair should not be refused as nonsense.
    val value = amount.replace(',', '.').toDoubleOrNull()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Add a price") },
        text = {
            Column {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("Amount") },
                    suffix = { Text(currency.ifBlank { defaultCurrency.orEmpty() }) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(12.dp))

                ExposedDropdownMenuBox(bandOpen, { bandOpen = it }) {
                    OutlinedTextField(
                        value = bands.first { it.first == band }.second,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Condition") },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                    )
                    ExposedDropdownMenu(bandOpen, { bandOpen = false }) {
                        bands.forEach { (slug, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { band = slug; bandOpen = false },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                // Three arguments, not two: DayField takes the current value as
                // well as the change. Passing a trailing lambda alone compiles
                // as a two-argument call that does not exist.
                DayField("Seen on", day) { day = it }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = currency,
                    onValueChange = { currency = it.uppercase() },
                    label = { Text(defaultCurrency ?: "Currency") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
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
                enabled = (value ?: 0.0) > 0 && !saving,
                onClick = {
                    val v = value ?: return@TextButton
                    saving = true
                    problem = null
                    scope.launch {
                        try {
                            onAdd(v, currency.ifBlank { null }, band.ifBlank { null },
                                  day.ifBlank { null })
                        } catch (e: Exception) {
                            // The engine's own words: it knows whether the amount
                            // was nothing, the band unknown, or the library
                            // read-only for this account.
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
 * One labelled fact, drawn only when there is one.
 *
 * A screen of labels against dashes is a form somebody has not filled in, not a
 * description of an object.
 */
@Composable
private fun Row2(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant,
             style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider()
}

/**
 * One side of the fitting, drawn only when there is something in it.
 *
 * A machine with no cards and a card in nothing are the ordinary cases, and a
 * heading over an empty list is a gap that looks like a failure to load.
 */
@Composable
private fun Fitted(heading: String, rows: List<ItemLink>) {
    if (rows.isEmpty()) return
    Spacer(Modifier.height(16.dp))
    Text(
        heading.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    rows.forEach { link ->
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            Text(link.title, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.weight(1f))
            link.note?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun Block(title: String, body: String) {
    Spacer(Modifier.height(16.dp))
    Text(title.uppercase(), style = MaterialTheme.typography.labelSmall,
         color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium)
}
