package org.retrocs.retrohive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.AppToken
import org.retrocs.retrohive.data.LibraryAccess
import org.retrocs.retrohive.data.LibraryMembership
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * The sign-ins on this account.
 *
 * What a phone is genuinely better at than a desk: somebody who has lost a
 * device wants to end its session now, wherever they are.
 *
 * Read and revoke, not create. A new token is issued by signing in, which every
 * client already does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokensScreen(session: Session, onDone: () -> Unit, onSignedOut: () -> Unit = {}) {
    var tokens by remember { mutableStateOf<List<AppToken>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<AppToken?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            tokens = withContext(Dispatchers.IO) { client.tokens() }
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

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("App access") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (tokens.isEmpty()) {
                item {
                    Text("No app has signed in to this account.",
                         style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant,
                         modifier = Modifier.padding(20.dp))
                }
            }

            items(tokens, key = { it.id }) { t ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(t.name?.takeIf { it.isNotBlank() } ?: "Unnamed",
                         style = MaterialTheme.typography.bodyLarge)
                    Row {
                        t.prefix?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                 fontFamily = FontFamily.Monospace,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                        }
                        t.scope?.let {
                            // Worth showing: a token that can only browse is a
                            // different thing to leave on a lost phone from one
                            // that can edit.
                            Text(if (it == "write") "can edit" else "read only",
                                 style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    t.lastUsedAt?.let {
                        Text("Last used ${it.take(10)}",
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (t.revoked) {
                        Text("Ended", style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.tertiary)
                    } else {
                        TextButton(onClick = { confirming = t }) {
                            Text("End this session", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                HorizontalDivider()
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

    confirming?.let { t ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text("End “${t.name ?: "this session"}”?") },
            // Said plainly, because ending the session somebody is holding is a
            // real possibility and the app will sign itself out when it happens.
            text = { Text("That device will be signed out. If it is this one, you will be signed out too.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = null
                    scope.launch {
                        val client = session.client() ?: return@launch
                        try {
                            withContext(Dispatchers.IO) { client.revokeToken(t.id) }
                            load()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: ApiClient.SignedOut) {
                            // Ending the current session is a success that looks
                            // like a failure: the next call is refused because
                            // the credential this app holds has just gone.
                            session.signedOutByServer(e.message ?: "That session has ended.")
                            onSignedOut()
                        } catch (e: Exception) {
                            problem = e.message ?: "That did not work."
                        }
                    }
                }) { Text("End it", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel") } },
        )
    }
}

/**
 * The libraries this account belongs to, is invited to, or could join.
 *
 * Three tabs, as the web client divides them: what you have, what is waiting on
 * you, and what is open to anybody. They are different questions - the middle one
 * is the only one with a decision in it - and a single list would bury it.
 *
 * Read-only. Accepting an invitation or joining a shelf has consequences for
 * other people, and those live where the whole picture is visible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryAccessScreen(
    session: Session,
    onDone: () -> Unit,
    onSignedOut: () -> Unit = {},
    /** Accepting an invitation adds a library to the bar. */
    onLibrariesChanged: () -> Unit = {},
) {
    var access by remember { mutableStateOf(LibraryAccess()) }
    var showing by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    /** The one being declined, which is the answer worth asking twice. */
    var declining by remember { mutableStateOf<LibraryMembership?>(null) }
    /** Both buttons off while one is in flight, so a double tap cannot send
     *  accept and decline for the same invitation. */
    var answering by remember { mutableStateOf(false) }
    /** Bumped after an answer, to re-read rather than edit the lists by hand. */
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    /**
     * Answer, then re-read.
     *
     * Accepting moves a library out of `invites` and into `mine`; declining
     * removes it. Both are the server's business, and a client editing its own
     * copy of those lists would be guessing at what happened.
     */
    fun answer(libraryId: Int, accept: Boolean) {
        val client = session.client() ?: return
        answering = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client.answerInvitation(libraryId, accept) }
                // The libraries in the bar change with this: one just accepted is
                // one somebody can switch to.
                //
                // A callback, not `session.loadLibraries()` - that is the iOS
                // Session's method and this one has no such member. Android
                // refreshes the bar by telling the activity, the way
                // InstanceLibrariesScreen already does.
                onLibrariesChanged()
                reload++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "That did not work."
            }
            answering = false
        }
    }

    LaunchedEffect(reload) {
        val client = session.client()
        if (client != null) {
            try {
                access = withContext(Dispatchers.IO) { client.libraryAccess() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                problem = e.message ?: "That did not work."
            }
        }
        loading = false
    }

    val tabs = listOf("You have access", "Invitations", "Open to join")
    val rows = when (showing) {
        1 -> access.invitations
        2 -> access.joinable
        else -> access.mine
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Library access") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = showing, edgePadding = 12.dp) {
                tabs.forEachIndexed { i, label ->
                    Tab(
                        selected = showing == i,
                        onClick = { showing = i },
                        text = {
                            // The count on the tab that has a decision in it, so
                            // somebody knows before opening whether it is worth
                            // it.
                            val n = access.invitations.size
                            Text(
                                if (i == 1 && n > 0) "$label ($n)" else label,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(vertical = 6.dp),
                            )
                        },
                    )
                }
            }

            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            LazyColumn(Modifier.weight(1f)) {
                if (rows.isEmpty()) {
                    item {
                        // Three different kinds of nothing, and only one is a gap.
                        Text(
                            when (showing) {
                                1 -> "Nothing is waiting for an answer."
                                2 -> "No library on this instance is open to join."
                                else -> "You do not belong to a library yet."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
                items(rows, key = { it.id }) { library ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Text(library.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(
                                library.accessLabel,
                                library.itemCount?.let { "$it entries" },
                                library.invitedBy?.let { "from $it" },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        // Answered here, on the row that is asking.
                        //
                        // Accepting is one tap: it grants read access to a shelf
                        // somebody was invited to, and "are you sure you want to
                        // accept?" is a question nobody has wanted. Declining is
                        // confirmed, because there is no undo - it would have to
                        // be sent again by whoever sent it.
                        if (showing == 1) {
                            Row {
                                TextButton(
                                    enabled = !answering,
                                    onClick = { answer(library.id, true) },
                                ) { Text("Accept") }
                                TextButton(
                                    enabled = !answering,
                                    onClick = { declining = library },
                                ) {
                                    Text("Decline", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }
                if (showing == 2 && rows.isNotEmpty()) {
                    item {
                        Text(
                            "Joining a library is done on the web client.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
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

    declining?.let { target ->
        AlertDialog(
            onDismissRequest = { declining = null },
            title = { Text("Decline this invitation?") },
            text = {
                Text("It cannot be undone from here — whoever invited you would " +
                     "have to send it again.")
            },
            confirmButton = {
                TextButton(onClick = { answer(target.id, false); declining = null }) {
                    Text("Decline", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { declining = null }) { Text("Cancel") }
            },
        )
    }
}
