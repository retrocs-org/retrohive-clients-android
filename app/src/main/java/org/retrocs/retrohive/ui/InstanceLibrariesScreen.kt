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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.AdminLibrary
import org.retrocs.retrohive.data.AdminUser
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * Every library on the instance, for an administrator.
 *
 * Not the switcher in the bar, which lists the ones *you* are a member of and
 * exists to change which shelf you are looking at. This answers a different
 * question - what exists here, who owns it, how much is in it - and includes
 * libraries the administrator has no access to, which the switcher must never
 * show because tapping one would go somewhere they cannot read.
 *
 * **Reading and switching off, and nothing else.** The web client also reassigns
 * owners, purges and creates the example library; those want a user picker, a
 * typed confirmation and a set of choices, and half of each on a phone is worse
 * than sending somebody to a desk. Switching a library off keeps everything in
 * it and stops it appearing, which is the one that is genuinely urgent, and it
 * is one press.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstanceLibrariesScreen(
    session: Session,
    onDone: () -> Unit,
    /**
     * Told when a library was switched off or on, so the switcher re-reads.
     *
     * `/libraries` already leaves out anything switched off - the engine enforces
     * that in `accessible_library_ids()`, for every screen at once - but this app
     * fetches that list when the instance changes and keeps it. So a library
     * taken out of circulation stayed in the bar, and picking it showed an empty
     * shelf: the engine was right and the phone was showing an answer from before
     * the question changed.
     */
    onLibrariesChanged: () -> Unit = {},
    onSignedOut: () -> Unit = {},
) {
    var libraries by remember { mutableStateOf<List<AdminLibrary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    /** Which row is mid-request, so its own button says so rather than the list. */
    var working by remember { mutableStateOf<Int?>(null) }
    /** The library being deleted, if one is - a destructive act asks, and asks
     *  about a named thing rather than about whichever row was last touched. */
    var deleting by remember { mutableStateOf<AdminLibrary?>(null) }
    /** The library being handed over, and the accounts to hand it to. */
    var reassigning by remember { mutableStateOf<AdminLibrary?>(null) }
    var accounts by remember { mutableStateOf<List<AdminUser>>(emptyList()) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            libraries = withContext(Dispatchers.IO) { client.adminLibraries() }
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

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Instance libraries") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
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

            if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (libraries.isEmpty() && problem == null) {
                item {
                    Text(
                        "No libraries on this instance.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }

            items(libraries, key = { it.id }) { library ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(library.name, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.weight(1f))
                        if (library.isActive == false) {
                            Text(
                                "Off",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    // Owner, kind and size in that order: whose it is comes
                    // before what it is, which comes before how big.
                    val n = library.itemCount ?: 0
                    val detail = listOfNotNull(
                        library.owner?.name?.takeIf { it.isNotEmpty() },
                        library.kindLabel,
                        "$n " + if (n == 1) "entry" else "entries",
                    ).joinToString(" · ")
                    Text(
                        detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    val pending = library.pendingImages ?: 0
                    if (pending > 0) {
                        // Worth its own line: photographs waiting on approval are
                        // somebody else's work sitting unanswered.
                        Text(
                            "$pending photograph" + (if (pending == 1) "" else "s") + " awaiting approval",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    // A personal library is the one place its owner always has,
                    // so it cannot be switched off - the engine refuses, and
                    // offering the button would be offering a refusal.
                    // Owner and Delete apply to any library; switching off does
                    // not, so only that one sits behind the guard below. Putting
                    // all three inside it - which is where they first landed -
                    // would have left a personal library with no actions at all,
                    // including the one that reassigns an account somebody has
                    // lost access to.
                    Row {
                        TextButton(onClick = {
                            reassigning = library
                            scope.launch {
                                val client = session.client() ?: return@launch
                                if (accounts.isEmpty()) {
                                    accounts = runCatching {
                                        withContext(Dispatchers.IO) { client.adminUsers() }
                                    }.getOrDefault(emptyList())
                                }
                            }
                        }) { Text("Owner") }

                        TextButton(onClick = { deleting = library }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }

                    if (library.isPersonal != true) {
                        val off = library.isActive == false
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val client = session.client() ?: return@launch
                                    working = library.id
                                    try {
                                        withContext(Dispatchers.IO) {
                                            client.setLibraryActive(library.id, off)
                                        }
                                        // Either way: switching one back on has
                                        // the same problem in reverse.
                                        onLibrariesChanged()
                                        // Re-read rather than flipping the flag
                                        // here: switching one off can change more
                                        // than the flag - a default library moves -
                                        // and a list that guesses at the rest shows
                                        // something the engine did not say.
                                        load()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        problem = e.message ?: "That did not go through."
                                    }
                                    working = null
                                }
                            },
                            enabled = working != library.id,
                        ) {
                            Text(
                                if (off) "Switch on" else "Switch off",
                                color = if (off) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }

    // Asked, and about a named library rather than about whichever row was last
    // touched - which is what carrying the library in the state buys.
    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${target.name}?") },
            text = {
                Text("Its platforms, categories and places go with it. " +
                     "The server refuses while it still holds entries.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        val client = session.client() ?: return@launch
                        working = target.id
                        try {
                            withContext(Dispatchers.IO) { client.deleteLibrary(target.id) }
                            onLibrariesChanged()
                            load()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            problem = e.message ?: "That did not go through."
                        }
                        working = null
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Keep it") }
            },
        )
    }

    reassigning?.let { target ->
        AlertDialog(
            onDismissRequest = { reassigning = null },
            title = { Text("Hand ${target.name} to") },
            text = {
                Column {
                    Text(
                        "They become the owner at once, without being asked.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    accounts.forEach { account ->
                        TextButton(onClick = {
                            reassigning = null
                            scope.launch {
                                val client = session.client() ?: return@launch
                                working = target.id
                                try {
                                    withContext(Dispatchers.IO) {
                                        client.forceLibraryOwner(target.id, account.id)
                                    }
                                    load()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    problem = e.message ?: "That did not go through."
                                }
                                working = null
                            }
                        }) { Text(account.shownName) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { reassigning = null }) { Text("Cancel") }
            },
        )
    }
}
