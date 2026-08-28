package org.retrocs.retrohive.ui

import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.retrocs.retrohive.BuildConfig
import org.retrocs.retrohive.RetroHiveApp
import org.retrocs.retrohive.data.Domain
import org.retrocs.retrohive.data.Library
import org.retrocs.retrohive.data.Platform
import org.retrocs.retrohive.data.Profile
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.data.SortOrder
import org.retrocs.retrohive.data.Status

/**
 * Sign in, or browse.
 *
 * Four sections behind a bottom bar, one entry behind a tap, and a large title
 * above - the same shape as the iOS client, which is the point: two apps that do
 * the same thing should not be two things to learn.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Clear the notification badge when the app is opened.
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancelAll()
        val session = Session(applicationContext)
        setContent {
            LaunchedEffect(session.isSignedIn) {
                if (session.isSignedIn) {
                    session.syncTheme()
                }
            }
            // The chosen flavour, held here so choosing one redraws the whole
            // app rather than only the screen that changed it.
            var flavour by remember { mutableStateOf(Flavour.from(session.flavourSlug)) }
            RetroHiveTheme(flavour) {
                // `background`, not the default `surface`.
                //
                // A bare Surface takes `colorScheme.surface`, which in these
                // palettes is the colour of a *card* rather than the page - so
                // the whole app would sit one shade off, and the difference
                // between a card and what it sits on would vanish.
                Surface(color = MaterialTheme.colorScheme.background) {
                    var signedIn by remember { mutableStateOf(session.isSignedIn) }
                    // Bumped when the instance changes, so everything below
                    // rebuilds against the new one - a browser still holding the
                    // last server's libraries would ask this one about shelves it
                    // has never heard of.
                    var serverTick by remember { mutableStateOf(0) }
                    if (signedIn) {
                        Browser(
                            session,
                            serverTick = serverTick,
                            onFlavourChanged = { flavour = Flavour.from(session.flavourSlug) },
                            onSignOut = {
                                session.signOut()
                                // Not necessarily out: signing out of one of
                                // three lands on another, and the sign-in screen
                                // would be wrong.
                                signedIn = session.isSignedIn
                                serverTick++
                            },
                            onUseServer = { server ->
                                session.use(server)
                                signedIn = session.isSignedIn
                                serverTick++
                            },
                            onForgetServer = { server ->
                                session.forget(server)
                                signedIn = session.isSignedIn
                                serverTick++
                            },
                            onAddServer = { signedIn = false },
                            // The engine rejected the credential. The session has
                            // already been cleared where that was noticed; this
                            // is the shell catching up, so the next frame is the
                            // sign-in screen rather than a list that cannot load.
                            onSignedOut = { signedIn = false },
                        )
                    } else {
                        SignInScreen(session) { signedIn = true }
                    }
                }
            }
        }
    }
}

private fun icon(domain: Domain): ImageVector = when (domain) {
    Domain.SOFTWARE -> Icons.Filled.Games
    Domain.HARDWARE -> Icons.Filled.Memory
    Domain.VIDEO -> Icons.Filled.Movie
    Domain.AUDIO -> Icons.Filled.MusicNote
}

/**
 * A section label inside a menu.
 *
 * Material's DropdownMenu has no notion of one, so this is a text row that is not
 * an item - deliberately not a DropdownMenuItem, which would be pressable and do
 * nothing.
 */
@Composable
private fun MenuHeading(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp),
    )
}

// TopAppBar and its large form are still experimental in Material3 1.2.x. Opted
// into rather than avoided: the alternative is drawing a bar by hand, which is
// more code to own for the same result.
//
// On `Browser`, which draws the bar - it was left stranded above `MenuHeading`
// when that was inserted between the annotation and the function it belonged to.
// An annotation is attached to whatever follows it, so moving a function in
// front of one silently reassigns it.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Browser(
    session: Session,
    onSignOut: () -> Unit,
    onSignedOut: () -> Unit = {},
    /** Changes when the instance does, so this rebuilds against the new one. */
    serverTick: Int = 0,
    onFlavourChanged: () -> Unit = {},
    onUseServer: (Session.Server) -> Unit = {},
    onForgetServer: (Session.Server) -> Unit = {},
    onAddServer: () -> Unit = {},
) {
    val nav = rememberNavController()
    var domain by remember { mutableStateOf(Domain.SOFTWARE) }
    var menuOpen by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    /**
     * Bumped when a library's own settings change, so the list is read again.
     *
     * The fetch is keyed on the instance, which is right for switching servers
     * and wrong for a rename: the switcher would keep showing the old name until
     * the app was restarted, which reads as a save that did not happen.
     */
    var libraryTick by remember { mutableStateOf(0) }

    // The library, held here rather than in each tab.
    //
    // Every tab used to fetch the whole list for itself - three requests for an
    // answer that does not differ between them, and three chances for the four
    // sections to disagree about which shelf is in front.
    var libraries by remember { mutableStateOf<List<Library>>(emptyList()) }
    var libraryId by remember { mutableStateOf<Int?>(null) }
    // Bumped when an edit is saved, so the screens behind it ask again rather
    // than showing what they were drawn with.
    var savedTick by remember { mutableStateOf(0) }
    var wishlist by remember { mutableStateOf(false) }
    /** The same question as Wanted - "not on the shelf" - and the same shape. */
    var sold by remember { mutableStateOf(false) }
    // Fetched once per signed-in account, for the avatar in the bar. The menu had
    // a username and no face, which on a shelf several people write to is the
    // wrong half of the answer.
    var profile by remember { mutableStateOf<Profile?>(null) }
    var sort by remember { mutableStateOf(SortOrder.TITLE) }
    // Reset per section rather than carried: "Amiga" means nothing on the Video
    // tab, so a filter set on one would empty another.
    var platform by remember(domain) { mutableStateOf<String?>(null) }
    var platforms by remember(domain) { mutableStateOf<List<Platform>>(emptyList()) }
    var platformOpen by remember { mutableStateOf(false) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    var tagFilterOpen by remember { mutableStateOf(false) }
    var allTags by remember(domain) { mutableStateOf<List<org.retrocs.retrohive.data.Tag>>(emptyList()) }
    // What the scanner last read, and who asked for it. Held here because the
    // scanner is a destination rather than a sheet - a screen navigates away to
    // it and the answer has to survive coming back.
    var scannedForBrowse by remember { mutableStateOf<String?>(null) }
    var scannedForForm by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(session.accountName, serverTick) {
        val client = session.client()
        profile = if (client == null) null else runCatching {
            withContext(Dispatchers.IO) { client.profile() }
        }.getOrNull()
    }

    // Keyed on the instance, not on Unit: switching servers has to fetch the new
    // one's shelves, and a list left over from the last would name libraries this
    // server has never heard of.
    LaunchedEffect(serverTick, libraryTick) {
        libraries = runCatching {
            withContext(Dispatchers.IO) { session.client()?.libraries() ?: emptyList() }
        }.getOrDefault(emptyList())
        // A library id belongs to one instance. Kept across a switch it names a
        // shelf the new server has never heard of, which reads as an empty
        // catalogue rather than as the wrong question.
        if (libraryId == null || libraries.none { it.id == libraryId }) {
            libraryId = libraries.firstOrNull()?.id
        }
    }

    LaunchedEffect(serverTick, libraryTick) {
        allTags = runCatching {
            withContext(Dispatchers.IO) { session.client()?.tags(libraryId) ?: emptyList() }
        }.getOrDefault(emptyList())
    }

    Scaffold(
        topBar = {
            LargeTopAppBar(
                // The heading says which list this is, because the whole screen
                // changes meaning and a heart in the bar is easy to miss.
                title = {
                    Text(
                        if (wishlist) "${domain.title} · Wanted"
                        else if (sold) "${domain.title} · Sold"
                        else domain.title
                    )
                },
                navigationIcon = {
                    // Who you are, then which instance, then which shelf - the
                    // three "where am I" questions, in the leading slot as on
                    // iOS.
                    //
                    // The wordmark that was here is gone: it said which app this
                    // is, which nobody holding it needs told, and it pushed the
                    // account menu to the far end of a crowded row.
                    Row {
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Avatar(profile?.avatar, profile?.initials ?: "?", 28.dp)
                            }
                            DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                                MenuHeading("You")
                                DropdownMenuItem(
                                    text = { Text("Profile") },
                                    leadingIcon = { Icon(Icons.Filled.Person, null) },
                                    onClick = { menuOpen = false; nav.navigate("profile") },
                                )
                                DropdownMenuItem(
                                    text = { Text("Notices") },
                                    leadingIcon = { Icon(Icons.Filled.Inbox, null) },
                                    onClick = { menuOpen = false; nav.navigate("notices") },
                                )
                                DropdownMenuItem(
                                    text = { Text("Notifications") },
                                    leadingIcon = { Icon(Icons.Filled.Notifications, null) },
                                    onClick = { menuOpen = false; nav.navigate("notifications") },
                                )
                                DropdownMenuItem(
                                    text = { Text("Library access") },
                                    leadingIcon = { Icon(Icons.Filled.LibraryBooks, null) },
                                    onClick = { menuOpen = false; nav.navigate("access") },
                                )
                                DropdownMenuItem(
                                    text = { Text("App access") },
                                    leadingIcon = { Icon(Icons.Filled.Key, null) },
                                    onClick = { menuOpen = false; nav.navigate("tokens") },
                                )

                                // The instance, where the account is.
                                //
                                // This was an icon of its own in the bar - a
                                // server rack next to a filter and a plus, which
                                // is three unrelated questions in one row. Which
                                // instance you are signed in to is a fact about
                                // the account, and it belongs beside it: one
                                // menu, headed sections, the same shape the rest
                                // of this menu already had.
                                //
                                // It also bought the row back a slot, which is
                                // what a third filter needed.
                                HorizontalDivider()
                                MenuHeading("Instance")
                                session.servers.forEach { server ->
                                    DropdownMenuItem(
                                        text = { Text(server.label) },
                                        leadingIcon = {
                                            if (server.id == session.currentServerId) {
                                                Icon(Icons.Filled.Check, contentDescription = null)
                                            }
                                        },
                                        onClick = { menuOpen = false; onUseServer(server) },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Add an instance") },
                                    leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                                    onClick = { menuOpen = false; onAddServer() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Tags") },
                                    leadingIcon = { Icon(Icons.Filled.Label, contentDescription = null) },
                                    onClick = { menuOpen = false; nav.navigate("tags") },
                                )
                                // Removing is only offered when there is another
                                // to fall back to: forgetting the only instance
                                // leaves the app signed in to nothing, with no
                                // way back except typing the address again.
                                if (session.servers.size > 1) {
                                    session.servers.forEach { server ->
                                        DropdownMenuItem(
                                            text = {
                                                Text("Remove ${server.label}",
                                                     color = MaterialTheme.colorScheme.error)
                                            },
                                            onClick = { menuOpen = false; onForgetServer(server) },
                                        )
                                    }
                                }

                                HorizontalDivider()
                                MenuHeading("This app")
                                // Which build is on the phone.
                                //
                                // Nothing here said, and the cost of that is
                                // real: a change made, packaged and reported as
                                // done looks identical to one that was never
                                // installed, and the only way to tell them apart
                                // was to hunt for a control that should have
                                // moved.
                                //
                                // From BuildConfig, which takes versionCode from
                                // the BUILDNUMBER file - a number typed in here
                                // would drift from the one that was built.
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "RetroHive ${BuildConfig.VERSION_NAME} " +
                                                "(build ${BuildConfig.VERSION_CODE})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    enabled = false,
                                    onClick = {},
                                )
                                DropdownMenuItem(
                                    text = { Text("Appearance") },
                                    leadingIcon = { Icon(Icons.Filled.Palette, null) },
                                    onClick = { menuOpen = false; nav.navigate("appearance") },
                                )
                                DropdownMenuItem(
                                    text = { Text("Analytics") },
                                    leadingIcon = { Icon(Icons.Filled.Analytics, null) },
                                    onClick = { menuOpen = false; nav.navigate("analytics") },
                                )

                                // Only for an administrator. The engine refuses
                                // anybody else with a 403, so this is not the
                                // guard - it is not offering somebody a door
                                // that will be shut in their face.
                                if (profile?.role == "admin") {
                                    HorizontalDivider()
                                    MenuHeading("Administrator")
                                    DropdownMenuItem(
                                        text = { Text("Instance settings") },
                                        leadingIcon = { Icon(Icons.Filled.Settings, null) },
                                        onClick = { menuOpen = false; nav.navigate("settings") },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Instance libraries") },
                                        leadingIcon = { Icon(Icons.Filled.LibraryBooks, null) },
                                        onClick = { menuOpen = false; nav.navigate("instance-libraries") },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Instance users") },
                                        leadingIcon = { Icon(Icons.Filled.Person, null) },
                                        onClick = { menuOpen = false; nav.navigate("instance-users") },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Instance statistics") },
                                        leadingIcon = { Icon(Icons.Filled.Dns, null) },
                                        onClick = { menuOpen = false; nav.navigate("instance-statistics") },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Instance logs") },
                                        leadingIcon = { Icon(Icons.Filled.Description, null) },
                                        onClick = { menuOpen = false; nav.navigate("instance-logs") },
                                    )
                                }

                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text("Sign out", color = MaterialTheme.colorScheme.error)
                                    },
                                    onClick = { menuOpen = false; session.signOut(); onSignOut() },
                                )
                            }
                        }

                        // Always, not only with two or more shelves.
                        //
                        // The count guard hid the settings from anybody who owns
                        // exactly one library - which is most people - and it
                        // made the bar change shape as a second one appeared, so
                        // a control somebody had learned to reach for was not
                        // where they left it. With one library the menu still
                        // answers "which shelf am I on", which is a fair
                        // question to have.
                        val currentLibrary = libraries.firstOrNull { it.id == libraryId }
                        Box {
                            IconButton(onClick = { pickerOpen = true }) {
                                Icon(Icons.Filled.LibraryBooks, contentDescription = "Library")
                            }
                            DropdownMenu(pickerOpen, onDismissRequest = { pickerOpen = false }) {
                                libraries.forEach { lib ->
                                    DropdownMenuItem(
                                        text = { Text(lib.name) },
                                        leadingIcon = {
                                            if (lib.id == libraryId) {
                                                Icon(Icons.Filled.Check, contentDescription = null)
                                            }
                                        },
                                        onClick = { libraryId = lib.id; pickerOpen = false },
                                    )
                                }

                                // Settings for the one being looked at, and
                                // only where they can be changed: a
                                // library's own settings are the owner's,
                                // and the engine answers 403 to anybody
                                // else. An entry leading to a refusal is
                                // worse than no entry.
                                if (currentLibrary?.mayEditSettings == true) {
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text("Library settings") },
                                        leadingIcon = { Icon(Icons.Filled.Settings, null) },
                                        onClick = {
                                            pickerOpen = false
                                            nav.navigate("library-settings/${currentLibrary.id}")
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                actions = {
                    // Platform and wanted: how much of this list. Then adding,
                    // which is the one verb and is kept apart from them.
                    Box {
                        // Not `enabled = platforms.isNotEmpty()`.
                        //
                        // A disabled toolbar button does nothing when pressed
                        // and cannot say why - and this one is empty exactly
                        // when something upstream went wrong: no machines came
                        // back for this section, or the request failed. Pressing
                        // it should say so rather than ignore somebody.
                        IconButton(onClick = { platformOpen = true }) {
                            Icon(
                                Icons.Filled.FilterAlt,
                                contentDescription = "Filter by platform",
                                tint = if (platform == null) LocalContentColor.current
                                       else MaterialTheme.colorScheme.primary,
                            )
                        }
                        DropdownMenu(platformOpen, onDismissRequest = { platformOpen = false }) {
                            if (platforms.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("No machines on this shelf") },
                                    enabled = false,
                                    onClick = {},
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Every platform") },
                                leadingIcon = {
                                    if (platform == null) {
                                        Icon(Icons.Filled.Check, contentDescription = null)
                                    }
                                },
                                onClick = { platform = null; platformOpen = false },
                            )
                            platforms.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(p.name) },
                                    leadingIcon = {
                                        if (platform == p.slug) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                    onClick = { platform = p.slug; platformOpen = false },
                                )
                            }
                        }
                    }

                    // Tag filter.
                    //
                    // A second filter button so a person can narrow by machine
                    // and by tag without juggling them in one menu.
                    if (allTags.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { tagFilterOpen = true }) {
                                Icon(
                                    Icons.Filled.FilterAlt,
                                    contentDescription = "Filter by tag",
                                    tint = if (tagFilter == null) LocalContentColor.current
                                           else MaterialTheme.colorScheme.primary,
                                )
                            }
                            DropdownMenu(tagFilterOpen, onDismissRequest = { tagFilterOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Every tag") },
                                    leadingIcon = {
                                        if (tagFilter == null) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                    onClick = { tagFilter = null; tagFilterOpen = false },
                                )
                                allTags.forEach { tag ->
                                    DropdownMenuItem(
                                        text = { Text(tag.name) },
                                        leadingIcon = {
                                            if (tagFilter == tag.slug) {
                                                Icon(Icons.Filled.Check, contentDescription = null)
                                            }
                                        },
                                        onClick = { tagFilter = tag.slug; tagFilterOpen = false },
                                    )
                                }
                            }
                        }
                    }

                    // Two buttons, not a menu.
                    //
                    // A filter worth one tap should cost one tap. There was a
                    // menu here for a build, to fit three filters into a bar
                    // that had a server rack in it - the answer to that was the
                    // rack leaving, which it has.
                    //
                    // "On the shelf" needs no entry of its own: it is what
                    // neither of these being on means, and an option to say "no
                    // filter" is a control for undoing the other two.
                    IconButton(onClick = {
                        wishlist = !wishlist
                        // One at a time: the engine takes one status.
                        if (wishlist) sold = false
                    }) {
                        Icon(
                            if (wishlist) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = "Show what is wanted",
                            tint = if (wishlist) MaterialTheme.colorScheme.primary
                                   else LocalContentColor.current,
                        )
                    }

                    IconButton(onClick = {
                        sold = !sold
                        if (sold) wishlist = false
                    }) {
                        Icon(
                            // Not a price tag: that reads as something for sale,
                            // and this is money that already came back.
                            Icons.Filled.Payments,
                            contentDescription = "Show what has been sold",
                            tint = if (sold) MaterialTheme.colorScheme.primary
                                   else LocalContentColor.current,
                        )
                    }

                    if (libraryId != null) {
                        IconButton(onClick = { nav.navigate("new/${domain.slug}") }) {
                            Icon(Icons.Filled.Add, contentDescription = "New entry")
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Domain.entries.forEach { d ->
                    NavigationBarItem(
                        selected = domain == d,
                        onClick = {
                            domain = d
                            // Back to the list when a section is tapped: leaving
                            // an entry from another section on screen under a new
                            // heading is the wrong thing under the right label.
                            nav.popBackStack("browse", inclusive = false)
                        },
                        icon = { Icon(icon(d), contentDescription = null) },
                        label = { Text(d.title) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = "browse", modifier = Modifier.padding(padding)) {
            composable("browse") {
                 BrowseScreen(
                     session, domain, libraryId,
                     onOpen = { id -> nav.navigate("item/$id") },
                    onSignedOut = onSignedOut,
                     refreshKey = savedTick,



                     wishlist = wishlist,
                     onWishlistChange = { wishlist = it },
                     sold = sold,
                     onSoldChange = { sold = it },
                     platform = platform,
                     onPlatformsLoaded = { rows ->
                         platforms = rows
                         // A filter naming a platform this section no longer has
                         // would show nothing with no way to see why.
                         if (platform != null && rows.none { it.slug == platform }) platform = null
                     },
                     sort = sort,
                     onSortChange = { sort = it },
                     scannedCode = scannedForBrowse,
                     onScanRequested = { nav.navigate("scan/browse") },
                     onScanHandled = { scannedForBrowse = null },
                     tagFilter = tagFilter,
                     onTagFilterChange = { tagFilter = it },
                     allTags = allTags,
                 )
            }
            composable(
                "item/{id}",
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
            ) { entry ->
                val id = entry.arguments?.getInt("id") ?: 0
                ItemDetailScreen(
                    session, id,
                    onEdit = { nav.navigate("item/$id/edit") },
                    onPhotos = { nav.navigate("item/$id/photos") },
                    onLookup = { nav.navigate("item/$id/lookup/details") },
                    onValuation = { nav.navigate("item/$id/lookup/prices") },
                    onFitted = { nav.navigate("item/$id/fitted") },
                    onSignedOut = onSignedOut,
                    refresh_key = savedTick,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
            composable(
                "item/{id}/edit",
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
            ) { entry ->
                val id = entry.arguments?.getInt("id") ?: 0
                // Back to the entry after saving, which reloads it from the
                // server - the screen behind is showing what was there before
                // the edit, and a stale page after a save reads as a save that
                // did not happen.
                EditItemScreen(
                    session, id, libraryId,
                    onDone = { savedTick++; nav.popBackStack() },
                    // Back past the detail screen, which is showing an entry that
                    // no longer exists - popping once would land on it. The
                    // counter makes the list refetch, which is what drops the
                    // row.
                    onRemoved = {
                        savedTick++
                        nav.popBackStack("browse", inclusive = false)
                    },
                    onSignedOut = onSignedOut,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
            composable("new/{domain}") { entry ->
                val slug = entry.arguments?.getString("domain") ?: Domain.SOFTWARE.slug
                val d = Domain.entries.firstOrNull { it.slug == slug } ?: Domain.SOFTWARE
                NewItemScreen(
                    session, d, libraryId,
                    // Owned, unless the wishlist is open.
                    //
                    // Adding to a wishlist and having the entry land on the
                    // shelf - and vanish from the list that was open - is the
                    // kind of wrong that looks like a failed save, so that one
                    // follows the list. **Sold does not**, and treating it as
                    // the same shape was wrong: wanting something is a thing
                    // people add, and having already sold something is not.
                    //
                    // It bit harder here than on iOS, where each tab keeps its
                    // own filter: this `sold` is one flag for all four, so
                    // turning it on in Software left every section adding sold
                    // entries.
                    //
                    // Owned is also what the engine defaults to, so the two
                    // agree.
                    initialStatus = if (wishlist) Status.WISHLIST else Status.OWNED,
                    scannedCode = scannedForForm,
                    onScanRequested = { nav.navigate("scan/form") },
                    onScanHandled = { scannedForForm = null },
                    // The list refetches on the way back, which is what shows
                    // the new entry - the same counter the editor bumps.
                    // Back to the list, then straight into what was just made -
                    // an entry built from a title and a platform has a dozen
                    // empty fields, and its own page is where somebody was going
                    // anyway. Popped first so Back from the entry lands on the
                    // list rather than on the form that created it.
                    onCreated = { made ->
                        savedTick++
                        nav.popBackStack()
                        nav.navigate("item/${made.id}")
                    },
                    onCancel = { nav.popBackStack() },
                    onSignedOut = onSignedOut,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
            // One scanner, told who wants the answer.
            //
            // A single destination rather than one per caller: the screen is the
            // same either way, and the difference is only which field the code
            // lands in.
            composable(
                "item/{id}/fitted",
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
            ) { entry ->
                val id = entry.arguments?.getInt("id") ?: 0
                FittedScreen(
                    session, id,
                    // The counter makes the detail screen refetch, which is how
                    // a newly fitted card appears behind this one.
                    onDone = { savedTick++; nav.popBackStack() },
                    onSignedOut = onSignedOut,
                )
            }
            composable(
                // The kind is in the path, so the two lookups are two
                // destinations rather than one with a flag - back from a
                // valuation should return to the entry, not to a details lookup
                // nobody opened.
                "item/{id}/lookup/{kind}",
                arguments = listOf(
                    navArgument("id") { type = NavType.IntType },
                    navArgument("kind") { type = NavType.StringType },
                ),
            ) { entry ->
                val id = entry.arguments?.getInt("id") ?: 0
                val kind = entry.arguments?.getString("kind") ?: "details"
                // The screen reads the title itself: the list's copy may be
                // stale, and a heading that disagrees with what was searched for
                // is a heading nobody can trust.
                LookupScreen(
                    session, id,
                    kind = kind,
                    // The counter makes the detail screen and the list refetch,
                    // which is how what was taken becomes visible.
                    onApplied = { savedTick++; nav.popBackStack() },
                    onCancel = { nav.popBackStack() },
                    onSignedOut = onSignedOut,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
            composable(
                "item/{id}/photos",
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
            ) { entry ->
                val id = entry.arguments?.getInt("id") ?: 0
                PhotosScreen(
                    session, id,
                    // Bumped on the way back, because a new cover changes the
                    // list behind - the same counter the editor uses.
                    onDone = { savedTick++; nav.popBackStack() },
                    onSignedOut = onSignedOut,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
            composable("scan/{who}") { entry ->
                val who = entry.arguments?.getString("who") ?: "browse"
                ScannerScreen(
                    title = if (who == "browse") "Scan" else "Scan a barcode",
                    onFound = { code ->
                        if (who == "browse") scannedForBrowse = code else scannedForForm = code
                        nav.popBackStack()
                    },
                    onCancel = { nav.popBackStack() },
                )
            }
            composable("tokens") {
                TokensScreen(session, onDone = { nav.popBackStack() }, onSignedOut = onSignedOut)
            }
            composable("instance-libraries") {
                InstanceLibrariesScreen(
                    session,
                    onDone = { nav.popBackStack() },
                    onLibrariesChanged = { libraryTick++ },
                    onSignedOut = onSignedOut,
                )
            }
            composable("library-settings/{id}") { entry ->
                val wanted = entry.arguments?.getString("id")?.toIntOrNull()
                val lib = libraries.firstOrNull { it.id == wanted }
                if (lib == null) {
                    // The list is fetched on the way in and this route is only
                    // reachable from it, so this is the back-stack case rather
                    // than a real one - going back beats an empty form.
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    LibrarySettingsScreen(
                        session, lib,
                        onDone = { nav.popBackStack() },
                        onSaved = { libraryTick++ },
                        onSignedOut = onSignedOut,
                        syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                    )
                }
            }
            composable("instance-users") {
                InstanceUsersScreen(session, onDone = { nav.popBackStack() }, onSignedOut = onSignedOut)
            }
            composable("instance-statistics") {
                InstanceStatisticsScreen(session, onDone = { nav.popBackStack() }, onSignedOut = onSignedOut)
            }
            composable("instance-logs") {
                InstanceLogsScreen(session, onDone = { nav.popBackStack() }, onSignedOut = onSignedOut)
            }
            composable("access") {
                LibraryAccessScreen(
                    session,
                    onDone = { nav.popBackStack() },
                    onSignedOut = onSignedOut,
                    onLibrariesChanged = { libraryTick++ },
                )
            }
            composable("notices") {
                NoticesScreen(session, onDone = { nav.popBackStack() }, onSignedOut = onSignedOut)
            }
            composable("notifications") {
                NotificationsScreen(
                    session,
                    onDone = { nav.popBackStack() },
                    onSignedOut = onSignedOut,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
            composable("settings") {
                SettingsScreen(
                    session,
                    onDone = { nav.popBackStack() },
                    onSignedOut = onSignedOut,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
            composable("profile") {
                ProfileScreen(session, onDone = { nav.popBackStack() })
            }
            composable("appearance") {
                AppearanceScreen(
                    session,
                    onDone = { nav.popBackStack() },
                    onChosen = onFlavourChanged,
                )
            }
            composable("analytics") {
                AnalyticsScreen(
                    session,
                    onBack = { nav.popBackStack() },
                    onSignedOut = onSignedOut,
                )
            }
            composable("tags") {
                TagsScreen(
                    session,
                    onDone = { nav.popBackStack() },
                    onSignedOut = onSignedOut,
                    syncManager = ((LocalContext.current.applicationContext as? RetroHiveApp)?.syncManager),
                )
            }
        }
    }
}
