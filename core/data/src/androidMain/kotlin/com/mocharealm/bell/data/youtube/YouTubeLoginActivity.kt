// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.mocharealm.bell.data.youtube.potoken.QuietWebChromeClient

/**
 * In-app Google sign-in WebView for YouTube Music.
 *
 * Clears Google cookies when signing in fresh (or installs [EXTRA_INITIAL_COOKIE] when
 * selecting a channel) and enables confirmation only after YouTube Music loads and exposes a
 * signed-in `ytcfg`.
 */
class YouTubeLoginActivity : Activity() {
    private var webView: WebView? = null
    private var completed = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialCookie = intent.getStringExtra(EXTRA_INITIAL_COOKIE)
        if (initialCookie.isNullOrBlank()) {
            BrowserSession.clearGoogleCookies()
        } else {
            BrowserSession.installGoogleCookies(initialCookie)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val confirmButton = Button(this).apply {
            text = "Done"
            isEnabled = false
        }
        val cancelButton = Button(this).apply {
            text = "Cancel"
            setOnClickListener {
                YouTubeWebAuth.cancelCapture()
                finish()
            }
        }
        val titleView = TextView(this).apply {
            text = "YouTube Music Sign In"
            textSize = 17f
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            addView(cancelButton)
            addView(titleView)
            addView(confirmButton)
        }

        val browser = WebView(this).apply {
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
            webChromeClient = QuietWebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    confirmButton.isEnabled =
                        url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                }
            }
        }
        confirmButton.setOnClickListener {
            confirmButton.isEnabled = false
            YouTubeWebAuth.captureFromWebView(
                view = browser,
                onCaptured = { session ->
                    completed = true
                    YouTubeWebAuth.completeCapture(session)
                    finish()
                },
                onUnavailable = {
                    confirmButton.isEnabled =
                        browser.url?.startsWith(YouTubeWebAuth.MUSIC_ORIGIN) == true
                },
            )
        }

        webView = browser
        root.addView(header)
        root.addView(browser)
        setContentView(root)

        val targetUrl =
            if (initialCookie.isNullOrBlank()) {
                YouTubeWebAuth.LOGIN_URL
            } else {
                "${YouTubeWebAuth.MUSIC_ORIGIN}/"
            }
        browser.loadUrl(targetUrl)
    }

    override fun onDestroy() {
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
