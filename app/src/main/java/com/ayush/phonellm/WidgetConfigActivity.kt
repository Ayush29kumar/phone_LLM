package com.ayush.phonellm

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Shown when a widget is added from the launcher's widget list: pick which mini-app it shows. */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        val apps = MiniAppStore(this).list()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.systemBarsPadding().padding(16.dp)) {
                        Text("Choose a mini-app", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(12.dp))
                        if (apps.isEmpty()) Text("No mini-apps yet. Build one in Phone Playground first.")
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(apps, key = { it.id }) { app ->
                                Card(Modifier.fillMaxWidth().clickable { choose(widgetId, app) }) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(app.title, style = MaterialTheme.typography.titleMedium)
                                        Text(app.prompt, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun choose(widgetId: Int, app: MiniApp) {
        WidgetLinks.set(this, widgetId, app.id)
        WidgetRefresh.ensure(applicationContext)
        val manager = AppWidgetManager.getInstance(this)
        MiniAppWidget.update(this, manager, widgetId)
        if (Snapshots.load(this, app.id) == null) {
            Snapshots.render(applicationContext, app.id) { bmp ->
                if (bmp != null) Snapshots.save(applicationContext, app.id, bmp)
                MiniAppWidget.refresh(applicationContext, app.id)
            }
        }
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}
