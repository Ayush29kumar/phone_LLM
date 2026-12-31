package com.ayush.phonellm

import org.json.JSONObject

/**
 * What a mini-app's widget can do besides showing a picture. The app declares it in its HTML:
 *
 *     <script type="application/json" id="widget">{"actions":[{"label":"+1 Win","js":"addWin()"}]}</script>
 *
 * Each action runs that JavaScript in the app, off screen, then the widget is redrawn.
 */
data class WidgetAction(val label: String, val js: String)

object WidgetSpec {
    const val MAX_ACTIONS = 3
    private val TAG = Regex("""<script[^>]*id\s*=\s*["']?widget["']?[^>]*>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE)

    fun actions(html: String?): List<WidgetAction> {
        val body = html?.let { TAG.find(it)?.groupValues?.get(1) } ?: return emptyList()
        return runCatching {
            val arr = JSONObject(body.trim()).optJSONArray("actions") ?: return emptyList()
            (0 until minOf(arr.length(), MAX_ACTIONS)).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val label = o.optString("label").trim().take(16)
                val js = o.optString("js").trim().take(500)
                if (label.isEmpty() || js.isEmpty()) null else WidgetAction(label, js)
            }
        }.getOrDefault(emptyList())
    }
}
