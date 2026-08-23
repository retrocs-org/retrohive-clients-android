package org.retrocs.retrohive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.LogLine
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * The instance log, on the phone.
 *
 * **Reading, and nothing else.** The web page also prunes; that deletes history on
 * a schedule somebody set deliberately, and a phone in a pocket is the wrong place
 * for it. What a phone is good for is the question that brings somebody to a log
 * at all: something went wrong just now, and what does it say.
 *
 * Newest first, which the engine already answers with - a log read in the order it
 * happened puts the thing somebody is looking for at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstanceLogsScreen(session: Session, onDone: () -> Unit, onSignedOut: () -> Unit = {}) {
    var lines by remember { mutableStateOf<List<LogLine>>(emptyList()) }
    var channels by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var channel by remember { mutableStateOf("all") }
    /**
     * Warnings and worse, or everything. Two states rather than eight: syslog has
     * eight severities and nobody scanning a log on a phone wants to choose
     * between "notice" and "informational".
     *
     * It sends `severity=4`, which the engine reads as `severity <= 4` - a
     * threshold, checked against the engine rather than assumed, because an exact
     * match and a threshold look identical from the outside and one of them would
     * make this switch quietly wrong.
     */
    var troubleOnly by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            val page = withContext(Dispatchers.IO) {
                client.logs(
                    channel = channel,
                    severity = if (troubleOnly) 4 else null,
                    search = search.trim(),
                )
            }
            lines = page.data
            page.meta?.channels?.let { channels = it }
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiClient.SignedOut) {
            session.signedOutByServer(e.message ?: "That session has ended.")
            onSignedOut()
        } catch (e: Exception) {
            problem = e.message ?: "That did not work."
        }
        loading = false
    }

    // Each filter refetches: the engine does the searching, so a page held here
    // and filtered locally would answer from whichever hundred lines arrived
    // first. The pause is so a search is not one request per keystroke.
    LaunchedEffect(channel, troubleOnly, search) {
        if (search.isNotEmpty()) { delay(400) }
        load()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Instance logs") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Find in the log") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            )

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                var channelOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { channelOpen = true }) {
                        Text(if (channel == "all") "Everything" else channel.replaceFirstChar { it.uppercase() })
                    }
                    DropdownMenu(channelOpen, onDismissRequest = { channelOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Everything") },
                            onClick = { channel = "all"; channelOpen = false },
                        )
                        // Named by the engine rather than listed here: a channel
                        // added on the server would otherwise be invisible until
                        // somebody remembered to add it in two places.
                        channels.keys.sorted().filter { it != "all" }.forEach { name ->
                            DropdownMenuItem(
                                text = { Text(name.replaceFirstChar { c -> c.uppercase() } + " (" + channels[name] + ")") },
                                onClick = { channel = name; channelOpen = false },
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("Warnings and worse", style = MaterialTheme.typography.labelMedium)
                Switch(checked = troubleOnly, onCheckedChange = { troubleOnly = it })
            }

            LazyColumn(Modifier.fillMaxSize()) {
                problem?.let {
                    item {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }

                if (loading && lines.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (lines.isEmpty() && problem == null) {
                    item {
                        Text(
                            if (search.isEmpty() && channel == "all" && !troubleOnly)
                                "Nothing in the log."
                            else "Nothing matches that.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }

                items(lines, key = { it.id }) { line ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                line.severityLabel ?: "—",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (line.isTrouble) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            line.channel?.let {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    it,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            // The day and the minute, cut rather than parsed and
                            // reformatted: the engine's stamp is already UTC and
                            // already ordered largest-first, and a device
                            // formatter would move it with the phone's settings.
                            Text(
                                line.createdAt.orEmpty().take(16).replace('T', ' '),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(line.message.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        // The event name somebody would grep for, who did it, and
                        // where from. `actor` is an object, so the name is taken
                        // out of it rather than the whole thing printed.
                        val trail = listOfNotNull(line.event, line.actor?.name, line.ip)
                            .filter { it.isNotEmpty() }
                        if (trail.isNotEmpty()) {
                            Text(
                                trail.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
