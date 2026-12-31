package com.ayush.phonellm

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class MiniApp(val id: String, val title: String, val prompt: String, val updated: Long)

/** Stores generated mini-apps as one HTML file each plus a small JSON index. */
class MiniAppStore(context: Context) {
    private val dir = File(context.filesDir, "apps").apply { mkdirs() }
    private val index = File(dir, "index.json")

    fun list(): List<MiniApp> {
        if (!index.exists()) return emptyList()
        val arr = JSONArray(index.readText())
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            MiniApp(o.getString("id"), o.getString("title"), o.getString("prompt"), o.getLong("updated"))
        }.sortedByDescending { it.updated }
    }

    fun html(id: String): String? = File(dir, "$id.html").takeIf { it.exists() }?.readText()

    fun save(id: String?, prompt: String, html: String): MiniApp {
        val appId = id ?: UUID.randomUUID().toString()
        File(dir, "$appId.html").writeText(html)
        val app = MiniApp(appId, titleOf(html, prompt), prompt, System.currentTimeMillis())
        write(list().filter { it.id != appId } + app)
        return app
    }

    fun delete(id: String) {
        File(dir, "$id.html").delete()
        write(list().filter { it.id != id })
    }

    private fun write(apps: List<MiniApp>) {
        val arr = JSONArray()
        apps.forEach {
            arr.put(JSONObject().put("id", it.id).put("title", it.title).put("prompt", it.prompt).put("updated", it.updated))
        }
        index.writeText(arr.toString())
    }

    private fun titleOf(html: String, prompt: String): String {
        val t = Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()
        return (t?.takeIf { it.isNotEmpty() } ?: prompt).take(40)
    }
}

object Prompts {
    val SYSTEM = """
        You write tiny single-file mobile web apps. Output ONE HTML document, no markdown, no explanation.
        Keep it SHORT: under 60 lines total. Compact CSS (a few rules, no comments, no hover or animation rules). Plain JavaScript, no libraries.
        Dark background (#111), white text, one accent colour, big touch-friendly buttons, viewport meta tag, a <title>.
        No network, no external files. Use localStorage only if the app must remember data.
        If the app needs phone data or actions, use the built-in `phone` object (every call returns a Promise, use await):
        phone.battery() -> {level, charging}; phone.calendar(days) -> [{title, start, end, location}] (times in ms);
        phone.notify(title, text, minutesFromNow) schedules a reminder; phone.vibrate(ms); phone.copy(text); phone.share(text);
        phone.ask(question) -> short text answer from the on-device AI. Wrap calls in try/catch: the user may refuse.
        Home-screen widget buttons (optional, up to 3): if the app has a few main actions, declare them so they work right on the widget:
        <script type="application/json" id="widget">{"actions":[{"label":"+1 Win","js":"addWin()"}]}</script>
        Each "js" must call a global function that updates the screen and saves to localStorage. Keep labels under 12 characters.
        Do exactly what is asked: if asked for win and loss counters, show two counters (Wins, Losses) with +1 buttons and a reset.
        Example shape:
        <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Counter</title>
        <style>body{background:#111;color:#fff;font:20px sans-serif;text-align:center;padding:30px}button{font-size:28px;padding:16px 28px;margin:8px;border:0;border-radius:12px;background:#4caf50;color:#fff}</style></head>
        <body><h1 id=n>0</h1><button onclick="n.textContent=++c">+1</button><script>var c=0</script></body></html>
    """.trimIndent()

    fun create(request: String) = "Build this app: $request"

    fun edit(currentHtml: String, change: String) =
        "Here is the current app:\n$currentHtml\n\nApply this change and return the full updated HTML document: $change"

    /** Models often wrap code in markdown fences despite instructions; keep only the HTML document. */
    fun extractHtml(raw: String): String {
        val fenced = Regex("```(?:html)?\\s*([\\s\\S]*?)```").find(raw)?.groupValues?.get(1)
        val body = fenced ?: raw
        val start = body.indexOf("<!DOCTYPE", ignoreCase = true).takeIf { it >= 0 }
            ?: body.indexOf("<html", ignoreCase = true).takeIf { it >= 0 } ?: 0
        return body.substring(start).trim()
    }
}
