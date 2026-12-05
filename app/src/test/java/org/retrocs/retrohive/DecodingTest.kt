package org.retrocs.retrohive

import org.retrocs.retrohive.data.*
import org.retrocs.retrohive.net.ApiClient
import org.junit.Assert.*
import org.junit.Test

/**
 * Decoding, against JSON captured from a live server.
 *
 * These payloads are not invented. They were taken from a running RetroHive at
 * /api/v1/items, trimmed, and pasted here - which is the only way a fixture can
 * disagree with the code. One written from the same understanding as the code
 * always agrees with it and proves nothing.
 *
 * The same checks the iOS client makes, on purpose: if one client's idea of the
 * server drifts, the difference should show up as a failing test rather than as
 * two apps behaving differently.
 */
class DecodingTest {

    private val json = ApiClient.json

    @Test
    fun `an item from a live response`() {
        val text = """
        {"id":2,"title":"Amiga 2000","subtitle":null,"sort_title":null,
         "library":{"id":1,"name":"My Private Library","slug":"my-private-library","color":"#cba6f7"},
         "platform":{"id":82,"name":"Amiga","slug":"amiga","color":"#f38ba8"},
         "model":{"id":102,"name":"Amiga 2000","slug":"amiga-2000"},
         "domain":"hardware","kind":"machine","kind_label":"Machine",
         "category":{"id":337,"name":"Computers","slug":"amiga-computers"},
         "developer":{"id":170,"name":"Commodore","slug":"commodore","website":null,"logo":null},
         "publisher":null,"release_year":1987,"release_date":null,
         "condition":"unknown","condition_label":"Not graded",
         "location":{"id":3,"name":"Book Shelf 1","path":"Retroway 22 › Basement › Book Shelf 1"},
         "status":"owned","status_label":"Owned","is_wishlist":false,
         "notes":null,"description":null,"image_count":0,
         "cover":{"thumb":null,"display":null,"source":null},
         "updated_at":"2026-08-02T05:44:25Z","can_edit":true}
        """.trimIndent()

        val item = json.decodeFromString<Item>(text)
        assertEquals(2, item.id)
        assertEquals("Amiga 2000", item.title)
        assertEquals("Amiga", item.platform?.name)
        assertEquals("Commodore", item.developer?.name)
        assertEquals(1987, item.releaseYear)
        assertEquals("Not graded", item.conditionLabel)
        assertEquals("Retroway 22 › Basement › Book Shelf 1", item.location?.path)
        // Absent rather than empty: the screen skips a field with no answer, and
        // it can only do that if a null arrives as null.
        assertNull(item.subtitle)
        assertNull(item.publisher)
    }

    /**
     * The server knows far more about an entry than this app reads.
     *
     * Every field it does not name has to be ignored rather than refused - an app
     * that stops decoding because the server grew a column is an app that breaks
     * on somebody else's release day.
     */
    @Test
    fun `unknown fields are ignored`() {
        val text = """
        {"id":9,"title":"Deluxe Paint IV","something_new":{"deep":[1,2,3]},
         "specs":[{"label":"Processor","value":"68000"}],"copies":4}
        """.trimIndent()
        assertEquals("Deluxe Paint IV", json.decodeFromString<Item>(text).title)
    }

    @Test
    fun `a page of items, with its paging`() {
        val text = """
        {"data":[{"id":1,"title":"Turrican"},{"id":2,"title":"Katakis"}],
         "meta":{"page":2,"pages":5,"total":183}}
        """.trimIndent()
        val list = json.decodeFromString<ItemList>(text)
        assertEquals(2, list.data.size)
        assertEquals(5, list.meta?.pages)
        assertEquals(183, list.meta?.total)
    }

    /**
     * A response with no meta at all still decodes.
     *
     * GET /libraries sends none, and a field that is not optional enough fails
     * the whole call.
     */
    @Test
    fun `libraries arrive without meta`() {
        val text = """
        {"data":[{"id":1,"name":"My Private Library","slug":"my-private-library"}]}
        """.trimIndent()
        val list = json.decodeFromString<LibraryList>(text)
        assertEquals("My Private Library", list.data.first().name)
        assertNull(list.meta)
    }

    @Test
    fun `a sign-in response`() {
        val text = """
        {"data":{"token":"abc123","token_id":7,"token_type":"Bearer","scope":"read",
                 "expires_at":null,
                 "user":{"id":1,"username":"frossmant","display_name":"Tommy",
                         "role":"admin","is_admin":true,"can_edit":true,"libraries":[]}}}
        """.trimIndent()
        val envelope = json.decodeFromString<Envelope<LoginResponse>>(text)
        assertEquals("abc123", envelope.data.token)
        assertEquals("Tommy", envelope.data.user.name)
    }

    /** An account with no display name falls back to the username. */
    @Test
    fun `display name falls back`() {
        val text = """{"id":2,"username":"retroadm","display_name":null,"is_admin":false}"""
        assertEquals("retroadm", json.decodeFromString<LoginResponse.User>(text).name)
    }

    /**
     * What a sign-in sends, including the scope it must not forget.
     *
     * Asserts the *encoded body*, not the value on the type. That distinction is
     * why this caught a real bug: `scope` had a default, kotlinx.serialization
     * does not encode defaults, and the field was dropped from the request
     * entirely - which the server reads as write. A test reading
     * `request.scope` would have said "read" and proved nothing.
     */
    @Test
    fun `a sign-in request carries its scope`() {
        val body = json.encodeToString(
            LoginRequest.serializer(),
            LoginRequest("frossmant", "hunter22222", "Pixel 8", "write")
        )
        assertTrue(body.contains("\"device_name\":\"Pixel 8\""))
        assertTrue(body.contains("\"scope\":\"write\""))
    }

    /** An entry says whether this account may change it. */
    @Test
    fun `can_edit is decoded`() {
        val yes = json.decodeFromString<Item>("""{"id":1,"title":"Turrican","can_edit":true}""")
        val no  = json.decodeFromString<Item>("""{"id":2,"title":"Katakis","can_edit":false}""")
        // Absent means no. A client that assumes it may edit will offer a button
        // the save then refuses.
        val absent = json.decodeFromString<Item>("""{"id":3,"title":"Deluxe Paint"}""")
        assertTrue(yes.canEdit)
        assertFalse(no.canEdit)
        assertFalse(absent.canEdit)
    }

    /** The raw grade, not the label, so an editor can show what is set. */
    @Test
    fun `condition and status decode to their slugs`() {
        val item = json.decodeFromString<Item>(
            """{"id":4,"title":"Doom","condition":"near_mint","status":"wishlist"}"""
        )
        assertEquals(Condition.NEAR_MINT, Condition.from(item.condition))
        assertEquals(Status.WISHLIST, Status.from(item.status))
        // An unknown value falls back rather than throwing: the server may grow
        // a grade before this app has heard of it.
        assertEquals(Condition.UNKNOWN, Condition.from("pristine"))
        assertEquals(Status.OWNED, Status.from(null))
    }

    @Test
    fun `the server's own refusal`() {
        val text = """
        {"error":{"code":"invalid_credentials",
                  "message":"That username and password do not match."}}
        """.trimIndent()
        val error = json.decodeFromString<ApiErrorBody>(text)
        assertEquals("That username and password do not match.", error.error.message)
    }

    /** A stock cover is told apart from a photograph. */
    @Test
    fun `a stock cover is marked`() {
        val text = """
        {"id":3,"title":"Katakis",
         "cover":{"thumb":"https://x/t.webp","display":"https://x/d.webp","source":"stock"}}
        """.trimIndent()
        assertTrue(json.decodeFromString<Item>(text).cover?.isStock == true)
    }

    @Test
    fun `an own photo is not marked stock`() {
        val text = """
        {"id":4,"title":"Turrican",
         "cover":{"thumb":"https://x/t.jpg","display":"https://x/d.jpg","source":"photo"}}
        """.trimIndent()
        assertFalse(json.decodeFromString<Item>(text).cover?.isStock == true)
    }

    /** What somebody types, turned into the API root. */
    @Test
    fun `addresses are normalised`() {
        val cases = listOf(
            "retrohive.example" to "https://retrohive.example/api/v1",
            "https://retrohive.example" to "https://retrohive.example/api/v1",
            "https://retrohive.example/" to "https://retrohive.example/api/v1",
            "http://192.168.1.10:8080" to null,
            "http://retrohive.example" to null,
            "http://10.0.2.2:8080" to null,
            "https://retrohive.example?name=value" to null,
            // Somebody who pasted the API address rather than the instance one.
            "https://retrohive.example/api/v1" to "https://retrohive.example/api/v1",
            "  retrohive.example  " to "https://retrohive.example/api/v1",
            "" to null,
            "   " to null,
        )
        for ((typed, expected) in cases) {
            assertEquals("for input \"$typed\"", expected, ApiClient.apiRoot(typed, allowEmulatorHttp = false))
        }
    }

    @Test
    fun `debug HTTP is limited to the emulator host`() {
        assertEquals(
            "http://10.0.2.2:8080/api/v1",
            ApiClient.apiRoot("http://10.0.2.2:8080", allowEmulatorHttp = true),
        )
        assertEquals(null, ApiClient.apiRoot("http://10.0.2.2.example", allowEmulatorHttp = true))
        assertEquals(null, ApiClient.apiRoot("http://10.0.2.2@example.com", allowEmulatorHttp = true))
    }

    /**
     * Whether the lookup is worth offering, per entry.
     *
     * Defaulted to true rather than false: an engine too old to say leaves the
     * button offered, because not knowing is not a reason to take a control
     * away. An engine that says no hides it.
     */
    @Test
    fun `an entry says whether anybody would answer a lookup`() {
        val said = json.decodeFromString(Envelope.serializer(Item.serializer()),
            """{"data":{"id":1,"title":"Superfrog","can_value":true,"can_look_up":false}}""").data
        assertEquals(false, said.canLookUp)

        val older = json.decodeFromString(Envelope.serializer(Item.serializer()),
            """{"data":{"id":1,"title":"Superfrog","can_value":true}}""").data
        assertEquals(true, older.canLookUp)
    }

    /**
     * A platform list as the engine sends it, `domains` included.
     *
     * Taken from /api/v1/platforms, which has carried this field since the
     * manage screen needed it. This app dropped it on the floor until now, so
     * the check is that it arrives - a filter reading a field that decodes to
     * null narrows nothing and looks exactly like no filter at all.
     */
    @Test
    fun `a platform carries the sections it belongs to`() {
        val text = """
        {"data":[
          {"id":82,"name":"Amiga","slug":"amiga","manufacturer":"Commodore",
           "vendor_id":170,"year_introduced":1985,"color":"#f38ba8",
           "description":null,"item_count":41,"domains":["software","hardware"]},
          {"id":91,"name":"Blu-ray","slug":"blu-ray","manufacturer":null,
           "vendor_id":null,"year_introduced":2006,"color":null,
           "description":null,"item_count":12,"domains":["video"]}
        ]}
        """.trimIndent()
        val rows = json.decodeFromString(PlatformList.serializer(), text).data
        assertEquals(listOf("software", "hardware"), rows.first().domains)
        assertEquals(listOf("video"), rows.last().domains)
    }

    /**
     * The rule the pickers apply, and the two states that must stay apart.
     *
     * "Add a movie" offered the C64 because nothing here narrowed the list. It
     * does now - but a platform that names no section, and one from an engine
     * that does not send the field at all, both stay offered. Hiding either
     * would make somebody's own machine vanish from the form with no way to
     * tell why.
     */
    @Test
    fun `a platform belongs to the sections it names`() {
        val text = """
        {"data":[
          {"id":1,"name":"Amiga","slug":"amiga","domains":["software","hardware"]},
          {"id":2,"name":"Blu-ray","slug":"blu-ray","domains":["video"]},
          {"id":3,"name":"Hand-added","slug":"hand-added","domains":[]},
          {"id":4,"name":"Older engine","slug":"older-engine"}
        ]}
        """.trimIndent()
        val rows = json.decodeFromString(PlatformList.serializer(), text).data

        assertEquals(listOf(2, 3, 4), rows.filter { it.belongsTo(Domain.VIDEO) }.map { it.id })
        assertEquals(listOf(1, 3, 4), rows.filter { it.belongsTo(Domain.SOFTWARE) }.map { it.id })
        assertEquals(listOf(1, 3, 4), rows.filter { it.belongsTo(Domain.HARDWARE) }.map { it.id })
        // Nothing declares audio, so only the two that decline to say.
        assertEquals(listOf(3, 4), rows.filter { it.belongsTo(Domain.AUDIO) }.map { it.id })
    }
}
