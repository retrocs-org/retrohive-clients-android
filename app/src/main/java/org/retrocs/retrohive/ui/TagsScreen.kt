package org.retrocs.retrohive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.data.Tag
import org.retrocs.retrohive.net.ApiClient
import org.retrocs.retrohive.sync.SyncManager

/**
 * The tags this instance knows.
 *
 * Global - shared across all libraries. A tag exists the moment it is used on
 * an item, but building the dictionary here lets people reach for existing
 * names rather than typing them free-form each time.
 *
 * Mirrors the web client's /tags page: list, create, rename, delete.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagsScreen(
    session: Session,
    onDone: () -> Unit,
    onSignedOut: () -> Unit = {},
    syncManager: SyncManager? = null,
) {
    var tags by remember { mutableStateOf<List<Tag>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Tag?>(null) }
    var confirmingDelete by remember { mutableStateOf<Tag?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            tags = withContext(Dispatchers.IO) { client.tags(null) }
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
                title = { Text("Tags") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
                actions = {
                    if (!loading) {
                        IconButton(onClick = { creating = true }) {
                            Icon(Icons.Filled.Add, contentDescription = "New tag")
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
        ) {
            if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (tags.isEmpty()) {
                item {
                    Text(
                        "No tags yet. Add the first one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }

            items(tags, key = { it.id }) { tag ->
                TagRow(
                    tag = tag,
                    onRename = { newName ->
                        scope.launch {
                            val client = session.client() ?: return@launch
                            try {
                                withContext(Dispatchers.IO) { client.updateTag(tag.id, newName) }
                                load()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: ApiClient.SignedOut) {
                                session.signedOutByServer(e.message ?: "That session has ended.")
                                onSignedOut()
                            } catch (e: Exception) {
                                syncManager?.queue("Tag", "update", buildJsonObject {
                                    put("id", kotlinx.serialization.json.JsonPrimitive(tag.id))
                                    put("name", kotlinx.serialization.json.JsonPrimitive(newName))
                                }.toString())
                                problem = e.message ?: "That did not work."
                            }
                        }
                    },
                    onConfirmDelete = { confirmingDelete = tag },
                )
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

    if (creating) {
        NewTagDialog(
            onDismiss = { creating = false },
            onCreate = { name ->
                scope.launch {
                    val client = session.client() ?: return@launch
                    try {
                        withContext(Dispatchers.IO) { client.createTag(name) }
                        load()
                        creating = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ApiClient.SignedOut) {
                        session.signedOutByServer(e.message ?: "That session has ended.")
                        onSignedOut()
                    } catch (e: Exception) {
                        syncManager?.queue("Tag", "create", buildJsonObject {
                            put("name", JsonPrimitive(name))
                        }.toString())
                        problem = e.message ?: "That did not work."
                    }
                }
            },
        )
    }

    renaming?.let { tag ->
        RenameTagDialog(
            tag = tag,
            onDismiss = { renaming = null },
            onSave = { newName ->
                scope.launch {
                    val client = session.client() ?: return@launch
                    try {
                        withContext(Dispatchers.IO) { client.updateTag(tag.id, newName) }
                        load()
                        renaming = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ApiClient.SignedOut) {
                        session.signedOutByServer(e.message ?: "That session has ended.")
                        onSignedOut()
                    } catch (e: Exception) {
                        syncManager?.queue("Tag", "update", buildJsonObject {
                            put("id", JsonPrimitive(tag.id))
                            put("name", JsonPrimitive(newName))
                        }.toString())
                        problem = e.message ?: "That did not work."
                    }
                }
            },
        )
    }

    confirmingDelete?.let { tag ->
        AlertDialog(
            onDismissRequest = { confirmingDelete = null },
            title = { Text("Remove \"$tag.name\"?") },
            text = { Text("Refused while a catalogue entry still carries it.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val client = session.client() ?: return@launch
                        try {
                            withContext(Dispatchers.IO) { client.deleteTag(tag.id) }
                            load()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: ApiClient.SignedOut) {
                            session.signedOutByServer(e.message ?: "That session has ended.")
                            onSignedOut()
                        } catch (e: Exception) {
                            syncManager?.queue("Tag", "delete", buildJsonObject { put("id", JsonPrimitive(tag.id)) }.toString())
                            problem = e.message ?: "That did not work."
                        }
                    }
                    confirmingDelete = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun TagRow(
    tag: Tag,
    onRename: (String) -> Unit,
    onConfirmDelete: () -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(tag.name) }
    val focusRequester = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }

    LaunchedEffect(editing) {
        if (editing) focusRequester.requestFocus()
    }

    LaunchedEffect(isFocused) {
        if (!isFocused && editing) {
            if (newName.trim().isNotBlank() && newName.trim() != tag.name) {
                onRename(newName.trim())
            }
            editing = false
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (editing) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { isFocused = it.isFocused || it.hasFocus },
            )
            TextButton(onClick = { editing = false }) { Text("Cancel") }
        } else {
            Text(tag.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Row {
                IconButton(onClick = { editing = true; newName = tag.name }) {
                    Icon(Icons.Filled.Edit, contentDescription = "Rename", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onConfirmDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * Creating a tag, from the screen that owns the list.
 *
 * The save runs in the caller's scope rather than this dialog's, because the
 * caller is what has to still be alive to receive the result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewTagDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!creating) onDismiss() },
        title = { Text("New tag") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !creating,
                onClick = {
                    creating = true
                    onCreate(name.trim())
                },
            ) { Text("Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !creating) { Text("Cancel") }
        },
    )
}

/**
 * Renaming a tag, from the screen that owns the list.
 *
 * The save runs in the caller's scope rather than this dialog's.
 */
@Composable
private fun RenameTagDialog(
    tag: Tag,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf(tag.name) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Rename tag") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !saving,
                onClick = {
                    saving = true
                    onSave(name.trim())
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        },
    )
}
