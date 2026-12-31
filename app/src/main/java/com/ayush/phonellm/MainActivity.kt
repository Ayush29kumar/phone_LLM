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
import androidx.compose.foundation.horizontalScroll
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private const val TAG = "PhonePlayground"

class MainActivity : ComponentActivity() {
    private lateinit var store: MiniAppStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = MiniAppStore(applicationContext)
        // Debug builds only: lets a test pin a widget without tapping the screen.
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable) intent.getStringExtra("debug.pin")?.let { id -> store.list().firstOrNull { it.id == id }?.let { pin(it) } }
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }


    @Composable
    private fun Screen() {
        val vm: BuilderModel = viewModel()
        val apps = vm.apps
        val busy = vm.busy

        // Open a freshly built app once.
        LaunchedEffect(vm.justBuilt) {
            vm.justBuilt?.let { open(it); vm.justBuilt = null }
        }

        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Phone Playground", style = MaterialTheme.typography.headlineSmall)
            Text(vm.status, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { startActivity(Intent(this@MainActivity, AgentActivity::class.java)) }) { Text("Phone Agent") }
            if (!vm.modelPresent) {
                Text(
                    "Push the model once from a computer:\nadb push gemma-4-E2B-it.litertlm ${vm.modelPath}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(
                value = vm.prompt,
                onValueChange = { vm.prompt = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                label = { Text(vm.editing?.let { "Describe the change to \"${it.title}\"" } ?: "Describe an app or widget") },
                minLines = 2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Button(onClick = vm::build, enabled = !busy && vm.modelPresent && vm.prompt.isNotBlank()) { Text(if (vm.editing == null) "Build" else "Apply change") }
                if (busy) OutlinedButton(onClick = vm::stop) { Text("Stop") }
                if (vm.editing != null && !busy) OutlinedButton(onClick = { vm.editing = null }) { Text("New app instead") }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("${vm.elapsed}s · ${vm.output.length} characters written", style = MaterialTheme.typography.labelSmall)
                if (vm.output.isNotEmpty()) {
                    Text(vm.output.takeLast(400), style = MaterialTheme.typography.bodySmall, maxLines = 6)
                }
            }
            if (vm.prompt.isBlank() && !busy && vm.editing == null) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Starters.all.forEach { s -> AssistChip(onClick = { vm.prompt = s.prompt }, label = { Text(s.label) }) }
                }
            }
            HorizontalDivider()
            if (apps.isEmpty()) Text("Nothing built yet. Describe an app above, or tap an idea.", style = MaterialTheme.typography.bodyMedium)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(apps, key = { it.id }) { app ->
                    Card(Modifier.fillMaxWidth().clickable { open(app) }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(app.title, style = MaterialTheme.typography.titleMedium)
                            Text(app.prompt, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { pin(app) }) { Text("Add widget") }
                                TextButton(onClick = { vm.editing = app }, enabled = !busy) { Text("Edit") }
                                TextButton(onClick = { vm.delete(app) }, enabled = !busy) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Titles and lists may have changed while a mini-app was open.
        if (::store.isInitialized) runCatching { androidx.lifecycle.ViewModelProvider(this)[BuilderModel::class.java].refresh() }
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
