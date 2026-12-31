package com.ayush.phonellm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

/** Rendezvous points between a tool call and the asynchronous reply from MacroDroid or Termux. */
object Bridges {
    val macro = ConcurrentHashMap<String, CompletableDeferred<String>>()
    val script = ConcurrentHashMap<String, CompletableDeferred<String>>()
    const val MACRO_RESULT_ACTION = "com.ayush.phonellm.MACRO_RESULT"
    const val MAX_REPLY = 600
}

/**
 * MacroDroid replies here with a Send Intent action: action MACRO_RESULT,
 * extras name=<macro name>, result=<text>. The text is data for the model, never executed.
 */
class MacroResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra("name") ?: return
        val result = intent.getStringExtra("result").orEmpty().take(Bridges.MAX_REPLY)
        Bridges.macro[name]?.complete(result.ifEmpty { "done" })
    }
}

/** Termux returns the script output here through the PendingIntent given in RUN_COMMAND. */
class ScriptResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val r = intent.getBundleExtra("result")
        val text = if (r == null) "no result" else
            "exit=${r.getInt("exitCode", -1)} out=${r.getString("stdout").orEmpty().trim()} err=${r.getString("stderr").orEmpty().trim()}"
        Bridges.script[id]?.complete(text.take(Bridges.MAX_REPLY))
    }
}
