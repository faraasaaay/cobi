// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.data.network.YouTubeAccountProvider
import com.mocharealm.bell.data.network.networkMusicError
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.usecase.AuthenticateSession
import com.mocharealm.bell.domain.usecase.LoadCredits
import com.mocharealm.bell.domain.usecase.ManageServerConnections
import com.mocharealm.bell.domain.usecase.ResolveServerName
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.credits.CreditsActions
import com.mocharealm.bell.ui.screen.credits.CreditsViewModel
import com.mocharealm.bell.ui.screen.login.LoginViewModel
import com.mocharealm.bell.ui.screen.player.PlaybackUiState
import com.mocharealm.bell.ui.screen.settings.AccountSettingsActions
import com.mocharealm.bell.ui.screen.settings.AccountSettingsViewModel
import com.mocharealm.bell.ui.screen.settings.ClientPreferencesViewModel
import com.mocharealm.bell.ui.screen.settings.SettingsScreenActions
import com.mocharealm.bell.ui.session.AccountSessionCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn

internal data class BellAppAccountFeatures(
    val login: LoginViewModel,
    val preferences: ClientPreferencesViewModel,
    val settingsActions: SettingsScreenActions,
    val accountAvatar: (Session, String?) -> String,
    val refreshServerName: () -> Unit,
    val credits: CreditsViewModel,
    val artworkSessionRevision: StateFlow<Long>,
)

@Composable
internal fun rememberBellAppAccountFeatures(
    scope: CoroutineScope,
    repositories: BellRepositories,
    media: LocalMediaLibrary,
    sessions: ActiveSessionRepository,
    clientPreferences: ClientPreferencesRepository,
    diagnostics: DiagnosticReporter,
    deviceId: String,
    playback: PlaybackSessionController,
    runtime: PlaybackRuntimeController,
    playbackState: StateFlow<PlaybackUiState>,
    accountSession: AccountSessionCoordinator,
    connections: ManageServerConnections,
    loadArtwork: (Item, Int, Boolean) -> String?,
    onAvatarChanged: () -> Unit,
): BellAppAccountFeatures {
    val preferenceViewModel =
        rememberFeatureViewModel(sessions) {
            ClientPreferencesViewModel(clientPreferences, playback, runtime)
        }
    val ytAccount = repositories.account as? YouTubeAccountProvider
    val accountActions = remember {
        AccountSettingsActions(
            repositories.account,
            sessions,
            connections,
            accountSession::switchServer,
            onAvatarChanged,
        )
    }
    val settingsActions = remember {
        SettingsScreenActions(
            setPreference = preferenceViewModel::set,
            logout = { accountSession.logout() },
            loadStorageUsage = {
                sessions.current.value?.let { media.storageUsage(it) }
                    ?: com.mocharealm.bell.domain.repository.LocalStorageUsage()
            },
            loadArtwork = loadArtwork,
            loadArtworkPixels = { repositories.artwork.load(it) },
            diagnostics = diagnostics,
            account = accountActions,
            supportsCellularDelivery = media.supportsCellularDelivery,
            supportsDownloadOptimization = media.supportsDownloadOptimization,
            isYouTubeAccount = ytAccount != null,
            isGuestAccount = {
                val active = sessions.current.value
                active != null && ytAccount?.isGuestSession(active) == true
            },
        )
    }
    val accountAvatar = remember {
        { session: Session, tag: String? -> repositories.account.avatar(session, tag) }
    }
    val credits =
        rememberFeatureViewModel(sessions) {
            CreditsViewModel(
                sessions = sessions,
                loadCredits = LoadCredits(repositories.catalog, media),
                actions =
                    CreditsActions(
                        play = { playback.play(listOf(it)) },
                        toggle = runtime::togglePlayback,
                        loadArtwork = loadArtwork,
                        currentItemId = { playbackState.value.current?.id },
                    ),
            )
        }
    val accountSettings =
        rememberFeatureViewModel(sessions) {
            AccountSettingsViewModel(sessions, ResolveServerName(repositories.account, sessions))
        }
    val artworkSessionRevision = remember {
        sessions.current
            .map { it }
            .distinctUntilChanged()
            .runningFold(0L) { revision, _ -> revision + 1 }
            .stateIn(scope, SharingStarted.Eagerly, 0L)
    }
    val login =
        rememberFeatureViewModel(sessions) {
            val authenticate = AuthenticateSession(repositories.account, sessions)
            LoginViewModel(
                login = { server, user, password ->
                    authenticate(server, user, password, deviceId)
                },
                mapError = ::networkMusicError,
                inactive = connections.inactive,
                resume = accountActions::switchServer,
                removeSaved = sessions::removeSaved,
                signInFresh = ytAccount?.let { yt ->
                    {
                        sessions.setCurrent(yt.signInFresh(deviceId))
                    }
                },
                continueAsGuest = ytAccount?.let { yt ->
                    {
                        sessions.setCurrent(yt.guestSession(deviceId))
                    }
                },
            )
        }
    return BellAppAccountFeatures(
        login,
        preferenceViewModel,
        settingsActions,
        accountAvatar,
        accountSettings::refreshServerName,
        credits,
        artworkSessionRevision,
    )
}
