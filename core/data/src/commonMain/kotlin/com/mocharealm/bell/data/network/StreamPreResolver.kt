// SPDX-License-Identifier: LicenseRef-Mocha-1.0

package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Session
import io.ktor.client.HttpClientConfig

/**
 * Optional capability for [com.mocharealm.bell.domain.repository.StreamRepository]
 * implementations whose stream URL resolution is asynchronous (such as YouTube Music).
 *
 * Suspend callers (`FileMediaLibrary`, `BellModule`) invoke [preResolve] before reading the
 * non-suspend `stream()` cache lookup.
 */
interface StreamPreResolver {
    suspend fun preResolve(
        session: Session,
        id: String,
        quality: AudioQuality = AudioQuality.Original,
    )
}

internal expect fun configurePlatformMediaClient(config: HttpClientConfig<*>)
