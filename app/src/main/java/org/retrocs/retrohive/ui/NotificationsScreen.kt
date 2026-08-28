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
import org.retrocs.retrohive.data.NotificationPref
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient
import org.retrocs.retrohive.sync.SyncManager

/**
 * How somebody wants to be told things.
 *
 * Two switches per kind, because in-app and by mail are separate channels -
 * wanting a badge without an email is the ordinary case, and one setting for
 * both would force a choice nobody meant to make.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    session: Session,
    onDone: () -> Unit,
    onSignedOut: () -> Unit = {},
    syncManager: SyncManager? = null,
) {
    var prefs by remember { mutableStateOf<List<NotificationPref>>(emptyList()) }
    /** What was there when the page loaded, so only real changes are sent. */
    var original by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    /**
     * Mail that is not configured cannot be sent. Reported by the engine rather
     * than guessed at, and the switch is disabled rather than hidden - hiding it
     * would leave somebody wondering where their email setting went.
     */
    var mailEnabled by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    /** A pair of switches, in the one shape a comparison can use. */
    fun snapshot(p: NotificationPref) = "${if (p.inApp) 1 else 0}${if (p.byMail) 1 else 0}"

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            val (rows, mail) = withContext(Dispatchers.IO) { client.notificationPrefs() }
            prefs = rows
            mailEnabled = mail
            original = rows.associate { it.kind to snapshot(it) }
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
     * Only the kinds somebody touched.
     *
     * The engine lays what arrives over the current set, so sending one kind
     * changes that kind - unlike the web form, which posts checkboxes and means
     * "everything not here is off".
     */
    fun changed(): List<NotificationPref> =
        prefs.filter { snapshot(it) != original[it.kind] }

    fun save() {
        val touched = changed()
        if (touched.isEmpty()) return
        val client = session.client() ?: return
        saving = true
        problem = null
        scope.launch {
            val payload = buildJsonObject {
                touched.forEach { p ->
                    put(p.kind, buildJsonObject {
                        put("in_app", JsonPrimitive(p.inApp))
                        put("by_mail", JsonPrimitive(p.byMail))
                    })
                }
            }
            try {
                withContext(Dispatchers.IO) { client.updateNotificationPrefs(payload) }
                // Re-read, so the page agrees with what was stored. A kind that
                // was inheriting a default is explicit afterwards, which is a
                // real change the answer carries and this would otherwise miss.
                load()
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.SignedOut) {
                session.signedOutByServer(e.message ?: "That session has ended.")
                onSignedOut()
            } catch (e: Exception) {
                syncManager?.queue("Notification", "update", payload.toString())
                problem = e.message ?: "That did not work."
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notifications") },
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

        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            if (prefs.isEmpty()) {
                Text("There is nothing to be notified about yet.",
                     style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant,
                     modifier = Modifier.padding(vertical = 20.dp))
            }

            prefs.forEachIndexed { i, pref ->
                Spacer(Modifier.height(20.dp))
                Text(pref.label, style = MaterialTheme.typography.titleSmall)
                pref.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                SwitchRow("In the app", pref.inApp, true) { on ->
                    prefs = prefs.toMutableList().also { it[i] = pref.copy(inApp = on) }
                }
                SwitchRow("By email", pref.byMail, mailEnabled) { on ->
                    prefs = prefs.toMutableList().also { it[i] = pref.copy(byMail = on) }
                }
                if (!mailEnabled) {
                    Text("This instance does not send mail.",
                         style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(Modifier.padding(top = 10.dp))
            }

            problem?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, color = MaterialTheme.colorScheme.error,
                     style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
