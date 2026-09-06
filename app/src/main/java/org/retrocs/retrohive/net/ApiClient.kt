package org.retrocs.retrohive.net

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.retrocs.retrohive.data.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Talking to a RetroHive instance.
 *
 * Four calls: sign in, list libraries, list entries, read one. Everything the
 * previous version could do - syncing, writing, uploading - went with the
 * screens that used it.
 *
 * OkHttp and kotlinx.serialization, and no more. Retrofit on top of these would
 * be a third layer for four calls.
 */
class ApiClient(
    private val root: String,
    private val token: String?,
    private val http: OkHttpClient = shared,
) {
    companion object {
        private val shared: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        /**
         * Turn what somebody typed into the API root.
         *
         * Accepts "retrohive.example", a scheme, a trailing slash, and the API
         * address itself. Defaults to https: an instance holding a password is
         * not one to reach over http by accident.
         *
         * Null when it cannot be a host at all, which the sign-in screen shows
         * rather than sending a request that will certainly fail.
         */
        fun apiRoot(typed: String): String? {
            var s = typed.trim()
            if (s.isEmpty()) return null
            // `http://` typed on purpose is refused here rather than at connect
            // time. Android blocks cleartext by default just as iOS does, and
            // what somebody saw was a generic failure - the least helpful
            // message available to a self-hoster whose instance is plainly
            // answering. Refused rather than quietly upgraded: an instance that
            // only serves http would then fail at the next step with a
            // certificate error and no better explanation.
            if (s.startsWith("http://", true)) {
                return null
            }
            if (!s.startsWith("https://", true)) {
                s = "https://$s"
            }
            s = s.trimEnd('/')
            if (s.endsWith("/api/v1")) s = s.removeSuffix("/api/v1")
            val url = "$s/api/v1"
            return if (url.toHttpUrlOrNull() != null) url else null
        }

        /** Username and password, in exchange for a token. */
        suspend fun signIn(
            root: String,
            username: String,
            password: String,
            device: String,
        ): LoginResponse {
            val client = ApiClient(root, null)
            val body = json.encodeToString(
                LoginRequest.serializer(),
                // Read-write, named at the call site.
                //
                // It was read-only while this was a browser, and the reasoning
                // still holds - a phone is easier to lose than a laptop - but a
                // token that cannot write is one this app fails against on every
                // save. The server decides what the *account* may change: an
                // editor edits, a viewer does not, and scope only ever narrows
                // that further.
                LoginRequest(username, password, device, scope = "write")
            )
            val text = client.send(
                Request.Builder()
                    .url("$root/auth/login")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .header("Accept", "application/json")
                    .build()
            )
            return json.decodeFromString(
                Envelope.serializer(LoginResponse.serializer()), text
            ).data
        }
    }

    /** The server said no, in its own words where it gave them. */
    open class Failure(message: String, val code: Int = 0) : Exception(message)

    /**
     * The credential this device holds has been rejected: revoked from App
     * access, expired, or belonging to an account since closed.
     *
     * Its own type rather than a 401 the screens each interpret. A 401 also means
     * "not signed in", and a client that cannot tell the two apart either signs
     * somebody out on a network blip or retries a dead token forever against a
     * wall, showing an error it cannot act on.
     */
    class SignedOut(message: String) : Failure(message, 401)

    private fun send(request: Request, client: OkHttpClient = http): String {
        val response = try {
            client.newCall(request).execute()
        } catch (e: CancellationException) {
            // A cancelled call is not an unreachable server. Wrapping it in a
            // Failure would hand the screen above a message to display about a
            // request nobody is waiting for any more.
            throw e
        } catch (e: Exception) {
            throw Failure(e.message ?: "Could not reach the server.")
        }
        response.use {
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful) {
                val detail = runCatching {
                    json.decodeFromString(ApiErrorBody.serializer(), text).error
                }.getOrNull()
                val message = detail?.message
                // `token_invalid` is the engine saying this credential is dead,
                // as distinct from "you are not signed in" - the other 401, and
                // what an unauthenticated call gets. Only the first ends the
                // session.
                if (it.code == 401 && detail?.code == "token_invalid") {
                    throw SignedOut(message ?: "That session has ended.")
                }
                throw Failure(
                    message
                        ?: if (it.code == 401) "Signed out. Sign in again."
                        else "The server answered ${it.code}.",
                    it.code
                )
            }
            return text
        }
    }

    private fun get(path: String, query: Map<String, String> = emptyMap()): String {
        val url = ("$root/$path").toHttpUrlOrNull()?.newBuilder()
            ?: throw Failure("That does not look like a web address.")
        query.forEach { (k, v) -> url.addQueryParameter(k, v) }
        val builder = Request.Builder().url(url.build()).header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        return send(builder.build())
    }

    suspend fun libraries(): List<Library> =
        json.decodeFromString(LibraryList.serializer(), get("libraries")).data

    /**
     * Change a library's own settings.
     *
     * Owner only, enforced by the engine. Fields left out are left alone, which
     * is why the caller sends only what changed - a PATCH of the name must not
     * switch photo approval off on a shelf that asked for it.
     */
    suspend fun updateLibrary(id: Int, fields: JsonObject): Library =
        json.decodeFromString(
            Envelope.serializer(Library.serializer()),
            postJson("libraries/$id", fields, "PATCH")
        ).data

    /**
     * Hand a library to somebody else, over the current owner's head.
     *
     * The owner's own transfer asks and waits to be accepted; this does not,
     * which is the point of it - an account that has left is exactly the case
     * where nobody can accept anything.
     */
    suspend fun forceLibraryOwner(id: Int, userId: Int) {
        postJson("admin/libraries/$id/owner", buildJsonObject { put("user_id", JsonPrimitive(userId)) })
    }

    /**
     * Remove a library entirely.
     *
     * The engine refuses while it still holds entries, and refuses a personal
     * one outright - so this asks without second-guessing either rule, and what
     * comes back names which applied.
     */
    suspend fun deleteLibrary(id: Int) {
        // Built here the way revokeToken() does: this client has no shared
        // delete() helper, and inventing one for a second caller would be a
        // third way to make a request.
        val url = ("$root/admin/libraries/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /** Every account on the instance, for an administrator. */
    suspend fun adminUsers(): List<AdminUser> =
        json.decodeFromString(AdminUserList.serializer(), get("admin/users")).data

    /**
     * Change an account: role, whether it is active, or its password.
     *
     * One call for all of them because the engine takes one PATCH and applies
     * only what it was sent - splitting them into three would be three round
     * trips to say one thing.
     *
     * The refusals that matter are the engine's: it will not let somebody change
     * their own role or close their own account, which are the mistakes an
     * administrator makes at two in the morning.
     */
    suspend fun updateUser(id: Int, fields: JsonObject): AdminUser =
        json.decodeFromString(
            Envelope.serializer(AdminUser.serializer()),
            postJson("admin/users/$id", fields, "PATCH")
        ).data

    /**
     * Make an account.
     *
     * A password is required here and nowhere else: an account made by an
     * administrator has nobody to set one, and one made without is an account
     * that cannot be signed in to.
     */
    suspend fun createUser(fields: JsonObject): AdminUser =
        json.decodeFromString(
            Envelope.serializer(AdminUser.serializer()),
            postJson("admin/users", fields)
        ).data

    /**
     * A page of the instance log.
     *
     * The whole envelope rather than just the rows: the meta carries which
     * channels exist and how many lines each holds, which is what lets the screen
     * offer a filter without a second request.
     *
     * `severity` is a threshold on the engine - the query is `severity <= ?` - so
     * 4 means warning and worse rather than warnings alone.
     */
    suspend fun logs(
        channel: String? = null,
        severity: Int? = null,
        search: String? = null,
        limit: Int = 100,
    ): LogPage {
        val query = StringBuilder("admin/logs?limit=$limit")
        if (channel != null && channel != "all") { query.append("&channel=").append(channel) }
        if (severity != null) { query.append("&severity=").append(severity) }
        if (!search.isNullOrEmpty()) {
            query.append("&q=").append(java.net.URLEncoder.encode(search, "UTF-8"))
        }
        return json.decodeFromString(LogPage.serializer(), get(query.toString()))
    }

    /** What the instance is doing - memory, disk, database, requests. */
    suspend fun instanceStatus(): InstanceStatus =
        json.decodeFromString(InstanceStatusEnvelope.serializer(), get("admin/system-status")).data

    /** Analytics dashboard: inventory growth, value trends, and status breakdown over time. */
    suspend fun analytics(): AnalyticsData =
        json.decodeFromString(AnalyticsEnvelope.serializer(), get("analytics")).data

    /**
     * Every library on the instance, for an administrator.
     *
     * Not [libraries] with a flag: that answers "which shelves are mine" and
     * this answers "what exists here", which are different questions with
     * different answers for the same person. The engine refuses this to anybody
     * who is not an administrator, so the screen does not have to.
     */
    suspend fun adminLibraries(): List<AdminLibrary> =
        json.decodeFromString(AdminLibraryList.serializer(), get("admin/libraries")).data

    /**
     * Switch one off, or back on.
     *
     * A library that is off keeps everything in it and stops appearing - which
     * is what somebody reaches for instead of deleting, and why this is offered
     * where deleting is not.
     */
    suspend fun setLibraryActive(id: Int, active: Boolean) {
        // An empty body: the verb is the path. postJson() is how every write in
        // this client goes out, and there is no bodyless helper beside it.
        postJson("admin/libraries/$id/" + (if (active) "enable" else "disable"), buildJsonObject { })
    }

    /** One page of entries in one section of one library. */
    /**
     * One page of entries.
     *
     * `domain` is nullable, and null means every section. The engine has always
     * treated an absent domain that way; this client sent one on every request,
     * so a search could only find what was already in front of somebody - and
     * "do I own any Llamasoft" is not a question about the Software tab.
     */
    suspend fun items(
        domain: Domain?,
        libraryId: Int?,
        search: String,
        page: Int,
        /**
         * One state - `wishlist` for what somebody is looking for. Null is the
         * engine's own default, which is owned and ordered: what is on the shelf
         * or paid for, and deliberately not what is wanted.
         */
        status: Status? = null,
        sort: SortOrder = SortOrder.TITLE,
        /**
         * One machine, by slug. The engine's filter compares against
         * `platform_slug` rather than an id, so sending an id would silently
         * match nothing.
         */
        platform: String? = null,
        /**
         * One tag, by slug. The engine's filter compares against tag slugs.
         */
        tag: String? = null,
    ): Pair<List<Item>, Int> {
        val query = buildMap {
            domain?.let { put("domain", it.slug) }
            status?.let { put("status", it.slug) }
            platform?.let { put("platform", it) }
            tag?.let { put("tag", it) }
            // Sent even for title, which is the engine's default anyway: a
            // request that says what it wants is one somebody reading a log can
            // understand without knowing what the server assumes.
            put("sort", sort.slug)
            put("page", page.toString())
            put("per_page", "40")
            libraryId?.let { put("library_id", it.toString()) }
            search.trim().takeIf { it.isNotEmpty() }?.let { put("q", it) }
        }
        val envelope = json.decodeFromString(ItemList.serializer(), get("items", query))
        return envelope.data to (envelope.meta?.pages ?: 1)
    }

    suspend fun locations(libraryId: Int?): List<Place> =
        json.decodeFromString(
            PlaceList.serializer(),
            get("locations", libraryId?.let { mapOf("library_id" to it.toString()) } ?: emptyMap())
        ).data

    /**
     * A new place to put things: a room, a shelf, a box.
     *
     * `parentId` is optional and means it, unlike a category: the engine allows a
     * top-level location because a room is a thing in its own right, while a
     * top-level *category* would be a machine and belongs to /platforms.
     *
     * `libraryId` is required - a place belongs to one library's arrangement, and
     * the engine refuses when this account cannot add to it.
     */
    suspend fun createLocation(name: String, libraryId: Int, parentId: Int?): Place =
        json.decodeFromString(
            Envelope.serializer(Place.serializer()),
            postJson("locations", buildJsonObject {
                put("name", JsonPrimitive(name))
                put("library_id", JsonPrimitive(libraryId))
                parentId?.let { put("parent_id", JsonPrimitive(it)) }
            })
        ).data

    /**
     * The machines and formats this section has, in one library.
     *
     * Scoped by domain, so a form about a film is not offered the Amiga - the
     * engine works that out from what the categories say, which is a join this
     * app should not be repeating.
     */
    /**
     * `nonEmpty` for a filter bar, off for a form.
     *
     * The engine counts per domain but returns every platform in the library -
     * so the Video tab was offered the Amiga with a count of zero, and picking
     * it gave an empty page. A picker for *filing* an entry needs the empty ones
     * most of all, which is why this is a flag rather than the default.
     *
     * Which is exactly why the section filter below is not the count: with
     * `nonEmpty` off, nothing narrowed the list at all and "Add a movie" offered
     * the C64. `platforms.domains` is what says which sections a machine takes
     * part in, the engine has always sent it, and this is the same rule the web
     * client applies - deliberately, because a platform offered in one client
     * and hidden in the other is a difference somebody has to work out for
     * themselves.
     *
     * Here rather than in each screen, so the browser and the add form cannot
     * come to disagree about which machines belong to a section.
     */
    suspend fun platforms(domain: Domain, libraryId: Int?, nonEmpty: Boolean = false): List<Platform> {
        val query = buildMap {
            put("domain", domain.slug)
            libraryId?.let { put("library_id", it.toString()) }
            if (nonEmpty) put("non_empty", "1")
        }
        return json.decodeFromString(PlatformList.serializer(), get("platforms", query))
            .data.filter { it.belongsTo(domain) }
    }

    /**
     * The branches an entry can be filed under, in one section of one library.
     *
     * Leaves only. The endpoint returns the whole tree for the section, headings
     * included - "PC › Software › Games" is a place to look and not a place to
     * file, and an entry put on one is somewhere nobody browses to. A branch is
     * a heading exactly when something else names it as parent, which is the one
     * thing this can work out without a second request.
     */
    suspend fun categories(domain: Domain, libraryId: Int?): List<Category> {
        val query = buildMap {
            put("domain", domain.slug)
            libraryId?.let { put("library_id", it.toString()) }
        }
        val all = json.decodeFromString(CategoryList.serializer(), get("categories", query)).data
        val parents = all.mapNotNull { it.parentId }.toSet()
        return all.filter { it.id !in parents }
    }

    /**
     * Every heading in a section's tree - the opposite filter to [categories].
     *
     * [categories] drops the headings, which is right for filing an entry: "PC ›
     * Software › Games" is a place to look, not a place to put something. Making
     * a category needs exactly the ones it drops, because the engine refuses a
     * top-level category outright - a top-level branch is a machine, and those
     * are made through /platforms.
     */
    suspend fun categoryBranches(domain: Domain, libraryId: Int?): List<Category> {
        val query = buildMap {
            put("domain", domain.slug)
            libraryId?.let { put("library_id", it.toString()) }
        }
        val all = json.decodeFromString(CategoryList.serializer(), get("categories", query)).data
        val parents = all.mapNotNull { it.parentId }.toSet()
        return all.filter { it.id in parents }
    }

    /**
     * A new category, under a heading that already exists.
     *
     * Returns the made category so the screen that asked can select it without
     * fetching the tree again.
     */
    suspend fun createCategory(name: String, parentId: Int): Category =
        // `Envelope.serializer(Category.serializer())`, the way every other
        // single-object response here is read. A `CategoryOne` type would have
        // been a fourth spelling of a shape this file already has three uses of.
        json.decodeFromString(
            Envelope.serializer(Category.serializer()),
            postJson("categories", buildJsonObject {
                put("name", JsonPrimitive(name))
                put("parent_id", JsonPrimitive(parentId))
            })
        ).data

    /**
     * Change what this account looks like to other people.
     *
     * Every field is optional and only what is given is sent: the engine reads
     * this with `array_key_exists`, so a key that is absent is left alone and a
     * key set to empty is a deliberate clearing. Sending the whole profile back
     * on every edit would turn "change my name" into "confirm everything else is
     * still what it was", which is how a stale field gets written back.
     *
     * A password change needs the current one - the engine asks, and being told
     * beforehand beats a refusal afterwards.
     */
    suspend fun updateProfile(
        displayName: String? = null,
        email: String? = null,
        password: String? = null,
        currentPassword: String? = null,
    ) {
        postJson("profile", buildJsonObject {
            displayName?.let { put("display_name", JsonPrimitive(it)) }
            email?.let { put("email", JsonPrimitive(it)) }
            password?.let {
                put("password", JsonPrimitive(it))
                put("current_password", JsonPrimitive(currentPassword ?: ""))
            }
        }, "PATCH")
    }

    /**
     * What has happened, newest first.
     *
     * Returns the unread count alongside the rows: it comes from the same
     * response's meta, and asking twice for a number the server has already sent
     * is a request nobody needs.
     */
    suspend fun notices(unreadOnly: Boolean = false): NoticePage {
        val query = buildMap {
            put("limit", "100")
            if (unreadOnly) put("unread", "1")
        }
        return json.decodeFromString(NoticePage.serializer(), get("notifications", query))
    }

    /**
     * Mark some read, or all of them.
     *
     * `"all"` rather than every id: the engine takes the word and does it in one
     * statement, and sending a hundred ids to say "all of them" is a request that
     * grows with somebody's history.
     */
    suspend fun markNoticesRead(ids: List<Int>? = null) {
        postJson("notifications/read", buildJsonObject {
            if (ids == null) {
                put("ids", JsonPrimitive("all"))
            } else {
                put("ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
            }
        })
    }

    /**
     * The labels this library uses.
     *
     * Per library, like categories and places - a tag on one shelf means nothing
     * on another, and the engine scopes them that way.
     */
    suspend fun tags(libraryId: Int?): List<Tag> =
        json.decodeFromString(
            TagList.serializer(),
            get("tags", libraryId?.let { mapOf("library_id" to it.toString()) } ?: emptyMap())
        ).data

    /**
     * A tag lives on the instance, not a library.
     *
     * The engine creates it on the spot when it appears on an item, but a
     * phone should also be able to build the dictionary for other people to
     * reach for - the same thing the web client does.
     */
    suspend fun createTag(name: String): Tag =
        json.decodeFromString(
            Envelope.serializer(Tag.serializer()),
            postJson("tags", buildJsonObject { put("name", JsonPrimitive(name.trim())) })
        ).data

    /**
     * Rename an existing tag.
     *
     * The slug is regenerated from the new name, which is how the engine
     * keeps them in sync - sending only the name is enough.
     */
    suspend fun updateTag(id: Int, name: String): Tag =
        json.decodeFromString(
            Envelope.serializer(Tag.serializer()),
            postJson("tags/$id", buildJsonObject { put("name", JsonPrimitive(name.trim())) }, "PATCH")
        ).data

    /**
     * Remove a tag.
     *
     * The engine refuses while any item still carries it, so this is only
     * useful for tags that have never been used or have been cleared off
     * every item first.
     */
    suspend fun deleteTag(id: Int) {
        val url = ("$root/tags/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /** Every price recorded against an entry, newest first. */
    suspend fun observations(itemId: Int): List<PriceObservation> =
        json.decodeFromString(
            PriceObservationList.serializer(), get("items/$itemId/observations")
        ).data

    /**
     * Record a price somebody has just seen.
     *
     * Only the amount is required. The engine fills the rest sensibly - today,
     * the instance's currency, and the band the entry's completeness implies -
     * so a form that asks four questions when somebody wants to type one number
     * is a form nobody uses standing at a stall.
     */
    suspend fun addObservation(
        itemId: Int,
        amount: Double,
        currency: String? = null,
        band: String? = null,
        observedOn: String? = null,
    ) {
        postJson("items/$itemId/observations", buildJsonObject {
            put("amount", JsonPrimitive(amount))
            currency?.takeIf { it.isNotBlank() }?.let { put("currency", JsonPrimitive(it)) }
            band?.takeIf { it.isNotBlank() }?.let { put("band", JsonPrimitive(it)) }
            observedOn?.takeIf { it.isNotBlank() }?.let { put("observed_on", JsonPrimitive(it)) }
        })
    }

    /** Remove one, whether it was typed or fetched. */
    suspend fun removeObservation(id: Int) {
        postJson("observations/$id", buildJsonObject { }, "DELETE")
    }

    /** Who is on a library, owner first. */
    suspend fun libraryMembers(libraryId: Int): List<LibraryMember> =
        json.decodeFromString(
            LibraryMemberList.serializer(), get("libraries/$libraryId/members")
        ).data

    /**
     * Everybody who could be invited.
     *
     * The whole directory rather than a search: an instance has a handful of
     * accounts, and a picker that has to be typed into before it shows anybody
     * is worse than a list on a phone.
     */
    suspend fun directory(): List<DirectoryPerson> =
        json.decodeFromString(DirectoryList.serializer(), get("directory")).data

    /**
     * Invite somebody, at a level this library hands out.
     *
     * They arrive as `pending` and it is theirs to accept - which is why this is
     * an invitation rather than a grant.
     */
    suspend fun inviteToLibrary(libraryId: Int, userId: Int, access: String) {
        postJson("libraries/$libraryId/members", buildJsonObject {
            put("user_id", JsonPrimitive(userId))
            put("access", JsonPrimitive(access))
        })
    }

    /**
     * Change what somebody may do, once they have accepted.
     *
     * The engine refuses this for an invitation nobody has answered, so a screen
     * should not offer it before then.
     */
    suspend fun setLibraryAccess(libraryId: Int, userId: Int, access: String) {
        postJson("libraries/$libraryId/members/$userId", buildJsonObject {
            put("access", JsonPrimitive(access))
        }, "PATCH")
    }

    /** Take somebody off, or withdraw an invitation they have not answered. */
    suspend fun removeFromLibrary(libraryId: Int, userId: Int) {
        postJson("libraries/$libraryId/members/$userId", buildJsonObject { }, "DELETE")
    }

    /** The sign-ins on this account, newest first. */
    suspend fun tokens(): List<AppToken> =
        json.decodeFromString(AppTokenList.serializer(), get("tokens")).data

    /** End one, from any device. */
    suspend fun revokeToken(id: Int) {
        val url = ("$root/tokens/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /** End every session on this account, including this one. */
    suspend fun revokeAllTokens() {
        val url = ("$root/tokens").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /**
     * The libraries this account belongs to, and what is waiting on an answer.
     *
     * Four lists come back - joined, invited, offered ownership, and open to
     * join. A phone reads the first and the count: what somebody has, and whether
     * something is waiting. Accepting an invitation has consequences for other
     * people, which is a desk job.
     */
    /**
     * Accept or decline an invitation to a library.
     *
     * A Bool rather than a string: the engine takes `accept` or `decline` and
     * answers "not a real answer" to anything else, which is not a mistake worth
     * leaving available to a caller.
     */
    suspend fun answerInvitation(libraryId: Int, accept: Boolean) {
        postJson("libraries/$libraryId/invite/" + if (accept) "accept" else "decline",
                 buildJsonObject { })
    }

    suspend fun joinLibrary(libraryId: Int) {
        postJson("libraries/$libraryId/join", buildJsonObject { })
    }

    suspend fun leaveLibrary(libraryId: Int) {
        postJson("libraries/$libraryId/leave", buildJsonObject { })
    }

    suspend fun libraryAccess(): LibraryAccess {
        val root0 = json.parseToJsonElement(get("profile/libraries")).jsonObject
        val d = root0["data"]?.jsonObject ?: return LibraryAccess()

        // An invitation nests the library under `library` and carries who sent
        // it; a joined one is the library itself. Read separately rather than
        // through one shape, because pretending they are the same would mean
        // inventing a key on one of them.
        fun rows(key: String, nested: Boolean): List<LibraryMembership> =
            (d[key] as? JsonArray)?.map { e ->
                val o = e.jsonObject
                val lib = if (nested) o["library"]?.jsonObject ?: o else o
                json.decodeFromJsonElement(LibraryMembership.serializer(), lib).copy(
                    access = (o["access"] as? JsonPrimitive)?.content
                        ?: (lib["access"] as? JsonPrimitive)?.content,
                    accessLabel = (o["access_label"] as? JsonPrimitive)?.content
                        ?: (lib["access_label"] as? JsonPrimitive)?.content,
                    invitedBy = (o["invited_by"] as? JsonPrimitive)?.content
                        ?: (o["offered_by"] as? JsonPrimitive)?.content,
                )
            } ?: emptyList()

        return LibraryAccess(
            mine = rows("mine", nested = false),
            // Invitations and offers of ownership are different objects and the
            // same question to somebody looking at a list: is something waiting
            // on me.
            invitations = rows("invites", nested = true) + rows("owner_offers", nested = true),
            joinable = rows("joinable", nested = false),
            waiting = root0["meta"]?.jsonObject?.get("waiting")
                ?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
        )
    }

    /**
     * How somebody wants to be told things.
     *
     * `mail_enabled` comes back beside the list: mail that is not configured
     * cannot be sent, so a client can grey that column rather than offer a
     * switch that does nothing.
     */
    suspend fun notificationPrefs(): Pair<List<NotificationPref>, Boolean> {
        val answer = json.decodeFromString(
            NotificationPrefList.serializer(), get("profile/notifications"))
        return answer.data to (answer.meta?.mailEnabled ?: false)
    }

    /**
     * Change the kinds somebody touched.
     *
     * Only those. The engine reads the current set and lays what arrives over
     * it, so a partial send is a change to those kinds rather than everything
     * else being switched off - which is what a checkbox form posting nothing
     * would have meant.
     */
    suspend fun updateNotificationPrefs(changed: JsonObject) {
        postJson("profile/notifications",
                 buildJsonObject { put("prefs", changed) }, "PATCH")
    }

    /** Every instance setting, grouped as the engine groups them. */
    suspend fun settings(): List<SettingsSection> =
        json.decodeFromString(SettingsList.serializer(), get("admin/settings")).data

    /**
     * Change what somebody edited.
     *
     * Only what changed. The engine validates every name it is sent and answers
     * 422 with the field named, so sending the whole schema back would turn one
     * bad value into a refusal to save anything.
     */
    suspend fun updateSettings(changed: JsonObject) {
        postJson("admin/settings", buildJsonObject { put("settings", changed) }, "PATCH")
    }

    /** Who is signed in. */
    suspend fun profile(): Profile =
        json.decodeFromString(Envelope.serializer(Profile.serializer()), get("profile")).data

    /** Read the user's key-value preferences. */
    suspend fun prefs(): Map<String, String> {
        val json = json.decodeFromString<JsonObject>(get("profile/prefs"))
        return json.mapValues { it.value.toString().trim('"') }
    }

    /** Save one or more preferences. Merges rather than replaces. */
    suspend fun updatePrefs(prefs: Map<String, String>) {
        postJson("profile/prefs", buildJsonObject {
            prefs.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
        }, "PATCH")
    }

    /**
     * Ask the instance's metadata sources about an entry.
     *
     * `item_id` rather than a bare title: the engine derives the platform, the
     * domain and the default query from the entry itself, which is the same
     * derivation the web client's lookup page does.
     *
     * Returns the candidates and how many sources were consulted - zero being a
     * different answer from "asked and found nothing", which is why the engine
     * reports it separately.
     */
    /**
     * @param kind `details` for what a release is, `prices` for what a copy is
     *        worth, or null for both. The two are asked separately because their
     *        answers do not mix.
     */
    suspend fun metadataSearch(itemId: Int, kind: String? = null): MetadataAnswer {
        val params = buildMap {
            put("item_id", itemId.toString())
            if (kind != null) put("kind", kind)
        }
        val body = get("metadata/search", params)
        val root = json.parseToJsonElement(body).jsonObject
        val rows = root["data"]?.jsonArray ?: JsonArray(emptyList())
        val consulted = root["meta"]?.jsonObject?.get("consulted")
            ?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        // Why a source that ran found nothing, keyed on its name. An object
        // always, so this reads whether or not any source spoke.
        val notes = root["meta"]?.jsonObject?.get("notes")?.jsonObject
            ?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
        return MetadataAnswer(
            rows.mapIndexed { i, e -> MetadataCandidate(e.jsonObject, i) },
            consulted,
            notes,
        )
    }

    /**
     * What money a price can be recorded in.
     *
     * The engine's list, so it matches what the instance can convert - a client
     * keeping its own would be a second place to add a currency to.
     */
    suspend fun currencies(): List<Pair<String, String>> {
        val body = get("currencies")
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
            ?: return emptyList()
        return data.mapNotNull { (code, label) ->
            (label as? JsonPrimitive)?.content?.let { code to it }
        }.sortedBy { it.first }
    }

    /**
     * What this entry has been worth, per band, oldest first.
     *
     * A single price answers "what is it worth"; this answers "which way is it
     * going", which is the question somebody deciding whether to sell asks.
     */
    suspend fun priceHistory(itemId: Int): Map<String, List<PricePoint>> {
        val body = get("items/$itemId/prices")
        val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
            ?: return emptyMap()
        return data.mapValues { (_, rows) ->
            (rows as? JsonArray ?: JsonArray(emptyList())).mapNotNull { row ->
                val o = row as? JsonObject ?: return@mapNotNull null
                val on = (o["observed_on"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val amount = (o["amount"] as? JsonPrimitive)?.content?.toDoubleOrNull()
                    ?: return@mapNotNull null
                PricePoint(amount, on)
            }
        }
    }

    /**
     * What a search came back with.
     *
     * A named type rather than a Triple: three loose values in a row is three
     * chances to read the wrong one, and `second` says nothing about what it
     * holds.
     */
    data class MetadataAnswer(
        val results: List<MetadataCandidate>,
        val consulted: Int?,
        /**
         * Why a source that ran found nothing, keyed on its name.
         *
         * "Nothing found" is the same sentence whether a source was never asked,
         * asked and refused, or asked three addresses that do not exist - and
         * only the last means the title is not in that catalogue under that
         * name.
         */
        val notes: Map<String, String>,
    )

    /** What one candidate would change: its fields, and the pictures it offers. */
    suspend fun metadataPreview(
        itemId: Int,
        candidate: MetadataCandidate,
    ): Pair<List<MetadataField>, List<MetadataImage>> {
        val payload = buildJsonObject {
            put("item_id", JsonPrimitive(itemId))
            put("candidate", candidate.raw)
        }
        val d = json.parseToJsonElement(postJson("metadata/preview", payload))
            .jsonObject["data"]?.jsonObject ?: return emptyList<MetadataField>() to emptyList()

        // Read by hand rather than decoded.
        //
        // The engine passes a field's value through as whatever it is - a year is
        // a number, a title is a string - and a `String?` throws on the first
        // number it meets, taking the whole array with it. A lookup offering
        // eight facts then showed none and said the entry already had
        // everything. One bad field should cost that field, not the list.
        val fields = (d["fields"] as? JsonArray)?.mapNotNull { e ->
            val o = e.jsonObject
            val name = (o["field"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            fun text(k: String): String? = (o[k] as? JsonPrimitive)
                ?.takeIf { it.content.isNotBlank() && it.content != "null" }?.content
            MetadataField(
                field = name,
                label = text("label") ?: name,
                value = text("value"),
                current = text("current"),
            )
        } ?: emptyList()

        // By position, because that is what `artwork` selects on.
        val images = (d["images"] as? JsonArray)?.mapIndexed { i, e ->
            val o = e.jsonObject
            MetadataImage(
                index = i,
                url = (o["url"] as? JsonPrimitive)?.content ?: "",
                kind = (o["kind"] as? JsonPrimitive)?.content,
                alreadyHere = (o["already_here"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        } ?: emptyList()
        return fields to images
    }

    /** Take the fields and pictures somebody chose. */
    /**
     * @param kinds what each chosen picture is, by its index.
     *
     * The engine reads a picture's kind from the candidate it is sent, not from
     * a parameter - so choosing one means writing it into the copy going back.
     * That is the one edit made to a candidate the engine asked for verbatim,
     * and it is made to the field the engine itself would have read.
     */
    suspend fun metadataApply(
        itemId: Int,
        candidate: MetadataCandidate,
        fields: List<String>,
        artwork: List<Int>,
        prices: Boolean = false,
        kinds: Map<Int, String> = emptyMap(),
    ) {
        val raw = if (kinds.isEmpty()) candidate.raw else buildJsonObject {
            candidate.raw.forEach { (key, value) ->
                if (key != "images") {
                    put(key, value)
                } else {
                    put("images", JsonArray((value as? JsonArray ?: JsonArray(emptyList()))
                        .mapIndexed { i, e ->
                            val chosen = kinds[i] ?: return@mapIndexed e
                            buildJsonObject {
                                e.jsonObject.forEach { (k, v) -> if (k != "kind") put(k, v) }
                                put("kind", JsonPrimitive(chosen))
                            }
                        }))
                }
            }
        }
        val payload = buildJsonObject {
            put("item_id", JsonPrimitive(itemId))
            put("candidate", raw)
            put("apply", JsonArray(fields.map { JsonPrimitive(it) }))
            // Sent as strings, which is what the engine compares against - it
            // maps the list with `strval` and matches on the index as text.
            if (artwork.isNotEmpty()) {
                put("artwork", JsonArray(artwork.map { JsonPrimitive(it.toString()) }))
            }
            // One flag rather than a list: the six prices mean something
            // together, and half a market is not half a fact.
            if (prices) {
                put("prices", JsonPrimitive(true))
            }
        }
        postJson("metadata/apply", payload)
    }

    /**
     * What could be fitted to this entry.
     *
     * The engine has already applied the fitting rules - a candidate is one it
     * would accept, so a client offering the list does not have to know what a
     * Zorro slot is.
     */
    suspend fun linkCandidates(itemId: Int): List<Item> =
        json.decodeFromString(ItemList.serializer(), get("items/$itemId/links/candidates")).data

    /** Fit one entry into another. */
    suspend fun addLink(itemId: Int, otherId: Int, relation: String = "installed_in") {
        postJson("items/$itemId/links", buildJsonObject {
            put("other_id", JsonPrimitive(otherId))
            put("relation", JsonPrimitive(relation))
        })
    }

    /** Take one out again. */
    suspend fun removeLink(itemId: Int, linkId: Int) {
        val url = ("$root/items/$itemId/links/$linkId").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /**
     * A request carrying JSON, for the calls whose answer is not a typed
     * envelope.
     *
     * The method is a parameter because settings are a PATCH and the metadata
     * calls are POSTs - and a second near-identical function differing in one
     * verb is a second place for the auth header to go missing.
     */
    private fun postJson(path: String, payload: JsonObject, method: String = "POST"): String {
        val url = ("$root/$path").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val body = json.encodeToString(JsonObject.serializer(), payload)
            .toRequestBody("application/json".toMediaType())
        val builder = Request.Builder().url(url)
            .method(method, body)
            .header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        return send(builder.build())
    }

    /**
     * Remove an entry.
     *
     * The engine soft-deletes and records a tombstone, so this is recoverable by
     * somebody with database access and by nobody using the applications - which
     * is what the web client means by "cannot be undone from here".
     */
    suspend fun deleteItem(id: Int) {
        val url = ("$root/items/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /** What an entry contains, and what contains it. */
    suspend fun links(itemId: Int): ItemLinks =
        json.decodeFromString(ItemLinksEnvelope.serializer(), get("items/$itemId/links")).data

    /** The photographs on an entry. */
    suspend fun images(itemId: Int): List<ItemImage> =
        json.decodeFromString(ImageList.serializer(), get("items/$itemId/images")).data

    /**
     * Attach a photograph.
     *
     * Multipart, with the field named `file` - which is what the engine looks
     * for first. `kind` and `caption` ride along as form fields, which is the
     * only path that reads a filename.
     *
     * The original bytes, deliberately. A phone photograph is several megabytes
     * and this sends all of them: resizing here would be the app deciding what a
     * catalogue is allowed to keep, and the engine makes its own display and
     * thumbnail sizes anyway.
     */
    suspend fun uploadImage(
        itemId: Int,
        bytes: ByteArray,
        filename: String,
        kind: ImageKind,
        caption: String,
    ): List<ItemImage> {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("kind", kind.slug)
            // Personal, always. This app photographs somebody's copy rather than
            // the publisher's artwork, and claiming otherwise misrepresents the
            // picture in the one direction that matters.
            .addFormDataPart("provenance", "personal")
        if (caption.isNotBlank()) form.addFormDataPart("caption", caption.trim())
        form.addFormDataPart(
            "file", filename,
            bytes.toRequestBody("image/jpeg".toMediaType(), 0, bytes.size)
        )

        val url = ("$root/items/$itemId/images").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).post(form.build())
            .header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        // Longer than the twenty seconds everything else gets: megabytes over
        // whatever connection a phone has at a shelf, and a timeout here loses
        // the upload rather than a page of text.
        val slow = http.newBuilder()
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
        return json.decodeFromString(ImageList.serializer(), send(builder.build(), slow)).data
    }

    /** Change what a photograph is, what it says, or which one is the cover. */
    suspend fun updateImage(id: Int, changes: JsonObject): ItemImage {
        val url = ("$root/images/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url)
            .patch(json.encodeToString(JsonObject.serializer(), changes)
                .toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        return json.decodeFromString(Envelope.serializer(ItemImage.serializer()), send(builder.build())).data
    }

    suspend fun deleteImage(id: Int) {
        val url = ("$root/images/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /**
     * What is on the shelf with this barcode.
     *
     * Scoped by the server to what the account may read, so a code somebody else
     * catalogued is simply not found rather than half-visible.
     *
     * The code is percent-encoded because it goes in the path: the engine's route
     * matches letters, digits, dot, dash and underscore, so anything else is a
     * 404 rather than a lookup.
     */
    suspend fun barcode(code: String): BarcodeResult {
        val escaped = java.net.URLEncoder.encode(code.trim(), "UTF-8")
        return json.decodeFromString(
            Envelope.serializer(BarcodeResult.serializer()),
            get("barcode/$escaped")
        ).data
    }

    /**
     * Make an entry.
     *
     * Title, library, platform and category are what the engine requires; the
     * rest of the form is left out when it was not filled in rather than sent
     * empty.
     */
    suspend fun createItem(fields: JsonObject): Item {
        val url = ("$root/items").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder()
            .url(url)
            .post(json.encodeToString(JsonObject.serializer(), fields)
                .toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        return json.decodeFromString(Envelope.serializer(Item.serializer()), send(builder.build())).data
    }

    /**
     * Change the few fields a phone offers.
     *
     * A PATCH carrying only what was touched. Sending the whole entry back would
     * mean this app deciding the value of every field it does not show - and the
     * first time the server grew one, a save from a phone would quietly clear
     * it.
     *
     * `JsonNull` for a cleared location, not an omitted key: omitted means
     * "leave it alone", which is not what somebody who cleared it meant.
     */
    suspend fun updateItem(id: Int, changes: JsonObject): Item {
        val url = ("$root/items/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder()
            .url(url)
            .patch(json.encodeToString(JsonObject.serializer(), changes)
                .toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        return json.decodeFromString(Envelope.serializer(Item.serializer()), send(builder.build())).data
    }

    /**
     * Get all items with ETag support for delta sync.
     *
     * Returns a pair of (items, responseHeaders) where the headers contain
     * ETag and Last-Modified for cache validation.
     */
    suspend fun getAllItemsWithHeaders(): Pair<List<Item>, Map<String, String>> {
        val first = getItemsPage(page = 1)
        val all = first.first.data.toMutableList()
        val pages = first.first.meta?.pages ?: 1
        for (page in 2..pages) {
            all += getItemsPage(page).first.data
        }
        return all to first.second
    }

    /** Fetch one complete list page and preserve its response headers. */
    private suspend fun getItemsPage(page: Int): Pair<ItemList, Map<String, String>> {
        val url = ("$root/items").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder()
            .url(url.newBuilder().addQueryParameter("per_page", "1000").addQueryParameter("page", page.toString()).build())
            .header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }

        val response = http.newCall(builder.build()).execute()
        val headers = response.headers.toMap()
        val text = response.body?.string() ?: throw Failure("Empty response")
        val code = response.code
        val ok = response.isSuccessful
        response.close()
        if (!ok) {
            val detail = runCatching { json.decodeFromString(ApiErrorBody.serializer(), text).error }.getOrNull()
            if (code == 401 && detail?.code == "token_invalid") {
                throw SignedOut(detail.message ?: "That session has ended.")
            }
            throw Failure(detail?.message ?: "The server answered $code.", code)
        }
        return json.decodeFromString(ItemList.serializer(), text) to headers
    }

    /**
     * Get a single item with ETag support.
     *
     * Returns a pair of (item, etag) where etag is null if not provided.
     */
    suspend fun getItemWithEtag(id: Int): Pair<Item, String?> {
        val url = ("$root/items/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        
        val response = http.newCall(builder.build()).execute()
        val etag = response.header("ETag")
        val text = response.body?.string() ?: throw Failure("Empty response")
        response.close()
        
        val item = json.decodeFromString(Envelope.serializer(Item.serializer()), text).data
        return item to etag
    }
    
    /**
     * Conditional GET for items - returns null if not modified (304).
     *
     * Sends If-None-Match and If-Modified-Since headers based on cached values.
     * Extracts response ETag and Last-Modified headers for sync metadata tracking.
     */
    data class ItemsResponse(val items: List<Item>, val etag: String?, val lastModified: String?, val complete: Boolean)
    
    suspend fun getItemsConditional(
        etag: String?,
        lastModified: String?
    ): ItemsResponse? {
        val base = ("$root/items").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val firstUrl = base.newBuilder()
            .addQueryParameter("per_page", "1000")
            .addQueryParameter("page", "1")
            .build()
        val builder = Request.Builder().url(firstUrl).header("Accept", "application/json")
        if (token != null) builder.header("Authorization", "Bearer $token")
        if (etag != null) builder.header("If-None-Match", etag)
        if (lastModified != null) builder.header("If-Modified-Since", lastModified)

        val response = http.newCall(builder.build()).execute()
        if (response.code == 304) {
            response.close()
            return null
        }

        val responseEtag = response.header("ETag")
        val responseLastModified = response.header("Last-Modified")
        val text = response.body?.string() ?: throw Failure("Empty response")
        val code = response.code
        val ok = response.isSuccessful
        response.close()

        if (!ok) {
            val detail = runCatching { json.decodeFromString(ApiErrorBody.serializer(), text).error }.getOrNull()
            val message = detail?.message
            if (code == 401 && detail?.code == "token_invalid") {
                throw SignedOut(message ?: "That session has ended.")
            }
            throw Failure(message ?: if (code == 401) "Signed out. Sign in again." else "The server answered $code.", code)
        }

        val first = json.decodeFromString(ItemList.serializer(), text)
        val all = first.data.toMutableList()
        val declaredPages = first.meta?.pages
        val pages = declaredPages ?: 1
        for (page in 2..pages) {
            all += getItemsPage(page).first.data
        }
        val complete = declaredPages != null || first.data.size < 1000
        return ItemsResponse(all, responseEtag, responseLastModified, complete)
    }

    suspend fun item(id: Int): Item =
        json.decodeFromString(Envelope.serializer(Item.serializer()), get("items/$id")).data

    // -----------------------------------------------------------------------
    // Push notifications
    // -----------------------------------------------------------------------

    /**
     * Register or update a push notification token.
     *
     * The backend matches on platform + token, so this is idempotent: sending the
     * same token again simply refreshes its last_used_at timestamp.
     */
    suspend fun registerPushToken(req: PushTokenRequest) {
        postJson("push/tokens", buildJsonObject {
            put("platform", JsonPrimitive(req.platform))
            put("token", JsonPrimitive(req.token))
        })
    }

    /** List registered push tokens (for debugging / audit). */
    suspend fun listPushTokens(): List<PushToken> =
        json.decodeFromString(PushTokenList.serializer(), get("push/tokens")).data

    /**
     * Revoke a single push token.
     *
     * Used when the user signs out or when the token is no longer valid.
     */
    suspend fun revokePushToken(id: Int) {
        val url = ("$root/push/tokens/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /** Revoke all push tokens for this account. */
    suspend fun revokeAllPushTokens() {
        val url = ("$root/push/tokens").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /**
     * Push token registration request.
     *
     * `platform` is "android" or "ios", and `token` is the FCM/APNs token string.
     */
    data class PushTokenRequest(
        val platform: String,
        val token: String,
    )

    /**
     * A registered push token.
     *
     * Carries the platform and a redacted version of the token for display.
     */
    @Serializable
    data class PushToken(
        val id: Int,
        val platform: String,
        /** Redacted token for display (last 8 chars visible). */
        val token: String,
        val lastUsedAt: String?,
        val createdAt: String,
    )

    @Serializable
    private data class PushTokenEnvelope(
        val data: List<PushToken>,
    )

    @Serializable
    private data class PushTokenList(
        val data: List<PushToken>,
    )

    // -----------------------------------------------------------------------
    // Web push notifications
    // -----------------------------------------------------------------------

    /** Register a web push subscription. */
    suspend fun registerWebPushSubscription(req: WebPushSubscriptionRequest): Int {
        val response = postJson("push/web", buildJsonObject {
            put("endpoint", JsonPrimitive(req.endpoint))
            put("p256dh_key", JsonPrimitive(req.p256dhKey))
            put("auth_key", JsonPrimitive(req.authKey))
        })
        val root = json.parseToJsonElement(response).jsonObject
        val data = root["data"]?.let { it as? JsonObject }
            ?: throw Failure("Web push registration missing data")
        return (data["subscription_id"]?.let { it as? JsonPrimitive }?.intOrNull)
            ?: throw Failure("Web push registration missing subscription_id")
    }

    /** Get web push subscriptions for the current user. */
    suspend fun getWebPushSubscriptions(): List<WebPushSubscription> {
        val response = get("push/web")
        val list = json.decodeFromString(WebPushSubscriptionList.serializer(), response)
        return list.data
    }

    /** Revoke a web push subscription. */
    suspend fun revokeWebPushSubscription(id: Int) {
        val url = ("$root/push/web/$id").toHttpUrlOrNull()
            ?: throw Failure("That does not look like a web address.")
        val builder = Request.Builder().url(url).delete().header("Accept", "application/json")
        token?.let { builder.header("Authorization", "Bearer $it") }
        send(builder.build())
    }

    /** Fetch the admin push dashboard data. */
    suspend fun getPushDashboard(): PushDashboardData =
        json.decodeFromString(Envelope.serializer(PushDashboardData.serializer()), get("admin/push")).data

    @Serializable
    data class WebPushSubscriptionRequest(
        val endpoint: String,
        val p256dhKey: String,
        val authKey: String,
    )

    @Serializable
    data class WebPushSubscription(
        val id: Int,
        val endpoint: String,
        val createdAt: String,
    )

    @Serializable
    private data class WebPushSubscriptionList(
        val data: List<WebPushSubscription>,
    )

    @Serializable
    data class PushDashboardData(
        val counts: PushCounts,
        val tokens: List<AdminPushToken>,
    )

    @Serializable
    data class PushCounts(
        val byPlatform: PushPlatformCounts,
        val byRole: Map<String, Int>,
        val totalTokens: Int,
    )

    @Serializable
    data class PushPlatformCounts(
        val fcm: Int,
        val apns: Int,
        val web: Int,
    )

    @Serializable
    data class AdminPushToken(
        val id: Int,
        val platform: String,
        val userId: Int,
        val username: String,
        val displayName: String?,
        val role: String,
        val registeredAt: String,
        val lastUsedAt: String?,
    )
}
