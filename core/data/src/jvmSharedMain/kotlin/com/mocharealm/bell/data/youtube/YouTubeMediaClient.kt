// SPDX-License-Identifier: LicenseRef-Mocha-1.0

package com.mocharealm.bell.data.youtube

import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin

private fun isGoogleVideoHost(host: String): Boolean =
    host.equals("googlevideo.com", ignoreCase = true) ||
        host.endsWith(".googlevideo.com", ignoreCase = true)

internal val YouTubeMediaHeadersPlugin =
    createClientPlugin("YouTubeMediaHeaders") {
        onRequest { request, _ ->
            if (!isGoogleVideoHost(request.url.host)) return@onRequest
            val url = request.url.buildString()
            StreamResolver.mediaHeadersFor(url).forEach { (name, value) ->
                if (!request.headers.contains(name)) {
                    request.headers.append(name, value)
                }
            }
        }
        on(Send) { request ->
            val call = proceed(request)
            if (isGoogleVideoHost(call.request.url.host)) {
                StreamResolver.onPlaybackRefused(
                    call.request.url.toString(),
                    call.response.status.value,
                )
            }
            call
        }
    }

internal fun installYouTubeMediaHeaders(config: HttpClientConfig<*>) {
    config.install(YouTubeMediaHeadersPlugin)
}
