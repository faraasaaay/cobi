// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.mocharealm.bell.data.platform.DesktopAudio
import com.mocharealm.bell.data.platform.DesktopDiagnosticReporter
import com.mocharealm.bell.data.platform.DesktopSessionStore
import com.mocharealm.bell.data.platform.desktopClient
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.storage.FileMediaLibrary
import com.mocharealm.bell.data.youtube.YouTubeDesktopHooks
import com.mocharealm.bell.data.youtube.YouTubeMusicApi
import com.mocharealm.bell.data.youtube.repositories
import com.mocharealm.bell.di.startBell
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.ui.BellApp
import com.mocharealm.bell.ui.playback.MediaLibraryLifecycle
import com.mocharealm.bell.ui.playback.PlaybackApplicationLifecycle
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.session.AccountSessionCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.jetbrains.compose.resources.stringResource

fun main() {
    val client = desktopClient()
    val root = java.io.File(System.getProperty("user.home"), ".jellify")
    var engineDiagnostics: (() -> String)? = null
    val diagnostics =
        DesktopDiagnosticReporter(
            java.io.File(root, "diagnostics"),
            System.getProperty("jellify.version", "unknown"),
        ) {
            engineDiagnostics?.invoke() ?: "unavailable\n"
        }
    diagnostics.initialize()
    val cache =
        StreamingAudioCache(
            java.io.File(
                System.getProperty("jellify.cacheDir", java.io.File(root, "cache").path),
                "audio-stream",
            ),
            client,
            diagnostics = diagnostics,
        )
    YouTubeDesktopHooks.init(root)
    val api = YouTubeMusicApi(client)
    val media =
        FileMediaLibrary(
            java.io.File(root, "media"),
            cache,
            diagnostics = diagnostics,
            offlineMediaSource = api,
        )
    val audio = DesktopAudio(client, cache).also { engineDiagnostics = it::diagnosticSummary }
    val sessionStore = DesktopSessionStore()
    val koin =
        startBell(
            api.repositories(),
            sessionStore,
            sessionStore,
            audio,
            media,
            diagnostics,
        )
    application {
        Window(
            onCloseRequest = {
                koin.koin.get<AccountSessionCoordinator>().close()
                koin.koin.get<PlaybackApplicationLifecycle>().close()
                koin.koin.get<MediaLibraryLifecycle>().close()
                koin.koin.get<LibraryViewModel>().close()
                koin.koin.get<DownloadViewModel>().close()
                koin.koin.get<CoroutineScope>().cancel()
                client.close()
                diagnostics.markNormalExit()
                exitApplication()
            },
            title = stringResource(Res.string.app_name),
            state = rememberWindowState(width = 1100.dp, height = 820.dp),
        ) {
            BellApp()
        }
    }
}
