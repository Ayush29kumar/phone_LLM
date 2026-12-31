package com.ayush.phonellm

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView

/** Runs one generated mini-app in a locked-down WebView (no network, no file access). */
class ViewerActivity : Activity() {
    private var web: WebView? = null
    private var appId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_APP_ID)
        val html = id?.let { MiniAppStore(this).html(it) }
        if (html == null) {
            finish()
            return
        }
        appId = id
        val view = WebView(this)
        Sandbox.configure(view)
        view.loadDataWithBaseURL(Sandbox.origin(id), html, "text/html", "utf-8", null)
        setContentView(view)
        web = view
    }

    /** Leaving the app refreshes its home-screen widgets with what is on screen now. */
    override fun onPause() {
        super.onPause()
        val id = appId ?: return
        val view = web ?: return
        Snapshots.capture(view)?.let {
            Snapshots.save(this, id, it)
            MiniAppWidget.refresh(this, id)
        }
    }

    override fun onDestroy() {
        web?.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_APP_ID = "app_id"
    }
}
