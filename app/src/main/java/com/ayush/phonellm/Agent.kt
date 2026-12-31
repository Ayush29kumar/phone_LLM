package com.ayush.phonellm

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.provider.AlarmClock
import kotlinx.coroutines.flow.toList
import org.json.JSONObject

/** Where a tool runs: inside this app, or in a MacroDroid macro reached by broadcast intent. */
enum class Runner { NATIVE, MACRODROID }

data class Tool(
    val name: String,
    val description: String,
    val args: String,
    val runner: Runner,
    val needsConfirm: Boolean = false,
)

sealed interface Decision {
    data class Say(val text: String) : Decision
    data class Call(val tool: Tool, val args: JSONObject) : Decision
}

/** The fixed whitelist. The model can only pick from this list; anything else is rejected. */
object Tools {
    val all = listOf(
        Tool("open_app", "Open an installed app by its name", "name:string", Runner.NATIVE),
        Tool("flashlight", "Turn the flashlight on or off", "on:boolean", Runner.NATIVE),
        Tool("set_alarm", "Set an alarm", "hour:0-23, minute:0-59, label:string", Runner.NATIVE, needsConfirm = true),
        Tool("set_dnd", "Turn Do Not Disturb on or off", "on:boolean", Runner.MACRODROID),
        Tool("set_wifi", "Turn Wi-Fi on or off", "on:boolean", Runner.MACRODROID),
    )

    fun byName(name: String) = all.firstOrNull { it.name == name }

    val SYSTEM: String = buildString {
        appendLine("You control an Android phone. Reply with ONE JSON object and nothing else.")
        appendLine("To act: {\"tool\":\"<name>\",\"args\":{...}}")
        appendLine("To just talk: {\"say\":\"<short reply>\"}")
        appendLine("Tools:")
        all.forEach { appendLine("- ${it.name}(${it.args}): ${it.description}") }
        appendLine("Use only these tools. If none fits, use say.")
    }
}

object Agent {
    suspend fun plan(gemma: Gemma, userText: String): Decision {
        gemma.load()
        val raw = gemma.generate(Tools.SYSTEM, userText).toList().joinToString("")
        return parse(raw)
    }

    fun parse(raw: String): Decision {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return Decision.Say(raw.trim().ifEmpty { "No answer." })
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
            ?: return Decision.Say(raw.trim())
        val name = obj.optString("tool")
        if (name.isEmpty()) return Decision.Say(obj.optString("say", raw.trim()))
        val tool = Tools.byName(name) ?: return Decision.Say("I don't have a tool called \"$name\".")
        return Decision.Call(tool, obj.optJSONObject("args") ?: JSONObject())
    }

    fun run(context: Context, call: Decision.Call): String = try {
        when (call.tool.runner) {
            Runner.NATIVE -> native(context, call.tool.name, call.args)
            Runner.MACRODROID -> macroDroid(context, call.tool.name, call.args)
        }
    } catch (e: Exception) {
        "Failed: ${e.message}"
    }

    private fun native(context: Context, name: String, args: JSONObject): String = when (name) {
        "open_app" -> {
            val wanted = args.optString("name").trim()
            val pm = context.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val match = pm.queryIntentActivities(launcher, 0)
                .firstOrNull { it.loadLabel(pm).toString().equals(wanted, ignoreCase = true) }
                ?: pm.queryIntentActivities(launcher, 0)
                    .firstOrNull { it.loadLabel(pm).toString().contains(wanted, ignoreCase = true) }
            if (wanted.isEmpty() || match == null) "No app named \"$wanted\"."
            else {
                val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)!!
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opened ${match.loadLabel(pm)}."
            }
        }
        "flashlight" -> {
            val on = args.optBoolean("on", true)
            val cm = context.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.first {
                cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cm.setTorchMode(id, on)
            "Flashlight ${if (on) "on" else "off"}."
        }
        "set_alarm" -> {
            val h = args.optInt("hour", -1)
            val m = args.optInt("minute", -1)
            if (h !in 0..23 || m !in 0..59) "Invalid time."
            else {
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, h)
                    .putExtra(AlarmClock.EXTRA_MINUTES, m)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
                "Alarm set for %02d:%02d.".format(h, m)
            }
        }
        else -> "Unknown native tool."
    }

    /**
     * Sends a broadcast that a MacroDroid "Intent Received" trigger listens for:
     * action = com.ayush.phonellm.macro.<tool>, every arg as a string extra.
     * Fire and forget: MacroDroid gives no delivery receipt, so this reports "sent" only.
     */
    private fun macroDroid(context: Context, name: String, args: JSONObject): String {
        val installed = runCatching { context.packageManager.getPackageInfo(MACRODROID, 0) }.isSuccess
        if (!installed) return "MacroDroid is not installed."
        val i = Intent("$MACRO_ACTION_PREFIX$name")
        args.keys().forEach { k -> i.putExtra(k, args.get(k).toString()) }
        context.sendBroadcast(i)
        return "Sent $name to MacroDroid. It needs a macro with the trigger Intent Received: $MACRO_ACTION_PREFIX$name"
    }

    const val MACRODROID = "com.arlosoft.macrodroid"
    const val MACRO_ACTION_PREFIX = "com.ayush.phonellm.macro."
}
