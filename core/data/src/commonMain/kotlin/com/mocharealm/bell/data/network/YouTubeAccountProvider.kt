// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.Session

data class YouTubeChannelInfo(
    val name: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val pageId: String?,
    val dataSyncId: String?,
    val activeOnWeb: Boolean,
) {
    val key: String get() = pageId ?: dataSyncId ?: name
}

/**
 * Capability interface exposed by [com.mocharealm.bell.data.youtube.YouTubeMusicApi] so shared UI
 * can trigger YouTube guest sessions and WebView channel/account switching without depending on
 * `jvmSharedMain`.
 */
interface YouTubeAccountProvider {
    fun guestSession(deviceId: String): Session

    suspend fun signInFresh(deviceId: String): Session

    suspend fun switchGoogleAccount(session: Session): Session

    suspend fun switchChannel(session: Session): Session

    suspend fun availableChannels(session: Session): List<YouTubeChannelInfo>

    suspend fun selectChannel(session: Session, channel: YouTubeChannelInfo): Session

    fun isGuestSession(session: Session): Boolean

    fun isYouTubeSession(session: Session): Boolean
}
