// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import com.mocharealm.bell.data.network.YouTubeAccountProvider
import com.mocharealm.bell.data.network.YouTubeChannelInfo
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.usecase.ManageServerConnections

internal class AccountSettingsActions(
    private val account: AccountRepository,
    private val sessions: ActiveSessionRepository,
    val connections: ManageServerConnections,
    private val switchSession: suspend (Session?, Session) -> Unit,
    private val onAvatarChanged: () -> Unit,
) {
    val deviceId
        get() = sessions.current.value?.deviceId

    private fun session() = requireNotNull(sessions.current.value)

    suspend fun quickConnectEnabled() = account.quickConnectEnabled(session())

    suspend fun authorize(code: String) {
        require(account.authorizeQuickConnect(session(), code))
    }

    suspend fun devices() = account.listDevices(session())

    suspend fun removeDevice(id: String) = account.removeDevice(session(), id)

    suspend fun updatePassword(current: String, replacement: String) =
        account.updatePassword(session(), current, replacement)

    suspend fun updateAvatar(jpeg: ByteArray) {
        val session = session()
        account.updateAvatar(session, jpeg)
        if (sessions.current.value == session) onAvatarChanged()
    }

    suspend fun addServer(address: String, username: String, password: String) {
        val previous = session()
        val next = account.login(address, username, password, previous.deviceId)
        switchSession(previous, next)
    }

    suspend fun signInWithYouTube() {
        val previous = session()
        val next = account.login("https://music.youtube.com", "", "", previous.deviceId)
        switchSession(previous, next)
    }

    suspend fun switchGoogleAccount() {
        val yt = account as? YouTubeAccountProvider ?: return
        val previous = session()
        val next = yt.switchGoogleAccount(previous)
        switchSession(previous, next)
    }

    suspend fun switchYouTubeChannel() {
        val yt = account as? YouTubeAccountProvider ?: return
        val previous = session()
        val next = yt.switchChannel(previous)
        switchSession(previous, next)
    }

    suspend fun youtubeChannels(): List<YouTubeChannelInfo> {
        val yt = account as? YouTubeAccountProvider ?: return emptyList()
        return yt.availableChannels(session())
    }

    suspend fun selectYouTubeChannel(channel: YouTubeChannelInfo) {
        val yt = account as? YouTubeAccountProvider ?: return
        val previous = session()
        val next = yt.selectChannel(previous, channel)
        switchSession(previous, next)
    }

    suspend fun switchServer(saved: Session) {
        val previous = sessions.current.value
        switchSession(previous, connections.connect(saved))
    }

    suspend fun refreshServerName() {
        val session = session()
        val name = account.serverName(session)
        if (sessions.current.value == session && name.isNotBlank())
            sessions.setCurrent(session.copy(serverName = name))
    }
}
