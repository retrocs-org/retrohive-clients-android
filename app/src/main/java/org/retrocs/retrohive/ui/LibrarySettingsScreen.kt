package org.retrocs.retrohive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import org.retrocs.retrohive.data.DirectoryPerson
import org.retrocs.retrohive.data.Library
import org.retrocs.retrohive.data.LibraryMember
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient
import org.retrocs.retrohive.sync.SyncManager

/**
 * A library's own settings, for the person who owns it.
 *
 * **Owner, not "somebody with edit rights".** A curator reshapes what is filed in
 * a library and an editor changes the entries; the library *itself* - its name,
 * whether it is shared, whether photographs wait for a decision - is the owner's,
 * and `api_libraries_update()` answers 403 to anybody else. So this is reached
 * only where it will work rather than offered everywhere and refused.
 *
 * Membership is not here. Inviting somebody, changing what a member may do and
 * handing a library over are each a decision with a person on the other end, and
 * they want a screen with room to show who is already there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrarySettingsScreen(
    session: Session,
    library: Library,
    onDone: () -> Unit,
    onSaved: () -> Unit = {},
    onSignedOut: () -> Unit = {},
    syncManager: SyncManager? = null,
) {
    var name by remember(library.id) { mutableStateOf(library.name) }
    var description by remember(library.id) { mutableStateOf(library.description.orEmpty()) }
    var shared by remember(library.id) { mutableStateOf(library.kind == "public") }
    var photoApproval by remember(library.id) { mutableStateOf(library.photoApproval == true) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    var members by remember(library.id) { mutableStateOf<List<LibraryMember>>(emptyList()) }
    var inviting by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var memberTick by remember { mutableStateOf(0) }

    // The levels this library will hand out, from the engine rather than a list
    // written here: a personal one offers only `viewer`, and offering more would
    // mean offering a refusal.
    val levels = library.invitableLevels

    LaunchedEffect(library.id, memberTick) {
        if (library.isPersonal == true) return@LaunchedEffect
        val client = session.client() ?: return@LaunchedEffect
        members = runCatching {
            withContext(Dispatchers.IO) { client.libraryMembers(library.id) }
        }.getOrDefault(emptyList())
    }

    // Re-read after every change rather than editing the list here: the engine
    // decides whether a change was allowed at all, and a list edited locally
    // would show a level the server may have refused.
    fun act(block: suspend (ApiClient) -> Unit) {
        val client = session.client() ?: return
        working = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block(client) }
                memberTick++
                problem = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "That did not work."
            }
            working = false
        }
    }

    fun save() {
        scope.launch {
            val client = session.client() ?: return@launch
            saving = true
            val fields = buildJsonObject {
                put("name", JsonPrimitive(name.trim()))
                if (description != library.description.orEmpty()) {
                    put("description", JsonPrimitive(description))
                }
                if (library.isPersonal != true && shared != (library.kind == "public")) {
                    put("kind", JsonPrimitive(if (shared) "public" else "private"))
                }
                if (photoApproval != (library.photoApproval == true)) {
                    put("photo_approval", JsonPrimitive(photoApproval))
                }
            }
            try {
                withContext(Dispatchers.IO) { client.updateLibrary(library.id, fields) }
                // The switcher holds its own copy of the list, and a renamed
                // shelf that still reads as the old name in the bar looks like a
                // save that did not happen.
                onSaved()
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                syncManager?.queue("Library", "update", buildJsonObject {
                    put("id", JsonPrimitive(library.id))
                    fields.forEach { (key, value) -> put(key, value) }
                }.toString())
                problem = e.message ?: "That did not save."
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Library settings") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Cancel") } },
                actions = {
                    TextButton(onClick = { save() }, enabled = !saving && name.isNotBlank()) {
                        Text(if (saving) "Saving…" else "Save")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("What this shelf is called") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("A line about it, if you want one") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(20.dp))
            // A personal library cannot be shared - it is the one place its owner
            // always has, and the engine refuses the change. The switch is absent
            // rather than present and refused.
            if (library.isPersonal != true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Shared with other people", Modifier.weight(1f))
                    Switch(checked = shared, onCheckedChange = { shared = it })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Photographs wait for approval", Modifier.weight(1f))
                Switch(checked = photoApproval, onCheckedChange = { photoApproval = it })
            }
            Text(
                if (library.isPersonal == true)
                    "This is your personal library, so it cannot be shared."
                else
                    "A shared library can have members. Approval holds new photographs until somebody looks at them.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Who is on it.
            //
            // Only for a library that can have members: a personal one cannot be
            // shared, so this would be a heading over the owner and nothing
            // else, with an invite button the engine would refuse.
            if (library.isPersonal != true) {
                Spacer(Modifier.height(24.dp))
                Text("Members", style = MaterialTheme.typography.labelLarge)

                members.forEach { member ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(member.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                when {
                                    member.isOwner -> "Owner"
                                    member.hasAccepted -> accessLabel(member.access)
                                    else -> "Invited as ${accessLabel(member.access)} — not answered yet"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        // The owner is neither removable nor changeable: the
                        // engine refuses both, and a control that is refused is
                        // worse than none.
                        if (!member.isOwner) {
                            var menuOpen by remember(member.userId) { mutableStateOf(false) }
                            Box {
                                TextButton(enabled = !working, onClick = { menuOpen = true }) {
                                    Text("Change")
                                }
                                DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                                    // Only once they have accepted. Before that
                                    // the engine answers "that person has not
                                    // accepted yet, so there is nothing to
                                    // change".
                                    if (member.hasAccepted) {
                                        levels.forEach { level ->
                                            DropdownMenuItem(
                                                text = { Text(accessLabel(level)) },
                                                onClick = {
                                                    menuOpen = false
                                                    act { it.setLibraryAccess(library.id, member.userId, level) }
                                                },
                                            )
                                        }
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (member.hasAccepted) "Remove" else "Withdraw invitation",
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            menuOpen = false
                                            act { it.removeFromLibrary(library.id, member.userId) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }

                if (levels.isNotEmpty()) {
                    TextButton(enabled = !working, onClick = { inviting = true }) {
                        Text("Invite somebody…")
                    }
                } else {
                    Text(
                        "This library hands out no levels, so nobody can be invited to it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            problem?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error,
                     style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (inviting) {
        InviteToLibraryDialog(
            levels = levels,
            already = members.map { it.userId }.toSet(),
            session = session,
            onDismiss = { inviting = false },
            onInvite = { userId, level ->
                scope.launch {
                    val client = session.client() ?: return@launch
                    try {
                        withContext(Dispatchers.IO) { client.inviteToLibrary(library.id, userId, level) }
                        memberTick++
                        inviting = false
                    } catch (e: Exception) {
                        syncManager?.queue("Library", "invite", buildJsonObject {
                            put("libraryId", JsonPrimitive(library.id))
                            put("userId", JsonPrimitive(userId))
                            put("level", JsonPrimitive(level))
                        }.toString())
                        problem = e.message ?: "That did not send."
                    }
                }
            },
        )
    }
}

/** The engine's slugs as somebody reads them. */
private fun accessLabel(slug: String): String = when (slug) {
    "viewer" -> "Viewer"
    "contributor" -> "Contributor"
    "editor" -> "Editor"
    "curator" -> "Curator"
    "owner" -> "Owner"
    else -> slug.replaceFirstChar { it.uppercase() }
}

/**
 * Inviting somebody to a library.
 *
 * An invitation, not a grant: the engine adds them as `pending` and it is theirs
 * to accept or decline. Both phones can answer one already; this is the other
 * half.
 *
 * **The levels come from the library, not from a list written here.** A personal
 * library hands out `viewer` and nothing else, and inviting somebody as a
 * contributor to one is refused with "That is not a level this library hands
 * out". Offering a choice that fails on save is worse than not offering it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteToLibraryDialog(
    levels: List<String>,
    already: Set<Int>,
    session: Session,
    onDismiss: () -> Unit,
    onInvite: suspend (Int, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<DirectoryPerson>>(emptyList()) }
    var chosen by remember { mutableStateOf<DirectoryPerson?>(null) }
    var level by remember { mutableStateOf(levels.firstOrNull().orEmpty()) }
    var peopleOpen by remember { mutableStateOf(false) }
    var levelOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val client = session.client() ?: return@LaunchedEffect
        people = runCatching {
            withContext(Dispatchers.IO) { client.directory() }
        }.getOrDefault(emptyList())
    }

    // Anybody already on the library is left out: the engine would refuse, and a
    // name that does nothing when tapped reads as a broken list.
    val offerable = people.filter { it.id !in already }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Invite") },
        text = {
            Column {
                if (offerable.isEmpty()) {
                    Text(
                        "Everybody on this instance is already on this library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ExposedDropdownMenuBox(peopleOpen, { peopleOpen = it }) {
                        OutlinedTextField(
                            value = chosen?.name ?: "Choose somebody",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Who") },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                        )
                        ExposedDropdownMenu(peopleOpen, { peopleOpen = false }) {
                            offerable.forEach { person ->
                                DropdownMenuItem(
                                    text = { Text(person.name) },
                                    onClick = { chosen = person; peopleOpen = false },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    ExposedDropdownMenuBox(levelOpen, { levelOpen = it }) {
                        OutlinedTextField(
                            value = accessLabel(level),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("What they may do") },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                        )
                        ExposedDropdownMenu(levelOpen, { levelOpen = false }) {
                            levels.forEach { slug ->
                                DropdownMenuItem(
                                    text = { Text(accessLabel(slug)) },
                                    onClick = { level = slug; levelOpen = false },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text(
                        "They are invited, not added: it is theirs to accept.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                problem?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = chosen != null && level.isNotBlank() && !saving,
                onClick = {
                    val person = chosen ?: return@TextButton
                    saving = true
                    problem = null
                    scope.launch {
                        try {
                            onInvite(person.id, level)
                        } catch (e: Exception) {
                            // The engine's own words: it knows whether the level
                            // is one this library hands out, or whether that
                            // person is already on it.
                            problem = e.message ?: "That did not work."
                        }
                        saving = false
                    }
                },
            ) { Text("Invite") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        },
    )
}
