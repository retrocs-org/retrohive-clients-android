package org.retrocs.retrohive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.retrocs.retrohive.data.AdminUser
import org.retrocs.retrohive.data.InstanceStatus
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * Every account on the instance, for an administrator.
 *
 * **Read-only, deliberately.** Making an account, changing a role and setting
 * per-library access each want a form and carry consequences somebody should be
 * sitting down for. A phone is a good place to find out *who has an account and
 * whether it is switched on* - the question you have when somebody says they
 * cannot get in - and a poor place to decide who may do what.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstanceUsersScreen(session: Session, onDone: () -> Unit, onSignedOut: () -> Unit = {}) {
    var users by remember { mutableStateOf<List<AdminUser>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    /** The account being changed, if one is - carried, so the sheet is built for
     *  the account it was opened for rather than for whichever row was last
     *  touched. */
    var editing by remember { mutableStateOf<AdminUser?>(null) }
    var adding by remember { mutableStateOf(false) }
    /** Who this is, so the two things the engine refuses - changing your own
     *  role, closing your own account - are not offered here either. */
    var me by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            users = withContext(Dispatchers.IO) { client.adminUsers() }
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

    LaunchedEffect(Unit) {
        load()
        me = runCatching {
            withContext(Dispatchers.IO) { session.client()?.profile()?.id }
        }.getOrNull()
    }

    // Filtered here rather than by the engine: the list is short, and a round
    // trip per keystroke would be slower than the answer.
    val shown = remember(users, search) {
        val needle = search.trim().lowercase()
        if (needle.isEmpty()) users
        else users.filter {
            it.username.lowercase().contains(needle) ||
                it.displayName.orEmpty().lowercase().contains(needle) ||
                it.email.orEmpty().lowercase().contains(needle)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Instance users") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
                actions = {
                    TextButton(onClick = { adding = true }) { Text("New") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Find an account") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            )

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

                if (loading) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (shown.isEmpty() && problem == null) {
                    item {
                        Text(
                            if (search.isEmpty()) "No accounts on this instance."
                            else "No account matches “$search”.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }

                items(shown, key = { it.id }) { user ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable { editing = user }
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(user.shownName, style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.weight(1f))
                            when {
                                user.isActive == false -> Text(
                                    "Off",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                user.role == "admin" -> Text(
                                    "Administrator",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        // The account name, when it is not already the heading -
                        // repeating it under itself says nothing.
                        if (user.shownName != user.username) {
                            Text(
                                user.username,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        user.email?.takeIf { it.isNotEmpty() }?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // Never signed in is the useful fact about an account
                        // somebody set up and nobody used.
                        val via = user.signsInVia?.let { " · $it" }.orEmpty()
                        val seen = user.lastLoginAt?.takeIf { it.isNotEmpty() }
                            ?.let { "Last signed in " + it.take(10) } ?: "Never signed in"
                        Text(
                            seen + via,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (editing != null || adding) {
        val target = editing
        AccountSheet(
            account = target,
            isSelf = target != null && target.id == me,
            onDismiss = { editing = null; adding = false },
            onSave = { fields ->
                scope.launch {
                    val client = session.client() ?: return@launch
                    try {
                        withContext(Dispatchers.IO) {
                            if (target == null) client.createUser(fields)
                            else client.updateUser(target.id, fields)
                        }
                        editing = null
                        adding = false
                        load()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        problem = e.message ?: "That did not save."
                    }
                }
            },
        )
    }
}

/**
 * One account, to make or to change.
 *
 * The same fields either way, because they are the same account - a form that
 * asked differently on the way in and on the way back would be two screens
 * holding one idea. What differs is the username, which cannot be changed after
 * it exists, and the password, which is required when there is nobody to set one.
 *
 * **The two things the engine refuses are not offered.** Somebody cannot change
 * their own role or close their own account: those are the mistakes an
 * administrator makes at two in the morning, and the engine says no. Showing the
 * controls anyway and relaying the refusal would be a worse way to say it.
 */
@Composable
private fun AccountSheet(
    account: AdminUser?,
    isSelf: Boolean,
    onDismiss: () -> Unit,
    onSave: (JsonObject) -> Unit,
) {
    val isNew = account == null
    var username by remember(account?.id) { mutableStateOf("") }
    var displayName by remember(account?.id) { mutableStateOf(account?.displayName.orEmpty()) }
    var email by remember(account?.id) { mutableStateOf(account?.email.orEmpty()) }
    var isAdmin by remember(account?.id) { mutableStateOf(account?.role == "admin") }
    var isActive by remember(account?.id) { mutableStateOf(account?.isActive != false) }
    var password by remember(account?.id) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New account" else (account?.shownName ?: "Account")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (isNew) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    // Shown, not editable: the engine does not take a new one,
                    // and a field that ignores what is typed into it is worse
                    // than a line of text.
                    Text(
                        account?.username.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Administrator", Modifier.weight(1f))
                    Switch(checked = isAdmin, onCheckedChange = { isAdmin = it }, enabled = !isSelf)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Active", Modifier.weight(1f))
                    Switch(checked = isActive, onCheckedChange = { isActive = it }, enabled = !isSelf)
                }
                Text(
                    if (isSelf) "You cannot change your own role or close your own account."
                    else "An account that is not active cannot sign in, and keeps everything it has.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(if (isNew) "Password" else "New password, to change it") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (isNew) "At least ten characters. An account made here has nobody to set one."
                    else "Left blank, the current one stands.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isNew || (username.isNotBlank() && password.isNotBlank()),
                onClick = {
                    if (isNew) {
                        onSave(buildJsonObject {
                            put("username", JsonPrimitive(username.trim()))
                            put("display_name", JsonPrimitive(displayName))
                            put("email", JsonPrimitive(email))
                            put("password", JsonPrimitive(password))
                            put("role", JsonPrimitive(if (isAdmin) "admin" else "user"))
                        })
                        return@TextButton
                    }
                    // Only what changed, and never a blank password: the engine
                    // leaves a field it was not sent alone, which is what stops
                    // "save the email" from also rewriting a role.
                    val fields = buildJsonObject {
                        if (displayName != account?.displayName.orEmpty()) {
                            put("display_name", JsonPrimitive(displayName))
                        }
                        if (email != account?.email.orEmpty()) put("email", JsonPrimitive(email))
                        if (!isSelf) {
                            if (isAdmin != (account?.role == "admin")) {
                                put("role", JsonPrimitive(if (isAdmin) "admin" else "user"))
                            }
                            if (isActive != (account?.isActive != false)) {
                                put("is_active", JsonPrimitive(isActive))
                            }
                        }
                        if (password.isNotEmpty()) put("password", JsonPrimitive(password))
                    }
                    // Nothing to say is not an error, and the engine answers 422
                    // to an empty PATCH - so this closes rather than reporting one.
                    if (fields.isEmpty()) onDismiss() else onSave(fields)
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * What the instance is doing: memory, disk, database, requests.
 *
 * A subset of the web page, which also draws a request timeline, the slowest
 * routes and a breakdown by client. Those are tables to read across, and a phone
 * is the wrong shape for them - what carries is the handful of numbers somebody
 * checks when an instance feels slow or a disk is filling.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstanceStatisticsScreen(session: Session, onDone: () -> Unit, onSignedOut: () -> Unit = {}) {
    var status by remember { mutableStateOf<InstanceStatus?>(null) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val client = session.client() ?: return
        loading = true
        try {
            status = withContext(Dispatchers.IO) { client.instanceStatus() }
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
                title = { Text("Instance statistics") },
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
            }

            status?.let { s ->
                item {
                    StatGroup("This instance") {
                        StatLine("Version", s.appVersion ?: "—")
                        s.serverTime?.let {
                            StatLine("Server time", it.take(19).replace('T', ' '))
                        }
                    }
                }

                s.database?.let { db ->
                    item {
                        StatGroup("Database") {
                            StatLine("Entries", db.itemCount?.toString() ?: "—")
                            StatLine("Size", db.sizeMb?.let { "%.1f MB".format(it) } ?: "—")
                            StatLine("Tables", db.tables?.toString() ?: "—")
                        }
                    }
                }

                s.system?.let { sys ->
                    item {
                        StatGroup("Disk") {
                            StatLine("Free", sys.diskFreeGb?.let { "%.1f GB".format(it) } ?: "—")
                            StatLine("Of", sys.diskTotalGb?.let { "%.1f GB".format(it) } ?: "—")
                            sys.diskUsedPct?.let { pct ->
                                // Red past ninety: a disk nearly full is the one
                                // number here worth interrupting somebody for.
                                StatLine(
                                    "Used", "%.0f%%".format(pct),
                                    alarming = pct >= 90,
                                )
                            }
                            sys.loadAverage?.takeIf { it.isNotEmpty() }?.let { load ->
                                // In the order they mean something - one minute,
                                // five, fifteen - not whatever order a map hands
                                // back.
                                val ordered = listOf("1min", "5min", "15min").mapNotNull { load[it] }
                                StatLine("Load", ordered.joinToString(" ") { "%.2f".format(it) })
                            }
                        }
                    }
                }

                s.php?.let { php ->
                    item {
                        StatGroup("PHP") {
                            StatLine("Version", php.version ?: "—")
                            StatLine("Memory limit", php.memoryLimit ?: "—")
                            StatLine("In use", php.memoryUsedMb?.let { "%.1f MB".format(it) } ?: "—")
                            StatLine("Peak", php.memoryPeakMb?.let { "%.1f MB".format(it) } ?: "—")
                            StatLine("OPcache", if (php.opcacheEnabled == true) "On" else "Off")
                        }
                    }
                }

                s.requests?.let { req ->
                    item {
                        StatGroup(req.windowHours?.let { "Requests, last ${it}h" } ?: "Requests") {
                            StatLine("Total", req.total?.toString() ?: "—")
                            StatLine("Average", req.avgMs?.let { "%.0f ms".format(it) } ?: "—")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        content()
    }
    HorizontalDivider()
}

@Composable
private fun StatLine(label: String, value: String, alarming: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = if (alarming) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun lastSeen(timestamp: String?): String {
    if (timestamp == null || timestamp.isEmpty()) return "Never"
    return try {
        val formatter = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
        val date = formatter.parse(timestamp) ?: return timestamp
        val relative = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US)
        relative.format(date)
    } catch (_: Exception) {
        timestamp
    }
}

/**
 * Push notification dashboard for administrators.
 *
 * Shows device token counts by platform and role, and a list of active push tokens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PushDashboardScreen(session: Session, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<ApiClient.PushDashboardData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var revokingId by remember { mutableStateOf<Int?>(null) }
    var revocationError by remember { mutableStateOf<String?>(null) }

    val filteredTokens = remember(data, search) {
        val needle = search.trim().lowercase()
        val tokens = data?.tokens ?: emptyList()
        if (needle.isEmpty()) tokens else tokens.filter {
            it.username.lowercase().contains(needle)
                || (it.displayName?.lowercase() ?: "").contains(needle)
                || it.platform.lowercase().contains(needle)
        }
    }

    LaunchedEffect(Unit) {
        scope.launch {
            val client = session.client() ?: return@launch
            loading = true
            try {
                data = withContext(Dispatchers.IO) { client.getPushDashboard() }
                problem = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "Failed to load push dashboard"
            } finally {
                loading = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Push dashboard") },
                navigationIcon = { Button(onClick = onDone) { Text("Done") } },
                actions = {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search") },
                        modifier = Modifier.width(200.dp),
                        singleLine = true,
                    )
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                problem != null -> {
                    Text(
                        problem ?: "Unknown error",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                loading && (data?.tokens.isNullOrEmpty()) -> {
                    Text(
                        "Loading…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // Counts summary
                        item {
                            Column {
                                Text("Active devices", style = MaterialTheme.typography.titleSmall)
                                Text("Total: ${data?.counts?.totalTokens ?: 0}")
                                val cp = data?.counts?.byPlatform
                                Text("FCM (Android): ${cp?.fcm ?: 0}")
                                Text("APNs (iOS): ${cp?.apns ?: 0}")
                                Text("Web Push: ${cp?.web ?: 0}")
                            }
                            Divider()
                        }

                        // By role
                        item {
                            Column {
                                Text("By role", style = MaterialTheme.typography.titleSmall)
                                data?.counts?.byRole?.toSortedMap()?.forEach { (role, count) ->
                                    Text("$role: $count")
                                }
                            }
                            Divider()
                        }

                        // Token list
                        item {
                            Text("Push tokens", style = MaterialTheme.typography.titleSmall)
                        }

                        items(filteredTokens, key = { it.id }) { token ->
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            token.platform.uppercase(),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            token.username,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            token.role,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            lastSeen(token.lastUsedAt),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Spacer(Modifier.weight(1f))
                                        Button(
                                            onClick = { revokingId = token.id },
                                            enabled = revokingId != token.id,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.error,
                                            ),
                                        ) {
                                            Text(if (revokingId == token.id) "Revoking…" else "Revoke")
                                        }
                                    }
                                }
                            }
                        }

                        if (!loading && (data?.tokens.isNullOrEmpty() || filteredTokens.isEmpty())) {
                            item {
                                Text(
                                    if (search.isEmpty()) "No active push tokens."
                                    else "No tokens match \"$search\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            revocationError?.let { error ->
                AlertDialog(
                    onDismissRequest = { revocationError = null },
                    title = { Text("Error") },
                    text = { Text(error) },
                    confirmButton = {
                        Button(onClick = { revocationError = null }) { Text("OK") }
                    },
                )
            }
        }
    }

    LaunchedEffect(revocationError) {
        revocationError?.let { error ->
            scope.launch {
                try {
                    val client = session.client() ?: return@launch
                    revokingId?.let { id ->
                        withContext(Dispatchers.IO) { client.revokePushToken(id) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    revocationError = e.message ?: "Failed to revoke token"
                } finally {
                    revokingId = null
                }
            }
        }
    }
}

