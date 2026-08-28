package org.retrocs.retrohive.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.data.Setting
import org.retrocs.retrohive.data.SettingsSection
import org.retrocs.retrohive.net.ApiClient
import org.retrocs.retrohive.sync.SyncManager

/**
 * Instance settings, as the engine describes them.
 *
 * Nothing here knows what a setting is. The engine sends every field's kind,
 * label, help and options, and this renders whatever it is told - which is what
 * the web client does, and why a setting added to the schema later appears on a
 * phone without this file changing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    session: Session,
    onDone: () -> Unit,
    onSignedOut: () -> Unit = {},
    syncManager: SyncManager? = null,
) {
    var sections by remember { mutableStateOf<List<SettingsSection>>(emptyList()) }
    /** What is on screen now, by setting name. */
    var edited by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    /** What was there when the page loaded, so only real changes are sent. */
    var original by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    /**
     * Which section is showing.
     *
     * The key rather than an index: sections come from the engine, and a
     * position would move if one were added or reordered - leaving somebody on a
     * different tab than the one they left.
     */
    var showing by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    /** A value in the one shape a comparison can use. */
    fun snapshot(f: Setting): String =
        if (f.kind == "bool") (if (f.boolValue) "1" else "0") else f.textValue

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            val rows = withContext(Dispatchers.IO) { client.settings() }
            sections = rows
            val now = mutableMapOf<String, String>()
            rows.forEach { s -> s.fields.forEach { f ->
                // A secret starts empty: the engine never sends its value, so
                // there is nothing to show and blank must mean "leave it alone".
                now[f.name] = if (f.kind == "secret") "" else snapshot(f)
            } }
            original = now.toMap()
            edited = now.toMap()
            // The first section, unless somebody is already on one - reloading
            // after a save should not move them.
            if (showing == null || rows.none { it.key == showing }) {
                showing = rows.firstOrNull()?.key
            }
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

    /**
     * Only what somebody actually changed.
     *
     * The engine validates every name it is sent and refuses the whole request
     * when one is wrong, so sending the entire schema back would turn a single
     * bad value into nothing saved at all.
     */
    fun changed(): Map<String, Setting> {
        val out = mutableMapOf<String, Setting>()
        sections.forEach { s -> s.fields.forEach { f ->
            val now = edited[f.name] ?: return@forEach
            if (f.kind == "secret") {
                if (now.isNotEmpty()) out[f.name] = f
            } else if (now != original[f.name]) {
                out[f.name] = f
            }
        } }
        return out
    }

    fun save() {
        val fields = changed()
        if (fields.isEmpty()) return
        val client = session.client() ?: return
        saving = true
        problem = null
        scope.launch {
            val payload = buildJsonObject {
                fields.forEach { (name, f) ->
                    val now = edited[name] ?: ""
                    when (f.kind) {
                        "bool" -> put(name, JsonPrimitive(now == "1"))
                        "int" -> put(name, JsonPrimitive(now.toIntOrNull() ?: 0))
                        else -> put(name, JsonPrimitive(now))
                    }
                }
            }
            try {
                withContext(Dispatchers.IO) { client.updateSettings(payload) }
                // Re-read rather than assumed. A setting can be stored
                // differently from how it was sent - trimmed, normalised - and a
                // page still showing what was typed would disagree with the
                // instance it just changed.
                load()
                saved = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                syncManager?.queue("Settings", "update", payload.toString())
                problem = e.message ?: "That did not work."
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Instance settings") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
                actions = {
                    TextButton(onClick = { save() }, enabled = !saving && changed().isNotEmpty()) {
                        Text(if (saving) "Saving…" else "Save")
                    }
                },
            )
        },
    ) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        val current = sections.firstOrNull { it.key == showing }

        Column(Modifier.fillMaxSize().padding(padding)) {
            // One section at a time.
            //
            // Five sections and thirty-odd fields is a page somebody scrolls past
            // what they came for. Scrollable rather than fixed: the sections come
            // from the engine, and a sixth added later would squeeze five others
            // into initials.
            if (sections.size > 1) {
                ScrollableTabRow(
                    selectedTabIndex = sections.indexOfFirst { it.key == showing }
                        .coerceAtLeast(0),
                    edgePadding = 12.dp,
                ) {
                    sections.forEach { section ->
                        Tab(
                            selected = section.key == showing,
                            onClick = { showing = section.key },
                            text = {
                                // Bigger than the default, which is a small label
                                // in a lot of empty row. A tab is a target as
                                // much as a label, and one sized for a thumb is
                                // the difference between choosing a section and
                                // aiming at it.
                                Text(
                                    section.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(vertical = 6.dp),
                                )
                            },
                        )
                    }
                }
            }

            // Said where it can be seen from any tab.
            //
            // Edits on a section somebody has tabbed away from are still going to
            // be saved, and a Save button lit for reasons off-screen is one nobody
            // trusts.
            val touched = changed()
            if (touched.isNotEmpty()) {
                val where = sections.filter { s -> s.fields.any { it.name in touched } }
                    .map { it.label }
                Text(
                    buildString {
                        append(if (touched.size == 1) "1 change" else "${touched.size} changes")
                        append(" to save")
                        if (where.size > 1) append(", in ${where.joinToString(", ")}")
                        append(".")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }

            LazyColumn(Modifier.weight(1f)) {
                current?.help?.let { help ->
                    item(key = "help-${current.key}") {
                        Text(help, style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant,
                             modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    }
                }
                items(current?.fields ?: emptyList(), key = { it.name }) { field ->
                    SettingRow(
                        field = field,
                        value = edited[field.name] ?: "",
                        onChange = { edited = edited + (field.name to it) },
                    )
                }
            problem?.let {
                item {
                    Text(it, color = MaterialTheme.colorScheme.error,
                         style = MaterialTheme.typography.bodySmall,
                         modifier = Modifier.padding(20.dp))
                }
            }
                item { Spacer(Modifier.height(28.dp)) }
            }
        }
    }

    if (saved) {
        AlertDialog(
            onDismissRequest = { saved = false },
            confirmButton = { TextButton(onClick = { saved = false }) { Text("OK") } },
            title = { Text("Saved") },
            text = { Text("The instance has been updated.") },
        )
    }
}

/** One field, drawn for its kind. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingRow(field: Setting, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        when (field.kind) {
            "bool" -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(field.label, Modifier.weight(1f),
                     style = MaterialTheme.typography.bodyMedium)
                Switch(checked = value == "1", onCheckedChange = { onChange(if (it) "1" else "0") })
            }

            "select" -> ExposedDropdownMenuBox(open, { open = it }) {
                OutlinedTextField(
                    value = field.options.firstOrNull { it.value == value }?.label ?: value,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(field.label) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                )
                ExposedDropdownMenu(open, { open = false }) {
                    field.options.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = { onChange(option.value); open = false },
                        )
                    }
                }
            }

            "secret" -> OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text(field.label) },
                // Never the value - the engine does not send one. What a form
                // needs is whether there is one, which decides between "change
                // it" and "set it".
                placeholder = {
                    Text(if (field.isSet == true) "Set — type to replace" else "Not set")
                },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            else -> OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text(field.label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = when (field.kind) {
                        "int" -> KeyboardType.Number
                        "url" -> KeyboardType.Uri
                        else -> KeyboardType.Text
                    }
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        field.help?.let {
            Text(it, style = MaterialTheme.typography.bodySmall,
                 color = MaterialTheme.colorScheme.onSurfaceVariant,
                 modifier = Modifier.padding(top = 2.dp))
        }
    }
}
