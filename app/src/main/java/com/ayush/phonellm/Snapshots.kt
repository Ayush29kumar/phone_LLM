package com.ayush.phonellm

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File

/**
 * Home-screen widgets cannot run JavaScript, so a widget shows a picture of its mini-app.
 * The picture is taken when the app is pinned and again each time the user leaves the app,
 * so the widget shows the latest state (for example the current score).
 */
object Snapshots {
    const val WIDTH = 540
    const val HEIGHT = 540

    private fun file(context: Context, appId: String) = File(File(context.filesDir, "snapshots").apply { mkdirs() }, "$appId.png")

    fun load(context: Context, appId: String): Bitmap? =
        file(context, appId).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    fun save(context: Context, appId: String, bitmap: Bitmap) {
        val scaled = scaleToWidget(bitmap)
        file(context, appId).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun delete(context: Context, appId: String) {
        file(context, appId).delete()
    }

    /** Draws the top of a visible view (the viewer's WebView) into a widget-sized square. */
    fun capture(view: View): Bitmap? {
        if (view.width == 0 || view.height == 0) return null
        val side = minOf(view.width, view.height)
        val bmp = Bitmap.createBitmap(view.width, side, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        return bmp
    }

    /** Renders a mini-app off screen and calls [done] on the main thread with its picture (or null). */
    @SuppressLint("SetJavaScriptEnabled")
    fun render(context: Context, appId: String, done: (Bitmap?) -> Unit) {
        val html = MiniAppStore(context).html(appId) ?: return done(null)
        val main = Handler(Looper.getMainLooper())
        main.post {
            val web = WebView(context)
            Sandbox.configure(web)
            // Passive bridge: widget pictures may show data the user already allowed, and never ask.
            val title = MiniAppStore(context).list().firstOrNull { it.id == appId }?.title ?: "Mini-app"
            val bridge = PhoneBridge(context.applicationContext, null, appId, title, web)
            web.addJavascriptInterface(bridge, PhoneBridge.NAME)
            val w = 720
            val h = 720
            web.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, w, h)
            var finished = false
            web.webViewClient = object : Sandbox.Client() {
                override fun onPageFinished(view: WebView, url: String?) {
                    if (finished) return
                    finished = true
                    // Give scripts a moment to fill in saved state before drawing.
                    main.postDelayed({
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        web.draw(Canvas(bmp))
                        bridge.close()
                        web.destroy()
                        done(bmp)
                    }, 900)
                }
            }
            web.loadDataWithBaseURL(Sandbox.origin(appId), PhoneBridge.inject(html), "text/html", "utf-8", null)
        }
    }

    private fun scaleToWidget(src: Bitmap): Bitmap =
        if (src.width <= WIDTH) src else Bitmap.createScaledBitmap(src, WIDTH, (src.height * WIDTH.toFloat() / src.width).toInt(), true)
}
