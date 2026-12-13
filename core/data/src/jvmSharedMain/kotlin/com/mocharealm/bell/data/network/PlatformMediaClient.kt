// SPDX-License-Identifier: LicenseRef-Mocha-1.0

package com.mocharealm.bell.data.network

import com.mocharealm.bell.data.youtube.installYouTubeMediaHeaders
import io.ktor.client.HttpClientConfig

internal actual fun configurePlatformMediaClient(config: HttpClientConfig<*>) {
    installYouTubeMediaHeaders(config)
}
