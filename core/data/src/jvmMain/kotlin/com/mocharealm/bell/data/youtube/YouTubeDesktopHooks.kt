// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.youtube

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.prefs.Preferences

/**
 * [InnerTubeXResolver.ConfigStore] backed by Bell desktop preferences ([Preferences]).
 */
class DesktopYouTubeConfigStore(
    private val prefs: Preferences =
        Preferences.userRoot().node("com/mocharealm/bell/youtube/innertubex"),
) : InnerTubeXResolver.ConfigStore {
    override fun getString(key: String): String? = prefs.get(key, null)

    override fun getLong(key: String): Long? =
        if (prefs.get(key, null) != null) prefs.getLong(key, 0L) else null

    override fun putString(key: String, value: String) {
        prefs.put(key, value)
    }

    override fun putLong(key: String, value: Long) {
        prefs.putLong(key, value)
    }
}

/**
 * Desktop engine initialization. Passes `poTokenProvider = null` so non-age-restricted tracks
 * play without an Android WebView.
 */
object YouTubeDesktopHooks {
    private val initialized = AtomicBoolean(false)

    fun init(
        filesDir: File = File(System.getProperty("user.home"), ".jellify"),
        store: InnerTubeXResolver.ConfigStore = DesktopYouTubeConfigStore(),
        debugLogging: Boolean = false,
    ) {
        InnerTubeXResolver.debugLogging = debugLogging
        if (initialized.compareAndSet(false, true)) {
            InnerTubeXResolver.init(
                filesDir = filesDir,
                store = store,
                poTokenProvider = null,
            )
        }
    }

    fun ensureInitialized() {
        if (!initialized.get()) {
            init()
        }
    }

    @Volatile
    internal var libraryPrefsRoot: Preferences =
        Preferences.userRoot().node("com/mocharealm/bell/youtube/library_prefs")

    internal fun readLibraryPreference(userId: String, prefKey: String): String? =
        libraryPrefsRoot.node(accountNodeKey(userId)).get(prefKey, null)

    internal fun writeLibraryPreference(userId: String, prefKey: String, value: String) {
        libraryPrefsRoot.node(accountNodeKey(userId)).put(prefKey, value)
    }

    private fun accountNodeKey(userId: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(userId.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)
}
