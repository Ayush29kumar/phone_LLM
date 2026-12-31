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
        You build small single-file mobile web apps. Reply with ONE complete HTML document and nothing else.
        Rules:
        - Inline all CSS and JavaScript. No external files, fonts, CDNs, images by URL, or network calls.
        - Mobile first: <meta name="viewport" content="width=device-width, initial-scale=1">, large touch targets, readable text.
        - Include a short <title>.
        - Persist user data with localStorage when it makes sense.
        - Style: clean, dark background, white text, minimal, monochrome with one accent colour.
        - No explanations, no markdown fences.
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
