// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import com.mocharealm.bell.data.youtube.DebugLog as Log
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The WebView's own cookie jar, which is not the app's.
 *
 * These are separate stores and the difference is invisible until it bites:
 * signing out forgets the cookie the app makes requests with, and leaves the
 * browser's copy untouched. The next sign-in then loads accounts.google.com,
 * is recognised immediately, redirects straight through to music.youtube.com
 * and hands back a cookie for the account that was just signed out of — a
 * sign-in screen that cannot be used to sign in as anyone else.
 */
object BrowserSession {
    fun installGoogleCookies(cookieHeader: String) {
        clearGoogleCookies()
        val manager = runCatching { CookieManager.getInstance() }.getOrElse {
            Log.w("BitChord", "no cookie manager to restore: ${it.message}")
            return
        }
        val entries = cookieHeader.split(';').mapNotNull { entry ->
            val name = entry.substringBefore('=').trim()
            val value = entry.substringAfter('=', "").trim()
            if (name.isEmpty() || value.isEmpty()) null else "$name=$value; Path=/; Secure"
        }
        YOUTUBE_ORIGINS.forEach { origin ->
            entries.forEach { cookie -> manager.setCookie(origin, cookie) }
        }
        runCatching { manager.flush() }
        Log.d("BitChord", "restored ${entries.size} browser cookies for the selected account")
    }

    fun clearGoogleCookies() {
        val manager = runCatching { CookieManager.getInstance() }.getOrElse {
            Log.w("BitChord", "no cookie manager to clear: ${it.message}")
            return
        }
        var cleared = 0
        GOOGLE_ORIGINS.forEach { origin ->
            val jar = manager.getCookie(origin) ?: return@forEach
            val host = origin.substringAfter("://")
            jar.split(';').forEach { entry ->
                val name = entry.substringBefore('=').trim()
                if (name.isEmpty()) return@forEach
                // Both the host-only and the domain-wide form: a cookie set on
                // `.google.com` is not removed by expiring it on the host.
                val expired = "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0"
                manager.setCookie(origin, "$expired; Path=/")
                manager.setCookie(origin, "$expired; Path=/; Domain=$host")
                manager.setCookie(origin, "$expired; Path=/; Domain=.$host")
                manager.setCookie(origin, "$expired; Path=/accounts")
                manager.setCookie(origin, "$expired; Path=/ServiceLogin")
                cleared++
            }
        }
        runCatching {
            val storage = WebStorage.getInstance()
            GOOGLE_ORIGINS.forEach { origin -> storage.deleteOrigin(origin) }
            manager.flush()
        }
        Log.d("BitChord", "cleared $cleared browser cookies for Google")
    }

    private val GOOGLE_ORIGINS = listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
        "https://accounts.google.com",
        "https://www.google.com",
        "https://google.com",
    )

    private val YOUTUBE_ORIGINS = listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
    )
}

actual object YouTubeWebAuth {
    private const val TAG = "BitChord"
    const val EXTRA_INITIAL_COOKIE = "initial_cookie"
    const val EXTRA_CLEAR_COOKIES = "clear_cookies"
    const val MUSIC_ORIGIN = "https://music.youtube.com"
    const val LOGIN_URL =
        "https://accounts.google.com/ServiceLogin" +
            "?ltmpl=music&service=youtube&prompt=select_account" +
            "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

    @Volatile
    internal var appContext: Context? = null

    @Volatile
    internal var currentActivity: WeakReference<Activity>? = null

    @Volatile
    var signInActivityClass: Class<out Activity> = YouTubeLoginActivity::class.java

    private val captureMutex = Mutex()

    @Volatile
    private var activeCapture: CompletableDeferred<CapturedGoogleSession>? = null

    actual suspend fun captureSession(
        initialCookie: String?,
        clearCookies: Boolean,
    ): CapturedGoogleSession =
        captureMutex.withLock {
            val hostActivity = currentActivity?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            val launchContext =
                hostActivity
                    ?: checkNotNull(appContext) {
                        "YouTubeAndroidHooks.register(context) must be called before Android WebView sign-in"
                    }
            val deferred = CompletableDeferred<CapturedGoogleSession>()
            activeCapture = deferred
            try {
                val target = signInActivityClass
                Log.d(
                    "Auth",
                    "starting ${target.simpleName} (hostActivity=${hostActivity != null}, clearCookies=$clearCookies)",
                )
                val intent = Intent(launchContext, target).apply {
                    if (hostActivity == null) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (!initialCookie.isNullOrBlank()) {
                        putExtra(EXTRA_INITIAL_COOKIE, initialCookie)
                    }
                    putExtra(EXTRA_CLEAR_COOKIES, clearCookies)
                }
                launchContext.startActivity(intent)
                deferred.await()
            } finally {
                activeCapture = null
            }
        }

    actual fun clearBrowserCookies() {
        BrowserSession.clearGoogleCookies()
    }

    fun prepareBrowserCookies(initialCookie: String?, clearCookies: Boolean = false) {
        if (!initialCookie.isNullOrBlank()) {
            BrowserSession.installGoogleCookies(initialCookie)
        } else if (clearCookies) {
            BrowserSession.clearGoogleCookies()
        }
    }

    fun completeCapture(session: CapturedGoogleSession) {
        Log.d("Auth", "completed Google WebView session capture")
        activeCapture?.complete(session)
    }

    fun cancelCapture(reason: String = "YouTube Music sign-in cancelled") {
        Log.d("Auth", "cancelled Google WebView sign-in: $reason")
        activeCapture?.cancel(CancellationException(reason))
    }

    fun captureFromWebView(
        view: WebView,
        onCaptured: (CapturedGoogleSession) -> Unit,
        onUnavailable: () -> Unit,
    ) {
        val cookies = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
        if (cookies == null || !hasYouTubeApiSid(cookies)) {
            onUnavailable()
            return
        }
        // Flushed here rather than left to the WebView's own schedule: the screen
        // closes right after capture.
        CookieManager.getInstance().flush()

        view.evaluateJavascript(YTCFG_PROBE) { raw ->
            val config = raw.parseConfig()
            val loggedIn = config?.get("loggedIn").let {
                it is JsonPrimitive && it.content == "true"
            }
            if (config == null || !loggedIn) {
                Log.w(TAG, "confirmation requested before the page exposed a signed-in identity")
                onUnavailable()
                return@evaluateJavascript
            }
            val pageId = config.string("pageId")
            onCaptured(
                CapturedGoogleSession(
                    cookie = cookies,
                    // A delegated identity is the most specific answer the live
                    // page can give. Otherwise normalise its DATASYNC_ID.
                    dataSyncId = pageId ?: normalizeDataSyncId(config.string("dataSyncId")),
                    pageId = pageId,
                    authUser = config.string("authUser"),
                    visitorData = config.string("visitorData"),
                    clientVersion = config.string("clientVersion"),
                    loggedIn = true,
                ),
            )
        }
    }

    /**
     * The identity of the page as the page itself has it.
     */
    private const val YTCFG_PROBE = """
(function () {
  try {
    if (!window.ytcfg || !window.ytcfg.get) return null;
    var get = function (key) {
      var value = window.ytcfg.get(key);
      return (value === undefined || value === null || value === '') ? null : String(value);
    };
    return {
      loggedIn: String(!!window.ytcfg.get('LOGGED_IN')),
      pageId: get('DELEGATED_SESSION_ID'),
      dataSyncId: get('DATASYNC_ID'),
      authUser: get('SESSION_INDEX'),
      visitorData: get('VISITOR_DATA'),
      clientVersion: get('INNERTUBE_CLIENT_VERSION')
    };
  } catch (e) {
    return null;
  }
})()
"""

    private fun String?.parseConfig(): JsonObject? =
        this?.let { runCatching { youtubeJson.parseToJsonElement(it).jsonObject }.getOrNull() }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}

internal actual object PlatformYouTubeRuntime {
    actual fun ensureInitialized() {
        YouTubeAndroidHooks.ensureInitialized()
    }
}

internal actual object PlatformYouTubePreferences {
    private val memoryFallback = ConcurrentHashMap<String, String>()

    actual fun read(userId: String, prefKey: String): String? {
        val ctx = YouTubeWebAuth.appContext
        val key = scopedKey(userId, prefKey)
        return if (ctx != null) {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(key, null)
        } else {
            memoryFallback[key]
        }
    }

    actual fun write(userId: String, prefKey: String, value: String) {
        val ctx = YouTubeWebAuth.appContext
        val key = scopedKey(userId, prefKey)
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(key, value)
                .apply()
        } else {
            memoryFallback[key] = value
        }
    }

    private fun scopedKey(userId: String, prefKey: String): String = "$prefKey::$userId"

    private const val PREFS_NAME = "bell_youtube_library_prefs"
}
