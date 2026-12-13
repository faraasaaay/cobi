// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube.model

import kotlinx.serialization.Serializable

/**
 * A YouTube Music watch queue to start: what the `next` endpoint is asked for
 * when a station card is tapped. Mixes and playlist radios need only the
 * playlist; an artist's Mix and Shuffle buttons carry a seed track and params
 * as well, and are sent back exactly as the page gave them.
 */
@Serializable
data class WatchTarget(
    val playlistId: String,
    val videoId: String? = null,
    val params: String? = null,
)
