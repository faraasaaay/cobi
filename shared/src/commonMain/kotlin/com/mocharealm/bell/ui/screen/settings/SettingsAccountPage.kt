// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.data.network.YouTubeChannelInfo
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.account
import com.mocharealm.bell.resources.cancel
import com.mocharealm.bell.resources.choose_in_browser
import com.mocharealm.bell.resources.choose_youtube_channel
import com.mocharealm.bell.resources.guest_mode
import com.mocharealm.bell.resources.name
import com.mocharealm.bell.resources.settings_account_sign_out_title
import com.mocharealm.bell.resources.settings_addresses
import com.mocharealm.bell.resources.settings_devices
import com.mocharealm.bell.resources.settings_personal_information
import com.mocharealm.bell.resources.settings_quick_connect
import com.mocharealm.bell.resources.settings_quick_connect_authorize
import com.mocharealm.bell.resources.settings_quick_connect_code
import com.mocharealm.bell.resources.settings_quick_connect_hint
import com.mocharealm.bell.resources.settings_server
import com.mocharealm.bell.resources.sign_in_with_google
import com.mocharealm.bell.resources.sign_out
import com.mocharealm.bell.resources.switch_google_account
import com.mocharealm.bell.resources.switch_youtube_channel
import com.mocharealm.bell.ui.composables.BellField
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import com.mocharealm.bell.ui.utils.displayText
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AccountSettings(
    name: String,
    serverName: String,
    server: String,
    avatarUrl: String?,
    avatarDescription: String,
    account: AccountSettingsActions,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    navigate: (String) -> Unit,
    signOut: () -> Unit,
    canManageDevices: Boolean,
    isYouTube: Boolean = false,
    isGuest: Boolean = false,
) {
    val title = stringResource(Res.string.account)
    val personalInformation = stringResource(Res.string.settings_personal_information)
    val quickConnect = stringResource(Res.string.settings_quick_connect)
    val devices = stringResource(Res.string.settings_devices)
    val serverTitle = stringResource(Res.string.settings_server)
    val addresses = stringResource(Res.string.settings_addresses)
    val signOut = stringResource(Res.string.sign_out)
    val signOutTitle = stringResource(Res.string.settings_account_sign_out_title)
    val cancel = stringResource(Res.string.cancel)
    val signInGoogle = stringResource(Res.string.sign_in_with_google)
    val switchChannel = stringResource(Res.string.switch_youtube_channel)
    val switchAccount = stringResource(Res.string.switch_google_account)
    val guestMode = stringResource(Res.string.guest_mode)
    val chooseChannelTitle = stringResource(Res.string.choose_youtube_channel)
    val chooseInBrowser = stringResource(Res.string.choose_in_browser)
    var confirmSignOut by remember { mutableStateOf(false) }
    var channelDialogChannels by remember { mutableStateOf<List<YouTubeChannelInfo>?>(null) }
    val operation = rememberSettingsAccountOperation()

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "account-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SettingsAvatar(name, avatarUrl, avatarDescription, 128.dp)
                    Spacer(Modifier.height(10.dp))
                    MusicText(name, 34, foreground, FontWeight.Bold)
                    MusicText(if (isGuest) guestMode else serverName, 16, secondary, lines = 1)
                }
                if (isYouTube) {
                    if (isGuest) {
                        SettingsGroup(groupColor) {
                            SettingsActionRow(
                                signInGoogle,
                                MusicAccent,
                                showTopSeparator = false,
                            ) {
                                if (!operation.running) {
                                    operation.clearError()
                                    operation.run { account.signInWithYouTube() }
                                }
                            }
                        }
                    } else {
                        SettingsGroup(groupColor) {
                            SettingsNavigationRow(
                                switchChannel,
                                "person.crop.circle",
                                Color(0xFF007AFF),
                                foreground,
                                secondary,
                                showTopSeparator = false,
                                enabled = !operation.running,
                            ) {
                                operation.clearError()
                                operation.run {
                                    val channels = account.youtubeChannels()
                                    if (channels.isNotEmpty()) {
                                        channelDialogChannels = channels
                                    } else {
                                        account.switchYouTubeChannel()
                                    }
                                }
                            }
                            SettingsDivider(dark)
                            SettingsNavigationRow(
                                switchAccount,
                                "arrow.triangle.2.circlepath",
                                MusicAccent,
                                foreground,
                                secondary,
                                enabled = !operation.running,
                            ) {
                                operation.clearError()
                                operation.run { account.switchGoogleAccount() }
                            }
                        }
                    }
                } else {
                    SettingsGroup(groupColor) {
                        SettingsNavigationRow(
                            personalInformation,
                            "person.crop.circle",
                            Color(0xFF8E8E93),
                            foreground,
                            secondary,
                            showTopSeparator = false,
                        ) {
                            navigate(Routes.SettingsPersonalInformation)
                        }
                        SettingsDivider(dark)
                        QuickConnectActionRow(quickConnect, account, foreground, secondary)
                        SettingsDivider(dark)
                        SettingsNavigationRow(
                            devices,
                            "laptopcomputer.and.iphone",
                            Color(0xFF8E8E93),
                            foreground,
                            secondary,
                            enabled = canManageDevices,
                        ) {
                            navigate(Routes.settingsInfo(Routes.SettingsAccount, "devices"))
                        }
                    }
                    SettingsGroup(groupColor) {
                        SettingsValueRow(
                            serverTitle,
                            serverName,
                            foreground,
                            secondary,
                            disclosure = true,
                            showTopSeparator = false,
                            onClick = {
                                navigate(Routes.settingsInfo(Routes.SettingsAccount, "server-name"))
                            },
                        )
                        SettingsDivider(dark)
                        SettingsValueRow(
                            addresses,
                            server,
                            foreground,
                            secondary,
                            multiline = true,
                            disclosure = true,
                            onClick = {
                                navigate(Routes.settingsInfo(Routes.SettingsAccount, "server-address"))
                            },
                        )
                    }
                }
                SettingsGroup(groupColor) {
                    SettingsActionRow(
                        signOut,
                        if (dark) Color(0xFFFF4245) else Color(0xFFFF383C),
                        showTopSeparator = false,
                    ) {
                        confirmSignOut = true
                    }
                }
            }
        }
    }

    SettingsAlertDialog(
        onDismissRequest = { operation.clearError() },
        title = title,
        message = operation.error?.displayText(),
        visible = operation.error != null,
        buttons =
            listOf(
                SettingsAlertAction(
                    cancel,
                    { operation.clearError() },
                    SettingsAlertActionRole.Cancel,
                )
            ),
    )

    SettingsAlertDialog(
        onDismissRequest = { confirmSignOut = false },
        title = signOutTitle,
        visible = confirmSignOut,
        buttons =
            listOf(
                SettingsAlertAction(
                    cancel,
                    { confirmSignOut = false },
                    SettingsAlertActionRole.Cancel,
                ),
                SettingsAlertAction(
                    signOut,
                    {
                        confirmSignOut = false
                        signOut()
                    },
                    SettingsAlertActionRole.Destructive,
                ),
            ),
    )

    val channels = channelDialogChannels
    SettingsAlertDialog(
        onDismissRequest = { if (!operation.running) channelDialogChannels = null },
        title = chooseChannelTitle,
        visible = channels != null,
        buttons =
            listOf(
                SettingsAlertAction(
                    cancel,
                    { channelDialogChannels = null },
                    SettingsAlertActionRole.Cancel,
                    enabled = !operation.running,
                ),
                SettingsAlertAction(
                    chooseInBrowser,
                    {
                        channelDialogChannels = null
                        operation.clearError()
                        operation.run { account.switchYouTubeChannel() }
                    },
                    enabled = !operation.running,
                ),
            ),
    ) {
        channels.orEmpty().forEachIndexed { index, channel ->
            if (index > 0) SettingsDivider(dark)
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !operation.running) {
                        channelDialogChannels = null
                        operation.clearError()
                        operation.run { account.selectYouTubeChannel(channel) }
                    }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsAvatar(
                    channel.name.ifBlank { "?" },
                    channel.thumbnailUrl,
                    channel.name,
                    36.dp,
                )
                Column(Modifier.weight(1f)) {
                    MusicText(channel.name, 16, foreground, FontWeight.SemiBold, lines = 1)
                    if (channel.subtitle.isNotBlank()) {
                        MusicText(channel.subtitle, 13, secondary, lines = 1)
                    }
                }
                if (channel.activeOnWeb) {
                    MusicText("✓", 16, MusicAccent, FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun QuickConnectActionRow(
    title: String,
    account: AccountSettingsActions,
    foreground: Color,
    secondary: Color,
) {
    val operation = rememberSettingsAccountOperation()
    var dialogVisible by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf<Boolean?>(null) }
    var code by remember { mutableStateOf("") }
    val cancel = stringResource(Res.string.cancel)
    val authorize = stringResource(Res.string.settings_quick_connect_authorize)
    val codeHint = stringResource(Res.string.settings_quick_connect_code)
    val disabledHint = stringResource(Res.string.settings_quick_connect_hint)

    fun dismiss() {
        dialogVisible = false
        enabled = null
        code = ""
        operation.clearError()
    }

    SettingsNavigationRow(
        title,
        "qrcode",
        MusicAccent,
        foreground,
        secondary,
        enabled = !operation.running,
    ) {
        operation.clearError()
        dialogVisible = false
        enabled = null
        code = ""
        operation.run {
            enabled = account.quickConnectEnabled()
            dialogVisible = true
        }
    }

    SettingsAlertDialog(
        onDismissRequest = { if (!operation.running) dismiss() },
        title = title,
        message = operation.error?.displayText() ?: if (enabled == false) disabledHint else null,
        visible = dialogVisible || operation.error != null,
        buttons =
            buildList {
                add(
                    SettingsAlertAction(
                        cancel,
                        ::dismiss,
                        SettingsAlertActionRole.Cancel,
                        enabled = !operation.running,
                    )
                )
                if (enabled == true)
                    add(
                        SettingsAlertAction(
                            authorize,
                            {
                                val submitted = code
                                operation.run {
                                    account.authorize(submitted)
                                    dismiss()
                                }
                            },
                            enabled =
                                code.length == 6 && code.all { it in '0'..'9' } &&
                                    !operation.running,
                        )
                    )
            },
    ) {
        if (enabled == true)
            SettingsAlertFields {
                BellField(
                    code,
                    { value -> code = value.filter { it in '0'..'9' }.take(6) },
                    codeHint,
                )
            }
    }
}
