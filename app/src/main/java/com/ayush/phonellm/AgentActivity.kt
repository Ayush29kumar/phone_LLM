package com.ayush.phonellm

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

class AgentActivity : ComponentActivity() {
    private lateinit var gemma: Gemma

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gemma = Gemma.shared(applicationContext)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    @Composable
    private fun Screen() {
        val scope = rememberCoroutineScope()
        val log = remember { mutableStateListOf<String>() }
        var input by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf<Pair<Decision.Call, CompletableDeferred<Boolean>>?>(null) }

        suspend fun confirm(call: Decision.Call): Boolean {
            val d = CompletableDeferred<Boolean>()
            pending = call to d
            return d.await().also { pending = null }
        }

        fun send() {
            val text = input.trim()
            if (text.isEmpty() || busy) return
            input = ""
            log += "You: $text"
            busy = true
            scope.launch {
                try {
                    val system = Tools.system(MacroCatalog(applicationContext).list())
                    var transcript = "User: $text\n"
                    for (step in 1..Agent.MAX_STEPS) {
                        when (val d = Agent.plan(gemma, system, transcript)) {
                            is Decision.Say -> { log += d.text; break }
                            is Decision.Call -> {
                                log += "Tool: ${d.tool.name} ${d.args.toString().take(200)}"
                                val (clean, err) = Tools.validate(d.tool, d.args)
                                val result = when {
                                    err != null -> err
                                    d.tool.needsConfirm && !confirm(Decision.Call(d.tool, clean!!)) -> "User declined."
                                    else -> Agent.run(applicationContext, gemma, Decision.Call(d.tool, clean!!))
                                }
                                log += "> ${result.take(300)}"
                                transcript += "Call: ${d.tool.name} ${d.args}\nResult: ${result.take(500)}\n"
                                if (step == Agent.MAX_STEPS) log += "Stopped after ${Agent.MAX_STEPS} steps."
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    log += "Cancelled"
                } catch (e: Exception) {
                    log += "Error: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }

        pending?.let { (call, answer) ->
            AlertDialog(
                onDismissRequest = { answer.complete(false) },
                title = { Text("Run ${call.tool.name}?") },
                text = { Text(call.args.toString(2), modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton(onClick = { answer.complete(true) }) { Text("Run") } },
                dismissButton = { TextButton(onClick = { answer.complete(false) }) { Text("Cancel") } },
            )
        }

        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Phone Agent", style = MaterialTheme.typography.headlineSmall)
            if (!gemma.modelPresent) Text("Model missing: ${gemma.modelFile.path}", style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(log) { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            if (busy) Text("Thinking...", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Tell the phone what to do") },
            )
            Button(onClick = ::send, enabled = !busy && gemma.modelPresent) { Text("Send") }
        }
    }
}
