package com.ayush.phonellm

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/** Runs one generated mini-app in a locked-down WebView (no network, no file access). */
class ViewerActivity : Activity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_APP_ID)
        val html = id?.let { MiniAppStore(this).html(it) }
        if (html == null) {
            finish()
            return
        }
        val web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        // A per-app origin keeps each app's localStorage separate.
        web.loadDataWithBaseURL("https://app-$id.local/", html, "text/html", "utf-8", null)
        setContentView(web)
    }

    companion object {
        const val EXTRA_APP_ID = "app_id"
    }
}
