package com.ayush.phonellm

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.CalendarContract
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The `window.phone` API that generated mini-apps can use. Every call is asynchronous: JavaScript calls
 * `PhoneNative.call(id, method, argsJson)` and gets the answer through `window.__phoneDone(id, ok, json)`.
 *
 * Sensitive capabilities ask the user once per mini-app. In passive mode (off-screen widget pictures)
 * nothing is asked: a call succeeds only if it was already allowed.
 */
class PhoneBridge(
    private val context: Context,
    private val activity: Activity?,
    private val appId: String,
    private val appTitle: String,
    private val web: WebView,
) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @JavascriptInterface
    fun call(id: String, method: String, argsJson: String) {
        val args = runCatching { JSONArray(argsJson) }.getOrDefault(JSONArray())
        val cap = CAPABILITIES[method]
        if (cap == null) return done(id, false, JSONObject.quote("Unknown method $method"))
        withGrant(cap) { granted ->
            if (!granted) done(id, false, JSONObject.quote("Not allowed"))
            else scope.launch {
                try {
                    done(id, true, run(method, args))
                } catch (e: Exception) {
                    done(id, false, JSONObject.quote(e.message ?: "Failed"))
                }
            }
        }
    }

    private suspend fun run(method: String, a: JSONArray): String = when (method) {
        "battery" -> {
            val bm = context.getSystemService(BatteryManager::class.java)
            JSONObject().put("level", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("charging", bm.isCharging).toString()
        }
        "calendar" -> calendar(a.optInt(0, 1).coerceIn(1, 31)).toString()
        "notify" -> {
            Reminders.schedule(context, appId, a.optString(0, appTitle), a.optString(1, ""), a.optDouble(2, 0.0))
            "true"
        }
        "vibrate" -> {
            context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(a.optLong(0, 60).coerceIn(10, 2000), VibrationEffect.DEFAULT_AMPLITUDE))
            "true"
        }
        "copy" -> {
            main.post {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(appTitle, a.optString(0)))
            }
            "true"
        }
        "share" -> {
            main.post {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.optString(0))
                (activity ?: return@post).startActivity(Intent.createChooser(send, appTitle))
            }
            "true"
        }
        "ask" -> {
            val gemma = Gemma.shared(context)
            gemma.load()
            val text = gemma.generate(ASK_SYSTEM, a.optString(0).take(4000)).toList().joinToString("")
            JSONObject.quote(text.trim())
        }
        else -> throw IllegalArgumentException("Unknown method")
    }

    private fun calendar(days: Int): JSONArray {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString()).appendPath((now + days * 86_400_000L).toString()).build()
        val out = JSONArray()
        context.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.EVENT_LOCATION),
            null, null, "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext() && out.length() < 25) {
                out.put(JSONObject().put("title", c.getString(0) ?: "").put("start", c.getLong(1)).put("end", c.getLong(2)).put("location", c.getString(3) ?: ""))
            }
        }
        return out
    }

    /** Checks or asks for [cap]: first this app's own grant, then the Android permission it needs. */
    private fun withGrant(cap: Capability, then: (Boolean) -> Unit) {
        if (cap.prompt == null) return then(true)
        val granted = Grants.has(context, appId, cap.key)
        val needsSystem = cap.androidPermission != null &&
            context.checkSelfPermission(cap.androidPermission) != PackageManager.PERMISSION_GRANTED
        if (granted && !needsSystem) return then(true)
        val act = activity
        if (act == null) return then(false) // passive mode never asks
        main.post {
            val askSystem = {
                if (needsSystem) PermissionAsk.request(act, cap.androidPermission!!) { then(it) } else then(true)
            }
            if (granted) askSystem() else AlertDialog.Builder(act)
                .setTitle("Allow \"$appTitle\"?")
                .setMessage("This mini-app wants to ${cap.prompt}.")
                .setPositiveButton("Allow") { _, _ -> Grants.set(context, appId, cap.key, true); askSystem() }
                .setNegativeButton("Don't allow") { _, _ -> then(false) }
                .setOnCancelListener { then(false) }
                .show()
        }
    }

    private fun done(id: String, ok: Boolean, json: String) {
        val safeId = JSONObject.quote(id)
        main.post { web.evaluateJavascript("window.__phoneDone && window.__phoneDone($safeId, $ok, $json)", null) }
    }

    fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    data class Capability(val key: String, val prompt: String?, val androidPermission: String? = null)

    companion object {
        const val NAME = "PhoneNative"

        private val ASK_SYSTEM = "You are a helpful assistant inside a small phone app. Answer in plain text, briefly, with no markdown."

        val CAPABILITIES = mapOf(
            "battery" to Capability("battery", null),
            "vibrate" to Capability("vibrate", null),
            "copy" to Capability("copy", null),
            "share" to Capability("share", null),
            "calendar" to Capability("calendar", "read your calendar events", Manifest.permission.READ_CALENDAR),
            "notify" to Capability("notify", "send you reminders", Manifest.permission.POST_NOTIFICATIONS),
            "ask" to Capability("ask", "use the on-device AI"),
        )

        /** Runs before the mini-app's own scripts and defines `window.phone`. */
        val SHIM = """
            <script>(function(){var n=0,w={};
            window.__phoneDone=function(id,ok,v){var p=w[id];if(!p)return;delete w[id];ok?p[0](v):p[1](new Error(v));};
            function c(m,a){return new Promise(function(res,rej){var id='c'+(++n);w[id]=[res,rej];
            try{$NAME.call(id,m,JSON.stringify(a||[]));}catch(e){delete w[id];rej(e);}});}
            window.phone={battery:function(){return c('battery')},calendar:function(d){return c('calendar',[d||1])},
            notify:function(t,x,min){return c('notify',[t,x||'',min||0])},vibrate:function(ms){return c('vibrate',[ms||60])},
            copy:function(t){return c('copy',[String(t)])},share:function(t){return c('share',[String(t)])},
            ask:function(q){return c('ask',[String(q)])}};})();</script>
        """.trimIndent().replace("\n", "").replace("\$NAME", NAME)

        /** Puts [SHIM] at the start of the document's head so it runs first. */
        fun inject(html: String): String {
            val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
            return if (head != null) html.substring(0, head.range.last + 1) + SHIM + html.substring(head.range.last + 1) else SHIM + html
        }
    }
}

/** Per-mini-app permission grants, kept until the app is deleted. */
object Grants {
    private fun prefs(c: Context) = c.getSharedPreferences("grants", Context.MODE_PRIVATE)
    fun has(c: Context, appId: String, cap: String) = prefs(c).getBoolean("$appId:$cap", false)
    fun set(c: Context, appId: String, cap: String, on: Boolean) = prefs(c).edit().putBoolean("$appId:$cap", on).apply()
    fun clear(c: Context, appId: String) {
        val p = prefs(c)
        p.edit().apply { p.all.keys.filter { it.startsWith("$appId:") }.forEach { remove(it) } }.apply()
    }
}

/** Android runtime permission requests from a plain Activity, with a callback. */
object PermissionAsk {
    private val pending = HashMap<Int, (Boolean) -> Unit>()
    private var next = 0x7100

    fun request(activity: Activity, permission: String, then: (Boolean) -> Unit) {
        val code = next++
        pending[code] = then
        activity.requestPermissions(arrayOf(permission), code)
    }

    fun onResult(code: Int, results: IntArray) {
        pending.remove(code)?.invoke(results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED)
    }
}

/** Reminders scheduled by mini-apps. Inexact alarms: no exact-alarm permission needed. */
object Reminders {
    private const val CHANNEL = "reminders"

    fun schedule(context: Context, appId: String, title: String, text: String, minutes: Double) {
        val i = Intent(context, ReminderReceiver::class.java)
            .putExtra("title", title.take(80)).putExtra("text", text.take(300)).putExtra(ViewerActivity.EXTRA_APP_ID, appId)
        val pi = PendingIntent.getBroadcast(context, (appId + title + System.nanoTime()).hashCode(), i, PendingIntent.FLAG_IMMUTABLE)
        val at = System.currentTimeMillis() + (minutes.coerceIn(0.0, 60.0 * 24 * 30) * 60_000).toLong()
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun show(context: Context, title: String, text: String, appId: String?) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Mini-app reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val open = appId?.let {
            PendingIntent.getActivity(
                context, it.hashCode(),
                Intent(context, ViewerActivity::class.java).setAction("com.ayush.phonellm.OPEN_APP").putExtra(ViewerActivity.EXTRA_APP_ID, it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val n = android.app.Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title).setContentText(text).setAutoCancel(true)
            .apply { if (open != null) setContentIntent(open) }
            .build()
        nm.notify(System.nanoTime().toInt(), n)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.show(context, intent.getStringExtra("title") ?: "Reminder", intent.getStringExtra("text") ?: "", intent.getStringExtra(ViewerActivity.EXTRA_APP_ID))
    }
}
