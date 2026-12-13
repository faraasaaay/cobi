// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.di

import com.mocharealm.bell.data.network.StreamPreResolver
import com.mocharealm.bell.data.network.networkMusicError
import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.data.storage.PersistentClientPreferencesRepository
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.ListeningCommand
import com.mocharealm.bell.domain.playback.ListeningCommandState
import com.mocharealm.bell.domain.playback.NoopPlaybackCheckpointStore
import com.mocharealm.bell.domain.playback.PlaybackCheckpointCoordinator
import com.mocharealm.bell.domain.playback.PlaybackCheckpointState
import com.mocharealm.bell.domain.playback.PlaybackCheckpointStore
import com.mocharealm.bell.domain.playback.PlaybackNavigationController
import com.mocharealm.bell.domain.playback.PlaybackNavigationOptions
import com.mocharealm.bell.domain.playback.PlaybackPlanningOptions
import com.mocharealm.bell.domain.playback.PlaybackQueueCommandPort
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackServiceController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.playback.PlaybackSessionState
import com.mocharealm.bell.domain.playback.PlaybackSessionStateHolder
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.ArtworkRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.repository.ClientPreferencesStorage
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.LyricsRepository
import com.mocharealm.bell.domain.repository.NoLocalMediaLibrary
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.domain.repository.StreamRepository
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.UserDataRepository
import com.mocharealm.bell.domain.usecase.LoadArtwork
import com.mocharealm.bell.domain.usecase.LoadMusicLibrary
import com.mocharealm.bell.domain.usecase.ManageServerConnections
import com.mocharealm.bell.domain.usecase.ResolveListeningItems
import com.mocharealm.bell.ui.playback.MediaLibraryLifecycle
import com.mocharealm.bell.ui.playback.PlaybackApplicationLifecycle
import com.mocharealm.bell.ui.playback.PlaybackLyricsController
import com.mocharealm.bell.ui.playback.PlaybackRecoveryCoordinator
import com.mocharealm.bell.ui.playback.PlaybackReportController
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryDialogStateHolder
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.session.AccountSessionCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.koin.core.context.startKoin
import org.koin.dsl.module

fun startBell(
    repositories: BellRepositories,
    store: SessionStore,
    clientPreferencesStorage: ClientPreferencesStorage,
    player: AudioPlayer,
    media: LocalMediaLibrary = NoLocalMediaLibrary,
    diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    networkChanges: Flow<Unit> = emptyFlow(),
) = startKoin {
    modules(
        bellModule(
            repositories,
            store,
            clientPreferencesStorage,
            player,
            media,
            diagnostics,
            scope,
            networkChanges,
        )
    )
}

fun bellModule(
    repositories: BellRepositories,
    store: SessionStore,
    clientPreferencesStorage: ClientPreferencesStorage,
    player: AudioPlayer,
    media: LocalMediaLibrary = NoLocalMediaLibrary,
    diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    networkChanges: Flow<Unit> = emptyFlow(),
) = module {
    single<BellRepositories> { repositories }
    single<AccountRepository> { repositories.account }
    single<CatalogRepository> { repositories.catalog }
    single<SearchRepository> { repositories.search }
    single<LyricsRepository> { repositories.lyrics }
    single<PlaylistRepository> { repositories.playlists }
    single<LibraryPreferencesRepository> { repositories.preferences }
    single<UserDataRepository> { repositories.userData }
    single<PlaybackRepository> { repositories.playback }
    single<StreamRepository> { repositories.streams }
    single<ArtworkRepository> { repositories.artwork }
    single<SyncPlayRepository> { repositories.syncPlay }
    single<PlaybackCheckpointStore> {
        media as? PlaybackCheckpointStore ?: NoopPlaybackCheckpointStore
    }
    single<SessionStore> { store }
    single<ClientPreferencesStorage> { clientPreferencesStorage }
    single<ActiveSessionRepository> { PersistentActiveSessionRepository(get()) }
    single<ClientPreferencesRepository> { PersistentClientPreferencesRepository(get()) }
    single<AudioPlayer> { player }
    single<LocalMediaLibrary> { media }
    single<DiagnosticReporter> { diagnostics }
    single<CoroutineScope> { scope }
    single {
        PlaybackSessionStateHolder(
            PlaybackSessionState(
                autoMix =
                    get<ClientPreferencesRepository>().values.value["audio.transitions"]?.let {
                        it != "off"
                    } ?: false
            )
        )
    }
    single { PlaybackQueueController().also { it.bindCommands(get()) } }
    single<PlaybackQueueCommandPort> {
        val session = lazy { get<PlaybackSessionController>() }
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val syncPlay = lazy { get<SyncPlayPlaybackCoordinator>() }
        val checkpoints = lazy { get<PlaybackCheckpointCoordinator>() }
        object : PlaybackQueueCommandPort {
            override fun routeListeningCommand(command: ListeningCommand) =
                syncPlay.value.route(command)

            override fun play(items: List<Item>, index: Int) {
                session.value.play(items, index)
            }

            override fun history() = session.value.state.value.history

            override fun shuffleEnabled() = session.value.state.value.shuffle

            override fun repeatEnabled() = session.value.state.value.repeat

            override fun repeatOneEnabled() = session.value.state.value.repeatOne

            override fun setPlaybackModes(
                shuffle: Boolean,
                repeat: Boolean,
                repeatOne: Boolean,
            ) {
                session.value.setPlaybackModes(shuffle, repeat, repeatOne)
            }

            override fun invalidatePlan() = session.value.invalidatePlan()

            override fun persistPlayback() = checkpoints.value.persistNow()

            override fun stopEngine() = runtime.value.stopEngine()
        }
    }
    single<PlaybackRuntimeController> {
        val scope = get<CoroutineScope>()
        val stateHolder = get<PlaybackSessionStateHolder>()
        val sessionController = lazy { get<PlaybackSessionController>() }
        val navigationController = lazy { get<PlaybackNavigationController>() }
        val checkpointController = lazy { get<PlaybackCheckpointCoordinator>() }
        val artwork = LoadArtwork(get(), get(), get())
        PlaybackRuntimeController(
            scope = scope,
            engine = get(),
            queue = get<PlaybackQueueController>().state,
            session = get<ActiveSessionRepository>().current,
            buffering =
                stateHolder.state
                    .map { it.buffering }
                    .distinctUntilChanged()
                    .stateIn(
                        scope,
                        SharingStarted.Eagerly,
                        stateHolder.state.value.buffering,
                    ),
            setPausedAction = { sessionController.value.setPaused(it) },
            toggleAction = { sessionController.value.toggle() },
            nextAction = { navigationController.value.next() },
            previousAction = { navigationController.value.previous() },
            seekAction = { sessionController.value.seek(it) },
            persistAction = { checkpointController.value.persistNow() },
            artworkAction = { item, width, offline -> artwork(item, width, offline) },
        )
    }
    single<PlaybackCheckpointCoordinator> {
        val queue = get<PlaybackQueueController>()
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val state = get<PlaybackSessionStateHolder>().state
        PlaybackCheckpointCoordinator(
            scope = get(),
            sessions = get(),
            checkpointStore = get(),
            media = get(),
            diagnostics = get(),
            checkpointState = {
                val queued = queue.state.value
                val playback = state.value
                PlaybackCheckpointState(
                    queue = queued.items,
                    index = queued.currentIndex,
                    positionMs = runtime.value.playback.value.positionMs,
                    shuffle = playback.shuffle,
                    repeat = playback.repeat,
                    repeatOne = playback.repeatOne,
                    queueKeys = queued.keys,
                    history = playback.history,
                    manualQueueCount = queued.manualCount,
                    context = playback.queueContext,
                    autoPlay = playback.autoPlay,
                    autoMix = playback.autoMix,
                    unshuffledKeys = queue.shuffleOrder,
                )
            },
        )
    }
    single<PlaybackReportController> {
        PlaybackReportController(
            scope = get(),
            sessions = get(),
            playbackRepository = get(),
            queue = get(),
            runtime = get(),
            library = get(),
        )
    }
    single<PlaybackNavigationController> {
        val state = get<PlaybackSessionStateHolder>().state
        val session = lazy { get<PlaybackSessionController>() }
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val syncPlay = lazy { get<SyncPlayPlaybackCoordinator>() }
        val checkpoints = lazy { get<PlaybackCheckpointCoordinator>() }
        val reports = lazy { get<PlaybackReportController>() }
        PlaybackNavigationController(
            queue = get(),
            options = {
                PlaybackNavigationOptions(
                    state.value.repeat,
                    state.value.repeatOne,
                    state.value.autoPlay,
                )
            },
            routeListeningCommand = { syncPlay.value.route(it) },
            play = { items, index -> session.value.play(items, index) },
            seek = { session.value.seek(it) },
            pauseEngine = { runtime.value.pauseEngine(it) },
            report = { reports.value.report(it) },
            persistPlayback = { checkpoints.value.persistNow() },
            continueQueue = { session.value.requestContinuation() },
            position = { runtime.value.playback.value.positionMs },
        )
    }
    single<PlaybackLyricsController> {
        val session = lazy { get<PlaybackSessionController>() }
        PlaybackLyricsController(
            scope = get(),
            media = get(),
            repository = get(),
            sessions = get(),
            queue = get(),
            revision = { session.value.revision },
            apply = { session.value.setLyrics(it) },
        )
    }
    single<PlaybackSessionController> {
        val queue = get<PlaybackQueueController>()
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val syncPlay = lazy { get<SyncPlayPlaybackCoordinator>() }
        val navigation = lazy { get<PlaybackNavigationController>() }
        val checkpoints = lazy { get<PlaybackCheckpointCoordinator>() }
        val reports = lazy { get<PlaybackReportController>() }
        val lyrics = lazy { get<PlaybackLyricsController>() }
        val state = get<PlaybackSessionStateHolder>().state
        val library = get<LibraryViewModel>()
        val catalog = get<CatalogRepository>()
        val media = get<LocalMediaLibrary>()
        val streams = get<StreamRepository>()
        PlaybackSessionController(
            scope = get(),
            queue = queue,
            runtime = get(),
            syncPlay = syncPlay.value,
            stateHolder = get(),
            session = { get<ActiveSessionRepository>().current.value },
            nextKey = queue::nextKey,
            contextForQueue = { items, index -> items[index].album },
            source = { session, item ->
                if (media === NoLocalMediaLibrary && streams is StreamPreResolver) {
                    streams.preResolve(session, item.id)
                }
                media.source(streams, session, item)
            },
            onQueueChanged = { sameQueue ->
                if (!sameQueue) queue.clearShuffleOrder()
            },
            onStarting = { library.clearError() },
            onLyricsRequested = { session, item, revision ->
                lyrics.value.fetch(session, item, revision)
            },
            onStarted = { _, _ -> },
            onFailed = { error, _ -> library.setError(networkMusicError(error)) },
            onAudioChanged = { runtime.value.publish(it) },
            onNativeTransition = {},
            onRecoveryFailed = { stopped ->
                runtime.value.publish(stopped)
                library.setError(MusicError(MusicErrorKind.Connection))
            },
            autoPlay = { state.value.autoPlay },
            repeat = { state.value.repeat },
            continuationCandidates = { session, item ->
                try {
                    catalog.mix(session, item.id)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            },
            onQueueExtended = {},
            onAccountChanged = {
                queue.clearShuffleOrder()
                library.clearError()
            },
            planningOptions = {
                val current = state.value
                PlaybackPlanningOptions(
                    autoPlay = current.autoPlay,
                    autoMix = current.autoMix,
                    repeat = current.repeat,
                    repeatOne = current.repeatOne,
                    shuffle = current.shuffle,
                    syncPlayActive = syncPlay.value.state.value.active,
                )
            },
            isBuffering = { state.value.buffering },
            prefetch = { session, item -> media.prefetch(session, item) },
            prepareTransition = { session, item, key ->
                if (media === NoLocalMediaLibrary && streams is StreamPreResolver) {
                    streams.preResolve(session, item.id)
                }
                runtime.value.prepareTransition(
                    media.source(streams, session, item),
                    key,
                    item.durationMs,
                )
            },
            onEngineSample = {},
            automaticNext = { navigation.value.next(automatic = true) },
            report = { reports.value.report(it) },
            persistPlayback = { checkpoints.value.persistNow() },
            diagnostics = get(),
        )
    }
    single<PlaybackRecoveryCoordinator> {
        PlaybackRecoveryCoordinator(
            sessions = get(),
            checkpoints = get(),
            playback = get(),
            library = get(),
            downloads = get(),
            clientPreferences = get<ClientPreferencesRepository>().values,
            fetchLyrics = get<PlaybackLyricsController>()::fetch,
            diagnostics = get(),
        )
    }
    single {
        val checkpoints = get<PlaybackCheckpointCoordinator>()
        ManageServerConnections(repositories.account, get(), checkpoints::persist, networkChanges)
    }
    single<AccountSessionCoordinator> {
        val playback = get<PlaybackSessionController>()
        val queue = get<PlaybackQueueController>()
        val syncPlay = get<SyncPlayPlaybackCoordinator>()
        val lyrics = get<PlaybackLyricsController>()
        val library = get<LibraryViewModel>()
        val downloads = get<DownloadViewModel>()
        val dialogs = get<LibraryDialogStateHolder>()
        val reports = get<PlaybackReportController>()
        val checkpoints = get<PlaybackCheckpointCoordinator>()
        AccountSessionCoordinator(
            scope = get(),
            sessions = get(),
            connections = get(),
            onIdentityChanged = {
                playback.resetForAccountChange()
                lyrics.cancel()
                library.clearForAccountChange()
                downloads.clearForAccountChange()
                dialogs.show(null)
            },
            connectListening = syncPlay::connect,
            onSessionReady = { session ->
                get<PlaybackRecoveryCoordinator>().restore(session)
                library.refresh(false)
            },
            beforeLogout = {
                if (syncPlay.state.value.active) {
                    try {
                        syncPlay.leave()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // Leave is best effort; logout must still clear local identity.
                    }
                }
                playback.cancelContinuation()
                queue.clearShuffleOrder()
                reports.report("/Stopped")
                checkpoints.persist()
            },
        )
    }
    single {
        PlaybackApplicationLifecycle(
                scope = get(),
                preferences = get(),
                playback = get(),
                runtime = get(),
                queue = get(),
                syncPlay = get(),
                checkpoints = get(),
                library = get(),
                reportError = get<LibraryViewModel>()::reportError,
            )
            .start()
    }
    single {
        MediaLibraryLifecycle(
                scope = get(),
                sessions = get(),
                media = get(),
                queue = get(),
                playback = get(),
                runtime = get(),
                downloads = get(),
                library = get(),
                preferences = get(),
            )
            .start()
    }
    single<SyncPlayPlaybackCoordinator> {
        val queue = get<PlaybackQueueController>()
        val session = lazy { get<PlaybackSessionController>() }
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val coordinator = lazy { get<SyncPlayPlaybackCoordinator>() }
        val library = get<LibraryViewModel>()
        val resolveItems =
            ResolveListeningItems(get<CatalogRepository>()) {
                library.state.value.songs + queue.state.value.items
            }
        SyncPlayPlaybackCoordinator(
            repository = get(),
            scope = get(),
            snapshot = {
                val listening = coordinator.value.state.value
                val playback = session.value.state.value
                val queued = queue.state.value
                ListeningCommandState(
                    active = listening.active,
                    entries = listening.entries,
                    queue = queued.items,
                    queueKeys = queued.keys,
                    queueIndex = queued.currentIndex,
                    history = playback.history,
                    paused = runtime.value.playback.value.paused,
                    shuffle = playback.shuffle,
                    repeat = playback.repeat,
                    repeatOne = playback.repeatOne,
                )
            },
            applyQueue = { entries, index, positionMs, changed ->
                session.value.applyRemoteQueue(
                    entries = entries,
                    index = index,
                    positionMs = positionMs,
                    changed = changed,
                    resolveItems = resolveItems::invoke,
                    awaitReady = {
                        session.value.state.first { !it.buffering }
                        library.state.value.error?.let {
                            throw IllegalStateException("SyncPlay audio failed to load")
                        }
                    },
                    onApplied = { active ->
                        if (active) {
                            session.value.setAutoPlay(false)
                            session.value.setAutoMix(false)
                        }
                        session.value.setBuffering(false)
                    },
                )
            },
            applyCommand = { command, positionMs ->
                session.value.applyRemoteCommand(command, positionMs) { audio ->
                    runtime.value.publish(audio)
                }
            },
            audioSnapshot = { runtime.value.playback.value },
            moveQueueLocally = queue::moveLocally,
            moveEntriesLocally = { from, to ->
                coordinator.value.moveEntriesLocally(from, to)
            },
            onError = { library.setError(networkMusicError(it)) },
            onLibraryChanged = library::onLibraryChanged,
            diagnostics = get(),
        )
    }
    single {
        LoadMusicLibrary(get(), get(), get(), get())
    }
    single {
        LibraryViewModel(
            get(),
            get(),
            get<ActiveSessionRepository>().current,
            get(),
            ::networkMusicError,
        )
    }
    single {
        DownloadViewModel(
            get<ActiveSessionRepository>().current,
            get(),
            ::networkMusicError,
        ) { error ->
            get<LibraryViewModel>().setError(error)
        }
    }
    single { LibraryDialogStateHolder() }
    single<PlaybackServiceController> { get<PlaybackRuntimeController>() }
}
