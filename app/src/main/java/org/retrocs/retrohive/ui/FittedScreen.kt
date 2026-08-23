package org.retrocs.retrohive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.Item
import org.retrocs.retrohive.data.ItemLink
import org.retrocs.retrohive.data.ItemLinks
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * What is fitted to a machine, and what could be.
 *
 * The engine has already applied the fitting rules - a candidate it returns is
 * one it would accept - so this offers a list rather than deciding what a Zorro
 * slot will take. A client second-guessing that would be a second opinion nobody
 * asked for and the wrong one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FittedScreen(
    session: Session,
    itemId: Int,
    onDone: () -> Unit,
    onSignedOut: () -> Unit = {},
) {
    var links by remember(itemId) { mutableStateOf<ItemLinks?>(null) }
    var candidates by remember(itemId) { mutableStateOf<List<Item>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        // Both, because fitting one changes the other - a card that has just gone
        // in is no longer a candidate, and one taken out becomes one again.
        links = runCatching { withContext(Dispatchers.IO) { client.links(itemId) } }.getOrNull()
        candidates = runCatching {
            withContext(Dispatchers.IO) { client.linkCandidates(itemId) }
        }.getOrDefault(emptyList())
        loading = false
    }

    LaunchedEffect(itemId) { load() }

    /** One path for both actions, since they differ only in the call. */
    fun act(body: suspend (ApiClient) -> Unit) {
        val client = session.client() ?: return
        working = true
        problem = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { body(client) }
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                // The engine refuses a fitting it does not like with a reason -
                // "that card does not fit this machine" - which is worth showing
                // rather than replacing with a generic failure.
                problem = e.message ?: "That did not work."
            }
            working = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Installed peripherals") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { SectionLabel("Fitted") }
            val fitted = links?.contains ?: emptyList()
            if (fitted.isEmpty()) {
                item {
                    Text("Nothing is fitted to this yet.",
                         style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant,
                         modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                }
            }
            items(fitted, key = { it.linkId }) { link ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(link.title, style = MaterialTheme.typography.bodyLarge)
                        link.note?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton(
                        onClick = { act { it.removeLink(itemId, link.linkId) } },
                        enabled = !working,
                    ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
                HorizontalDivider()
            }

            item { SectionLabel("Could be fitted") }
            if (candidates.isEmpty()) {
                item {
                    // Two different situations, and the difference matters: a
                    // shelf with no cards on it is not the same as a machine
                    // nothing fits.
                    Text(
                        "Nothing on this shelf fits this machine. A peripheral has " +
                            "to be catalogued before it can be installed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
            items(candidates, key = { it.id }) { candidate ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !working) {
                            act { it.addLink(itemId, candidate.id) }
                        }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(candidate.title, style = MaterialTheme.typography.bodyLarge)
                        candidate.platform?.name?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Icon(Icons.Filled.AddCircleOutline, contentDescription = "Install",
                         tint = MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider()
            }

            item {
                Text("Only what the catalogue says will fit is offered.",
                     style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant,
                     modifier = Modifier.padding(20.dp))
            }

            problem?.let {
                item {
                    Text(it, color = MaterialTheme.colorScheme.error,
                         style = MaterialTheme.typography.bodySmall,
                         modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall,
         color = MaterialTheme.colorScheme.onSurfaceVariant,
         modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
}
