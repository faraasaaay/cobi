// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.youtube

actual object YouTubeWebAuth {
    actual suspend fun captureSession(
        initialCookie: String?,
        clearCookies: Boolean,
    ): CapturedGoogleSession = error("requires Android WebView")

    actual fun clearBrowserCookies() {}
}

internal actual object PlatformYouTubeRuntime {
    actual fun ensureInitialized() {
        YouTubeDesktopHooks.ensureInitialized()
    }
}

internal actual object PlatformYouTubePreferences {
    actual fun read(userId: String, prefKey: String): String? =
        YouTubeDesktopHooks.readLibraryPreference(userId, prefKey)

    actual fun write(userId: String, prefKey: String, value: String) =
        YouTubeDesktopHooks.writeLibraryPreference(userId, prefKey, value)
}
