// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.visible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.scale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.error
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.account
import com.mocharealm.bell.resources.create_playlist
import com.mocharealm.bell.resources.create_station
import com.mocharealm.bell.resources.done_editing
import com.mocharealm.bell.resources.edit_pins
import com.mocharealm.bell.resources.edit_sections
import com.mocharealm.bell.resources.favorite_artist
import com.mocharealm.bell.resources.mix_title
import com.mocharealm.bell.resources.more
import com.mocharealm.bell.resources.name_ascending
import com.mocharealm.bell.resources.name_descending
import com.mocharealm.bell.resources.play_all
import com.mocharealm.bell.resources.refresh_library
import com.mocharealm.bell.resources.settings
import com.mocharealm.bell.resources.settings_reset
import com.mocharealm.bell.resources.share
import com.mocharealm.bell.resources.share_artist
import com.mocharealm.bell.resources.shuffle
import com.mocharealm.bell.resources.songs
import com.mocharealm.bell.resources.sort
import com.mocharealm.bell.resources.suggest_less
import com.mocharealm.bell.ui.composables.AmbientArtwork
import com.mocharealm.bell.ui.composables.BellBackHandler
import com.mocharealm.bell.ui.composables.LocalMusicArtworkColors
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.LocalMusicDownloadProgress
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicLibraryDialog
import com.mocharealm.bell.ui.composables.MusicMenuSource
import com.mocharealm.bell.ui.composables.MusicQueueNotice
import com.mocharealm.bell.ui.composables.MusicSystemBars
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.musicShape
import com.mocharealm.bell.ui.composables.rememberMusicSharer
import com.mocharealm.bell.ui.composables.songMenu
import com.mocharealm.bell.ui.nav.ArtworkNavigation
import com.mocharealm.bell.ui.nav.LocalArtworkNavigation
import com.mocharealm.bell.ui.nav.LocalMusicPlayerBackdropHost
import com.mocharealm.bell.ui.nav.LocalPlayerArtworkRole
import com.mocharealm.bell.ui.nav.LocalPlayerMotion
import com.mocharealm.bell.ui.nav.MusicNavigationHost
import com.mocharealm.bell.ui.nav.MusicPlayerBackdropHost
import com.mocharealm.bell.ui.nav.NavigationIntent
import com.mocharealm.bell.ui.nav.NavigationViewModel
import com.mocharealm.bell.ui.nav.PlayerArtworkRole
import com.mocharealm.bell.ui.nav.PlayerMotion
import com.mocharealm.bell.ui.nav.RouteKey
import com.mocharealm.bell.ui.nav.Routes
import com.mocharealm.bell.ui.nav.playerDrag
import com.mocharealm.bell.ui.nav.playerPanelShape
import com.mocharealm.bell.ui.nav.playerWindowCorners
import com.mocharealm.bell.ui.nav.routeTitle
import com.mocharealm.bell.ui.screen.album.AlbumDetailContentState
import com.mocharealm.bell.ui.screen.album.AlbumDetailStateHolder
import com.mocharealm.bell.ui.screen.album.AlbumIntent
import com.mocharealm.bell.ui.screen.album.FavoriteSongsBackground
import com.mocharealm.bell.ui.screen.credits.CreditsIntent
import com.mocharealm.bell.ui.screen.credits.CreditsState
import com.mocharealm.bell.ui.screen.home.HomeIntent
import com.mocharealm.bell.ui.screen.library.LibraryEditing
import com.mocharealm.bell.ui.screen.library.LibraryPreferencesUiState
import com.mocharealm.bell.ui.screen.library.composables.LibraryCollection
import com.mocharealm.bell.ui.screen.library.composables.LibrarySort
import com.mocharealm.bell.ui.screen.login.LoginScreen
import com.mocharealm.bell.ui.screen.player.PlayerIntent
import com.mocharealm.bell.ui.screen.player.composables.MusicMiniPlayer
import com.mocharealm.bell.ui.screen.player.composables.recordMiniPlayerContent
import com.mocharealm.bell.ui.screen.player.composables.recordPlayerSurface
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import com.mocharealm.bell.ui.utils.displayText
import com.mocharealm.bell.ui.utils.rememberMenuStrings
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun BellAppContent(
    session: Session?,
    libraryPreferences: LibraryPreferencesUiState,
    downloadProgress: State<Map<String, Float>>,
    appFeatures: BellAppFeatures,
    preferences: Map<String, String>,
    darkTheme: Boolean,
    initialRoute: String,
) {
    val displayLocaleTag = preferences["general.language"] ?: "system"

    val routeTitles =
        (listOf(
                Routes.Home,
                Routes.Library,
                Routes.Search,
                Routes.Albums,
                Routes.Playlists,
                Routes.Artists,
                Routes.Songs,
                Routes.Favorites,
                Routes.FavoriteSongs,
                Routes.Settings,
                Routes.SettingsAccount,
                Routes.SettingsPersonalInformation,
                Routes.SettingsAudio,
                Routes.SettingsData,
                Routes.SettingsGeneral,
                Routes.SettingsNowPlaying,
                Routes.SettingsSoundCheck,
                Routes.SettingsAbout,
                Routes.SettingsLicenses,
                Routes.SettingsFullLicenses,
                Routes.SettingsFeedback,
                Routes.SettingsDebugLogs,
                Routes.Recent,
                Routes.Downloaded,
                Routes.DownloadedAlbums,
                Routes.DownloadedArtists,
                Routes.DownloadedPlaylists,
                Routes.DownloadedSongs,
                Routes.DownloadedFavoriteSongs,
            ) +
                listOf(
                    Routes.settingsPreference(Routes.SettingsAudio, "audio.transitions"),
                    Routes.settingsPreference(Routes.SettingsData, "data.cellularQuality"),
                    Routes.settingsPreference(Routes.SettingsData, "data.wifiQuality"),
                    Routes.settingsPreference(Routes.SettingsData, "data.downloadQuality"),
                    Routes.settingsPreference(Routes.SettingsData, "data.artworkCache"),
                    Routes.settingsPreference(Routes.SettingsData, "data.streamingCache"),
                    Routes.settingsPreference(Routes.SettingsGeneral, "general.firstScreen"),
                    Routes.settingsPreference(Routes.SettingsGeneral, "general.theme"),
                    Routes.settingsPreference(Routes.SettingsGeneral, "general.language"),
                    Routes.settingsPreference(Routes.SettingsGeneral, "general.animatedArtWifi"),
                    Routes.settingsPreference(Routes.SettingsNowPlaying, "player.plusEffect"),
                    Routes.settingsPreference(Routes.SettingsNowPlaying, "lyrics.style"),
                    Routes.settingsPreference(
                        Routes.SettingsNowPlaying,
                        "lyrics.translationLanguage",
                    ),
                    Routes.settingsPreference(Routes.SettingsNowPlaying, "lyrics.phonetics"),
                    Routes.settingsInfo(Routes.SettingsAccount, "devices"),
                    Routes.settingsInfo(Routes.SettingsAccount, "server-name"),
                    Routes.settingsInfo(Routes.SettingsAccount, "server-address"),
                    Routes.settingsInfo(Routes.SettingsPersonalInformation, "change-avatar"),
                    Routes.settingsInfo(Routes.SettingsPersonalInformation, "change-password"),
                    Routes.settingsInfo(Routes.SettingsAudio, "equalizer"),
                    Routes.settingsInfo(Routes.SettingsAudio, "decoder"),
                    Routes.settingsInfo(Routes.SettingsAudio, "spatial-audio"),
                    Routes.settingsInfo(Routes.SettingsAudio, "output"),
                ))
            .associateWith { routeTitle(it, displayLocaleTag) }

    val menuStrings = rememberMenuStrings()
    val headerStrings =
        BellAppHeaderStrings(
            mixTitle = stringResource(Res.string.mix_title),
            account = stringResource(Res.string.account),
            createPlaylist = stringResource(Res.string.create_playlist),
            createStation = stringResource(Res.string.create_station),
            editPins = stringResource(Res.string.edit_pins),
            editSections = stringResource(Res.string.edit_sections),
            doneEditing = stringResource(Res.string.done_editing),
            favoriteArtist = stringResource(Res.string.favorite_artist),
            more = stringResource(Res.string.more),
            nameAscending = stringResource(Res.string.name_ascending),
            nameDescending = stringResource(Res.string.name_descending),
            playAll = stringResource(Res.string.play_all),
            refreshLibrary = stringResource(Res.string.refresh_library),
            resetLyricsStyle = stringResource(Res.string.settings_reset),
            settings = stringResource(Res.string.settings),
            share = stringResource(Res.string.share),
            shareArtist = stringResource(Res.string.share_artist),
            shuffle = stringResource(Res.string.shuffle),
            songs = stringResource(Res.string.songs),
            sort = stringResource(Res.string.sort),
            suggestLess = stringResource(Res.string.suggest_less),
        )

    val clientPreferences = preferences
    val libraryEditing = remember(session) { LibraryEditing() }
    val collections =
        remember(session) {
            val songs = listOf(LibrarySort.Title, LibrarySort.Added, LibrarySort.Artist)
            val albums =
                listOf(
                    LibrarySort.Title,
                    LibrarySort.Added,
                    LibrarySort.LastPlayed,
                    LibrarySort.Updated,
                )
            val playlists = albums + LibrarySort.PlaylistType
            mapOf(
                Routes.Albums to LibraryCollection(albums),
                Routes.DownloadedAlbums to LibraryCollection(albums),
                Routes.Playlists to LibraryCollection(playlists, LibrarySort.PlaylistType),
                Routes.DownloadedPlaylists to
                    LibraryCollection(playlists, LibrarySort.PlaylistType),
                Routes.Songs to LibraryCollection(songs, allowsGrid = false),
                Routes.DownloadedSongs to LibraryCollection(songs, allowsGrid = false),
            )
        }
    val collectionMenus = collections.mapValues { (_, collection) -> collection.menu() }
    val navigator = remember { NavigationViewModel(initialRoute) }
    val scope = rememberCoroutineScope()
    val navigation by navigator.state.collectAsState()
    val tab = navigation.tab.value
    val route = navigation.route
    val backStack = navigation.backStack.map { it.value }
    val loginViewModel = appFeatures.login
    val libraryScreenState by appFeatures.libraryState.collectAsState()
    val catalogState by appFeatures.catalogState.collectAsState()
    val downloadState by appFeatures.downloadState.collectAsState()
    val libraryActions = appFeatures.libraryActions
    val libraryDialogState by appFeatures.libraryDialogState.collectAsState()
    val libraryDialogActions = appFeatures.libraryDialogActions
    val homeViewModel = appFeatures.home
    val playerViewModel = appFeatures.player
    val playerFeatureState by playerViewModel.state.collectAsState()
    val albumViewModel = appFeatures.album
    val albumFeatureState by albumViewModel.state.collectAsState()
    val artistsViewModel = appFeatures.artists
    val playlistsViewModel = appFeatures.playlists
    val playlistsState by playlistsViewModel.state.collectAsState()
    val artistViewModel = appFeatures.artist
    val artistFeatureState by artistViewModel.state.collectAsState()
    val creditsViewModel = appFeatures.credits
    val creditsFeatureState by appFeatures.creditsState.collectAsState()
    val searchViewModel = appFeatures.search
    val playerMotion = remember(scope) { PlayerMotion(scope) }
    val miniLayer = rememberGraphicsLayer()
    val miniContentLayer = rememberGraphicsLayer()
    val playerLayer = rememberGraphicsLayer()
    val windowCorners = playerWindowCorners()
    LaunchedEffect(playerFeatureState.current?.id) {
        if (playerFeatureState.current == null) playerMotion.settle(false)
    }
    val artworkNavigation = remember { ArtworkNavigation() }
    val artworkColors = remember { mutableStateMapOf<String, Color>() }
    val playerBackdrop = remember { MusicPlayerBackdropHost() }
    val detailOwners = remember(session) { mutableStateMapOf<RouteKey, AlbumDetailStateHolder>() }
    val composedDetailPages = remember(detailOwners) { mutableStateMapOf<String, Int>() }
    DisposableEffect(detailOwners) {
        onDispose { detailOwners.values.forEach(AlbumDetailStateHolder::close) }
    }
    val creditsSnapshots = remember(session) { mutableMapOf<RouteKey, CreditsState>() }
    val creditsDark = darkTheme
    val pageKey = route
    val initialDetailKey =
        navigation.backStack.lastOrNull { it.value == pageKey } ?: RouteKey(pageKey)
    val activeDetailOwner =
        if (pageKey.startsWith("album:"))
            detailOwners.getOrPut(initialDetailKey) {
                appFeatures.createAlbumDetail(initialDetailKey)
            }
        else null
    val composedDetailRoutes = composedDetailPages.keys.toSet()
    LaunchedEffect(navigation.backStack, composedDetailRoutes) {
        val retained = navigation.backStack.toSet()
        detailOwners.keys
            .filter { it !in retained && it.value !in composedDetailRoutes }
            .forEach { key ->
                detailOwners.remove(key)?.close()
            }
    }
    if (activeDetailOwner != null) {
        initialDetailKey.itemSeed?.let { activeDetailOwner.showRoute(it, initialDetailKey.offline) }
    }
    val albumDetailState =
        activeDetailOwner?.state?.collectAsState()?.value ?: AlbumDetailContentState()
    fun openDetail(item: Item, offline: Boolean) {
        creditsViewModel.accept(CreditsIntent.Close)
        val routeKey = RouteKey("album:${item.id}${if (offline) ":offline" else ""}", item, offline)
        val owner = detailOwners.getOrPut(routeKey) { appFeatures.createAlbumDetail(routeKey) }
        owner.showRoute(item, offline)
        navigator.accept(NavigationIntent.ShowDetail(routeKey.value, item, offline))
    }
    SideEffect {
        appFeatures.detailNavigation.onOpen = ::openDetail
        appFeatures.detailNavigation.currentAlbum = { activeDetailOwner?.activeAlbum }
        appFeatures.detailNavigation.onInvalidate = {
            detailOwners.values.forEach(AlbumDetailStateHolder::invalidateCache)
        }
        appFeatures.detailNavigation.onUpdateTracks = { id, favorite ->
            detailOwners.values.forEach { it.updateTracks(id, favorite) }
        }
        appFeatures.detailNavigation.onUpdateAlbum = { item ->
            detailOwners.values
                .filter { it.activeAlbum?.id == item.id }
                .forEach { it.updateAlbum(item) }
        }
        appFeatures.detailNavigation.onRefresh = { item ->
            detailOwners.entries
                .firstOrNull { it.value.activeAlbum?.id == item.id }
                ?.let { (key, owner) -> owner.showRoute(item, key.offline) }
        }
        appFeatures.detailNavigation.onClose = {
            if (pageKey.startsWith("album:") && navigation.backStack.size > 1)
                navigator.accept(NavigationIntent.Back)
        }
    }
    val creditsItem = creditsFeatureState.item
    LaunchedEffect(creditsItem?.id) {
        if (creditsItem != null) {
            val creditsRoute = "credits:${creditsItem.id}"
            if (navigator.state.value.route != creditsRoute) {
                navigator.accept(NavigationIntent.ShowDetail(creditsRoute, creditsItem, false))
            }
        }
    }
    creditsFeatureState.item?.let {
        creditsSnapshots[RouteKey("credits:${it.id}", it)] = creditsFeatureState
    }
    LaunchedEffect(pageKey, libraryEditing) {
        if (pageKey != Routes.Library) libraryEditing.close()
    }
    LaunchedEffect(pageKey, playerMotion.visible, session) {
        homeViewModel.accept(HomeIntent.SetVisible(pageKey == Routes.Home && !playerMotion.visible))
    }
    val albums =
        remember(catalogState.albums, catalogState.songs) {
            catalogState.albums.ifEmpty {
                catalogState.songs
                    .filter { !it.album.isNullOrBlank() }
                    .groupBy { it.album }
                    .map { (name, songs) ->
                        Item(
                            id = "jellify-album:$name",
                            name = name.orEmpty(),
                            type = "MusicAlbum",
                            albumArtist = songs.first().artist,
                            ticks = songs.sumOf { it.ticks },
                        )
                    }
            }
        }
    fun navigate(next: String) {
        creditsViewModel.accept(CreditsIntent.Close)
        navigator.accept(NavigationIntent.Navigate(next))
        albumViewModel.accept(AlbumIntent.Close)
    }
    val share = rememberMusicSharer()
    val miniOfflineOnly = LocalMusicOffline.current
    MusicSystemBars(
        playerMotion.pastMidpoint ||
            creditsDark ||
            Routes.isFavoriteSongs(pageKey) ||
            (albumDetailState.album != null && albumDetailState.album?.type != "MusicArtist")
    )
    when {
        session == null -> LoginScreen(loginViewModel)
        else ->
            Box {
                CompositionLocalProvider(
                    LocalMusicArtworkColors provides artworkColors,
                    LocalMusicDownloadProgress provides downloadProgress,
                    LocalMusicPlayerBackdropHost provides playerBackdrop,
                    LocalArtworkNavigation provides artworkNavigation,
                    LocalPlayerMotion provides playerMotion,
                ) {
                    MusicMenuSource {
                        BoxWithConstraints(
                            Modifier.fillMaxSize().onGloballyPositioned {
                                playerMotion.screenBounds = it.boundsInRoot()
                            }
                        ) {
                            val tabletMode = maxWidth >= 600.dp
                            val heightPx = with(LocalDensity.current) { maxHeight.toPx() }
                            val velocityThreshold = with(LocalDensity.current) { 700.dp.toPx() }
                            Box(
                                Modifier.fillMaxSize()
                                    .drawWithContent {
                                        // The full player is opaque. Keep navigation state and
                                        // layout,
                                        // but do not replay its images and glass behind every
                                        // lyric frame.
                                        if (playerMotion.progress < 1f) drawContent()
                                    }
                                    .graphicsLayer {
                                        val scale = 1f - .1f * playerMotion.progress
                                        scaleX = scale
                                        scaleY = scale
                                        shape = playerPanelShape(1f, windowCorners)
                                        clip = playerMotion.visible
                                    }
                                    .onGloballyPositioned {
                                        playerMotion.navigationCoordinates = it
                                    }
                            ) {
                                val pageContext =
                                    BellAppPageContext(
                                        catalogState = catalogState,
                                        downloadState = downloadState,
                                        session = session,
                                        libraryPreferences = libraryPreferences,
                                        pageKey = pageKey,
                                        route = route,
                                        detailOwners = detailOwners,
                                        creditsSnapshots = creditsSnapshots,
                                        creditsState = creditsFeatureState,
                                        appFeatures = appFeatures,
                                        libraryScreenState = libraryScreenState,
                                        libraryEditing = libraryEditing,
                                        collections = collections,
                                        albums = albums,
                                        clientPreferences = clientPreferences,
                                        displayLocaleTag = displayLocaleTag,
                                        creditsDark = creditsDark,
                                        menuStrings = menuStrings,
                                        share = share,
                                        navigate = ::navigate,
                                        completeSettingsSelection = {
                                            navigator.accept(NavigationIntent.PopTo(it))
                                        },
                                        playerMotion = playerMotion,
                                        playerState = playerFeatureState,
                                    )
                                val headerContext =
                                    BellAppHeaderContext(
                                        catalogState = catalogState,
                                        downloadState = downloadState,
                                        session = session,
                                        libraryPreferences = libraryPreferences,
                                        detailOwners = detailOwners,
                                        creditsSnapshots = creditsSnapshots,
                                        routeTitles = routeTitles,
                                        collectionMenus = collectionMenus,
                                        libraryEditing = libraryEditing,
                                        appFeatures = appFeatures,
                                        menuStrings = menuStrings,
                                        share = share,
                                        navigate = ::navigate,
                                        displayLocaleTag = displayLocaleTag,
                                        creditsDark = creditsDark,
                                        strings = headerStrings,
                                    )
                                MusicNavigationHost(
                                    route = pageKey,
                                    backStack = backStack,
                                    selectedTab = tab,
                                    searchModel = searchViewModel,
                                    header = { key -> BellAppHeader(key, headerContext) },
                                    onBack = { key ->
                                        if (!key.startsWith("credits:")) {
                                            creditsViewModel.accept(CreditsIntent.Close)
                                        }
                                        navigator.accept(NavigationIntent.Back)
                                        if (key.startsWith("credits:")) {
                                            creditsSnapshots[RouteKey(key)]
                                                ?.item
                                                ?.let(appFeatures.credits::open)
                                        }
                                    },
                                    onTab = {
                                        creditsViewModel.accept(CreditsIntent.Close)
                                        navigator.accept(NavigationIntent.SelectTab(it))
                                        albumViewModel.accept(AlbumIntent.Close)
                                    },
                                    onSearch = { navigate(Routes.Search) },
                                    background = { key ->
                                        val detail = detailOwners[RouteKey(key)]?.state?.value
                                        val detailAlbum = detail?.album
                                        CompositionLocalProvider(
                                            LocalMusicOffline provides (detail?.offline ?: false)
                                        ) {
                                            if (key.startsWith("credits:"))
                                                Box(
                                                    Modifier.fillMaxSize()
                                                        .background(
                                                            if (creditsDark) Color.Black
                                                            else Color(0xFFF2F2F7)
                                                        )
                                                )
                                            else if (Routes.isFavoriteSongs(key))
                                                Box(
                                                    Modifier.fillMaxSize()
                                                        .background(FavoriteSongsBackground)
                                                )
                                            else if (
                                                key.startsWith("album:") && detailAlbum != null
                                            )
                                                AmbientArtwork(
                                                    albumFeatureState.artwork,
                                                    detailAlbum,
                                                    detail.offline,
                                                    libraryActions.loadArtwork,
                                                    albumViewModel::loadArtworkPixels,
                                                )
                                            else
                                                Box(
                                                    Modifier.fillMaxSize()
                                                        .background(
                                                            if (creditsDark) Color.Black
                                                            else Color.White
                                                        )
                                                )
                                        }
                                    },
                                    miniPlayer = {
                                        CompositionLocalProvider(
                                            LocalPlayerArtworkRole provides PlayerArtworkRole.Mini
                                        ) {
                                            MusicMiniPlayer(
                                                state = playerFeatureState,
                                                viewModel = playerViewModel,
                                                trackMenu = { item ->
                                                    songMenu(
                                                        menuStrings,
                                                        catalogState.libraryMenuState(
                                                            session,
                                                            libraryPreferences,
                                                            catalogState,
                                                            downloadState,
                                                        ),
                                                        appFeatures.libraryMenuActions,
                                                        item,
                                                        share,
                                                        leavePlayer = {
                                                            if (playerFeatureState.current != null)
                                                                playerMotion.settle(true)
                                                        },
                                                        offlineOnly = miniOfflineOnly,
                                                    )
                                                },
                                                modifier =
                                                    Modifier.onGloballyPositioned(
                                                            playerMotion::updateMiniBounds
                                                        )
                                                        .recordPlayerSurface(
                                                            miniLayer,
                                                            recordWhenHidden = {
                                                                playerMotion
                                                                    .showMiniTransitionContent
                                                            },
                                                        ) {
                                                            playerMotion.progress == 0f
                                                        }
                                                        .then(
                                                            if (playerFeatureState.current != null)
                                                                Modifier.playerDrag(
                                                                    playerMotion,
                                                                    heightPx,
                                                                    velocityThreshold,
                                                                )
                                                            else Modifier
                                                        ),
                                                transitionContent =
                                                    Modifier.recordMiniPlayerContent(
                                                        miniContentLayer
                                                    ),
                                                tabletMode = tabletMode,
                                                onPanel = { panel ->
                                                    playerViewModel.accept(
                                                        PlayerIntent.SelectPanel(panel)
                                                    )
                                                    playerViewModel.accept(
                                                        PlayerIntent.RevealControls
                                                    )
                                                    playerMotion.settle(true)
                                                },
                                            ) {
                                                if (playerFeatureState.current != null)
                                                    playerMotion.settle(true)
                                            }
                                        }
                                    },
                                    content = { key ->
                                        if (key.startsWith("album:")) {
                                            // Navigation keeps the outgoing page composed during
                                            // its exit.
                                            DisposableEffect(composedDetailPages, key) {
                                                composedDetailPages[key] =
                                                    (composedDetailPages[key] ?: 0) + 1
                                                onDispose {
                                                    val remaining =
                                                        composedDetailPages.getValue(key) - 1
                                                    if (remaining == 0) {
                                                        composedDetailPages.remove(key)
                                                    } else {
                                                        composedDetailPages[key] = remaining
                                                    }
                                                }
                                            }
                                        }
                                        BellAppPageContent(key, pageContext)
                                    },
                                )
                            }
                            BellPlayerOverlay(
                                state =
                                    BellPlayerOverlayState(
                                        current = playerFeatureState.current,
                                        session = session,
                                        audio = playerFeatureState.audio,
                                        artwork =
                                            catalogState.musicArtworkState(
                                                libraryScreenState.artwork.sessionRevision,
                                                session,
                                            ),
                                        menu =
                                            catalogState.libraryMenuState(
                                                session,
                                                libraryPreferences,
                                                catalogState,
                                                downloadState,
                                            ),
                                        offlineOnly = miniOfflineOnly,
                                    ),
                                actions =
                                    BellPlayerOverlayActions(
                                        libraryMenu = appFeatures.libraryMenuActions,
                                        share = share,
                                        addSongsToQueue = {
                                            appFeatures.libraryDialogActions.show(
                                                LibraryDialog.AddToQueue
                                            )
                                        },
                                    ),
                                strings = menuStrings,
                                viewModel = playerViewModel,
                                motion = playerMotion,
                                heightPx = heightPx,
                                velocityThreshold = velocityThreshold,
                                miniContentLayer = miniContentLayer,
                                playerLayer = playerLayer,
                                windowCorners = windowCorners,
                            )
                            BellBackHandler(
                                pageKey == Routes.Library && libraryEditing.mode != null
                            ) {
                                libraryEditing.finish(libraryActions)
                            }
                            BellBackHandler(playerMotion.visible) {
                                playerMotion.settle(false)
                            }
                            CompositionLocalProvider(
                                LocalMusicDark provides playerMotion.pastMidpoint
                            ) {
                                MusicLibraryDialog(libraryDialogState, libraryDialogActions)
                            }
                            MusicQueueNotice(
                                appFeatures.nextQueueNotice,
                                Modifier.align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(bottom = 190.dp),
                            )
                            if (
                                catalogState.error != null &&
                                    !Routes.isDownloaded(route) &&
                                    !albumDetailState.offline
                            )
                                Box(
                                    Modifier.align(Alignment.TopCenter)
                                        .statusBarsPadding()
                                        .padding(20.dp)
                                        .clip(musicShape(12.dp))
                                        .background(Color(0xFFFFE8EC))
                                        .clickable { libraryActions.clearError() }
                                        .padding(12.dp)
                                ) {
                                    MusicText(
                                        catalogState.error?.displayText().orEmpty(),
                                        14,
                                        MusicAccent,
                                        lines = 3,
                                    )
                                }
                        }
                    }
                }
            }
    }
}
