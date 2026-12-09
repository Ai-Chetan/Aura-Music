package com.aura.music.ui.navigation

import com.aura.music.ui.components.AppIcons

import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.aura.music.ui.add.AddScreen
import com.aura.music.ui.backup.BackupScreen
import com.aura.music.ui.components.AmbientBackground
import com.aura.music.ui.components.MiniPlayer
import com.aura.music.ui.home.HomeScreen
import com.aura.music.ui.library.LibraryScreen
import com.aura.music.ui.settings.SettingsScreen
import com.aura.music.ui.onboarding.OnboardingViewModel
import com.aura.music.ui.player.NowPlayingScreen
import com.aura.music.ui.player.NowPlayingViewModel
import com.aura.music.ui.playlist.PlaylistDetailScreen
import com.aura.music.ui.songdetail.SongDetailScreen
import com.aura.music.ui.tour.GuidedTourOverlay
import com.aura.music.ui.tour.LocalTour
import com.aura.music.ui.tour.TourAnchors
import com.aura.music.ui.tour.TourController
import com.aura.music.ui.tour.TourNavigator
import com.aura.music.ui.tour.buildAuraTour
import com.aura.music.ui.tour.tourAnchor
import kotlinx.coroutines.delay

/**
 * Tab navigation that *saves* the outgoing tab's state instead of
 * destroying it: ViewModels, scroll positions, search text and filter
 * choices all survive a tab switch, so returning is an instant restore
 * (data already in memory) rather than a cold rebuild with shimmer
 * placeholders. HOME stays the graph root every tab pops back to.
 */
private fun NavHostController.navigateTab(route: String) {
    navigate(route) {
        popUpTo(Routes.HOME) {
            inclusive = false
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val ADD = "add"
    const val ADD_PATTERN = "add?initialUrl={initialUrl}&mode={mode}&query={query}"
    const val NOW_PLAYING = "now_playing"
    const val BACKUP = "backup"
    const val SETTINGS = "settings"
    const val SONG_DETAIL = "song/{songId}"
    const val PLAYLIST_DETAIL = "playlist/{playlistId}"

    fun songDetail(songId: Long): String = "song/$songId"

    fun playlistDetail(playlistId: Long): String = "playlist/$playlistId"

    /** Add destination: mode 0 = Search, 1 = Paste link, null = auto. */
    fun add(mode: Int? = null): String =
        if (mode == null) ADD else "add?initialUrl=&mode=$mode&query="

    /** Add destination pre-filled with a search query and results ready. */
    fun addSearch(query: String): String =
        "add?initialUrl=&mode=0&query=" + Uri.encode(query)
}

@Composable
fun AuraNavHost(
    autoUpdates: Boolean,
    setAutoUpdates: (Boolean) -> Unit,
    checkForUpdates: () -> Unit,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    playerViewModel: NowPlayingViewModel = hiltViewModel(),
    onboardingViewModel: OnboardingViewModel = hiltViewModel()
) {
    val onboardingCompleted by onboardingViewModel.onboardingCompleted.collectAsStateWithLifecycle()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    // The guided tour: overlay state lives here, above the whole shell, and
    // drives the nav controller through TourNavigator as its steps advance.
    val tour = remember { TourController() }
    val tourNavigator = remember(navController, tour) {
        object : TourNavigator {
            override fun goHome() = navController.navigateTab(Routes.HOME)

            override fun goLibrary() = navController.navigateTab(Routes.LIBRARY)

            override fun goAdd() {
                navController.navigate(Routes.add(0)) {
                    popUpTo(Routes.HOME) {
                        inclusive = false
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }

            override fun goNowPlaying() {
                navController.navigate(Routes.NOW_PLAYING) {
                    launchSingleTop = true
                }
            }

            override fun goSettings() {
                navController.navigate(Routes.SETTINGS) {
                    popUpTo(Routes.HOME) { inclusive = false }
                    launchSingleTop = true
                }
            }

            override fun goBackup() {
                navController.navigate(Routes.BACKUP) {
                    launchSingleTop = true
                }
            }

            override fun runAction(id: String) {
                tour.runAction(id)
            }
        }
    }
    val tourSteps = remember { buildAuraTour(tourNavigator) }

    fun endTourAtHome() {
        tour.end()
        onboardingViewModel.complete()
        if (!navController.popBackStack(Routes.HOME, inclusive = false)) {
            navController.navigateTab(Routes.HOME)
        }
    }

    // Full-screen player has its own chrome; every other destination gets
    // the standard app shell: content + MiniPlayer + tabs.
    val showShell = currentRoute != Routes.NOW_PLAYING

    // DataStore loads async — hold the graph until we know whether this is
    // a first launch (guided tour starts automatically once HOME settles).
    if (onboardingCompleted == null) {
        Box(modifier = modifier.fillMaxSize())
        return
    }

    // First launch: once the splash is out of the way (~1.9s), walk the
    // user through the real UI. Replayed later from Settings → Help.
    LaunchedEffect(onboardingCompleted) {
        if (onboardingCompleted == false && !tour.active) {
            delay(2_100)
            if (!tour.active) tour.start(tourSteps, tourNavigator)
        }
    }

    CompositionLocalProvider(LocalTour provides tour) {
        Box(modifier = modifier.fillMaxSize()) {
            // One static ambient background for the whole shell instead of
            // one per screen: during nav transitions both destinations
            // used to draw their (identical) canvas backgrounds. Screens
            // that need their own look (Now Playing's animated wave) still
            // draw theirs on top.
            AmbientBackground()
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                bottomBar = {
                    if (!showShell) return@Scaffold
                    Column {
                        // MiniPlayer owns its show/hide animation (it
                        // self-collects the current song) — the shell no
                        // longer recomposes on every track change.
                        MiniPlayer(
                            onOpenPlayer = {
                                navController.navigate(Routes.NOW_PLAYING) {
                                    launchSingleTop = true
                                }
                            },
                            onTogglePlay = playerViewModel::togglePlayPause,
                            onNext = playerViewModel::skipToNext,
                            onPrevious = playerViewModel::skipToPrevious,
                            modifier = Modifier.tourAnchor(TourAnchors.MINI_PLAYER)
                        )
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                        ) {
                            NavigationBarItem(
                                selected = currentRoute == Routes.HOME,
                                onClick = { navController.navigateTab(Routes.HOME) },
                                icon = {
                                    Icon(
                                        imageVector = AppIcons.Home,
                                        contentDescription = "Home"
                                    )
                                },
                                label = { Text("Home") }
                            )
                            NavigationBarItem(
                                selected = currentRoute == Routes.LIBRARY ||
                                    (currentRoute?.startsWith("song/") == true),
                                onClick = { navController.navigateTab(Routes.LIBRARY) },
                                icon = {
                                    Icon(
                                        imageVector = AppIcons.LibraryMusic,
                                        contentDescription = "Library"
                                    )
                                },
                                label = { Text("Library") },
                                modifier = Modifier.tourAnchor(TourAnchors.NAV_LIBRARY)
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(modifier = Modifier.padding(innerPadding)) {
                    // Short fixed tweens everywhere. The previous defaults
                    // (spring slides across both full screens) kept two
                    // heavy pages animating — and recomposing — for the
                    // better part of a second on every switch, which read
                    // as lag. A 180ms fade is GPU-cheap and settles fast;
                    // destinations with real spatial meaning (player,
                    // detail pages) override with a small slide below.
                    NavHost(
                        navController = navController,
                        startDestination = Routes.HOME,
                        enterTransition = { fadeIn(tween(180, easing = FastOutSlowInEasing)) },
                        exitTransition = { fadeOut(tween(140, easing = FastOutSlowInEasing)) },
                        popEnterTransition = { fadeIn(tween(180, easing = FastOutSlowInEasing)) },
                        popExitTransition = { fadeOut(tween(140, easing = FastOutSlowInEasing)) }
                    ) {
                        composable(Routes.LIBRARY) {
                            LibraryScreen(
                                onSongClick = { songId ->
                                    navController.navigate(Routes.songDetail(songId))
                                },
                                onAddSongClick = {
                                    navController.navigate(Routes.ADD)
                                },
                                onPlaySong = {
                                    navController.navigate(Routes.NOW_PLAYING) {
                                        launchSingleTop = true
                                    }
                                },
                                onDiscoverClick = {
                                    navController.navigate(Routes.add(0))
                                },
                                onOpenPlaylist = { playlistId ->
                                    navController.navigate(Routes.playlistDetail(playlistId))
                                }
                            )
                        }

                        composable(Routes.HOME) {
                            HomeScreen(
                                onPlayStarted = {
                                    navController.navigate(Routes.NOW_PLAYING) {
                                        launchSingleTop = true
                                    }
                                },
                                onOpenLibrary = {
                                    navController.navigateTab(Routes.LIBRARY)
                                },
                                onOpenSettings = {
                                    navController.navigate(Routes.SETTINGS)
                                }
                            )
                        }

                        composable(Routes.SETTINGS) {
                            SettingsScreen(
                                autoUpdates = autoUpdates,
                                setAutoUpdates = setAutoUpdates,
                                checkForUpdates = checkForUpdates,
                                onBack = { navController.popBackStack() },
                                onBackupClick = { navController.navigate(Routes.BACKUP) },
                                onGuideClick = { tour.start(tourSteps, tourNavigator) }
                            )
                        }

                        composable(
                            route = Routes.ADD_PATTERN,
                            arguments = listOf(
                                navArgument("initialUrl") {
                                    type = NavType.StringType
                                    defaultValue = ""
                                    nullable = true
                                },
                                navArgument("mode") {
                                    type = NavType.IntType
                                    defaultValue = -1
                                },
                                navArgument("query") {
                                    type = NavType.StringType
                                    defaultValue = ""
                                }
                            )
                        ) { backStackEntry ->
                            val modeArg =
                                backStackEntry.arguments?.getInt("mode")?.takeIf { it in 0..1 }
                            AddScreen(
                                initialUrl = backStackEntry.arguments?.getString("initialUrl"),
                                initialMode = modeArg,
                                initialQuery = backStackEntry.arguments?.getString("query")
                                    .orEmpty(),
                                onSongAdded = { songId ->
                                    // Return to wherever Add was opened from, then show the song.
                                    navController.popBackStack()
                                    navController.navigate(Routes.songDetail(songId))
                                },
                                onPlaylistDone = {
                                    navController.popBackStack()
                                },
                                onPlayResult = {
                                    navController.navigate(Routes.NOW_PLAYING) {
                                        launchSingleTop = true
                                    }
                                },
                                onOpenSettings = {
                                    navController.navigate(Routes.SETTINGS)
                                },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(Routes.BACKUP) {
                            BackupScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            Routes.NOW_PLAYING,
                            enterTransition = {
                                fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                    slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 8 }
                            },
                            exitTransition = {
                                fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                                    slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it / 8 }
                            },
                            popEnterTransition = {
                                fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                                    slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 10 }
                            },
                            popExitTransition = {
                                fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                                    slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it / 10 }
                            }
                        ) {
                            NowPlayingScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            route = Routes.SONG_DETAIL,
                            arguments = listOf(
                                navArgument("songId") { type = NavType.LongType }
                            ),
                            enterTransition = {
                                fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 10 }
                            },
                            exitTransition = {
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { -it / 12 }
                            },
                            popEnterTransition = {
                                fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 12 }
                            },
                            popExitTransition = {
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { it / 10 }
                            }
                        ) {
                            SongDetailScreen(
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            route = Routes.PLAYLIST_DETAIL,
                            arguments = listOf(
                                navArgument("playlistId") { type = NavType.LongType }
                            ),
                            enterTransition = {
                                fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 10 }
                            },
                            exitTransition = {
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { -it / 12 }
                            },
                            popEnterTransition = {
                                fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 12 }
                            },
                            popExitTransition = {
                                fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { it / 10 }
                            }
                        ) {
                            PlaylistDetailScreen(
                                onBack = { navController.popBackStack() },
                                onPlayStarted = {
                                    navController.navigate(Routes.NOW_PLAYING) {
                                        launchSingleTop = true
                                    }
                                },
                                onOpenSong = { songId ->
                                    navController.navigate(Routes.songDetail(songId))
                                }
                            )
                        }
                    }
                }
            }

            // The tour rides above everything — scrim, cutouts and the
            // finish panel (starter downloads + search) live here.
            GuidedTourOverlay(
                controller = tour,
                onSearchRequest = { query ->
                    tour.end()
                    onboardingViewModel.complete()
                    navController.navigate(Routes.addSearch(query)) {
                        popUpTo(Routes.HOME) {
                            inclusive = false
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onDownloadStarters = { tracks ->
                    onboardingViewModel.downloadStarterTracks(tracks)
                    endTourAtHome()
                },
                onFinish = { endTourAtHome() }
            )
        }
    }
}
