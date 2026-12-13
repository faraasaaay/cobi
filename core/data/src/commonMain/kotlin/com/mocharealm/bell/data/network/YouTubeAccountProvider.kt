// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.Session

/**
 * Capability interface exposed by [com.mocharealm.bell.data.youtube.YouTubeMusicApi] so shared UI
 * can trigger YouTube guest sessions and WebView channel/account switching without depending on
 * `jvmSharedMain`.
 */
interface YouTubeAccountProvider {
    fun guestSession(deviceId: String): Session

    suspend fun switchChannel(session: Session): Session

    fun isGuestSession(session: Session): Boolean

    fun isYouTubeSession(session: Session): Boolean
}
