// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.youtube

/** Session identity and cookie captured from an authenticated YouTube Music web session. */
data class CapturedGoogleSession(
    val cookie: String,
    val pageId: String?,
    val dataSyncId: String?,
    val authUser: String?,
    val visitorData: String?,
    val clientVersion: String?,
    val loggedIn: Boolean,
)

/** Interactive Google sign-in browser hook (Android WebView; unsupported on Desktop). */
expect object YouTubeWebAuth {
    suspend fun captureSession(
        initialCookie: String? = null,
        clearCookies: Boolean = false,
    ): CapturedGoogleSession

    fun clearBrowserCookies()
}

internal expect object PlatformYouTubeRuntime {
    fun ensureInitialized()
}

internal expect object PlatformYouTubePreferences {
    fun read(userId: String, prefKey: String): String?

    fun write(userId: String, prefKey: String, value: String)
}
