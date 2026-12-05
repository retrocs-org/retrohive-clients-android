package org.retrocs.retrohive.data

import android.content.Context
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
class Session(private val context: Context) {
    private val catalogs = mutableMapOf<String, LocalCatalog>()

    internal val localKey: String?
        get() {
            if (!isSignedIn) return null
            val server = servers.firstOrNull { it.id == currentServerId } ?: return null
            val account = server.accountId?.toString() ?: return null
            return java.util.UUID.nameUUIDFromBytes("$root#$account".encodeToByteArray()).toString()
        }

    internal fun catalog(): LocalCatalog? = localKey?.let { key ->
        catalogs.getOrPut(key) { LocalCatalog(java.io.File(context.filesDir, "retrohive-local/$key")) }
    }

    private fun localDirectory() = localKey?.let { java.io.File(context.filesDir, "retrohive-local/$it") }

    internal fun pendingPhoto(itemId: Int): java.io.File? =
        localDirectory()?.let { java.io.File(it, "photo-$itemId") }

    private fun draftPreferences() = localKey?.let { scope ->
        context.getSharedPreferences("retrohive-drafts-$scope", Context.MODE_PRIVATE)
    }

    internal fun draft(key: String) = draftPreferences()?.let { LocalDraft(it, key) }

    internal fun pendingWork(): List<PendingWork> {
        val prefs = draftPreferences() ?: return emptyList()
        val drafts = prefs.all.keys.sorted().mapNotNull { key ->
            val fields = LocalDraft(prefs, key).read()
            if (fields.isEmpty()) return@mapNotNull null
            val parts = key.split(':', limit = 4)
            when (parts.first()) {
                "new" -> {
                    val domain = Domain.entries.firstOrNull { it.slug == parts.getOrNull(1) }
                        ?: return@mapNotNull null
                    PendingWork.NewItem(domain, parts.getOrNull(2)?.toIntOrNull(),
                        parts.getOrNull(3)?.takeIf(String::isNotEmpty), fields["title"])
                }
                "edit" -> parts.getOrNull(1)?.toIntOrNull()?.let { PendingWork.Edit(it, fields["title"]) }
                else -> null
            }
        }
        // The file is the source of truth even if the process stopped as the picker returned.
        val photos = localDirectory()?.listFiles().orEmpty().mapNotNull { file ->
            if (!file.name.startsWith("photo-") || !file.isFile) return@mapNotNull null
            val id = file.name.removePrefix("photo-").toIntOrNull() ?: return@mapNotNull null
            PendingWork.Photo(id, LocalDraft(prefs, "photo:$id").read()["failed"] == "true")
        }.sortedBy { it.itemId }
        return drafts + photos
    }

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
        val accountId: Int? = null,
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
     * Kept across launches, unlike the working library: a library is where
     * somebody is working now, and a theme is what they like. Not on the server,
     * because it belongs to the device rather than the account - the same person
     * may want the darkest flavour on a phone at night and another on a tablet.
     */
    var flavourSlug: String = prefs.getString(KEY_FLAVOUR, null) ?: "mocha"
        private set

    fun chooseFlavour(slug: String) {
        flavourSlug = slug
        prefs.edit().putString(KEY_FLAVOUR, slug).apply()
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
    fun signIn(address: String, token: String, accountName: String, accountId: Int) {
        val existing = servers.firstOrNull { it.address == address }
        val id = existing?.id ?: java.util.UUID.randomUUID().toString()
        tokens.store(id, token)

        val entry = Server(id, address, accountName, true, accountId)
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

    internal fun rememberAccount(serverId: String?, accountId: Int) {
        if (serverId == null || serverId != currentServerId || localKey != null) return
        servers = servers.map { if (it.id == serverId) it.copy(accountId = accountId) else it }
        writeServers(servers)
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
