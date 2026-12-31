package com.ayush.phonellm

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView

/** Runs one generated mini-app in a locked-down WebView (no network, no file access). */
class ViewerActivity : Activity() {
    private var web: WebView? = null
    private var appId: String? = null
    private var bridge: PhoneBridge? = null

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
        val title = MiniAppStore(this).list().firstOrNull { it.id == id }?.title ?: "Mini-app"
        bridge = PhoneBridge(applicationContext, this, id, title, view).also { view.addJavascriptInterface(it, PhoneBridge.NAME) }
        view.loadDataWithBaseURL(Sandbox.origin(id), PhoneBridge.inject(html), "text/html", "utf-8", null)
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

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        PermissionAsk.onResult(requestCode, grantResults)
    }

    override fun onDestroy() {
        bridge?.close()
        web?.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_APP_ID = "app_id"
    }
}
