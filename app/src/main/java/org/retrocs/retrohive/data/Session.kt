package org.retrocs.retrohive.data

import android.content.Context
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.retrocs.retrohive.net.ApiClient

/**
 * The instance this device is signed in to, and the token for it.
 *
 * One at a time. The version before this kept a list and a switcher, which made
 * sense for an app that held a local copy of each - this one holds nothing and
 * reads everything live, so a second instance is a sign-out and a sign-in, and a
 * list of them is a screen nobody needs.
 *
 * The address goes in ordinary preferences, which is the right weight for it.
 * The token goes in the encrypted store, which is the only right place for it.
 */
class Session(context: Context) {
    private val prefs = context.getSharedPreferences("retrohive", Context.MODE_PRIVATE)
    private val tokens = TokenStore(context)

    var address: String? = prefs.getString(KEY_ADDRESS, null)
        private set
    var accountName: String? = prefs.getString(KEY_ACCOUNT, null)
        private set
    var token: String? = tokens.token(TOKEN_ID)
        private set

    /**
     * Every instance this app has a token for.
     *
     * More than one because a person can have a shelf at home and a club's
     * elsewhere, and signing out of one to look at the other loses both tokens -
     * which means typing a password to answer "what did I catalogue last week".
     */
    var servers: List<Server> = readServers()
        private set

    /** Which of them is in front. */
    var currentServerId: String? = servers.firstOrNull { it.isCurrent }?.id
        ?: servers.firstOrNull()?.id
        private set

    init {
        val current = servers.firstOrNull { it.id == currentServerId }
        if (current != null) {
            address = current.address
            accountName = current.accountName
            token = tokens.token(current.id)
        } else if (address != null && token != null) {
            // Nothing in the list but a session in the old single-instance
            // shape. Adopted as the first server, keeping the token id it
            // already has - moving a stored token to a new key is a way to lose
            // it for no gain.
            val adopted = Server(TOKEN_ID, address!!, accountName, true)
            servers = listOf(adopted)
            currentServerId = adopted.id
            writeServers(servers)
        }

        // An address with no token is a half-signed-out state nothing can act
        // on - a failed read, or a restore onto a new device. Cleared rather
        // than shown as signed in and failing on the first request.
        if (token == null) {
            address = null
            accountName = null
        }
    }

    /**
     * One instance this app can sign in to.
     *
     * The token is not here - it is in the encrypted store under `id`, which is
     * what ordinary preferences must never hold. This is the part that is safe to
     * write to a plain file: where it is, and whose account.
     */
    @Serializable
    data class Server(
        val id: String,
        val address: String,
        val accountName: String? = null,
        val isCurrent: Boolean = false,
    ) {
        /** What to show in a menu: the host, without the scheme somebody typed. */
        val label: String
            get() = address.removePrefix("https://").removePrefix("http://").trimEnd('/')
    }

    private fun readServers(): List<Server> =
        prefs.getString(KEY_SERVERS, null)?.let {
            runCatching { Json.decodeFromString(ListSerializer(Server.serializer()), it) }
                .getOrNull()
        } ?: emptyList()

    private fun writeServers(rows: List<Server>) {
        prefs.edit()
            .putString(KEY_SERVERS, Json.encodeToString(ListSerializer(Server.serializer()), rows))
            .apply()
    }

    /**
     * Which Catppuccin flavour this device wears.
     *
     * Kept across launches. Synced to the server so every device shows the
     * same thing - a phone at night and a tablet at the kitchen table both
     * wearing the flavour this person chose once, not two guesses.
     */
    var flavourSlug: String = prefs.getString(KEY_FLAVOUR, null) ?: "mocha"
        private set

    fun chooseFlavour(slug: String) {
        flavourSlug = slug
        prefs.edit().putString(KEY_FLAVOUR, slug).apply()
        if (isSignedIn) {
            val client = client()
            if (client != null) {
                kotlinx.coroutines.GlobalScope.launch {
                    try {
                        client.updatePrefs(mapOf("theme.flavour" to slug))
                    } catch (_: Throwable) {
                        // Silent - the next sync will catch up.
                    }
                }
            }
        }
    }

    /**
     * Fetch the saved theme from the server and apply it.
     *
     * Called on launch when signed in. If the server has a preference, it
     * overrides the local one; otherwise the local choice stands.
     */
    suspend fun syncTheme() {
        val client = client() ?: return
        try {
            val prefs = client.prefs()
            val serverFlavour = prefs["theme.flavour"]
            if (serverFlavour != null && serverFlavour.isNotBlank()) {
                flavourSlug = serverFlavour
                this.prefs.edit().putString(KEY_FLAVOUR, serverFlavour).apply()
            }
        } catch (_: Throwable) {
            // The user already has a locally saved theme - no need to disturb
            // them with an error if the server is unreachable.
        }
    }

    val isSignedIn: Boolean get() = token != null && root != null

    val root: String? get() = address?.let { ApiClient.apiRoot(it) }

    fun client(): ApiClient? = root?.let { ApiClient(it, token) }

    /**
     * Sign in, adding this instance to the list or replacing its entry.
     *
     * Matched on address rather than added blindly: signing in again to a shelf
     * already listed is somebody fixing an expired token, and a second row for
     * the same server would be two entries that look identical and behave
     * differently.
     */
    fun signIn(address: String, token: String, accountName: String) {
        val existing = servers.firstOrNull { it.address == address }
        val id = existing?.id ?: java.util.UUID.randomUUID().toString()
        tokens.store(id, token)

        val entry = Server(id, address, accountName, true)
        servers = servers.map { it.copy(isCurrent = false) }
            .filterNot { it.id == id } + entry
        currentServerId = id
        writeServers(servers)

        prefs.edit()
            .putString(KEY_ADDRESS, address)
            .putString(KEY_ACCOUNT, accountName)
            .apply()
        this.address = address
        this.accountName = accountName
        this.token = token
        endedReason = null
    }

    /**
     * Switch to another instance already signed in to.
     *
     * The library goes with it: a library id belongs to one instance, and
     * carrying it across would ask a different server about a shelf it has never
     * heard of.
     */
    fun use(server: Server) {
        val stored = tokens.token(server.id)
        if (stored == null) {
            // A row whose token has gone is worse than no row: it looks signed in
            // and fails on the first request.
            forget(server)
            return
        }
        servers = servers.map { it.copy(isCurrent = it.id == server.id) }
        currentServerId = server.id
        writeServers(servers)

        prefs.edit()
            .putString(KEY_ADDRESS, server.address)
            .putString(KEY_ACCOUNT, server.accountName)
            .apply()
        address = server.address
        accountName = server.accountName
        token = stored
        endedReason = null
    }

    /** Remove an instance, and its token with it. */
    fun forget(server: Server) {
        tokens.forget(server.id)
        val rest = servers.filterNot { it.id == server.id }

        if (currentServerId == server.id) {
            // Onto whatever is left, or nowhere - which is the sign-in screen,
            // and the right place to be with no instance in front.
            servers = rest
            writeServers(rest)
            val next = rest.firstOrNull()
            if (next != null) {
                use(next)
                return
            }
            currentServerId = null
            prefs.edit().remove(KEY_ADDRESS).remove(KEY_ACCOUNT).apply()
            address = null
            accountName = null
            token = null
            return
        }
        servers = rest
        writeServers(rest)
    }

    /** Why the last session ended, shown once on the sign-in screen. */
    var endedReason: String? = null
        private set

    /**
     * End the session because the engine rejected the credential.
     *
     * One place, called from wherever a request failed, rather than each screen
     * deciding: a screen that forgets leaves somebody tapping against a token the
     * server will never accept, with an error it cannot act on.
     *
     * The engine's own sentence is kept - "revoked", "expired" and "that account
     * is closed" are three different things to do next, and only the server
     * knows which happened.
     */
    fun signedOutByServer(reason: String) {
        if (token == null) return          // already out; nothing to say twice
        signOut()
        endedReason = reason
    }

    /**
     * Sign out of the instance in front.
     *
     * Which is the same thing as forgetting it: a server in the list with no
     * token is a row that looks signed in and fails on the first request. Signing
     * out of one of three leaves the other two, and lands on whichever is left.
     */
    fun signOut() {
        val current = servers.firstOrNull { it.id == currentServerId }
        if (current != null) {
            forget(current)
            return
        }
        tokens.forget(TOKEN_ID)
        prefs.edit().remove(KEY_ADDRESS).remove(KEY_ACCOUNT).apply()
        address = null
        accountName = null
        token = null
    }

    private companion object {
        const val KEY_ADDRESS = "instance.address"
        const val KEY_ACCOUNT = "instance.account"
        const val KEY_FLAVOUR = "appearance.flavour"
        const val KEY_SERVERS = "instance.servers"
        /** The identity the single-instance build used, kept so an upgrade
         *  does not sign anybody out. */
        const val TOKEN_ID = "instance"
    }
}
