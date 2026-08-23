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
import org.retrocs.retrohive.data.Library
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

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
) {
    var name by remember(library.id) { mutableStateOf(library.name) }
    var description by remember(library.id) { mutableStateOf(library.description.orEmpty()) }
    var shared by remember(library.id) { mutableStateOf(library.kind == "public") }
    var photoApproval by remember(library.id) { mutableStateOf(library.photoApproval == true) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun save() {
        scope.launch {
            val client = session.client() ?: return@launch
            saving = true
            try {
                // Only what changed. The engine leaves a field it was not sent
                // alone, which is what stops a rename from switching approval
                // off on a shelf that had asked for it.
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

            problem?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error,
                     style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
