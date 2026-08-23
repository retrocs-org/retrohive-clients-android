package org.retrocs.retrohive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.Notice
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * What has happened: invitations answered, photographs approved, account changes.
 *
 * Android could set notification *preferences* but had no way to read the
 * notices themselves - the engine has served them since it had them, and iOS has
 * shown them for months. So this account could say how it wanted to be told
 * things and then never be told them.
 *
 * **Reading and marking read, and nothing else.** A notice is a record of
 * something that already happened; there is nothing to do to one but see it.
 * `link_path` is carried in the model and deliberately not followed here: those
 * paths are the web client's routes, and a phone has its own screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticesScreen(session: Session, onDone: () -> Unit, onSignedOut: () -> Unit = {}) {
    var notices by remember { mutableStateOf<List<Notice>>(emptyList()) }
    var unread by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reload) {
        val client = session.client() ?: return@LaunchedEffect
        loading = true
        try {
            val page = withContext(Dispatchers.IO) { client.notices() }
            notices = page.data
            unread = page.meta?.unread ?: 0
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

    fun markAllRead() {
        val client = session.client() ?: return
        working = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client.markNoticesRead() }
                // Re-read rather than marking the local copies: the server knows
                // how many it actually marked, and a count kept here would drift
                // the first time two devices did it at once.
                reload++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "That did not work."
            }
            working = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (unread > 0) "Notices ($unread)" else "Notices") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
                actions = {
                    if (unread > 0) {
                        TextButton(enabled = !working, onClick = { markAllRead() }) {
                            Text("Mark all read")
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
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

            if (loading && notices.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (notices.isEmpty() && problem == null) {
                item {
                    Text(
                        "Nothing has happened yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }

            items(notices, key = { it.id }) { notice ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(
                        notice.line,
                        style = MaterialTheme.typography.bodyLarge,
                        // Unread ones stand out, which is the whole reason the
                        // read flag is worth carrying.
                        fontWeight = if (notice.read) FontWeight.Normal else FontWeight.SemiBold,
                    )
                    notice.body?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        listOfNotNull(
                            notice.about?.takeIf { it.isNotBlank() },
                            // The day and minute, cut rather than reformatted -
                            // the engine's stamp is already UTC and ordered
                            // largest-first, and a device formatter would move it
                            // with the phone's settings.
                            notice.createdAt.orEmpty().take(16).replace('T', ' '),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}
