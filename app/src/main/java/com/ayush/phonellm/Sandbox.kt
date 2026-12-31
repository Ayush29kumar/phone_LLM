package com.ayush.phonellm

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/** One place for the WebView lock-down used by the viewer and by off-screen snapshots. */
object Sandbox {
    /** A per-app origin keeps each mini-app's localStorage separate. */
    fun origin(appId: String) = "https://app-$appId.local/"

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(web: WebView) {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        web.webViewClient = Client()
    }

    /** The page itself is loaded as data; every real network or file request is refused. */
    open class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val scheme = request.url.scheme
            return if (scheme == "http" || scheme == "https" || scheme == "file" || scheme == "content") {
                WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }
        }
    }
}
