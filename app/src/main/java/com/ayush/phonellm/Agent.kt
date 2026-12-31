package com.ayush.phonellm

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.app.PendingIntent
import android.provider.AlarmClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID

enum class Runner { NATIVE, MACRODROID, TERMUX }

data class Param(val name: String, val type: String, val required: Boolean = true)

data class Tool(
    val name: String,
    val description: String,
    val params: List<Param>,
    val runner: Runner = Runner.NATIVE,
    val needsConfirm: Boolean = false,
) {
    val signature get() = name + params.joinToString(",", "(", ")") { "${it.name}${if (it.required) "" else "?"}:${it.type}" }
}

sealed interface Decision {
    data class Say(val text: String) : Decision
    data class Call(val tool: Tool, val args: JSONObject) : Decision
}

/** The fixed whitelist. The model can only pick from this list; anything else is rejected. */
object Tools {
    private fun p(n: String, t: String = "string", req: Boolean = true) = Param(n, t, req)

    val all = listOf(
        Tool("list_apps", "List installed apps, optionally filtered", listOf(p("filter", req = false))),
        Tool("open_app", "Open an installed app by name", listOf(p("name"))),
        Tool("open_url", "Open an http or https link in the browser", listOf(p("url"))),
        Tool("share_text", "Open the share sheet with some text", listOf(p("text"))),
        Tool("copy_text", "Copy text to the clipboard", listOf(p("text"))),
        Tool("flashlight", "Turn the flashlight on or off", listOf(p("on", "bool"))),
        Tool("battery", "Get battery percentage and charging state", emptyList()),
        Tool("set_alarm", "Set an alarm", listOf(p("hour", "int"), p("minute", "int"), p("label", req = false)), needsConfirm = true),
        Tool("run_macro", "Run a MacroDroid macro from the macro list", listOf(p("name"), p("args", "object", false)), Runner.MACRODROID),
        Tool("list_macros", "List the macros you can run", emptyList()),
        Tool("plan_macro", "Write build steps for a new MacroDroid macro", listOf(p("goal"))),
        Tool("register_macro", "Add a built macro to the macro list", listOf(p("name"), p("description"), p("params", req = false)), needsConfirm = true),
        Tool("list_scripts", "List saved shell scripts", emptyList()),
        Tool("save_script", "Save a shell script (bash)", listOf(p("name"), p("body")), needsConfirm = true),
        Tool("run_script", "Run a saved script in Termux", listOf(p("name"), p("args", "array", false)), Runner.TERMUX, needsConfirm = true),
    )

    fun byName(name: String) = all.firstOrNull { it.name == name }

    fun system(macros: List<MacroDef>): String = buildString {
        appendLine("You control an Android phone. Reply with ONE JSON object and nothing else.")
        appendLine("""Act: {"tool":"name","args":{...}}   Finish: {"say":"short reply"}""")
        appendLine("After a tool runs you get Result:. Call another tool if needed, otherwise finish with say.")
        appendLine("Tools:")
        all.forEach { appendLine("- ${it.signature}: ${it.description}") }
        appendLine("Macros for run_macro: " + macros.joinToString("; ") { "${it.name}(${it.params}) ${it.description}" })
        appendLine("Examples:")
        appendLine("""User: open youtube -> {"tool":"open_app","args":{"name":"YouTube"}}""")
        appendLine("""User: what is my battery -> {"tool":"battery","args":{}}""")
        appendLine("""User: what apps do I have -> {"tool":"list_apps","args":{}}""")
        appendLine("""User: run my backup script -> {"tool":"run_script","args":{"name":"backup"}}""")
        appendLine("""User: flashlight off -> {"tool":"flashlight","args":{"on":false}}""")
        appendLine("""User: silence notifications -> {"tool":"run_macro","args":{"name":"set_dnd","args":{"on":true}}}""")
        appendLine("""User: make a macro that mutes me at 10pm -> {"tool":"plan_macro","args":{"goal":"mute the phone at 10pm"}}""")
        appendLine("Never answer from memory about this phone: use a tool. Fill every required argument. Use only these tools.")
    }

    /** Checks and coerces the model's args. Returns the cleaned args or an error the model can read and retry. */
    fun validate(tool: Tool, raw: JSONObject): Pair<JSONObject?, String?> {
        val out = JSONObject()
        for (p in tool.params) {
            val v = raw.opt(p.name)
            if (v == null || v == JSONObject.NULL || v.toString().isBlank()) {
                if (p.required) return null to "Missing argument \"${p.name}\" for ${tool.signature}."
                continue
            }
            when (p.type) {
                "bool" -> out.put(p.name, v.toString().lowercase() in setOf("true", "on", "yes", "1"))
                "int" -> out.put(p.name, v.toString().toDoubleOrNull()?.toInt() ?: return null to "\"${p.name}\" must be a number.")
                else -> out.put(p.name, v)
            }
        }
        return out to null
    }
}

object Agent {
    const val MAX_STEPS = 5

    suspend fun plan(gemma: Gemma, system: String, transcript: String): Decision {
        gemma.load()
        var raw = gemma.generate(system, transcript, temperature = 0.1).toList().joinToString("")
        if (!raw.contains('{')) {
            // The model answered in prose. Ask once more for the JSON format.
            raw = gemma.generate(system, transcript + "Your last reply was not JSON. Use a tool or {\"say\":\"...\"}.\n", temperature = 0.1)
                .toList().joinToString("")
        }
        return parse(raw)
    }

    fun parse(raw: String): Decision {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return Decision.Say(raw.trim().ifEmpty { "No answer." })
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return Decision.Say(raw.trim())
        val name = obj.optString("tool")
        if (name.isEmpty()) return Decision.Say(obj.optString("say", raw.trim()))
        val tool = Tools.byName(name) ?: return Decision.Say("I don't have a tool called \"$name\".")
        return Decision.Call(tool, obj.optJSONObject("args") ?: JSONObject())
    }

    suspend fun run(context: Context, gemma: Gemma, call: Decision.Call): String = try {
        val a = call.args
        val macros = MacroCatalog(context)
        val scripts = ScriptStore(context)
        when (call.tool.name) {
            "list_apps" -> listApps(context, a.optString("filter"))
            "open_app" -> openApp(context, a.getString("name"))
            "open_url" -> {
                val u = Uri.parse(a.getString("url"))
                if (u.scheme !in setOf("http", "https")) "Only http and https links are allowed."
                else { context.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "Opened $u" }
            }
            "share_text" -> {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.getString("text"))
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "Share sheet opened."
            }
            "copy_text" -> {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("agent", a.getString("text"))); "Copied."
            }
            "flashlight" -> flashlight(context, a.getBoolean("on"))
            "battery" -> {
                val bm = context.getSystemService(BatteryManager::class.java)
                "Battery ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%, charging=${bm.isCharging}"
            }
            "set_alarm" -> setAlarm(context, a)
            "list_macros" -> macros.list().joinToString("; ") { "${it.name}(${it.params}) ${it.description}" }
            "run_macro" -> runMacro(context, macros, a)
            "plan_macro" -> {
                gemma.load()
                val text = gemma.generate(MacroKnowledge.RECIPE_SYSTEM, a.getString("goal")).toList().joinToString("").trim()
                RecipeStore(context).save(text)
                "Recipe saved. Build it in MacroDroid, then call register_macro.\n$text"
            }
            "register_macro" -> {
                val n = a.getString("name")
                if (!NAME_RE.matches(n)) "Name must be lowercase letters, digits, underscore."
                else { macros.register(MacroDef(n, a.getString("description"), a.optString("params"))); "Registered $n." }
            }
            "list_scripts" -> scripts.names().ifEmpty { listOf("none") }.joinToString(", ")
            "save_script" -> {
                val n = a.getString("name")
                if (!NAME_RE.matches(n)) "Name must be lowercase letters, digits, underscore."
                else { scripts.write(n, a.getString("body")); "Saved script $n." }
            }
            "run_script" -> runScript(context, scripts, a)
            else -> "Unknown tool."
        }
    } catch (e: Exception) {
        "Failed: ${e.message}"
    }

    private fun listApps(context: Context, filter: String): String {
        val pm = context.packageManager
        val l = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(l, 0).map { it.loadLabel(pm).toString() }.distinct().sorted()
            .filter { filter.isBlank() || it.contains(filter, ignoreCase = true) }.take(40).joinToString(", ").ifEmpty { "none" }
    }

    private fun openApp(context: Context, wanted: String): String {
        val pm = context.packageManager
        val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val match = all.firstOrNull { it.loadLabel(pm).toString().equals(wanted, true) }
            ?: all.firstOrNull { it.loadLabel(pm).toString().contains(wanted, true) }
            ?: return "No app named \"$wanted\"."
        context.startActivity(pm.getLaunchIntentForPackage(match.activityInfo.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opened ${match.loadLabel(pm)}."
    }

    private fun flashlight(context: Context, on: Boolean): String {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "No flashlight."
        cm.setTorchMode(id, on)
        return "Flashlight ${if (on) "on" else "off"}."
    }

    private fun setAlarm(context: Context, a: JSONObject): String {
        val h = a.getInt("hour"); val m = a.getInt("minute")
        if (h !in 0..23 || m !in 0..59) return "Invalid time."
        context.startActivity(
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
                .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label")).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return "Alarm set for %02d:%02d.".format(h, m)
    }

    /** Sends the intent a macro listens for, then waits up to 6 s for the macro's MACRO_RESULT reply. */
    private suspend fun runMacro(context: Context, catalog: MacroCatalog, a: JSONObject): String {
        val name = a.getString("name")
        catalog.find(name) ?: return "No macro named \"$name\". Known: ${catalog.list().joinToString { it.name }}"
        if (runCatching { context.packageManager.getPackageInfo("com.arlosoft.macrodroid", 0) }.isFailure) return "MacroDroid is not installed."
        val reply = CompletableDeferred<String>().also { Bridges.macro[name] = it }
        val i = Intent(MacroCatalog.MACRO_PREFIX + name)
        a.optJSONObject("args")?.let { o -> o.keys().forEach { k -> i.putExtra(k, o.get(k).toString()) } }
        context.sendBroadcast(i)
        val r = withTimeoutOrNull(6000) { reply.await() }
        Bridges.macro.remove(name)
        return if (r != null) "Macro $name replied: $r" else "Sent $name. No reply in 6 s (the macro may be missing, disabled, or not send a result)."
    }

    /** Runs a saved script with bash inside Termux. Needs allow-external-apps=true in Termux and the RUN_COMMAND permission. */
    private suspend fun runScript(context: Context, scripts: ScriptStore, a: JSONObject): String {
        val name = a.getString("name")
        val body = scripts.read(name) ?: return "No script named \"$name\"."
        val id = UUID.randomUUID().toString()
        val reply = CompletableDeferred<String>().also { Bridges.script[id] = it }
        val args = mutableListOf("-c", body, name)
        a.optJSONArray("args")?.let { arr -> for (k in 0 until arr.length()) args += arr.get(k).toString() }
        val result = PendingIntent.getBroadcast(
            context, id.hashCode(),
            Intent(context, ScriptResultReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val i = Intent("com.termux.RUN_COMMAND").setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.toTypedArray())
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", result)
        context.startService(i)
        val r = withTimeoutOrNull(20000) { reply.await() }
        Bridges.script.remove(id)
        return r ?: "Started $name. No output in 20 s."
    }
}
