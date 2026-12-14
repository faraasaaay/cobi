// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mocharealm.bell.data.youtube.CapturedGoogleSession
import com.mocharealm.bell.data.youtube.DebugLog
import com.mocharealm.bell.data.youtube.YouTubeWebAuth
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.ui.composables.BellAppLocale
import com.mocharealm.bell.ui.composables.BellTheme
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicText
import kotlinx.coroutines.delay
import org.koin.core.context.GlobalContext

/**
 * Compose [ComponentActivity] hosting the Google sign-in / YouTube channel picker [WebView]
 * using Bell's own [BellTheme], edge-to-edge system bar handling, and automatic completion once
 * YouTube Music loads with a signed-in session.
 */
class YouTubeSignInActivity : ComponentActivity() {
    private var completed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialCookie = intent.getStringExtra(YouTubeWebAuth.EXTRA_INITIAL_COOKIE)
        val clearCookies = intent.getBooleanExtra(YouTubeWebAuth.EXTRA_CLEAR_COOKIES, false)
        val isSwitchMode = !initialCookie.isNullOrBlank()
        runCatching { YouTubeWebAuth.prepareBrowserCookies(initialCookie, clearCookies) }
            .onFailure { DebugLog.w("Auth", "cookie setup warning: ${it.message}") }

        setContent {
            val prefsRepo = remember {
                GlobalContext.getOrNull()?.get<ClientPreferencesRepository>()
            }
            val preferences =
                prefsRepo?.values?.collectAsState()?.value ?: emptyMap()
            val darkTheme =
                when (preferences["general.theme"]) {
                    "dark" -> true
                    "light" -> false
                    else -> isSystemInDarkTheme()
                }
            val language = preferences["general.language"] ?: "system"

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle =
                        if (darkTheme) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        else SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ),
                    navigationBarStyle =
                        if (darkTheme) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        else SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ),
                )
                onDispose {}
            }

            BellAppLocale(language) {
                BellTheme(darkTheme) {
                    YouTubeSignInScreen(
                        dark = darkTheme,
                        isSwitchMode = isSwitchMode,
                        initialCookie = initialCookie,
                        clearCookies = clearCookies,
                        onCancel = {
                            YouTubeWebAuth.cancelCapture()
                            finish()
                        },
                        onCaptured = { session ->
                            if (!completed) {
                                completed = true
                                YouTubeWebAuth.completeCapture(session)
                                finish()
                            }
                        },
                        onFatalError = { error ->
                            DebugLog.e("Auth", "YouTube sign-in WebView failed", error)
                            YouTubeWebAuth.cancelCapture(
                                error.message ?: "Unable to open Google sign-in"
                            )
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        if (!completed) {
            YouTubeWebAuth.cancelCapture()
        }
        super.onDestroy()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeSignInScreen(
    dark: Boolean,
    isSwitchMode: Boolean,
    initialCookie: String?,
    clearCookies: Boolean,
    onCancel: () -> Unit,
    onCaptured: (CapturedGoogleSession) -> Unit,
    onFatalError: (Throwable) -> Unit,
) {
    val bgColor = if (dark) Color.Black else Color(0xFFF2F2F7)
    val headerColor = if (dark) Color(0xFF1C1C1E) else Color.White
    val dividerColor = if (dark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    val disabledPillColor = if (dark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    val secondaryColor = if (dark) Color(0xFF98989D) else Color(0xFF8E8E93)

    var pageReady by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var autoCaptured by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var errorSubtitle by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    val defaultSubtitle =
        when {
            isSwitchMode -> "Pick a channel, then tap Use Profile"
            pageReady -> "Completing sign-in…"
            else -> "Choose an account or sign in"
        }

    fun tryAutoCapture(view: WebView) {
        if (isSwitchMode || autoCaptured || checking) return
        if (view.url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) != true) return
        YouTubeWebAuth.captureFromWebView(
            view = view,
            onCaptured = { session ->
                if (!autoCaptured) {
                    autoCaptured = true
                    onCaptured(session)
                }
            },
            onUnavailable = {},
        )
    }

    // Retry briefly after landing on music.youtube.com in case ytcfg hydrates slightly after onPageFinished.
    LaunchedEffect(pageReady, isSwitchMode) {
        if (!pageReady || isSwitchMode) return@LaunchedEffect
        for (waitMs in longArrayOf(0L, 450L, 900L, 1500L)) {
            if (autoCaptured) break
            if (waitMs > 0L) delay(waitMs)
            webView?.let(::tryAutoCapture)
        }
    }

    BackHandler {
        val current = webView
        if (current != null && current.canGoBack()) {
            current.goBack()
        } else {
            onCancel()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webView?.apply {
                    stopLoading()
                    clearHistory()
                    destroy()
                }
            }
            webView = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(headerColor)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MusicText(
                    text = "Cancel",
                    size = 16,
                    color = MusicAccent,
                    weight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    MusicText(
                        text = if (isSwitchMode) "Choose Channel" else "YouTube Music",
                        size = 17,
                        weight = FontWeight.Bold,
                        lines = 1,
                    )
                    MusicText(
                        text = errorSubtitle ?: defaultSubtitle,
                        size = 12,
                        color = if (errorSubtitle != null) MusicAccent else secondaryColor,
                        lines = 2,
                    )
                }
                val canTap = pageReady && !checking && !autoCaptured
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (canTap) MusicAccent else disabledPillColor)
                        .clickable(enabled = canTap) {
                            val current = webView ?: return@clickable
                            checking = true
                            errorSubtitle = null
                            YouTubeWebAuth.captureFromWebView(
                                view = current,
                                onCaptured = { session ->
                                    autoCaptured = true
                                    onCaptured(session)
                                },
                                onUnavailable = {
                                    checking = false
                                    errorSubtitle = "Finish signing in on YouTube Music first"
                                    pageReady =
                                        current.url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                                },
                            )
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    MusicText(
                        text = if (checking) "Checking…" else "Use Profile",
                        size = 14,
                        color = if (canTap) Color.White else secondaryColor,
                        weight = FontWeight.SemiBold,
                        lines = 1,
                    )
                }
            }
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MusicAccent,
                    trackColor = Color.Transparent,
                )
            }
            HorizontalDivider(thickness = 1.dp, color = dividerColor)
        }

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
            factory = { ctx ->
                try {
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        if (clearCookies) {
                            clearCache(true)
                            clearHistory()
                            clearFormData()
                        }
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(
                                view: WebView?,
                                url: String?,
                                favicon: Bitmap?,
                            ) {
                                errorSubtitle = null
                                pageReady = url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                            }

                            override fun doUpdateVisitedHistory(
                                view: WebView?,
                                url: String?,
                                isReload: Boolean,
                            ) {
                                pageReady = url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                                if (view != null) tryAutoCapture(view)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                pageReady = url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                                if (view != null) tryAutoCapture(view)
                            }
                        }
                        webView = this
                        val targetUrl =
                            if (initialCookie.isNullOrBlank()) YouTubeWebAuth.LOGIN_URL
                            else "${YouTubeWebAuth.MUSIC_ORIGIN}/"
                        loadUrl(targetUrl)
                    }
                } catch (t: Throwable) {
                    onFatalError(t)
                    android.view.View(ctx)
                }
            },
        )
    }
}
