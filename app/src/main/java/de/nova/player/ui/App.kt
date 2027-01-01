package de.nova.player.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.rememberNavController
import de.nova.player.NovaApp
import de.nova.player.core.Details
import de.nova.player.core.DnsIssue
import de.nova.player.core.Episode
import de.nova.player.core.PersonHit
import de.nova.player.data.BottomBarLayout
import de.nova.player.data.ButtonHelpArea
import de.nova.player.data.CheckInterval
import de.nova.player.data.CheckMode
import de.nova.player.data.DownloadEntry
import de.nova.player.data.LibraryStore
import de.nova.player.data.NewEpisodeInfo
import de.nova.player.data.OfflineStartLogic
import de.nova.player.data.PersonWorks
import de.nova.player.data.ProgressEntry
import de.nova.player.data.Settings
import de.nova.player.source.Sources
import de.nova.player.update.UpdatePolicy
import kotlinx.coroutines.delay

private const val HOME = "home"
private const val LIBRARY = "library"
private const val SETTINGS = "settings"
private const val OFFLINE_START = "offline-start"
private const val RESUME_ROUTE =
    "resume?url={url}&kind={kind}&source={source}&poster={poster}&season={season}"

private val mainRoutes = setOf(HOME, LIBRARY, SETTINGS)

private data class Destination(val route: String, val label: String, val icon: ImageVector)

private val destinations = listOf(
    Destination(HOME, "Start", Icons.Default.Home),
    Destination(LIBRARY, "Meine Liste", Icons.Default.Bookmark),
    Destination(SETTINGS, "Einstellungen", Icons.Default.Settings)
)

private fun detailRoute(
    url: String,
    kind: String,
    poster: String? = null,
    source: String = "",
    offline: Boolean = false
) = "detail?url=${Uri.encode(url)}&kind=$kind&poster=${Uri.encode(poster.orEmpty())}" +
    "&source=${Uri.encode(source)}&offline=${if (offline) "1" else "0"}"

private fun personRoute(person: PersonHit): String =
    "person?url=${Uri.encode(person.url)}&name=${Uri.encode(person.name)}" +
        "&role=${Uri.encode(person.role.orEmpty())}&kind=${person.kind.name}" +
        "&source=${person.source.name}" +
        "&more=${Uri.encode(PersonWorks.encodeExtra(person.extraLinks))}"

private fun playerRoute(
    url: String,
    kind: String,
    title: String,
    show: String,
    poster: String?,
    season: Int,
    number: Int,
    source: String = ""
) = "player?url=${Uri.encode(url)}&kind=$kind&title=${Uri.encode(title)}" +
    "&show=${Uri.encode(show)}&poster=${Uri.encode(poster.orEmpty())}" +
    "&season=$season&number=$number&source=${Uri.encode(source)}"

private fun offlinePlayerRoute(entry: DownloadEntry): String =
    "offline?url=${Uri.encode(entry.pageUrl)}&kind=${entry.kind.name}" +
        "&title=${Uri.encode(entry.title)}&show=${Uri.encode(entry.showTitle)}" +
        "&poster=${Uri.encode(entry.poster.orEmpty())}" +
        "&season=${entry.season}&number=${entry.number}" +
        "&source=${entry.source.name}&local=${Uri.encode(entry.localUri)}"

@Composable
fun NovaRoot() {
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    // The profile switch gives the app another store with its own data.
    val settings by app.settings.flow.collectAsState(initial = Settings())
    val library = remember(settings.profile) { app.libraryFor(settings.profile) }
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val isTv = LocalIsTv.current
    val onMain = route in mainRoutes
    val inPlayer = route?.startsWith("player") == true
    val buttonArea = buttonHelpAreaFor(route)
    val listLabel = settings.savedList.label
    val pendingUpdate by app.pendingUpdate.collectAsState()
    val online by app.network.online.collectAsState()
    // Start state of the home screen: offline or slow starts offer the offline mode.
    val startStatus = rememberSaveable(saver = StartStatus.Saver) { StartStatus() }
    var startClock by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startStatus.openedAt, startStatus.loaded, startStatus.dismissed) {
        while (startStatus.openedAt > 0L && !startStatus.loaded && !startStatus.dismissed) {
            startClock = System.currentTimeMillis()
            delay(500)
        }
    }
    val offerOffline = route == HOME && startStatus.openedAt > 0L &&
        OfflineStartLogic.shouldOffer(
            online = online,
            elapsedMs = startClock - startStatus.openedAt,
            failed = startStatus.failed,
            loaded = startStatus.loaded,
            dismissed = startStatus.dismissed
        )

    // "Neue Folgen": the check at app start runs always once. While the app
    // stays open, it checks again after the chosen time. The background
    // service takes over when the app is closed.
    val libraryLoaded by library.loaded.collectAsState()
    val newEntriesByProfile by app.newEpisodes.entries.collectAsState()
    val newEntries = newEntriesByProfile[settings.profile].orEmpty()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(
        settings.profile,
        libraryLoaded,
        settings.newEpisodesCheck,
        settings.newEpisodesHours,
        lifecycleOwner
    ) {
        if (!libraryLoaded) return@LaunchedEffect
        val profile = settings.profile
        val mode = CheckMode.parse(settings.newEpisodesCheck)
        val hours = CheckInterval.clamp(settings.newEpisodesHours)
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val startCheck = app.markStartChecked(profile)
            val due = startCheck || (mode != CheckMode.OFF && CheckInterval.isDue(
                app.lastNewEpisodeCheck(profile),
                System.currentTimeMillis(),
                hours
            ))
            if (due) checkQuietly { app.runCheck(profile) }
            if (mode == CheckMode.OFF) return@repeatOnLifecycle
            while (true) {
                val last = app.lastNewEpisodeCheck(profile) ?: System.currentTimeMillis()
                val wait = (last + CheckInterval.intervalMs(hours) - System.currentTimeMillis())
                    .coerceAtLeast(1_000L)
                delay(wait)
                // A background worker may have checked in the meantime.
                if (!CheckInterval.isDue(
                        app.lastNewEpisodeCheck(profile),
                        System.currentTimeMillis(),
                        hours
                    )
                ) {
                    continue
                }
                checkQuietly { app.runCheck(profile) }
            }
        }
    }

    // Automatic update checks run in the app process, so the TV screen saver
    // or a short background phase does not stop the timer. Each return to the
    // app asks at once, unless a check just ran.
    LaunchedEffect(lifecycleOwner, isTv) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            app.checkUpdateOnForeground()
        }
    }

    CompositionLocalProvider(LocalButtonHelpArea provides buttonArea) {
    if (isTv) {
        // A TV has no bottom bar. A rail on the left keeps the focus order simple.
        // The Surface sets the light text color, like the Scaffold on a phone.
        Surface(
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxSize()
        ) {
            Row(Modifier.fillMaxSize()) {
                if (onMain) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        destinations.forEach { item ->
                            val selected = route == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { nav.goTo(item.route) },
                                icon = { Icon(item.icon, contentDescription = item.label) },
                                label = { Text(item.label) },
                                modifier = Modifier
                                    .focusRing()
                                    .buttonHint(item.label, destinationHint(item, listLabel))
                            )
                        }
                    }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // 4K TVs overscan a little, so keep the edges free. The
                        // top needs less room than the bottom.
                        .padding(
                            start = if (inPlayer) 0.dp else 28.dp,
                            top = if (inPlayer) 0.dp else 20.dp,
                            end = if (inPlayer) 0.dp else 28.dp,
                            bottom = if (inPlayer) 0.dp else 32.dp
                        )
                ) {
                    AppNavHost(
                        nav,
                        app,
                        library,
                        online = online,
                        startStatus = startStatus,
                        newEntries = newEntries,
                        onSeenTitle = { url -> app.removeNewEpisode(settings.profile, url) }
                    )
                }
            }
        }
    } else {
        Scaffold(
            bottomBar = {
                if (onMain) {
                    PhoneBottomBar(nav, route, listLabel)
                }
            }
        ) { padding ->
            AppNavHost(
                nav,
                app,
                library,
                online = online,
                startStatus = startStatus,
                newEntries = newEntries,
                onSeenTitle = { url -> app.removeNewEpisode(settings.profile, url) },
                modifier = Modifier.padding(padding)
            )
        }
    }

    // The dialog shows above every screen except the player. During an
    // episode or film it waits until the player is left.
    val release = pendingUpdate
    val dnsIssue by DnsIssue.visible.collectAsState()
    if (release != null && UpdatePolicy.showDialog(inPlayer)) {
        UpdateDialog(
            release = release,
            onLater = { app.dismissUpdate(false) },
            onSkip = { app.dismissUpdate(true) },
            onInstallStarted = { app.markUpdateInstallStarted(release) }
        )
    } else if (offerOffline) {
        // An offline or slow start offers the offline mode at once.
        OfflineStartDialog(
            online = online,
            failed = startStatus.failed,
            onOffline = {
                startStatus.dismissed = true
                nav.navigate(OFFLINE_START) { launchSingleTop = true }
            },
            onDismiss = { startStatus.dismissed = true }
        )
    } else if (dnsIssue && !inPlayer) {
        DnsDialog(
            store = app.settings,
            currentProvider = settings.dnsProvider,
            onClose = { DnsIssue.dismiss() }
        )
    }
    }
}

private fun buttonHelpAreaFor(route: String?): ButtonHelpArea = when {
    route == null || route == HOME -> ButtonHelpArea.HOME
    route == LIBRARY -> ButtonHelpArea.LIBRARY
    route == SETTINGS -> ButtonHelpArea.SETTINGS
    route.startsWith("detail") -> ButtonHelpArea.DETAIL
    route.startsWith("resume") -> ButtonHelpArea.CONTINUE
    route.startsWith("person") -> ButtonHelpArea.PERSON
    route.startsWith("player") || route.startsWith("offline") -> ButtonHelpArea.PLAYER
    else -> ButtonHelpArea.HOME
}

@Composable
private fun AppNavHost(
    nav: NavHostController,
    app: NovaApp,
    library: LibraryStore,
    online: Boolean,
    startStatus: StartStatus,
    newEntries: Map<String, NewEpisodeInfo>,
    onSeenTitle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    // Keeps the extra pages of "Mehr laden" across a visit to a title page.
    val homeFeed = remember { HomeFeedState() }
    NavHost(navController = nav, startDestination = HOME, modifier = modifier) {
        composable(HOME) {
            HomeScreen(
                settings = app.settings,
                library = library,
                feed = homeFeed,
                online = online,
                snapshot = app.homeSnapshot,
                startStatus = startStatus,
                onOpenOffline = { nav.navigate(OFFLINE_START) { launchSingleTop = true } },
                onOpen = { card ->
                    nav.navigate(detailRoute(card.url, card.kind.name, card.poster, card.source.name))
                },
                onOpenPerson = { person -> nav.navigate(personRoute(person)) },
                onPlayEpisode = { entry -> nav.openContinue(entry) }
            )
        }
        composable(OFFLINE_START) {
            OfflineStartScreen(
                library = library,
                downloads = app.downloads,
                settingsStore = app.settings,
                snapshot = app.homeSnapshot,
                cache = app.cache,
                online = online,
                onBack = { nav.popBackStack() },
                onOpenTitle = { url, kind, source ->
                    nav.navigate(
                        detailRoute(url, kind.name, source = source.name, offline = true)
                    )
                },
                onPlayOffline = { entry -> nav.navigate(offlinePlayerRoute(entry)) },
                onOpenCard = { card ->
                    nav.navigate(
                        detailRoute(
                            card.url,
                            card.kind.name,
                            card.poster,
                            card.source.name,
                            offline = true
                        )
                    )
                }
            )
        }
        composable(LIBRARY) {
            LibraryScreen(
                library = library,
                downloads = app.downloads,
                cache = app.cache,
                newEntries = newEntries,
                onOpenTitle = { url, kind, source ->
                    nav.navigate(detailRoute(url, kind.name, source = source.name))
                },
                onPlayEpisode = { entry -> nav.openContinue(entry) },
                onPlayOffline = { entry -> nav.navigate(offlinePlayerRoute(entry)) }
            )
        }
        composable(SETTINGS) {
            SettingsScreen(
                store = app.settings,
                library = library,
                metadata = app.metadata,
                onOpenTitle = { url, kind, source ->
                    nav.navigate(detailRoute(url, kind.name, source = source.name))
                }
            )
        }
        composable(
            "detail?url={url}&kind={kind}&poster={poster}&source={source}&offline={offline}"
        ) { entry ->
            DetailScreen(
                url = entry.arguments?.getString("url").orEmpty(),
                kindName = entry.arguments?.getString("kind").orEmpty(),
                sourceName = entry.arguments?.getString("source").orEmpty(),
                library = library,
                settingsStore = app.settings,
                cache = app.cache,
                downloads = app.downloads,
                metadata = app.metadata,
                offline = entry.arguments?.getString("offline") == "1" || !online,
                posterFallback = entry.arguments?.getString("poster")?.takeIf { it.isNotBlank() },
                onOpenTitle = { card ->
                    nav.navigate(detailRoute(card.url, card.kind.name, card.poster, card.source.name))
                },
                onSeen = onSeenTitle,
                onBack = { nav.popBackStack() },
                onPlay = { details, episode -> nav.navigate(playerRoute(details, episode)) },
                onPlayOffline = { item -> nav.navigate(offlinePlayerRoute(item)) }
            )
        }
        composable(RESUME_ROUTE) { entry ->
            val args = entry.arguments
            val url = args?.getString("url").orEmpty()
            val kindName = args?.getString("kind").orEmpty()
            val sourceName = args?.getString("source").orEmpty()
            val poster = args?.getString("poster")?.takeIf { it.isNotBlank() }
            val season = args?.getString("season")?.toIntOrNull() ?: 0
            ContinueScreen(
                url = url,
                kindName = kindName,
                sourceName = sourceName,
                startSeason = season,
                library = library,
                cache = app.cache,
                onPlay = { details, episode ->
                    nav.navigate(playerRoute(details, episode)) {
                        popUpTo(entry.destination.id) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                // The title page sits below this screen (see openContinue),
                // so going back to it is enough.
                onOpenTitle = { nav.popBackStack() },
                onBack = { nav.popBackStack() }
            )
        }
        composable(
            "person?url={url}&name={name}&role={role}&kind={kind}&source={source}&more={more}"
        ) { entry ->
            val args = entry.arguments
            PersonScreen(
                url = args?.getString("url").orEmpty(),
                name = args?.getString("name").orEmpty(),
                role = args?.getString("role")?.takeIf { it.isNotBlank() },
                kindName = args?.getString("kind").orEmpty(),
                sourceName = args?.getString("source").orEmpty(),
                extraLinksRaw = args?.getString("more").orEmpty(),
                settingsStore = app.settings,
                onOpen = { card ->
                    nav.navigate(detailRoute(card.url, card.kind.name, card.poster, card.source.name))
                },
                onBack = { nav.popBackStack() }
            )
        }
        composable(
            "player?url={url}&kind={kind}&title={title}&show={show}" +
                "&poster={poster}&season={season}&number={number}&source={source}"
        ) { entry ->
            val args = entry.arguments
            PlayerScreen(
                pageUrl = args?.getString("url").orEmpty(),
                kindName = args?.getString("kind").orEmpty(),
                sourceName = args?.getString("source").orEmpty(),
                title = args?.getString("title").orEmpty(),
                showTitle = args?.getString("show").orEmpty(),
                poster = args?.getString("poster"),
                season = args?.getString("season")?.toIntOrNull() ?: 0,
                number = args?.getString("number")?.toIntOrNull() ?: 0,
                library = library,
                onBack = { nav.popBackStack() }
            )
        }
        composable(
            "offline?url={url}&kind={kind}&title={title}&show={show}" +
                "&poster={poster}&season={season}&number={number}&source={source}&local={local}"
        ) { entry ->
            val args = entry.arguments
            PlayerScreen(
                pageUrl = args?.getString("url").orEmpty(),
                kindName = args?.getString("kind").orEmpty(),
                sourceName = args?.getString("source").orEmpty(),
                title = args?.getString("title").orEmpty(),
                showTitle = args?.getString("show").orEmpty(),
                poster = args?.getString("poster"),
                season = args?.getString("season")?.toIntOrNull() ?: 0,
                number = args?.getString("number")?.toIntOrNull() ?: 0,
                offlineUri = args?.getString("local")?.takeIf { it.isNotBlank() },
                library = library,
                onBack = { nav.popBackStack() }
            )
        }
    }
}

private fun NavHostController.goTo(route: String) {
    if (currentDestination?.route == route) return
    navigate(route) {
        popUpTo(HOME)
        launchSingleTop = true
    }
}

@Composable
private fun PhoneBottomBar(
    nav: NavHostController,
    route: String?,
    listLabel: String
) {
    // The bar stays compact on a phone. Its height follows the screen height.
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val barHeight = BottomBarLayout.heightDp(screenHeightDp).dp
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // Keep the background under the system navigation bar.
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(barHeight)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            destinations.forEach { item ->
                BottomItem(nav, item, route == item.route, listLabel)
            }
        }
    }
}

@Composable
private fun RowScope.BottomItem(
    nav: NavHostController,
    item: Destination,
    selected: Boolean,
    listLabel: String
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    val indicator = if (selected) colors.secondaryContainer else Color.Transparent
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .selectable(
                selected = selected,
                onClick = { nav.goTo(item.route) },
                role = Role.Tab
            )
            .buttonHint(item.label, destinationHint(item, listLabel)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(50))
                .background(indicator),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.label,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.label,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun destinationHint(item: Destination, listLabel: String): String = when (item.route) {
    HOME -> "Öffnet die Startseite mit Filmen, Serien und Anime."
    LIBRARY -> "Öffnet Weiterschauen, $listLabel, Neue Folgen und Downloads."
    SETTINGS -> "Öffnet die Einstellungen der App."
    else -> item.label
}

private fun playerRoute(details: Details, episode: Episode): String = playerRoute(
    url = episode.url,
    kind = details.kind.name,
    title = episode.title,
    show = details.title,
    poster = details.poster,
    season = episode.season,
    number = episode.number,
    source = details.source.name
)

/** Runs the new-episode check and logs an error, but never swallows cancellation. */
private suspend fun checkQuietly(block: suspend () -> Unit) {
    try {
        block()
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (_: Throwable) {
    }
}

/**
 * Opens a "Weiterschauen" entry with the title page below the playback. Back
 * from the player then leads to the title page, and back again to the screen
 * where "Weiterschauen" was used.
 */
private fun NavHostController.openContinue(entry: ProgressEntry) {
    val source = LibraryStore.sourceOf(entry.source)
    val kind = LibraryStore.kindOf(entry.kind)
    val titleUrl = runCatching { Sources.byId(source).titleUrl(entry.url) }
        .getOrDefault(entry.url)
    navigate(detailRoute(titleUrl, kind.name, entry.poster, source.name))
    navigate(continueRoute(entry))
}

/**
 * A finished entry continues like the "Weiterspielen" button on the title
 * page: resume an unfinished episode or start the next unwatched one.
 */
private fun continueRoute(entry: ProgressEntry): String =
    if (entry.finished) {
        val source = Sources.byId(LibraryStore.sourceOf(entry.source))
        "resume?url=${Uri.encode(source.titleUrl(entry.url))}" +
            "&kind=${LibraryStore.kindOf(entry.kind).name}" +
            "&source=${Uri.encode(entry.source)}" +
            "&poster=${Uri.encode(entry.poster.orEmpty())}" +
            "&season=${entry.season}"
    } else {
        playerRouteFrom(entry)
    }

private fun playerRouteFrom(entry: ProgressEntry): String = playerRoute(
    url = entry.url,
    kind = LibraryStore.kindOf(entry.kind).name,
    title = entry.title,
    show = entry.showTitle,
    poster = entry.poster,
    season = entry.season,
    number = entry.number,
    source = entry.source
)
