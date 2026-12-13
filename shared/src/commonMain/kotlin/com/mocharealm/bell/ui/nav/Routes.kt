// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

object Routes {
    const val Home = "route:home"
    const val Library = "route:library"
    const val Search = "route:search"
    const val Albums = "route:albums"
    const val Playlists = "route:playlists"
    const val Artists = "route:artists"
    const val Songs = "route:songs"
    const val Favorites = "route:favorites"
    const val FavoriteSongs = "route:favoritesongs"
    const val Settings = "route:settings"
    const val SettingsAccount = "route:settings/account"
    const val SettingsPersonalInformation = "route:settings/account/personal-information"
    const val SettingsAudio = "route:settings/audio"
    const val SettingsData = "route:settings/data"
    const val SettingsGeneral = "route:settings/general"
    const val SettingsNowPlaying = "route:settings/now-playing"
    const val SettingsSoundCheck = "route:settings/sound-check"
    const val SettingsAbout = "route:settings/about"
    const val SettingsLicenses = "route:settings/about/licenses"
    const val SettingsFullLicenses = "$SettingsLicenses/full"
    const val SettingsFeedback = "route:settings/feedback"
    const val SettingsDebugLogs = "route:settings/feedback/debug-logs"
    const val SettingsPreferencePrefix = "route:settings/preference/"
    const val SettingsLocalePickerPrefix = "route:settings/locale-picker/"
    const val SettingsInfoPrefix = "route:settings/info/"
    const val Recent = "route:recent"
    const val ArtistPrefix = "route:artistprefix"
    const val Downloaded = "route:downloaded"
    const val DownloadedAlbums = "route:downloaded/albums"
    const val DownloadedArtists = "route:downloaded/artists"
    const val DownloadedPlaylists = "route:downloaded/playlists"
    const val DownloadedFavoriteSongs = "route:downloaded/favorites"
    const val DownloadedSongs = "route:downloaded/songs"

    fun isDownloaded(route: String) = route.startsWith(Downloaded)

    fun settingsPreference(parent: String, key: String) = "$SettingsPreferencePrefix$parent|$key"

    fun settingsLocalePicker(
        parent: String,
        key: String,
        language: String,
        script: String? = null,
    ) = "$SettingsLocalePickerPrefix$parent|$key|$language|${script.orEmpty()}"

    fun settingsLocalePickerRoute(route: String): SettingsLocalePickerRoute? {
        if (!route.startsWith(SettingsLocalePickerPrefix)) return null
        val parts = route.removePrefix(SettingsLocalePickerPrefix).split('|', limit = 4)
        if (parts.size != 4 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank())
            return null
        return SettingsLocalePickerRoute(
            parent = parts[0],
            preferenceKey = parts[1],
            language = parts[2],
            script = parts[3].takeIf(String::isNotBlank),
        )
    }

    fun settingsPreferenceKey(route: String): String? =
        route
            .takeIf { it.startsWith(SettingsPreferencePrefix) }
            ?.removePrefix(SettingsPreferencePrefix)
            ?.substringAfter('|', missingDelimiterValue = "")
            ?.takeIf(String::isNotEmpty)

    fun settingsPreferenceParent(route: String): String? =
        route
            .takeIf { it.startsWith(SettingsPreferencePrefix) }
            ?.removePrefix(SettingsPreferencePrefix)
            ?.substringBefore('|')
            ?.takeIf(String::isNotEmpty)

    fun settingsInfo(parent: String, id: String) = "$SettingsInfoPrefix$parent|$id"

    fun settingsInfoId(route: String): String? =
        route
            .takeIf { it.startsWith(SettingsInfoPrefix) }
            ?.removePrefix(SettingsInfoPrefix)
            ?.substringAfter('|', missingDelimiterValue = "")
            ?.takeIf(String::isNotEmpty)

    fun settingsInfoParent(route: String): String? =
        route
            .takeIf { it.startsWith(SettingsInfoPrefix) }
            ?.removePrefix(SettingsInfoPrefix)
            ?.substringBefore('|')
            ?.takeIf(String::isNotEmpty)

    fun isFavoriteSongs(route: String) =
        route == Favorites || route == FavoriteSongs || route == DownloadedFavoriteSongs

    fun downloaded(route: String) =
        when (route) {
            Albums -> DownloadedAlbums
            Artists -> DownloadedArtists
            Playlists -> DownloadedPlaylists
            Songs -> DownloadedSongs
            FavoriteSongs -> DownloadedFavoriteSongs
            else -> route
        }
}

data class SettingsLocalePickerRoute(
    val parent: String,
    val preferenceKey: String,
    val language: String,
    val script: String?,
)
