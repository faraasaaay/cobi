// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/**
 * In-app Google sign-in and channel-picker WebView for YouTube Music, styled after Bell's
 * dark/light grouped palette and accent color.
 */
class YouTubeLoginActivity : Activity() {
    private var webView: WebView? = null
    private var completed = false
    private var backCallback: OnBackInvokedCallback? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val isSwitchMode = !intent.getStringExtra(EXTRA_INITIAL_COOKIE).isNullOrBlank()
        val initialCookie = intent.getStringExtra(EXTRA_INITIAL_COOKIE)
        if (initialCookie.isNullOrBlank()) {
            BrowserSession.clearGoogleCookies()
        } else {
            BrowserSession.installGoogleCookies(initialCookie)
        }

        val dark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val bgColor = if (dark) Color.BLACK else Color.parseColor("#F2F2F7")
        val headerColor = if (dark) Color.parseColor("#1C1C1E") else Color.WHITE
        val textPrimary = if (dark) Color.WHITE else Color.BLACK
        val textSecondary = if (dark) Color.parseColor("#98989D") else Color.parseColor("#8E8E93")
        val dividerColor = if (dark) Color.parseColor("#2C2C2E") else Color.parseColor("#E5E5EA")
        val disabledPillColor = if (dark) Color.parseColor("#2C2C2E") else Color.parseColor("#E5E5EA")
        val accentColor = Color.parseColor("#FF2D55")

        window.statusBarColor = headerColor
        window.navigationBarColor = bgColor

        fun dp(value: Int): Int =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value.toFloat(),
                resources.displayMetrics,
            ).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val headerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(headerColor)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val cancelButton = TextView(this).apply {
            text = "Cancel"
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4), dp(8), dp(12), dp(8))
            setOnClickListener {
                YouTubeWebAuth.cancelCapture()
                finish()
            }
        }

        val titleView = TextView(this).apply {
            text = if (isSwitchMode) "Choose Channel" else "YouTube Music"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        val defaultSubtitle =
            if (isSwitchMode) "Pick a channel, then tap Use Profile"
            else "Sign in, then tap Use Profile"

        val subtitleView = TextView(this).apply {
            text = defaultSubtitle
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(4), 0, dp(8), 0)
            addView(titleView)
            addView(subtitleView)
        }

        val confirmButton = TextView(this).apply {
            text = "Use Profile"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(9), dp(16), dp(9))
        }

        fun updateConfirmButton(ready: Boolean, checking: Boolean) {
            confirmButton.isEnabled = ready && !checking
            confirmButton.text = if (checking) "Checking…" else "Use Profile"
            confirmButton.setTextColor(if (ready && !checking) Color.WHITE else textSecondary)
            confirmButton.background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(if (ready && !checking) accentColor else disabledPillColor)
            }
        }

        updateConfirmButton(ready = false, checking = false)

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progressTintList = ColorStateList.valueOf(accentColor)
            progressBackgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        }

        val divider = View(this).apply {
            setBackgroundColor(dividerColor)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }

        headerRow.addView(cancelButton)
        headerRow.addView(titleColumn)
        headerRow.addView(confirmButton)
        headerContainer.addView(headerRow)
        headerContainer.addView(progressBar)
        headerContainer.addView(divider)

        var pageReady = false

        val browser = runCatching {
            WebView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
                if (initialCookie.isNullOrBlank()) {
                    clearCache(true)
                    clearHistory()
                    clearFormData()
                }
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        progressBar.progress = newProgress
                        progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        subtitleView.setTextColor(textSecondary)
                        subtitleView.text = defaultSubtitle
                        pageReady = url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                        updateConfirmButton(ready = pageReady, checking = false)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageReady = url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                        updateConfirmButton(ready = pageReady, checking = false)
                    }
                }
            }
        }.getOrElse { error ->
            DebugLog.e("Auth", "WebView initialization failed in YouTubeLoginActivity", error)
            YouTubeWebAuth.cancelCapture("Android WebView failed to open: ${error.message ?: error::class.simpleName}")
            finish()
            return
        }

        confirmButton.setOnClickListener {
            updateConfirmButton(ready = pageReady, checking = true)
            YouTubeWebAuth.captureFromWebView(
                view = browser,
                onCaptured = { session ->
                    completed = true
                    YouTubeWebAuth.completeCapture(session)
                    finish()
                },
                onUnavailable = {
                    subtitleView.setTextColor(accentColor)
                    subtitleView.text = "Finish signing in on YouTube Music first"
                    pageReady = browser.url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                    updateConfirmButton(ready = pageReady, checking = false)
                },
            )
        }

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            headerContainer.setPadding(bars.left, bars.top, bars.right, 0)
            browser.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        runCatching {
            val callback = OnBackInvokedCallback {
                val view = webView
                if (view != null && view.canGoBack()) {
                    view.goBack()
                } else {
                    YouTubeWebAuth.cancelCapture()
                    finish()
                }
            }
            backCallback = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback,
            )
        }

        webView = browser
        root.addView(headerContainer)
        root.addView(browser)
        setContentView(root)

        runCatching {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(
                if (dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            )
            window.insetsController?.setSystemBarsAppearance(
                if (dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        }

        val targetUrl =
            if (initialCookie.isNullOrBlank()) {
                YouTubeWebAuth.LOGIN_URL
            } else {
                "${YouTubeWebAuth.MUSIC_ORIGIN}/"
            }
        browser.loadUrl(targetUrl)
    }

    override fun onDestroy() {
        backCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
        backCallback = null
        if (!completed) {
            YouTubeWebAuth.cancelCapture()
        }
        webView?.apply {
            stopLoading()
            clearHistory()
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INITIAL_COOKIE = "initial_cookie"
    }
}
