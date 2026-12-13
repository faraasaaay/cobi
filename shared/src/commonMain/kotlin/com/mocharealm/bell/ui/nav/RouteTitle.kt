// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.about_bell
import com.mocharealm.bell.resources.account
import com.mocharealm.bell.resources.albums
import com.mocharealm.bell.resources.artists
import com.mocharealm.bell.resources.downloaded
import com.mocharealm.bell.resources.favorite_songs
import com.mocharealm.bell.resources.favorites
import com.mocharealm.bell.resources.home
import com.mocharealm.bell.resources.library
import com.mocharealm.bell.resources.playlists
import com.mocharealm.bell.resources.recent
import com.mocharealm.bell.resources.search
import com.mocharealm.bell.resources.settings
import com.mocharealm.bell.resources.settings_audio
import com.mocharealm.bell.resources.settings_data
import com.mocharealm.bell.resources.settings_debug_logs
import com.mocharealm.bell.resources.settings_feedback
import com.mocharealm.bell.resources.settings_full_licenses
import com.mocharealm.bell.resources.settings_general
import com.mocharealm.bell.resources.settings_now_playing
import com.mocharealm.bell.resources.settings_personal_information
import com.mocharealm.bell.resources.settings_third_party_licenses
import com.mocharealm.bell.resources.songs
import com.mocharealm.bell.resources.sound_check
import com.mocharealm.bell.ui.screen.settings.settingsRouteTitle
import org.jetbrains.compose.resources.stringResource

@Composable
fun routeTitle(route: String, displayLocaleTag: String = "system"): String =
    when (route) {
        Routes.DownloadedFavoriteSongs -> stringResource(Res.string.favorite_songs)
        Routes.Downloaded -> stringResource(Res.string.downloaded)
        Routes.DownloadedAlbums -> stringResource(Res.string.albums)
        Routes.DownloadedArtists -> stringResource(Res.string.artists)
        Routes.DownloadedPlaylists -> stringResource(Res.string.playlists)
        Routes.DownloadedSongs -> stringResource(Res.string.songs)
        Routes.Home -> stringResource(Res.string.home)
        Routes.Library -> stringResource(Res.string.library)
        Routes.Search -> stringResource(Res.string.search)
        Routes.Albums -> stringResource(Res.string.albums)
        Routes.Playlists -> stringResource(Res.string.playlists)
        Routes.Artists -> stringResource(Res.string.artists)
        Routes.Songs -> stringResource(Res.string.songs)
        Routes.Favorites -> stringResource(Res.string.favorites)
        Routes.FavoriteSongs -> stringResource(Res.string.favorite_songs)
        Routes.Settings -> stringResource(Res.string.settings)
        Routes.SettingsAccount -> stringResource(Res.string.account)
        Routes.SettingsPersonalInformation ->
            stringResource(Res.string.settings_personal_information)
        Routes.SettingsAudio -> stringResource(Res.string.settings_audio)
        Routes.SettingsData -> stringResource(Res.string.settings_data)
        Routes.SettingsGeneral -> stringResource(Res.string.settings_general)
        Routes.SettingsNowPlaying -> stringResource(Res.string.settings_now_playing)
        Routes.SettingsSoundCheck -> stringResource(Res.string.sound_check)
        Routes.SettingsAbout -> stringResource(Res.string.about_bell)
        Routes.SettingsLicenses -> stringResource(Res.string.settings_third_party_licenses)
        Routes.SettingsFullLicenses -> stringResource(Res.string.settings_full_licenses)
        Routes.SettingsFeedback -> stringResource(Res.string.settings_feedback)
        Routes.SettingsDebugLogs -> stringResource(Res.string.settings_debug_logs)
        Routes.Recent -> stringResource(Res.string.recent)
        else -> settingsRouteTitle(route, displayLocaleTag) ?: route
    }
