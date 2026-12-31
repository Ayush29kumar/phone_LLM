package com.ayush.phonellm

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var gemma: Gemma
    private lateinit var store: MiniAppStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gemma = Gemma(applicationContext)
        store = MiniAppStore(applicationContext)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) gemma.close()
    }

    @Composable
    private fun Screen() {
        val scope = rememberCoroutineScope()
        var apps by remember { mutableStateOf(store.list()) }
        var status by remember { mutableStateOf(if (gemma.modelPresent) "Model found. Loads on first use." else "Model missing") }
        var prompt by remember { mutableStateOf("") }
        var editing by remember { mutableStateOf<MiniApp?>(null) }
        var output by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var job by remember { mutableStateOf<Job?>(null) }

        fun generate() {
            val request = prompt.trim()
            if (request.isEmpty() || busy) return
            val target = editing
            busy = true
            output = ""
            job = scope.launch {
                try {
                    status = "Loading model..."
                    gemma.load()
                    status = "Generating on ${gemma.backendName}..."
                    val message = target?.let { Prompts.edit(store.html(it.id).orEmpty(), request) } ?: Prompts.create(request)
                    gemma.generate(Prompts.SYSTEM, message).collect { output += it; }
                    val html = Prompts.extractHtml(output)
                    val saved = store.save(target?.id, target?.prompt ?: request, html)
                    apps = store.list()
                    status = "Saved: ${saved.title}"
                    prompt = ""
                    editing = null
                } catch (e: CancellationException) {
                    status = "Cancelled"
                } catch (e: Exception) {
                    status = "Error: ${e.message}"
                } finally {
                    busy = false
                }
            }
        }

        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Phone Playground", style = MaterialTheme.typography.headlineSmall)
            Text(status, style = MaterialTheme.typography.bodySmall)
            if (!gemma.modelPresent) {
                Text(
                    "Push the model once from a computer:\nadb push gemma-4-E2B-it.litertlm ${gemma.modelFile.path}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (editing == null) "Describe an app" else "Describe the change to \"${editing!!.title}\"") },
                minLines = 2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = ::generate, enabled = !busy && gemma.modelPresent) { Text(if (editing == null) "Build" else "Apply change") }
                if (busy) OutlinedButton(onClick = { job?.cancel() }) { Text("Stop") }
                if (editing != null && !busy) OutlinedButton(onClick = { editing = null }) { Text("New app instead") }
            }
            if (output.isNotEmpty() && busy) {
                Text(output.takeLast(600), style = MaterialTheme.typography.bodySmall, modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(max = 120.dp))
            }
            HorizontalDivider()
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(apps, key = { it.id }) { app ->
                    Card(Modifier.fillMaxWidth().clickable { open(app) }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(app.title, style = MaterialTheme.typography.titleMedium)
                            Text(app.prompt, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { pin(app) }) { Text("Add to home") }
                                TextButton(onClick = { editing = app }) { Text("Edit") }
                                TextButton(onClick = { store.delete(app.id); apps = store.list() }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun viewIntent(app: MiniApp) =
        Intent(this, ViewerActivity::class.java)
            .setAction("com.ayush.phonellm.OPEN_APP")
            .putExtra(ViewerActivity.EXTRA_APP_ID, app.id)

    private fun open(app: MiniApp) = startActivity(viewIntent(app))

    private fun pin(app: MiniApp) {
        val sm = getSystemService(ShortcutManager::class.java)
        val info = ShortcutInfo.Builder(this, "app-${app.id}")
            .setShortLabel(app.title.take(12))
            .setLongLabel(app.title)
            .setIcon(Icon.createWithResource(this, android.R.drawable.ic_menu_edit))
            .setIntent(viewIntent(app))
            .build()
        // Always publish as a long-press shortcut too, so there is a fallback.
        runCatching { sm.addDynamicShortcuts(listOf(info)) }
        if (!sm.isRequestPinShortcutSupported) {
            Toast.makeText(this, "Your launcher can't pin shortcuts. Long-press the Phone Playground icon instead.", Toast.LENGTH_LONG).show()
            return
        }
        val ok = sm.requestPinShortcut(info, null)
        Toast.makeText(this, if (ok) "Confirm in your launcher to add it" else "Launcher refused the shortcut", Toast.LENGTH_LONG).show()
    }
}
