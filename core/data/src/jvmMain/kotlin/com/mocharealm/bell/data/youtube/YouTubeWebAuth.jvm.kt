// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.youtube

actual object YouTubeWebAuth {
    actual suspend fun captureSession(initialCookie: String?): CapturedGoogleSession =
        error("requires Android WebView")

    actual fun clearBrowserCookies() {}
}

internal actual object PlatformYouTubeRuntime {
    actual fun ensureInitialized() {
        YouTubeDesktopHooks.ensureInitialized()
    }
}
