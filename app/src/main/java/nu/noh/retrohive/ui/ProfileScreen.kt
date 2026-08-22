package nu.noh.retrohive.ui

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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nu.noh.retrohive.data.Profile
import nu.noh.retrohive.data.Session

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

    LaunchedEffect(Unit) {
        val client = session.client() ?: return@LaunchedEffect
        profile = runCatching {
            withContext(Dispatchers.IO) { client.profile() }
        }.getOrNull()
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

            Spacer(Modifier.height(8.dp))
            Text(
                "Your name, photograph and email are changed on the web client.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Notifications and signing out are in the account menu, which is
            // where every one of these belongs - a profile page shows who you
            // are rather than repeating the menu that opened it.
            Spacer(Modifier.height(24.dp))
        }
    }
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
