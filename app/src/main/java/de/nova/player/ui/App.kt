package de.nova.player.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import de.nova.player.core.Episode
import de.nova.player.data.CheckInterval
import de.nova.player.data.CheckMode
import de.nova.player.data.LibraryStore
import de.nova.player.data.NewEpisodeInfo
import de.nova.player.data.Diagnose
import de.nova.player.data.ProgressEntry
import de.nova.player.data.Settings
import de.nova.player.update.UpdatePolicy
import de.nova.player.update.Updater
import kotlinx.coroutines.delay
import java.io.File

private const val HOME = "home"
private const val LIBRARY = "library"
private const val SETTINGS = "settings"

private val mainRoutes = setOf(HOME, LIBRARY, SETTINGS)

private data class Destination(val route: String, val label: String, val icon: ImageVector)

private val destinations = listOf(
    Destination(HOME, "Start", Icons.Default.Home),
    Destination(LIBRARY, "Meine Liste", Icons.Default.Bookmark),
    Destination(SETTINGS, "Einstellungen", Icons.Default.Settings)
)

private fun detailRoute(url: String, kind: String, poster: String? = null) =
    "detail?url=${Uri.encode(url)}&kind=$kind&poster=${Uri.encode(poster.orEmpty())}"

private fun playerRoute(
    url: String,
    kind: String,
    title: String,
    show: String,
    poster: String?,
    season: Int,
    number: Int
) = "player?url=${Uri.encode(url)}&kind=$kind&title=${Uri.encode(title)}" +
    "&show=${Uri.encode(show)}&poster=${Uri.encode(poster.orEmpty())}" +
    "&season=$season&number=$number"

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
    val pendingUpdate by app.pendingUpdate.collectAsState()
    // A file to install after the update dialog has closed. The installer
    // starts from this activity, so no dialog window is in front of it.
    var installFile by remember { mutableStateOf<File?>(null) }
    var installAttempt by remember { mutableStateOf(0) }
    var installError by remember { mutableStateOf<String?>(null) }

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
                app.newEpisodes.lastCheckAt(profile),
                System.currentTimeMillis(),
                hours
            ))
            if (due) runCatching { app.runCheck(profile) }
            if (mode == CheckMode.OFF) return@repeatOnLifecycle
            while (true) {
                val last = app.newEpisodes.lastCheckAt(profile) ?: System.currentTimeMillis()
                val wait = (last + CheckInterval.intervalMs(hours) - System.currentTimeMillis())
                    .coerceAtLeast(1_000L)
                delay(wait)
                runCatching { app.runCheck(profile) }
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

    // The dialog is already gone when this runs. Wait one more frame and a
    // short moment, so its window cannot fight the system installer for the
    // foreground on Fire TV. Launch errors stay visible with a retry button.
    LaunchedEffect(pendingUpdate, installFile, installAttempt) {
        val file = installFile ?: return@LaunchedEffect
        if (pendingUpdate != null) return@LaunchedEffect
        withFrameNanos { }
        delay(50)
        val error = runCatching { Updater.install(context, file) }.exceptionOrNull()
        if (error != null) {
            Diagnose.record("Update", error)
            installError = error.message ?: "Installer nicht gestartet"
        } else {
            installFile = null
        }
    }

    if (isTv) {
        // A TV has no bottom bar. A rail on the left keeps the focus order simple.
        Row(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (onMain) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    destinations.forEach { item ->
                        val selected = route == item.route
                        NavigationRailItem(
                            selected = selected,
                            onClick = { nav.goTo(item.route) },
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label) },
                            modifier = Modifier.focusRing()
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
                    newEntries = newEntries,
                    onSeenTitle = { url -> app.newEpisodes.remove(settings.profile, url) }
                )
            }
        }
    } else {
        Scaffold(
            bottomBar = {
                if (onMain) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        destinations.forEach { item ->
                            BottomItem(nav, item, route == item.route)
                        }
                    }
                }
            }
        ) { padding ->
            AppNavHost(
                nav,
                app,
                library,
                newEntries = newEntries,
                onSeenTitle = { url -> app.newEpisodes.remove(settings.profile, url) },
                modifier = Modifier.padding(padding)
            )
        }
    }

    // The dialog shows above every screen except the player. During an
    // episode or film it waits until the player is left.
    val release = pendingUpdate
    if (release != null && UpdatePolicy.showDialog(inPlayer)) {
        UpdateDialog(
            release = release,
            onLater = { app.dismissUpdate(false) },
            onSkip = { app.dismissUpdate(true) },
            onInstallStarted = { file ->
                app.markUpdateInstallStarted(release)
                installFile = file
            }
        )
    }
    installError?.let { message ->
        AlertDialog(
            onDismissRequest = {
                installError = null
                installFile = null
            },
            title = { Text("Installation nicht gestartet") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    installError = null
                    installAttempt += 1
                }) { Text("Erneut versuchen") }
            },
            dismissButton = {
                TextButton(onClick = {
                    installError = null
                    installFile = null
                }) { Text("Schließen") }
            }
        )
    }
}

@Composable
private fun AppNavHost(
    nav: NavHostController,
    app: NovaApp,
    library: LibraryStore,
    newEntries: Map<String, NewEpisodeInfo>,
    onSeenTitle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(navController = nav, startDestination = HOME, modifier = modifier) {
        composable(HOME) {
            HomeScreen(
                settings = app.settings,
                library = library,
                onOpen = { card ->
                    nav.navigate(detailRoute(card.url, card.kind.name, card.poster))
                },
                onPlayEpisode = { entry -> nav.navigate(playerRouteFrom(entry)) }
            )
        }
        composable(LIBRARY) {
            LibraryScreen(
                library = library,
                newEntries = newEntries,
                onOpenTitle = { url, kind -> nav.navigate(detailRoute(url, kind.name)) },
                onPlayEpisode = { entry -> nav.navigate(playerRouteFrom(entry)) }
            )
        }
        composable(SETTINGS) {
            SettingsScreen(
                store = app.settings,
                library = library
            )
        }
        composable("detail?url={url}&kind={kind}&poster={poster}") { entry ->
            DetailScreen(
                url = entry.arguments?.getString("url").orEmpty(),
                kindName = entry.arguments?.getString("kind").orEmpty(),
                library = library,
                settingsStore = app.settings,
                cache = app.cache,
                posterFallback = entry.arguments?.getString("poster")?.takeIf { it.isNotBlank() },
                onSeen = onSeenTitle,
                onBack = { nav.popBackStack() },
                onPlay = { details, episode -> nav.navigate(playerRoute(details, episode)) }
            )
        }
        composable(
            "player?url={url}&kind={kind}&title={title}&show={show}" +
                "&poster={poster}&season={season}&number={number}"
        ) { entry ->
            val args = entry.arguments
            PlayerScreen(
                pageUrl = args?.getString("url").orEmpty(),
                kindName = args?.getString("kind").orEmpty(),
                title = args?.getString("title").orEmpty(),
                showTitle = args?.getString("show").orEmpty(),
                poster = args?.getString("poster"),
                season = args?.getString("season")?.toIntOrNull() ?: 0,
                number = args?.getString("number")?.toIntOrNull() ?: 0,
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
private fun RowScope.BottomItem(nav: NavHostController, item: Destination, selected: Boolean) {
    NavigationBarItem(
        selected = selected,
        onClick = { nav.goTo(item.route) },
        icon = { Icon(item.icon, contentDescription = item.label) },
        label = { Text(item.label) }
    )
}

private fun playerRoute(details: Details, episode: Episode): String = playerRoute(
    url = episode.url,
    kind = details.kind.name,
    title = episode.title,
    show = details.title,
    poster = details.poster,
    season = episode.season,
    number = episode.number
)

private fun playerRouteFrom(entry: ProgressEntry): String = playerRoute(
    url = entry.url,
    kind = LibraryStore.kindOf(entry.kind).name,
    title = entry.title,
    show = entry.showTitle,
    poster = entry.poster,
    season = entry.season,
    number = entry.number
)
