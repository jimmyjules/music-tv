package dev.musictv.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.tv.material3.Icon
import androidx.tv.material3.NavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.NavigationDrawerItemDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import dev.musictv.AppGraph
import dev.musictv.R
import dev.musictv.auth.ui.AccountScreen
import dev.musictv.auth.ui.LoginScreen
import dev.musictv.ui.browse.BrowseScreen
import dev.musictv.ui.common.safeRequest
import dev.musictv.ui.detail.AlbumScreen
import dev.musictv.ui.detail.ArtistScreen
import dev.musictv.ui.detail.PlaylistScreen
import dev.musictv.ui.home.HomeScreen
import dev.musictv.ui.library.LibraryScreen
import dev.musictv.ui.player.MiniPlayer
import dev.musictv.ui.player.NowPlayingScreen
import dev.musictv.ui.search.SearchScreen
import dev.musictv.ui.settings.SettingsScreen
import dev.musictv.ui.theme.MusicColors
import kotlinx.coroutines.launch

private data class DrawerEntry(val route: String, val icon: ImageVector, val label: Int)

private val drawerEntries = listOf(
    DrawerEntry(Routes.HOME, Icons.Filled.Home, R.string.nav_home),
    DrawerEntry(Routes.SEARCH, Icons.Filled.Search, R.string.nav_search),
    DrawerEntry(Routes.LIBRARY, Icons.Filled.LibraryMusic, R.string.nav_library),
    DrawerEntry(Routes.NOW_PLAYING, Icons.Filled.MusicNote, R.string.nav_now_playing),
    DrawerEntry(Routes.SETTINGS, Icons.Filled.Settings, R.string.nav_settings),
    DrawerEntry(Routes.ACCOUNT, Icons.Filled.AccountCircle, R.string.nav_account),
)

/** Routes shown full screen, without drawer and mini player. */
private val fullScreen = setOf(Routes.NOW_PLAYING, Routes.LOGIN)

fun NavHostController.navigateTop(route: String) {
    if (route == Routes.NOW_PLAYING) {
        navigate(route) { launchSingleTop = true }
        return
    }
    navigate(route) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun MusicTvRoot() {
    val context = LocalContext.current
    val graph = remember { AppGraph.get(context) }
    val nav = rememberNavController()
    val menu = remember { mutableStateOf<MenuRequest?>(null) }
    val actions = remember(nav) { UiActions(nav, graph.player, menu) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val showChrome = route != null && route !in fullScreen

    var lastTop by remember { mutableStateOf(Routes.HOME) }
    LaunchedEffect(route) { if (route != null && route in Routes.topLevel) lastTop = route }
    val selectedRoute = if (route == Routes.NOW_PLAYING) Routes.NOW_PLAYING else lastTop

    var drawerFocused by remember { mutableStateOf(false) }
    val drawerRequesters = remember { drawerEntries.associate { it.route to FocusRequester() } }
    val scope = rememberCoroutineScope()

    CompositionLocalProvider(LocalActions provides actions) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            colors = SurfaceDefaults.colors(containerColor = MusicColors.Background, contentColor = MusicColors.OnSurface),
        ) {
            NavigationDrawer(
                drawerState = rememberDrawerState(androidx.tv.material3.DrawerValue.Closed),
                drawerContent = {
                    if (showChrome) {
                        Column(
                            Modifier
                                .fillMaxHeight()
                                .background(Brush.horizontalGradient(listOf(Color.Black, Color.Black.copy(alpha = 0.85f), Color.Transparent)))
                                .padding(12.dp)
                                .selectableGroup()
                                .onFocusChanged { drawerFocused = it.hasFocus }
                                .focusRestorer(drawerRequesters.getValue(selectedRoute)),
                            verticalArrangement = Arrangement.spacedBy(6.dp, androidx.compose.ui.Alignment.CenterVertically),
                        ) {
                            drawerEntries.forEach { e ->
                                NavigationDrawerItem(
                                    selected = selectedRoute == e.route,
                                    onClick = { nav.navigateTop(e.route) },
                                    leadingContent = { Icon(e.icon, contentDescription = null) },
                                    colors = NavigationDrawerItemDefaults.colors(
                                        selectedContainerColor = MusicColors.Accent.copy(alpha = 0.35f),
                                        focusedContainerColor = Color.White,
                                        focusedContentColor = Color.Black,
                                        focusedSelectedContainerColor = Color.White,
                                        focusedSelectedContentColor = Color.Black,
                                    ),
                                    modifier = Modifier.focusRequester(drawerRequesters.getValue(e.route)),
                                ) { Text(stringResource(e.label)) }
                            }
                        }
                    }
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        AppNavHost(nav)
                    }
                    if (showChrome) MiniPlayer(onOpen = { actions.openNowPlaying() })
                }
            }
        }

        // Back on a drawer destination: first move to the drawer, then go Home, then ask whether to exit.
        var showExit by remember { mutableStateOf(false) }
        BackHandler(enabled = route != null && route in Routes.topLevel) {
            when {
                !drawerFocused -> scope.launch { drawerRequesters.getValue(selectedRoute).safeRequest() }
                route != Routes.HOME -> nav.navigateTop(Routes.HOME)
                else -> showExit = true
            }
        }
        if (showExit) {
            val player = AppGraph.get(context).player
            ExitDialog(
                isPlaying = player.state.value.isPlaying,
                onExitAndStop = {
                    showExit = false
                    player.stop()
                    (context as? Activity)?.finish()
                },
                onExitKeepPlaying = {
                    showExit = false
                    (context as? Activity)?.finish()
                },
                onDismiss = { showExit = false },
            )
        }

        menu.value?.let { req -> ItemContextMenu(req.item, actions, onDismiss = { menu.value = null }) }
    }
}

@Composable
private fun AppNavHost(nav: NavHostController) {
    val idArg = listOf(navArgument("id") { type = NavType.StringType })
    NavHost(
        navController = nav,
        startDestination = Routes.HOME,
        // Short fades only: cheap on Fire TV and keeps focus changes snappy.
        enterTransition = { fadeIn(tween(120)) },
        exitTransition = { fadeOut(tween(80)) },
        popEnterTransition = { fadeIn(tween(120)) },
        popExitTransition = { fadeOut(tween(80)) },
    ) {
        composable(Routes.HOME) { HomeScreen() }
        composable(Routes.SEARCH) { SearchScreen() }
        composable(Routes.LIBRARY) { LibraryScreen(onLogin = { nav.navigate(Routes.LOGIN) }, onAccount = { nav.navigateTop(Routes.ACCOUNT) }) }
        composable(Routes.SETTINGS) { SettingsScreen() }
        composable(Routes.ACCOUNT) { AccountScreen(onLogin = { nav.navigate(Routes.LOGIN) }) }
        composable(Routes.LOGIN) { LoginScreen(onDone = { nav.popBackStack() }) }
        composable(Routes.NOW_PLAYING) { NowPlayingScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.ALBUM, idArg) { AlbumScreen(it.arguments?.getString("id").orEmpty()) }
        composable(Routes.ARTIST, idArg) { ArtistScreen(it.arguments?.getString("id").orEmpty()) }
        composable(Routes.PLAYLIST, idArg) { PlaylistScreen(it.arguments?.getString("id").orEmpty()) }
        composable(
            Routes.BROWSE,
            listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("params") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { BrowseScreen(it.arguments?.getString("id").orEmpty(), it.arguments?.getString("params")) }
    }
}
