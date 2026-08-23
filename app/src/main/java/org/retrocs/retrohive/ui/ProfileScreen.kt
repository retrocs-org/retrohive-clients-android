package org.retrocs.retrohive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.Profile
import org.retrocs.retrohive.data.Session

/**
 * Who is signed in, and where.
 *
 * Read-only. Everything on it is editable on the web client, and a phone that
 * offers to change an email address needs the confirmation flow behind it -
 * which is a screen of its own rather than a field on this one.
 *
 * What it is for is answering "which account is this, on which instance" - a
 * real question for somebody with a personal shelf and a club's, and one the
 * menu could only answer with a username.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    session: Session,
    onDone: () -> Unit,
) {
    var profile by remember { mutableStateOf<Profile?>(null) }
    var editingName by remember { mutableStateOf(false) }
    var editingEmail by remember { mutableStateOf(false) }
    var changingPassword by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    /** Bumped after a save, so the screen shows what the server now holds. */
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reload) {
        val client = session.client() ?: return@LaunchedEffect
        profile = runCatching {
            withContext(Dispatchers.IO) { client.profile() }
        }.getOrNull()
    }

    /**
     * One place that saves, because all three dialogs do the same thing with
     * different fields - and re-reads afterwards rather than assuming what the
     * server made of it. An email change in particular is not simply accepted:
     * the engine holds the new address pending confirmation.
     */
    fun save(displayName: String? = null, email: String? = null,
             password: String? = null, current: String? = null) {
        val client = session.client() ?: return
        scope.launch {
            problem = null
            runCatching {
                withContext(Dispatchers.IO) {
                    client.updateProfile(displayName, email, password, current)
                }
            }.onSuccess {
                reload++
            }.onFailure { e ->
                // The engine's own words: it knows the address is malformed, or
                // that the current password was wrong.
                problem = e.message ?: "That did not work."
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Profile") },
                navigationIcon = { TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(profile?.avatar, profile?.initials ?: "?", 56.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        profile?.name ?: session.accountName ?: "—",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    profile?.username?.takeIf { it != profile?.name }?.let {
                        Text("@$it", style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    profile?.role?.takeIf { it.isNotBlank() }?.let {
                        Text(it.replaceFirstChar { c -> c.uppercase() },
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            Heading("Account")
            profile?.email?.takeIf { it.isNotBlank() }?.let {
                Row2("Email", it)
                // Worth saying, because an unverified address is why a
                // notification never arrived - and the fix is on the web.
                if (profile?.emailVerified == false) {
                    Text("Not confirmed yet.",
                         style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.tertiary)
                }
            }
            profile?.createdAt?.let { Row2("Joined", it.take(10)) }
            profile?.lastLoginAt?.let { Row2("Last signed in", it.take(10)) }

            Spacer(Modifier.height(24.dp))
            Heading("This instance")
            // The address somebody typed, not `root` - that is the API path
            // underneath it, which is a detail of how this talks to the server
            // rather than a thing anybody recognises their instance by.
            session.address?.let { Row2("Address", it) }

            // Editing, rather than a note saying where to go and do it.
            //
            // This said name, photograph and email "are changed on the web
            // client". True of this screen, which only read them - and the iOS
            // app has changed all of them for months, so the difference was the
            // app rather than the API. `PATCH /profile` has always taken them.
            //
            // The photograph is still not here: it needs a camera and gallery
            // picker, which is its own piece of work rather than a dialog.
            Spacer(Modifier.height(16.dp))
            Row {
                TextButton(onClick = { editingName = true }) { Text("Change name") }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = { editingEmail = true }) { Text("Change email") }
            }
            TextButton(onClick = { changingPassword = true }) { Text("Change password") }

            problem?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.error)
            }

            Spacer(Modifier.height(8.dp))
            Text(
                "Your photograph is changed on the web client.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Notifications and signing out are in the account menu, which is
            // where every one of these belongs - a profile page shows who you
            // are rather than repeating the menu that opened it.
            Spacer(Modifier.height(24.dp))
        }
    }

    if (editingName) {
        FieldDialog(
            title = "Your name",
            note = "What other people see. Your username does not change.",
            label = "Name",
            // `displayName`, not `name`: `name` falls back to the username when
            // no display name is set, so prefilling with it would offer somebody
            // their login as their name and quietly save it as one the first
            // time they pressed Save without editing.
            initial = profile?.displayName.orEmpty(),
            onDismiss = { editingName = false },
            onSave = { editingName = false; save(displayName = it) },
        )
    }

    if (editingEmail) {
        FieldDialog(
            title = "Your email",
            note = "Changing it means confirming the new address before mail is sent there.",
            label = "Email",
            initial = profile?.email.orEmpty(),
            onDismiss = { editingEmail = false },
            onSave = { editingEmail = false; save(email = it) },
        )
    }

    if (changingPassword) {
        PasswordDialog(
            onDismiss = { changingPassword = false },
            onSave = { current, next ->
                changingPassword = false
                save(password = next, current = current)
            },
        )
    }
}

/** One field, a note about what changing it means, and a save. */
@Composable
private fun FieldDialog(
    title: String,
    note: String,
    label: String,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(note, style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = value.isNotBlank(), onClick = { onSave(value.trim()) }) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The current password as well as the new one, because the engine asks for it -
 * and saying so up front beats a refusal afterwards.
 */
@Composable
private fun PasswordDialog(onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New password") },
        text = {
            Column {
                OutlinedTextField(
                    value = current,
                    onValueChange = { current = it },
                    label = { Text("Current password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = next,
                    onValueChange = { next = it },
                    label = { Text("New password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = current.isNotBlank() && next.isNotBlank(),
                onClick = { onSave(current, next) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Heading(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall,
         color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Row2(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant,
             style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium,
             textAlign = TextAlign.End)
    }
}

/**
 * Somebody's photograph, or their initials.
 *
 * Initials rather than a silhouette: a shared shelf has several people on it,
 * and two grey outlines look like the same person.
 */
@Composable
fun Avatar(url: String?, initials: String, size: Dp = 30.dp) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            Text(initials, fontSize = (size.value * 0.4f).sp,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size),
            )
        }
    }
}
