package com.ayush.phonellm

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

val NAME_RE = Regex("^[a-z][a-z0-9_]{0,31}$")

/** A MacroDroid macro the agent may call. The macro must have an Intent Received trigger with action MACRO_PREFIX+name. */
data class MacroDef(val name: String, val description: String, val params: String)

/** User-approved list of macros. The agent can only call names that are in this file. */
class MacroCatalog(context: Context) {
    private val file = File(context.filesDir, "macros.json")

    fun list(): List<MacroDef> {
        if (!file.exists()) save(SEED)
        val a = JSONArray(file.readText())
        return (0 until a.length()).map { a.getJSONObject(it).let { o -> MacroDef(o.getString("name"), o.getString("description"), o.optString("params")) } }
    }

    fun find(name: String) = list().firstOrNull { it.name == name }

    fun register(def: MacroDef) = save(list().filter { it.name != def.name } + def)

    private fun save(items: List<MacroDef>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("name", it.name).put("description", it.description).put("params", it.params)) }
        file.writeText(a.toString(1))
    }

    companion object {
        const val MACRO_PREFIX = "com.ayush.phonellm.macro."
        val SEED = listOf(
            MacroDef("set_dnd", "Turn Do Not Disturb on or off", "on:bool"),
            MacroDef("set_wifi", "Turn Wi-Fi on or off", "on:bool"),
        )
    }
}

/** Shell scripts the agent has saved. They run in Termux, never directly in this app. */
class ScriptStore(context: Context) {
    private val dir = File(context.filesDir, "scripts").apply { mkdirs() }
    fun names() = dir.listFiles { f -> f.extension == "sh" }.orEmpty().map { it.nameWithoutExtension }.sorted()
    fun read(name: String): String? = File(dir, "$name.sh").takeIf { NAME_RE.matches(name) && it.exists() }?.readText()
    fun write(name: String, body: String) { require(NAME_RE.matches(name)); File(dir, "$name.sh").writeText(body) }
}

/** Macro recipes written by the model: step-by-step instructions for building a macro in MacroDroid. */
class RecipeStore(context: Context) {
    private val dir = File(context.filesDir, "recipes").apply { mkdirs() }
    fun save(text: String): String {
        val f = File(dir, "recipe-${System.currentTimeMillis()}.txt")
        f.writeText(text)
        return f.name
    }
}
