package org.retrocs.retrohive.ui

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.net.ApiClient

/**
 * The first screen: the mark, an address, a username and a password.
 *
 * Kept from the version before this, because it was the one screen that was
 * right. What changed is behind it - the sign-in now asks the current API for a
 * read-only token and stores one session rather than a list of them.
 */
@Composable
fun SignInScreen(session: Session, onSignedIn: () -> Unit) {
    var address by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val canSubmit = !busy && address.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    fun submit() {
        if (!canSubmit) return
        val root = ApiClient.apiRoot(address)
        if (root == null) {
            // Two refusals, two answers. "That does not look like a web address"
            // is wrong for `http://retrohive.example`: the address is fine and
            // the scheme is the problem, and Android will not make the request
            // at all - so this is the only chance to say why.
            problem = if (address.trim().startsWith("http://", true)) {
                "Use an HTTPS address for this instance. " +
                    "Ask whoever runs it for the HTTPS address."
            } else {
                "That does not look like a web address."
            }
            return
        }
        busy = true
        problem = null
        scope.launch {
            try {
                val device = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                val answer = withContext(Dispatchers.IO) {
                    ApiClient.signIn(root, username.trim(), password, device)
                }
                session.signIn(address, answer.token, answer.user.name, answer.user.id)
                // Only after it is stored. Clearing the field first and then
                // failing to store leaves somebody at an empty form with no idea
                // whether it worked.
                password = ""
                onSignedIn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "That did not work."
            }
            busy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(56.dp))
        Wordmark(size = 44.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Sign in to your instance",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Why the last session ended, when it ended by itself.
        //
        // Without this, a revoked token drops somebody back here with no
        // explanation - which reads as the app having forgotten them rather than
        // as a decision somebody made on the web.
        session.endedReason?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(24.dp))

        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            label = { Text("Address") },
            placeholder = { Text("retrohive.example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )

        problem?.let {
            Spacer(Modifier.height(12.dp))
            // The server's own words, not a translation of them. It knows
            // whether the password was wrong, the address unreachable or the
            // address unconfirmed, and each has a different fix.
            Text(it, color = MaterialTheme.colorScheme.error,
                 style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(20.dp))
        Button(onClick = { submit() }, enabled = canSubmit, modifier = Modifier.fillMaxWidth()) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (busy) "Signing in…" else "Sign in")
        }

        Spacer(Modifier.height(16.dp))
        Text(
            // What this device will be able to do. Not "it cannot change
            // anything" - true while this was a browser, false since editing
            // arrived, and a promise the app no longer keeps.
            "Browse your catalogue, and edit what your account may.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(40.dp))
    }
}
