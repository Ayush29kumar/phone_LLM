package com.ayush.phonellm

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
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

private const val TAG = "PhonePlayground"

class MainActivity : ComponentActivity() {
    private lateinit var gemma: Gemma
    private lateinit var store: MiniAppStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gemma = Gemma.shared(applicationContext)
        store = MiniAppStore(applicationContext)
        // Debug builds only: lets a test pin a widget without tapping the screen.
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable) intent.getStringExtra("debug.pin")?.let { id -> store.list().firstOrNull { it.id == id }?.let { pin(it) } }
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Screen() } } }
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
                    val t0 = System.currentTimeMillis()
                    gemma.load()
                    val t1 = System.currentTimeMillis()
                    var tFirst = 0L
                    status = "Generating on ${gemma.backendName}..."
                    val message = target?.let { Prompts.edit(store.html(it.id).orEmpty(), request) } ?: Prompts.create(request)
                    gemma.generate(Prompts.SYSTEM, message).collect { if (tFirst == 0L) tFirst = System.currentTimeMillis(); output += it }
                    val t2 = System.currentTimeMillis()
                    android.util.Log.i("PhonePlayground", "timing backend=${gemma.backendName} load=${t1 - t0}ms firstToken=${tFirst - t1}ms total=${t2 - t1}ms chars=${output.length}")
                    val html = Prompts.extractHtml(output)
                    val saved = store.save(target?.id, target?.prompt ?: request, html)
                    apps = store.list()
                    status = "Saved: ${saved.title} (${(System.currentTimeMillis() - t0) / 1000}s on ${gemma.backendName})"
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
            OutlinedButton(onClick = { startActivity(Intent(this@MainActivity, AgentActivity::class.java)) }) { Text("Phone Agent") }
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
                                TextButton(onClick = { pin(app) }) { Text("Add widget") }
                                TextButton(onClick = { editing = app }) { Text("Edit") }
                                TextButton(onClick = { store.delete(app.id); Snapshots.delete(applicationContext, app.id); Grants.clear(applicationContext, app.id); MiniAppWidget.refresh(applicationContext, app.id); apps = store.list() }) { Text("Delete") }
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

    /**
     * Adds a real home-screen widget for [app]. The launcher shows its own confirmation, then calls
     * [WidgetPinnedReceiver] with the new widget id. If the launcher cannot pin widgets, a shortcut is used.
     */
    private fun pin(app: MiniApp) {
        Snapshots.render(applicationContext, app.id) { bmp ->
            if (bmp != null) Snapshots.save(applicationContext, app.id, bmp)
            MiniAppWidget.refresh(applicationContext, app.id)
        }
        val wm = AppWidgetManager.getInstance(this)
        android.util.Log.i(TAG, "pin ${app.id}: widgetPinSupported=${wm.isRequestPinAppWidgetSupported}")
        if (wm.isRequestPinAppWidgetSupported) {
            val callback = PendingIntent.getBroadcast(
                this, app.id.hashCode(),
                Intent(this, WidgetPinnedReceiver::class.java).putExtra(ViewerActivity.EXTRA_APP_ID, app.id),
                // Mutable so the system can add the new widget id to it.
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val asked = wm.requestPinAppWidget(MiniAppWidget.component(this), null, callback)
            android.util.Log.i(TAG, "requestPinAppWidget returned $asked")
            if (asked) {
                Toast.makeText(this, "Adding widget to your home screen", Toast.LENGTH_SHORT).show()
                return
            }
        }
        pinShortcut(app)
    }

    private fun pinShortcut(app: MiniApp) {
        val sm = getSystemService(ShortcutManager::class.java)
        val info = ShortcutInfo.Builder(this, "app-${app.id}")
            .setShortLabel(app.title.take(12))
            .setLongLabel(app.title)
            .setIcon(Icon.createWithResource(this, android.R.drawable.ic_menu_edit))
            .setIntent(viewIntent(app))
            .build()
        runCatching { sm.addDynamicShortcuts(listOf(info)) }
        val ok = sm.isRequestPinShortcutSupported && sm.requestPinShortcut(info, null)
        Toast.makeText(this, if (ok) "Your launcher has no widgets, added a shortcut instead" else "Your launcher can't add widgets or shortcuts", Toast.LENGTH_LONG).show()
    }
}
