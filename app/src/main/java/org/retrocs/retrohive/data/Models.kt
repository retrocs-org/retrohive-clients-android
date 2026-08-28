package org.retrocs.retrohive.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.Serializable

/**
 * Everything this app decodes, and nothing else.
 *
 * The version before this carried the full catalogue model - editing, syncing,
 * metadata - against an API that has moved on. What is left is a sign-in and a
 * read-only browser, so what is left here is what those two need.
 *
 * Every field the server may omit has a default. `ignoreUnknownKeys` handles
 * fields we do not name; a default handles fields that arrive as null, and
 * without one the whole response fails over a single missing release year.
 */

@Serializable
data class Envelope<T>(val data: T, val meta: Meta? = null)

/**
 * The two list responses, named.
 *
 * `Envelope<List<Item>>` needs a serializer built by hand at the call site -
 * `Envelope.serializer(ListSerializer(Item.serializer()))` - which is three
 * imports and a mouthful for a shape used twice. A named type gets a generated
 * serializer like everything else here, and reads as what it is.
 */
@Serializable
data class ItemList(val data: List<Item>, val meta: Meta? = null)

@Serializable
data class LibraryList(val data: List<Library>, val meta: Meta? = null)

/**
 * What a sign-in sends.
 *
 * A type rather than a JSON object assembled by hand: the compiler writes the
 * encoder and the field names are declared once.
 *
 * **`scope` has no default, deliberately.** It had one - `= "read"` - and
 * kotlinx.serialization does not encode default values unless it is told to, so
 * the field was dropped from the body entirely. The engine reads a missing scope
 * as `write`, which meant this app asked for read access and was handed a
 * credential that could change the catalogue. The one thing the field existed to
 * prevent.
 *
 * A required parameter cannot be omitted by a serializer setting. The test
 * beside this asserts the encoded body actually carries it, because the type
 * declaring it is evidently not enough.
 */
@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
    @SerialName("device_name") val deviceName: String,
    val scope: String,
)

@Serializable
data class Meta(
    val page: Int? = null,
    val pages: Int? = null,
    val total: Int? = null,
)

/**
 * What the API sends when it refuses.
 *
 * Decoded rather than guessed at: the engine says why, and showing its words is
 * almost always better than a status code turned into a sentence of our own.
 */
@Serializable
data class ApiErrorBody(val error: Detail) {
    @Serializable
    data class Detail(val code: String? = null, val message: String? = null)
}

@Serializable
data class LoginResponse(val token: String, val user: User) {
    @Serializable
    data class User(
        val id: Int,
        val username: String,
        @SerialName("display_name") val displayName: String? = null,
        @SerialName("is_admin") val isAdmin: Boolean = false,
    ) {
        val name: String get() = displayName?.takeIf { it.isNotBlank() } ?: username
    }
}

@Serializable
data class Library(
    val id: Int,
    val name: String,
    val slug: String? = null,
    /**
     * What this account may do here - "owner", "curator", "viewer".
     *
     * The list has always carried it and this app never read it, so every shelf
     * looked equally yours. Editing needs it: a library's *settings* are the
     * owner's to change, and the engine says so with a 403.
     */
    val access: String? = null,
    val description: String? = null,
    val kind: String? = null,
    val color: String? = null,
    @SerialName("photo_approval") val photoApproval: Boolean? = null,
    @SerialName("is_personal") val isPersonal: Boolean? = null,
    /**
     * The access levels this library will actually hand out.
     *
     * Read from the engine rather than listed here, because it varies: a
     * personal library offers `["viewer"]` and nothing else, and inviting
     * somebody as a contributor to one is refused with "That is not a level this
     * library hands out". A picker with a fixed list would offer choices that
     * fail on save.
     */
    @SerialName("invitable_levels") val invitableLevels: List<String> = emptyList(),
) {
    /**
     * Whether this account may change the library's own settings.
     *
     * Owner, because that is what `api_libraries_update()` requires - not a
     * second opinion about what a curator may do. Offering the form to a curator
     * would be offering a refusal.
     */
    val mayEditSettings: Boolean get() = access == "owner"
}

/**
 * A library as an administrator sees it, across the whole instance.
 *
 * Separate from [Library], which is one of *yours* and needs a name and an id to
 * switch to. This is every library on the instance including ones the
 * administrator is not a member of - so it carries who owns it, how much is in
 * it and whether it is switched on, none of which a switcher has any use for,
 * and the switcher must never list these because tapping one would go somewhere
 * with no access.
 */
@Serializable
data class AdminLibrary(
    val id: Int,
    val name: String,
    val slug: String? = null,
    val kind: String? = null,
    val owner: Ref? = null,
    @SerialName("item_count") val itemCount: Int? = null,
    @SerialName("is_active") val isActive: Boolean? = null,
    @SerialName("is_personal") val isPersonal: Boolean? = null,
    @SerialName("pending_images") val pendingImages: Int? = null,
) {
    /** "Private" or "Public", capitalised for a screen rather than for a column. */
    val kindLabel: String
        get() = when (kind) {
            "public" -> "Public"
            "private" -> "Private"
            else -> kind?.replaceFirstChar { it.uppercase() } ?: "—"
        }
}

@Serializable
data class AdminLibraryList(val data: List<AdminLibrary>, val meta: Meta? = null)

/** A named thing with an id - a platform, a category, a company. */
@Serializable
data class Ref(val id: Int? = null, val name: String? = null)

/**
 * The cover picture, which the API resolves for us.
 *
 * `source` says whether what came back is a photograph of this copy or a stock
 * picture of the format - worth keeping, because a shelf of identical stock
 * images looks like a shelf of photographs until somebody notices.
 */
@Serializable
data class Cover(
    val thumb: String? = null,
    val display: String? = null,
    val source: String? = null,
) {
    val isStock: Boolean get() = source == "stock" || source == "category"
}

/** A place something is kept, for the picker on the edit screen. */
@Serializable
data class Place(
    val id: Int? = null,
    val name: String? = null,
    /** What it is called, all the way down: "Retroway 22 › Basement › Shelf 1". */
    val breadcrumb: String? = null,
    /**
     * The materialised id path - "/1/2/3/" - which is what the column holds and
     * what a subtree query needs. **Not a label.** Reading it as one is what
     * filled this picker with "/1/2/3/" instead of names.
     */
    val path: String? = null,
) {
    /** The full name where there is one: two shelves called "Shelf 1" are told
     *  apart by what they are in, not by their name. */
    val label: String get() = breadcrumb?.takeIf { it.isNotBlank() } ?: name.orEmpty()
}

/**
 * What can be changed from a phone, and what it is called.
 *
 * The four things somebody changes standing in front of a shelf: what state it
 * is in, where it now is, what they think of it, and whether they still have it.
 * Everything else is desk work with pickers behind it.
 */
enum class Condition(val slug: String, val label: String) {
    UNKNOWN("unknown", "Not graded"),
    MINT("mint", "Mint"),
    NEAR_MINT("near_mint", "Near mint"),
    VERY_GOOD("very_good", "Very good"),
    GOOD("good", "Good"),
    FAIR("fair", "Fair"),
    POOR("poor", "Poor");

    companion object {
        fun from(slug: String?): Condition =
            entries.firstOrNull { it.slug == slug } ?: UNKNOWN
    }
}

enum class Status(val slug: String, val label: String) {
    OWNED("owned", "Owned"),
    WISHLIST("wishlist", "Wanted"),
    ORDERED("ordered", "On order"),
    SOLD("sold", "Sold");

    companion object {
        fun from(slug: String?): Status =
            entries.firstOrNull { it.slug == slug } ?: OWNED
    }
}

/** One entry, as much of it as a read-only browser shows. */
@Serializable
data class Item(
    val id: Int,
    val title: String,
    val subtitle: String? = null,
    @SerialName("release_year") val releaseYear: Int? = null,
    @SerialName("kind_label") val kindLabel: String? = null,
    /**
     * What sort of thing this is - `machine`, `peripheral`, `game` and the rest.
     * The web client tests the same value to decide whether to offer fitting,
     * which is a question only a machine has.
     */
    val kind: String? = null,
    /** Which section it is in. Only shown when a list crosses sections, which is
     *  what a search does - a row is otherwise obviously in the tab above it. */
    val domain: String? = null,
    @SerialName("condition_label") val conditionLabel: String? = null,
    val notes: String? = null,
    /**
     * Free labels somebody put on this copy: "big box", "needs a case".
     *
     * Names, not ids - the engine sends and accepts the words themselves, and a
     * tag that does not exist yet is made by using it. That is the point of a
     * tag as against a category: nobody has to agree on it first.
     */
    val tags: List<String> = emptyList(),
    val barcode: String? = null,
    val description: String? = null,
    val platform: Ref? = null,
    val category: Ref? = null,
    val developer: Ref? = null,
    val publisher: Ref? = null,
    val location: Place? = null,
    val cover: Cover? = null,
    // The raw values, for an editor that has to show what is set rather than
    // what it is called.
    val condition: String? = null,
    val status: String? = null,
    // Whether this account may change it. The server decides and says so; a
    // client that works it out from a role will disagree the moment membership
    // does something the client did not model.
    @SerialName("can_edit") val canEdit: Boolean = false,
    /**
     * Whether anybody can be asked what a copy is worth.
     *
     * The engine answers it from the sources it has enabled, so a price source
     * added later shows the valuation entry without this app being touched.
     */
    @SerialName("can_value") val canValue: Boolean = false,
    /**
     * And whether anybody is asked about *this* entry's branch.
     *
     * Sources are switched on per branch of the category tree and inherit
     * downward, so whether a lookup is worth offering depends on where the entry
     * is filed. This app offered the lookup on every entry, so one filed under a
     * branch nobody is asked about led to a screen that could only come back
     * empty.
     *
     * Defaults to **true**, unlike can_value: an older engine does not send it,
     * and an app that cannot tell should offer the lookup rather than hide it. A
     * button leading to "asked: nobody" is a smaller fault than a missing button
     * somebody cannot find.
     */
    @SerialName("can_look_up") val canLookUp: Boolean = true,
    /**
     * What a copy in this state is worth, when anybody has said.
     *
     * Matched to this entry's own completeness by the engine rather than sent as
     * six numbers: a loose disc and a boxed copy are worth very different money,
     * and the one that matters is the one on the shelf.
     */
    val valuation: Valuation? = null,
    /**
     * What was paid, and in what money.
     *
     * The entry's own currency: somebody who paid in kronor recorded kronor.
     * `acquiredShown` is the same figure converted, when there is a rate and it
     * differs - null otherwise, so a screen asks whether there is a second
     * figure rather than comparing two numbers and guessing.
     */
    @SerialName("acquired_price") val acquiredPrice: Double? = null,
    @SerialName("acquired_on") val acquiredOn: String? = null,
    val currency: String? = null,
    @SerialName("acquired_shown") val acquiredShown: ConvertedAmount? = null,
    /**
     * What it went for, when it went.
     *
     * The engine has sent all three since the sale columns were added and this
     * app decoded past them, so the chart could draw what a copy is worth and
     * never what this one actually fetched.
     *
     * The sale keeps its own currency: bought in kronor and sold in euros is
     * ordinary, and a screen comparing the two has to know they are two.
     */
    @SerialName("sold_price") val soldPrice: Double? = null,
    @SerialName("sold_on") val soldOn: String? = null,
    @SerialName("sold_currency") val soldCurrency: String? = null,
    @SerialName("last_modified") val lastModified: String? = null,
)

/** A list of places, named so the serializer is generated like every other. */
@Serializable
data class PlaceList(val data: List<Place>, val meta: Meta? = null)

/**
 * What a photograph is of.
 *
 * The engine's own list, in the order somebody photographing a boxed release
 * works through it. `UNIT` is the hardware itself: a motherboard is not a box
 * front.
 */
enum class ImageKind(val slug: String, val label: String) {
    BOX_FRONT("box_front", "Box front"),
    BOX_BACK("box_back", "Box back"),
    BOX_SPINE("box_spine", "Box spine"),
    MEDIA("media", "Media"),
    MANUAL("manual", "Manual"),
    EXTRAS("extras", "Extras"),
    SCREENSHOT("screenshot", "Screenshot"),
    UNIT("unit", "The unit itself"),
    OTHER("other", "Other");

    companion object {
        fun from(slug: String?): ImageKind = entries.firstOrNull { it.slug == slug } ?: OTHER
    }
}

@Serializable
data class ImageUrls(
    val thumb: String? = null,
    val display: String? = null,
    val original: String? = null,
)

/** A photograph attached to an entry. */
/** One observation of what a copy fetched, on a date. */
data class PricePoint(val amount: Double, val observedOn: String) {
    /**
     * The day as a number of days from 1970, for placing it on a timeline.
     *
     * `java.time` rather than a device formatter, and the engine's plain
     * `YYYY-MM-DD` is parsed as a `LocalDate` with no zone in it at all: a chart
     * whose x axis moves with the phone's locale or timezone is a chart that
     * cannot be compared with the same entry on the web.
     *
     * Null on anything unparseable rather than throwing - one bad row should
     * cost its own point, not the whole screen.
     */
    val day: Long?
        get() = try {
            java.time.LocalDate.parse(observedOn).toEpochDay()
        } catch (_: java.time.format.DateTimeParseException) {
            null
        }
}

/** What a copy in this condition fetches, as somebody observed it. */
@Serializable
data class Valuation(
    val amount: Double,
    val currency: String = "USD",
    /** Which condition, already matched to the entry by the engine. */
    val band: String,
    @SerialName("observed_on") val observedOn: String,
    /**
     * How much the number is worth believing.
     *
     * A price with no volume beside it is a guess wearing a decimal point:
     * $599.50 and "rare" says something quite different from $599.50 and
     * "3 sales per year". Both kept as the source worded them.
     */
    @SerialName("sales_count") val salesCount: Int? = null,
    @SerialName("volume_note") val volumeNote: String? = null,
    /**
     * The same amount in the money this instance shows, when there is a rate to
     * convert by.
     *
     * Absent when the instance shows what the source quoted, or when no rate
     * exists for the pair - and in that second case the figure above is still
     * dollars, which the screen has to admit rather than paper over.
     */
    val shown: ConvertedAmount? = null,
) {
    /** The band in words. `cib` is the only one whose slug is not the word. */
    val bandLabel: String get() = if (band == "cib") "complete" else band.replace('_', ' ')

    /** What to lead with: the converted figure where there is one. */
    val display: String get() = money(shown?.amount ?: amount, shown?.currency ?: currency)

    /**
     * What the source published, for the line underneath. Null when that is
     * already what is being shown, so a screen does not print one number twice.
     */
    val published: String? get() = if (shown == null) null else money(amount, currency)

    private fun money(amount: Double, currency: String): String =
        if (currency == "USD") "$" + "%.2f".format(amount) else "%s %.2f".format(currency, amount)
}

@Serializable
data class ConvertedAmount(
    val amount: Double,
    val currency: String,
    val rate: Double? = null,
)

@Serializable
data class ItemImage(
    val id: Int,
    val kind: String? = null,
    val caption: String? = null,
    /**
     * `official` or `personal`.
     *
     * The publisher's own artwork against somebody's photograph of their copy.
     * They answer different questions - what the release looked like new, and
     * what this copy is like now - and the engine has drawn the line since
     * item_images was written. This client was showing them in one strip.
     */
    val provenance: String? = null,
    @SerialName("is_primary") val isPrimary: Boolean = false,
    /**
     * `approved` or `pending`. The engine decides which on upload, from the
     * instance's own setting - a client that guessed would be wrong on half the
     * instances and would have to be told when the setting changed.
     */
    @SerialName("approval_state") val approvalState: String = "approved",
    /**
     * The three sizes, nested as the engine nests them.
     *
     * Read at the top level before this, where they are not - so every thumbnail
     * was null and every photo row drew nothing.
     */
    val urls: ImageUrls? = null,
) {
    val thumb: String? get() = urls?.thumb
    val display: String? get() = urls?.display

    val waiting: Boolean get() = approvalState == "pending"
}

@Serializable
data class ImageList(val data: List<ItemImage>, val meta: Meta? = null)

/**
 * What the engine says about a scanned code.
 *
 * `found` rather than an empty list meaning the same thing: nothing on the shelf
 * and a barcode the account cannot see are different situations, and only the
 * server can tell them apart.
 */
@Serializable
data class BarcodeResult(
    val barcode: String,
    val found: Boolean = false,
    val items: List<Item> = emptyList(),
)

/** A sign-in on some device. */
@Serializable
data class AppToken(
    val id: Int,
    val name: String? = null,
    /** The first few characters - enough to tell two apart, not to use. */
    val prefix: String? = null,
    /** `read` or `write`. */
    val scope: String? = null,
    val platform: String? = null,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("revoked_at") val revokedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
) {
    val revoked: Boolean get() = !revokedAt.isNullOrBlank()
}

@Serializable
data class AppTokenList(val data: List<AppToken> = emptyList(), val meta: Meta? = null)

/** A library somebody belongs to, and how. */
@Serializable
data class LibraryMembership(
    val id: Int,
    val name: String,
    val slug: String? = null,
    val access: String? = null,
    @SerialName("access_label") val accessLabel: String? = null,
    @SerialName("item_count") val itemCount: Int? = null,
    @SerialName("member_count") val memberCount: Int? = null,
    /** Who invited you, or offered you ownership. Only an invitation has one. */
    @SerialName("invited_by") val invitedBy: String? = null,
)

/**
 * The three lists a person's library access divides into, as the web client
 * divides them: what you have, what is waiting on you, and what is open.
 */
data class LibraryAccess(
    val mine: List<LibraryMembership> = emptyList(),
    val invitations: List<LibraryMembership> = emptyList(),
    val joinable: List<LibraryMembership> = emptyList(),
    val waiting: Int = 0,
)

/**
 * One kind of notification, and how somebody wants it.
 *
 * Two switches rather than one setting: in-app and by mail are separate
 * channels, and wanting a badge without an email is the ordinary case.
 */
@Serializable
data class NotificationPref(
    val kind: String,
    val label: String,
    val description: String? = null,
    @SerialName("in_app") val inApp: Boolean = false,
    @SerialName("by_mail") val byMail: Boolean = false,
    /**
     * Whether this account has ever said, as opposed to inheriting the default
     * for the kind. Not shown, but it is the difference between "off" and
     * "nobody has chosen", which only the server can tell apart.
     */
    val explicit: Boolean = false,
)

@Serializable
data class NotificationPrefList(
    val data: List<NotificationPref> = emptyList(),
    val meta: NotificationMeta? = null,
)

@Serializable
data class NotificationMeta(@SerialName("mail_enabled") val mailEnabled: Boolean = false)

/**
 * A picture a source offers.
 *
 * Identified by its position, because that is what the engine's `artwork`
 * parameter selects on - it walks the candidate's own images by index rather
 * than by anything in them.
 */
data class MetadataImage(
    val index: Int,
    val url: String,
    val kind: String? = null,
    /** Whether this entry already has it. */
    val alreadyHere: Boolean = false,
)

/** One choice offered by a `select` setting. */
@Serializable
data class SettingOption(val value: String, val label: String)

/**
 * One instance setting, as the engine describes it.
 *
 * The value is a `JsonElement` because it is whatever the setting is - a bool, a
 * number, a string - and read back through `kind`. A type per kind would mean
 * this app carrying the schema, which is the thing the engine deliberately sends
 * instead.
 */
@Serializable
data class Setting(
    val name: String,
    /** `bool`, `int`, `select`, `text`, `url` or `secret`. */
    val kind: String,
    val label: String,
    val help: String? = null,
    val value: JsonElement? = null,
    val options: List<SettingOption> = emptyList(),
    /** Absent for everything but a secret - the engine never sends one's value. */
    @SerialName("is_set") val isSet: Boolean? = null,
) {
    val boolValue: Boolean get() = (value as? JsonPrimitive)?.booleanOrNull ?: false
    val textValue: String get() = (value as? JsonPrimitive)?.content?.takeIf { it != "null" } ?: ""
}

/** A group of settings, as the engine groups them. */
@Serializable
data class SettingsSection(
    val key: String,
    val label: String,
    val help: String? = null,
    val fields: List<Setting> = emptyList(),
)

@Serializable
data class SettingsList(val data: List<SettingsSection>, val meta: Meta? = null)

/** The signed-in person. */
@Serializable
data class Profile(
    val id: Int,
    /**
     * What other people's library memberships point at. Not editable from a
     * profile page - the engine says so, and renaming one is a different job.
     */
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    val email: String? = null,
    @SerialName("email_verified") val emailVerified: Boolean = false,
    val role: String? = null,
    val avatar: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("last_login_at") val lastLoginAt: String? = null,
) {
    /** What to call them: the name they chose, or the one they sign in with. */
    val name: String get() = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: username

    /** One or two letters, for when there is no photograph. */
    val initials: String
        get() = name.split(" ").take(2).mapNotNull { it.firstOrNull() }
            .joinToString("").uppercase().ifEmpty { "?" }
}

/**
 * A candidate from a metadata source.
 *
 * Kept as the JSON it arrived as. The engine requires the candidate be sent back
 * "exactly as the search returned it", and every source decorates it
 * differently - modelling it would mean this app deciding which keys matter and
 * dropping the rest on the way back.
 */
data class MetadataCandidate(val raw: JsonObject, val id: Int) {
    private fun str(key: String): String? =
        (raw[key] as? JsonPrimitive)?.takeIf { it.isString || it.content.isNotBlank() }?.content

    val title: String get() = str("title") ?: "Untitled"
    val year: String? get() = str("year")?.takeIf { it.isNotBlank() && it != "null" }
    val providerLabel: String? get() = str("provider_label")

    /**
     * How many pictures this result offers.
     *
     * Counted from the candidate itself, which already carries them - so a list
     * can say which results have artwork without asking the server about each
     * one.
     */
    val imageCount: Int get() = (raw["images"] as? JsonArray)?.size ?: 0

    /**
     * How much this result actually knows.
     *
     * The keys with something in them, minus the ones that describe the result
     * rather than the release - a provider name is not a fact about the film.
     */
    val factCount: Int
        get() {
            val bookkeeping = setOf(
                "images", "provider", "provider_label", "provider_id",
                "expected_platform_id", "external_id", "id", "url", "cover_url",
            )
            return raw.entries.count { (key, value) ->
                if (key in bookkeeping) return@count false
                when (value) {
                    is JsonPrimitive -> value.content.isNotBlank() && value.content != "null"
                    is JsonArray -> value.isNotEmpty()
                    is JsonObject -> value.isNotEmpty()
                    else -> false
                }
            }
        }
}

/** One field a source offers, and what the entry says now. */
@Serializable
data class MetadataField(
    val field: String,
    val label: String,
    val value: String? = null,
    /**
     * What is already there. A field that would overwrite something is a
     * different decision from one filling a blank, and only the person can make
     * it.
     */
    val current: String? = null,
) {
    val wouldReplace: Boolean get() = !current.isNullOrBlank() && current != value
}

/** One end of a fitting: a card in a machine, or the machine it is in. */
@Serializable
data class ItemLink(
    @SerialName("link_id") val linkId: Int,
    val id: Int,
    val title: String,
    /** `installed_in`, `bundled_with`, and the rest the engine names. */
    val relation: String? = null,
    val note: String? = null,
)

/**
 * What an entry contains, and what contains it.
 *
 * Both directions in one answer, because "what is in this machine" and "what is
 * this card sitting in" are the same table read two ways - and a client with one
 * of them has half the picture.
 */
@Serializable
data class ItemLinks(
    val contains: List<ItemLink> = emptyList(),
    val inside: List<ItemLink> = emptyList(),
)

@Serializable
data class ItemLinksEnvelope(val data: ItemLinks, val meta: Meta? = null)

/**
 * How a list is ordered.
 *
 * Four of the fourteen the engine offers. Value, price, rating and the rest are
 * desk questions with a table behind them: a phone row shows a title, a machine
 * and a year, so a list sorted by something it cannot display is a setting that
 * looks broken.
 *
 * `ADDED` is the one a phone actually wants - somebody who has just catalogued
 * five things at a fair wants to see those five, and alphabetical buries them.
 */
enum class SortOrder(val slug: String, val label: String) {
    TITLE("title", "Title"),
    ADDED("added", "Recently added"),
    UPDATED("updated", "Recently changed"),
    YEAR("year", "Year"),
}

/**
 * A machine, or a format - what an entry is *on*.
 *
 * Chosen before the category, because the tree hangs off it: "PC › Software ›
 * Games › Action" and "Amiga › Software › Games › Action" are different branches
 * of different platforms with the same shape.
 */
@Serializable
data class Platform(
    val id: Int,
    val name: String,
    val slug: String? = null,
    /**
     * Which sections this machine takes part in - Blu-ray is video, the C64 is
     * software and hardware.
     *
     * The engine has sent this on every platform for a long time and this app
     * dropped it, so a picker meant to narrow a choice offered every machine on
     * the shelf: "add a movie" listed the Amiga.
     *
     * Nullable rather than an empty default, because an older engine did not
     * send it and "the answer did not arrive" has to stay tellable apart from
     * "this platform is in no section". Both end up offering the platform,
     * which is the safe direction: a filter that cannot narrow shows everything
     * rather than nothing.
     */
    val domains: List<String>? = null,
) {
    /**
     * Is this machine part of that section?
     *
     * A platform declaring no sections at all is kept: that is a row somebody
     * added by hand without saying, and hiding it would make their own machine
     * vanish from the form with no way to tell why. The same rule the web
     * client applies, deliberately - a platform offered in one client and
     * hidden in the other is a difference somebody has to work out for
     * themselves.
     */
    fun belongsTo(domain: Domain): Boolean {
        // Read into a local first. A smart cast off a property would work here
        // and is one refactor away from not - a `val` that grows a getter, or a
        // move out of this module, and the null check stops narrowing anything.
        val declared = domains
        return declared.isNullOrEmpty() || declared.contains(domain.slug)
    }
}

@Serializable
data class PlatformList(val data: List<Platform>, val meta: Meta? = null)

/**
 * A branch of the tree, for the picker on the new-entry form.
 *
 * Carries its own `platform_id` and `domain`, which is what makes one picker do
 * the work of three: choosing "PC › Software › Games › Action" has already said
 * which machine and which section, so the form does not have to ask again and
 * cannot be given an inconsistent answer.
 */
@Serializable
data class Category(
    val id: Int,
    val name: String,
    /** The full branch, as a person reads it. */
    val path: String? = null,
    /** Which branch this hangs from, used to tell a heading from a leaf. */
    @SerialName("parent_id") val parentId: Int? = null,
    val domain: String? = null,
    val role: String? = null,
    @SerialName("platform_id") val platformId: Int? = null,
    @SerialName("library_id") val libraryId: Int? = null,
) {
    val label: String get() = path?.takeIf { it.isNotBlank() } ?: name
}

@Serializable
data class CategoryList(val data: List<Category>, val meta: Meta? = null)

/**
 * The four sections the browser offers.
 *
 * The same four the web client has, and the same words: somebody moving between
 * the two should not have to learn a second vocabulary for one shelf.
 */
enum class Domain(val slug: String, val title: String) {
    SOFTWARE("software", "Software"),
    HARDWARE("hardware", "Hardware"),
    VIDEO("video", "Video"),
    AUDIO("audio", "Audio"),
}


/**
 * An account, as an administrator sees it.
 *
 * Read-only here. Making an account, changing a role and setting per-library
 * access each want a form and carry consequences somebody should be sitting down
 * for. A phone is a good place to find out who has an account and whether it is
 * switched on - the question you have when somebody says they cannot get in.
 */
@Serializable
data class AdminUser(
    val id: Int,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    val email: String? = null,
    val role: String? = null,
    @SerialName("is_active") val isActive: Boolean? = null,
    @SerialName("last_login_at") val lastLoginAt: String? = null,
    @SerialName("signs_in_via") val signsInVia: String? = null,
) {
    /** What somebody calls themselves if they have said, the account name otherwise. */
    val shownName: String
        get() = displayName?.trim().takeUnless { it.isNullOrEmpty() } ?: username
}

@Serializable
data class AdminUserList(val data: List<AdminUser>, val meta: Meta? = null)

/**
 * What the instance is doing, for the statistics screen.
 *
 * A subset of `/admin/system-status`. The web page also draws a request
 * timeline, the slowest routes and a breakdown by client; those are tables to
 * read across and a phone is the wrong shape for them.
 */
@Serializable
data class InstanceStatus(
    @SerialName("app_version") val appVersion: String? = null,
    @SerialName("server_time") val serverTime: String? = null,
    val php: Php? = null,
    val system: SystemInfo? = null,
    val database: DatabaseInfo? = null,
    val requests: Requests? = null,
) {
    @Serializable
    data class Php(
        val version: String? = null,
        @SerialName("memory_limit") val memoryLimit: String? = null,
        @SerialName("memory_used_mb") val memoryUsedMb: Double? = null,
        @SerialName("memory_peak_mb") val memoryPeakMb: Double? = null,
        @SerialName("opcache_enabled") val opcacheEnabled: Boolean? = null,
    )

    @Serializable
    data class SystemInfo(
        @SerialName("disk_free_gb") val diskFreeGb: Double? = null,
        @SerialName("disk_total_gb") val diskTotalGb: Double? = null,
        @SerialName("disk_used_pct") val diskUsedPct: Double? = null,
        /**
         * `{"1min": 0.27, "5min": 0.06, "15min": 0.02}`, not an array - checked
         * against the running engine. Declared as a list this would have thrown
         * on every load, and the screen would have reported "that did not work"
         * about an answer it got.
         */
        @SerialName("load_average") val loadAverage: Map<String, Double>? = null,
    )

    @Serializable
    data class DatabaseInfo(
        @SerialName("size_mb") val sizeMb: Double? = null,
        @SerialName("item_count") val itemCount: Int? = null,
        val tables: Int? = null,
    )

    @Serializable
    data class Requests(
        val total: Int? = null,
        @SerialName("avg_ms") val avgMs: Double? = null,
        @SerialName("window_hours") val windowHours: Int? = null,
    )
}

@Serializable
data class InstanceStatusEnvelope(val data: InstanceStatus, val meta: Meta? = null)


/**
 * One line in the instance log.
 *
 * `severity` is a syslog number - 0 emergency to 7 debug - and the engine sends
 * the word beside it, so this keeps no table of its own. Two places holding one
 * mapping is how they come to disagree.
 *
 * `actor` and `subject` are **objects**, not names. iOS declared the first a
 * String and its logs screen refused every page; the payload check in
 * tests/payloads.php exists because of it.
 */
@Serializable
data class LogLine(
    val id: Int,
    val channel: String? = null,
    val severity: Int? = null,
    @SerialName("severity_label") val severityLabel: String? = null,
    val event: String? = null,
    val message: String? = null,
    val actor: Ref? = null,
    val subject: LogSubject? = null,
    val ip: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
) {
    /**
     * Warning and worse, which is what a coloured line is for. Below that a log
     * is a record rather than a problem, and colouring every line would make the
     * ones that matter no easier to find.
     */
    val isTrouble: Boolean get() = (severity ?: 7) <= 4
}

/** What a line was done to - `{"type": "user", "id": 4}`. Its own type because
 *  `type` is a word rather than a name, and a Ref would have called it one. */
@Serializable
data class LogSubject(val type: String? = null, val id: Int? = null)

/**
 * A page of the log, with the meta that says which channels exist and how many
 * lines each holds - which is what lets a filter be offered without asking twice.
 */
@Serializable
data class LogPage(val data: List<LogLine>, val meta: LogMeta? = null)

@Serializable
data class LogMeta(
    val channel: String? = null,
    val channels: Map<String, Int>? = null,
    @SerialName("retention_days") val retentionDays: Int? = null,
)


/**
 * Something that happened: an invitation answered, a photograph approved, an
 * account changed.
 *
 * `subject` is the line to show and `body` is the detail under it - both may be
 * absent, because some kinds carry everything in the subject. `about` names what
 * it concerns, and `linkPath` is where to go, which this app does not follow
 * yet: the paths are the web client's routes and a phone has its own screens.
 */
@Serializable
data class Notice(
    val id: Int,
    val kind: String? = null,
    val subject: String? = null,
    val body: String? = null,
    @SerialName("link_path") val linkPath: String? = null,
    val about: String? = null,
    val read: Boolean = false,
    @SerialName("read_at") val readAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
) {
    /** The line to show. `kind` is the fallback so a notice is never blank. */
    val line: String get() = subject?.takeIf { it.isNotBlank() } ?: kind.orEmpty()
}

/** A page of notices, with how many are unread. */
@Serializable
data class NoticePage(val data: List<Notice> = emptyList(), val meta: NoticeMeta? = null)

@Serializable
data class NoticeMeta(val unread: Int = 0, val cursor: String? = null)

/**
 * A label somebody put on an entry: "big box", "needs a case", "lend to Erik".
 *
 * Per library, and free-form on purpose - a tag is what a category is not, and
 * the point is that nobody has to agree on it in advance.
 */
@Serializable
data class Tag(val id: Int, val name: String, val slug: String? = null)

@Serializable
data class TagList(val data: List<Tag> = emptyList())


/**
 * One price somebody saw, on a day, for a condition.
 *
 * `amount` is a String because the engine is not consistent: creating one
 * answers `"400.00"` and listing them answers `400`. Decoding it as text takes
 * either, and [value] parses it once for anything that needs a number - which is
 * cheaper than making the server change under a client that already works.
 */
@Serializable
data class PriceObservation(
    val id: Int,
    val amount: String? = null,
    val currency: String? = null,
    val band: String? = null,
    @SerialName("observed_on") val observedOn: String? = null,
    val source: String? = null,
) {
    val value: Double get() = amount?.toDoubleOrNull() ?: 0.0

    /** Typed by a person, as against fetched from a price source. */
    val isManual: Boolean get() = (source ?: "manual") == "manual"
}

@Serializable
data class PriceObservationList(val data: List<PriceObservation> = emptyList())


/**
 * Somebody on a library, and what they may do with it.
 *
 * `status` is `pending` until they answer. The engine refuses to change the
 * access of somebody who has not accepted - "That person has not accepted yet,
 * so there is nothing to change" - so a screen has to show the difference rather
 * than offer a control that will be refused.
 */
@Serializable
data class LibraryMember(
    @SerialName("user_id") val userId: Int,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    val access: String,
    val status: String? = null,
    @SerialName("granted_at") val grantedAt: String? = null,
) {
    val name: String get() = displayName?.takeIf { it.isNotBlank() } ?: username
    val hasAccepted: Boolean get() = (status ?: "accepted") == "accepted"
    val isOwner: Boolean get() = access == "owner"
}

@Serializable
data class LibraryMemberList(val data: List<LibraryMember> = emptyList())

/** An account that could be invited: id, name, nothing else. */
@Serializable
data class DirectoryPerson(
    val id: Int,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
) {
    val name: String get() = displayName?.takeIf { it.isNotBlank() } ?: username
}

@Serializable
data class DirectoryList(val data: List<DirectoryPerson> = emptyList())

@Serializable
data class AnalyticsData(
    val inventory: List<TimeSeriesPoint> = emptyList(),
    val value: List<TimeSeriesPoint> = emptyList(),
    val status: List<StatusTrendPoint> = emptyList(),
    val totals: AnalyticsTotals = AnalyticsTotals(),
    val currency: String = "",
)

@Serializable
data class TimeSeriesPoint(
    val month: String = "",
    val total: Int = 0,
    val value: Double = 0.0,
)

@Serializable
data class StatusTrendPoint(
    val month: String = "",
    val owned: Int = 0,
    val wishlist: Int = 0,
    val sold: Int = 0,
)

@Serializable
data class AnalyticsTotals(
    val items: Int = 0,
    val owned: Int = 0,
    val wishlist: Int = 0,
    val sold: Int = 0,
    val total_spend: Double? = null,
    val total_value: Double? = null,
)

@Serializable
data class AnalyticsEnvelope(val data: AnalyticsData, val meta: Meta? = null)
