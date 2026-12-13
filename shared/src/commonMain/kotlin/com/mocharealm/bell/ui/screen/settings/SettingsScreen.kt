// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.plus
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LocalStorageUsage
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.name
import com.mocharealm.bell.resources.settings_language
import com.mocharealm.bell.resources.settings_lyrics_style
import com.mocharealm.bell.resources.settings_translation_language
import com.mocharealm.bell.resources.user_avatar
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.LocalMusicGroupedPage
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.stringResource

internal data class SettingsScreenState(
    val preferences: Map<String, String>,
    val name: String,
    val serverName: String,
    val server: String,
    val avatarUrl: String?,
    val autoMix: Boolean,
    val currentItem: Item?,
    val artwork: MusicArtworkState,
    val sessionAvailable: Boolean,
    val mediaRevision: Int,
    val sessionRevision: Long,
    val canManageDevices: Boolean,
)

internal data class SettingsScreenActions(
    val setPreference: (String, String) -> Unit,
    val logout: () -> Unit,
    val loadStorageUsage: suspend () -> LocalStorageUsage,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val loadArtworkPixels: suspend (String) -> ByteArray,
    val diagnostics: DiagnosticReporter,
    val account: AccountSettingsActions,
    val supportsCellularDelivery: Boolean,
    val supportsDownloadOptimization: Boolean,
    val isYouTubeAccount: Boolean = false,
    val isGuestAccount: () -> Boolean = { false },
)

@Composable
internal fun SettingsScreen(
    state: SettingsScreenState,
    actions: SettingsScreenActions,
    route: String,
    navigate: (String) -> Unit,
    onComplete: (String) -> Unit,
) {

    val preferences = state.preferences
    val name = state.name
    val server = state.server
    val serverName = state.serverName.takeIf(String::isNotBlank) ?: serverLabel(server)
    val avatarUrl = state.avatarUrl

    val userAvatar = stringResource(Res.string.user_avatar)

    val dark = LocalMusicDark.current

    val foreground = if (dark) Color.White else Color.Black

    val secondary = if (dark) Color(0xFF98989D) else Color(0xFF8E8E93)

    val groupColor = if (dark) Color(0xFF1C1C1E) else Color.White

    val navigateTo: (String) -> Unit = navigate

    val localePickerRoute = Routes.settingsLocalePickerRoute(route)

    val displayLocaleTag = preferences["general.language"] ?: "system"

    SettingsAppearance(dark) {
        CompositionLocalProvider(
            LocalMusicGroupedPage provides true,
            LocalSettingsNavigation provides SettingsNavigationContext(route, navigateTo),
        ) {
            when {
                Routes.settingsPreferenceKey(route) == "lyrics.style" ->
                    LyricsStyleSettings(
                        currentItem = state.currentItem,
                        artworkState = state.artwork,
                        loadArtwork = actions.loadArtwork,
                        loadArtworkPixels = actions.loadArtworkPixels,
                        preferences = preferences,
                        setPreference = actions.setPreference,
                        secondary = secondary,
                        groupColor = groupColor,
                        dark = dark,
                    )

                Routes.settingsPreferenceKey(route) in
                    setOf("general.language", "lyrics.translationLanguage") ->
                    LocalePickerSettings(
                        parentRoute = Routes.settingsPreferenceParent(route).orEmpty(),
                        preferenceKey = Routes.settingsPreferenceKey(route).orEmpty(),
                        languageCode = null,
                        scriptCode = null,
                        value =
                            preferences[Routes.settingsPreferenceKey(route).orEmpty()] ?: "system",
                        displayLocaleTag = displayLocaleTag,
                        groupColor = groupColor,
                        dark = dark,
                        setPreference = actions.setPreference,
                        navigate = navigateTo,
                        onComplete = onComplete,
                    )

                localePickerRoute != null ->
                    LocalePickerSettings(
                        parentRoute = localePickerRoute.parent,
                        preferenceKey = localePickerRoute.preferenceKey,
                        languageCode = localePickerRoute.language,
                        scriptCode = localePickerRoute.script,
                        value = preferences[localePickerRoute.preferenceKey] ?: "system",
                        displayLocaleTag = displayLocaleTag,
                        groupColor = groupColor,
                        dark = dark,
                        setPreference = actions.setPreference,
                        navigate = navigateTo,
                        onComplete = onComplete,
                    )

                Routes.settingsPreferenceKey(route) != null ->
                    SettingsPreferenceSettings(
                        preferenceKey = Routes.settingsPreferenceKey(route).orEmpty(),
                        parentRoute = Routes.settingsPreferenceParent(route).orEmpty(),
                        preferences = preferences,
                        fallbackValue =
                            if (
                                Routes.settingsPreferenceKey(route) == "audio.transitions" &&
                                    state.autoMix
                            ) {

                                "crossfade"
                            } else {

                                null
                            },
                        foreground = foreground,
                        secondary = secondary,
                        setPreference = actions.setPreference,
                        onComplete = onComplete,
                    )

                Routes.settingsInfoId(route) == "equalizer" ->
                    EqualizerSettings(preferences, actions.setPreference, groupColor)

                Routes.settingsInfoId(route) == "devices" ->
                    DevicesSettings(actions.account, groupColor)

                Routes.settingsInfoId(route) == "change-password" ->
                    PasswordSettings(actions.account, groupColor) {
                        onComplete(Routes.SettingsPersonalInformation)
                    }

                Routes.settingsInfoId(route) == "change-avatar" ->
                    AvatarSettings(actions.account, groupColor) {
                        onComplete(Routes.SettingsPersonalInformation)
                    }

                Routes.settingsInfoId(route) == "server-address" ->
                    ServerAddressSettings(actions.account, groupColor)

                Routes.settingsInfoId(route) == "server-name" ->
                    ServerNameSettings(actions.account, groupColor) {
                        onComplete(Routes.SettingsAccount)
                    }

                Routes.settingsInfoId(route) != null ->
                    SettingsInfoSettings(
                        id = Routes.settingsInfoId(route).orEmpty(),
                        serverName = serverName,
                        server = server,
                    )

                else ->
                    when (route) {
                        Routes.Settings ->
                            SettingsRoot(
                                name,
                                serverName,
                                avatarUrl,
                                userAvatar,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )

                        Routes.SettingsAccount ->
                            AccountSettings(
                                name,
                                serverName,
                                server,
                                avatarUrl,
                                userAvatar,
                                actions.account,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                                actions.logout,
                                canManageDevices = state.canManageDevices,
                                isYouTube = actions.isYouTubeAccount,
                                isGuest = actions.isGuestAccount(),
                            )

                        Routes.SettingsPersonalInformation ->
                            PersonalInformationSettings(
                                name,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )

                        Routes.SettingsAudio ->
                            AudioSettings(
                                state.autoMix,
                                preferences,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )

                        Routes.SettingsData ->
                            DataSettings(
                                preferences,
                                actions.setPreference,
                                state.sessionAvailable,
                                state.mediaRevision,
                                state.sessionRevision,
                                actions.loadStorageUsage,
                                actions.supportsCellularDelivery,
                                actions.supportsDownloadOptimization,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )

                        Routes.SettingsGeneral ->
                            GeneralSettings(
                                preferences,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )

                        Routes.SettingsNowPlaying ->
                            NowPlayingSettings(
                                preferences,
                                actions.setPreference,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )

                        Routes.SettingsSoundCheck ->
                            SoundCheckSettings(
                                preferences,
                                actions.setPreference,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                            )

                        Routes.SettingsFeedback ->
                            FeedbackSettings(actions.diagnostics, groupColor, navigateTo)

                        Routes.SettingsDebugLogs -> DebugLogsSettings(groupColor, dark)

                        Routes.SettingsAbout ->
                            AboutSettings(
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                preferences["general.language"] ?: "system",
                                navigateTo,
                            )

                        Routes.SettingsLicenses -> ThirdPartyLicenseSettings(groupColor, navigateTo)

                        Routes.SettingsFullLicenses -> FullLicenseSettings()

                        else ->
                            SettingsRoot(
                                name,
                                serverName,
                                avatarUrl,
                                userAvatar,
                                foreground,
                                secondary,
                                groupColor,
                                dark,
                                navigateTo,
                            )
                    }
            }
        }
    }
}

@Composable
internal fun settingsRouteTitle(
    route: String,
    displayLocaleTag: String = "system",
): String? {

    settingsLocalePickerTitle(route, displayLocaleTag)?.let {
        return it
    }

    Routes.settingsPreferenceKey(route)?.let { key ->
        when (key) {
            "lyrics.style" -> return stringResource(Res.string.settings_lyrics_style)

            "general.language" -> return stringResource(Res.string.settings_language)

            "lyrics.translationLanguage" ->
                return stringResource(Res.string.settings_translation_language)
        }

        return settingsPreferenceDefinition(key)?.title
    }

    Routes.settingsInfoId(route)?.let { id ->
        return settingsInfoTitle(id)
    }

    return null
}

internal fun settingsLocalePickerTitle(route: String, displayLocaleTag: String): String? {

    val picker = Routes.settingsLocalePickerRoute(route) ?: return null

    val language =
        availableLocaleLanguages(displayLocaleTag).firstOrNull {
            it.code.equals(picker.language, ignoreCase = true)
        } ?: return null

    return if (picker.script == null) language.name.localized
    else
        language.scripts
            .firstOrNull { it.code.equals(picker.script, ignoreCase = true) }
            ?.name
            ?.localized ?: language.name.localized
}
