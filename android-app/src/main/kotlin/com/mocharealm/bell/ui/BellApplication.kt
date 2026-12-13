// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import android.app.Application
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.data.platform.AndroidAudio
import com.mocharealm.bell.data.platform.AndroidDiagnosticReporter
import com.mocharealm.bell.data.platform.AndroidSessionStore
import com.mocharealm.bell.data.platform.androidClient
import com.mocharealm.bell.data.storage.MetadataRefreshJob
import com.mocharealm.bell.data.storage.androidMediaLibrary
import com.mocharealm.bell.data.youtube.YouTubeAndroidHooks
import com.mocharealm.bell.di.startBell
import com.mocharealm.bell.ui.service.PlaybackService
import io.ktor.client.HttpClient
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import okio.Path.Companion.toOkioPath

class BellApplication : Application(), SingletonImageLoader.Factory {
    private lateinit var client: HttpClient

    override fun onCreate() {
        super.onCreate()
        YouTubeAndroidHooks.register(this)
        client = androidClient()
        val diagnostics = AndroidDiagnosticReporter(this)
        diagnostics.initialize()
        val api =
            JellyfinApi(
                client,
                deviceName = { com.mocharealm.bell.data.platform.androidDeviceName(this) },
            )
        val media = androidMediaLibrary(this, client, api, diagnostics)
        val sessionStore = AndroidSessionStore(this)
        startBell(
            api.repositories(),
            sessionStore,
            sessionStore,
            AndroidAudio(
                this,
                client,
                media.audioCache,
                diagnostics = diagnostics,
            ) {
                startForegroundService(Intent(this, PlaybackService::class.java))
            },
            media,
            diagnostics,
            networkChanges = networkChanges(),
        )
        MetadataRefreshJob.schedule(this)
    }

    private fun networkChanges() = callbackFlow {
        val manager = getSystemService(ConnectivityManager::class.java)
        var previous = manager.activeNetwork
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (previous != network) trySend(Unit)
                    previous = network
                }

                override fun onLost(network: Network) {
                    if (previous == network) previous = null
                }
            }
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }

    @OptIn(ExperimentalCoilApi::class)
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(
                    KtorNetworkFetcherFactory(
                        httpClient = { client },
                        concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() },
                    )
                )
            }
            .memoryCache {
                MemoryCache.Builder().maxSizePercent(context, 0.2).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("bell_image_cache").toOkioPath())
                    .maxSizePercent(0.05)
                    .build()
            }
            .build()
}
