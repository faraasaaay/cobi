// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import com.mocharealm.bell.data.youtube.potoken.PoTokenGenerator
import com.mocharealm.bell.data.youtube.potoken.PoTokenWebView
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [InnerTubeXResolver.ConfigStore] backed by Android [SharedPreferences].
 */
private class AndroidYouTubeConfigStore(
    private val prefs: SharedPreferences,
) : InnerTubeXResolver.ConfigStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun getLong(key: String): Long? =
        if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    override fun putString(key: String, value: String) =
        prefs.edit().putString(key, value).apply()

    override fun putLong(key: String, value: Long) =
        prefs.edit().putLong(key, value).apply()
}

/**
 * Android platform wiring for YouTube Music: monotonic clock, logcat sink,
 * WebView Google sign-in context, SharedPreferences [InnerTubeXResolver.ConfigStore],
 * and the BotGuard [PoTokenWebView] minter.
 */
object YouTubeAndroidHooks {
    private val initialized = AtomicBoolean(false)
    private val lifecycleRegistered = AtomicBoolean(false)

    @Volatile
    private var registeredContext: Context? = null

    /**
     * Registers [context] and platform hooks without eagerly starting network prewarm.
     * Call from [android.app.Application.onCreate].
     */
    fun register(
        context: Context,
        debugLogging: Boolean = false,
        signInActivity: Class<out Activity>? = null,
    ) {
        val app = context.applicationContext
        registeredContext = app
        YouTubeWebAuth.appContext = app
        if (signInActivity != null) {
            YouTubeWebAuth.signInActivityClass = signInActivity
        }
        if (app is Application && lifecycleRegistered.compareAndSet(false, true)) {
            app.registerActivityLifecycleCallbacks(
                object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                    override fun onActivityStarted(activity: Activity) = Unit
                    override fun onActivityResumed(activity: Activity) {
                        YouTubeWebAuth.currentActivity = WeakReference(activity)
                    }
                    override fun onActivityPaused(activity: Activity) {
                        if (YouTubeWebAuth.currentActivity?.get() === activity) {
                            YouTubeWebAuth.currentActivity = null
                        }
                    }
                    override fun onActivityStopped(activity: Activity) = Unit
                    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                    override fun onActivityDestroyed(activity: Activity) = Unit
                }
            )
        }
        MonotonicClock.nowMs = SystemClock::elapsedRealtime
        InnerTubeXResolver.debugLogging = debugLogging
        if (debugLogging) {
            DebugLog.sink = DebugLog.Sink { level, tag, message, error ->
                when (level) {
                    'D' -> Log.d(tag, message, error)
                    'I' -> Log.i(tag, message, error)
                    'W' -> Log.w(tag, message, error)
                    else -> Log.e(tag, message, error)
                }
            }
        }
    }

    /**
     * Initializes [InnerTubeXResolver] immediately with an Android [SharedPreferences]
     * [InnerTubeXResolver.ConfigStore] and BotGuard [PoTokenGenerator].
     */
    fun init(
        context: Context,
        debugLogging: Boolean = false,
        signInActivity: Class<out Activity>? = null,
    ) {
        register(context, debugLogging, signInActivity)
        ensureInitialized()
    }

    internal fun ensureInitialized() {
        val app = registeredContext ?: return
        if (!initialized.compareAndSet(false, true)) return
        val prefs = app.getSharedPreferences("innertubex_player_config", Context.MODE_PRIVATE)
        val webViewSupported by lazy { runCatching { CookieManager.getInstance() }.isSuccess }
        val poTokens = PoTokenGenerator(
            createMinter = { PoTokenWebView.getNewPoTokenGenerator(app) },
            available = { webViewSupported },
        )
        InnerTubeXResolver.init(
            filesDir = app.filesDir,
            store = AndroidYouTubeConfigStore(prefs),
            poTokenProvider = poTokens.asTokenProvider(),
        )
    }
}
