package com.ayush.phonellm

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/** Remembers which mini-app each placed widget shows. */
object WidgetLinks {
    private fun prefs(c: Context) = c.getSharedPreferences("widget_links", Context.MODE_PRIVATE)
    fun set(c: Context, widgetId: Int, appId: String) = prefs(c).edit().putString(widgetId.toString(), appId).apply()
    fun get(c: Context, widgetId: Int): String? = prefs(c).getString(widgetId.toString(), null)
    fun remove(c: Context, widgetId: Int) = prefs(c).edit().remove(widgetId.toString()).apply()
    fun prune(c: Context, liveIds: Set<Int>) {
        val p = prefs(c)
        p.edit().apply { p.all.keys.filter { it.toIntOrNull() !in liveIds }.forEach { remove(it) } }.apply()
    }
    fun allApps(c: Context): Set<String> = prefs(c).all.values.filterIsInstance<String>().toSet()
    fun widgetsFor(c: Context, appId: String): IntArray =
        prefs(c).all.filter { it.value == appId }.keys.mapNotNull { it.toIntOrNull() }.toIntArray()
}

/** The home-screen widget. It shows a picture of one mini-app; tapping it opens the app. */
class MiniAppWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { WidgetLinks.remove(context, it) }
    }

    /** A widget button was tapped: run its script in the app off screen, then redraw. */
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RUN) return super.onReceive(context, intent)
        val appId = intent.getStringExtra(ViewerActivity.EXTRA_APP_ID) ?: return
        val index = intent.getIntExtra(EXTRA_ACTION, -1)
        val action = WidgetSpec.actions(MiniAppStore(context).html(appId)).getOrNull(index) ?: return
        val pending = goAsync()
        val app = context.applicationContext
        Snapshots.render(app, appId, action.js) { bmp ->
            try {
                if (bmp != null) Snapshots.save(app, appId, bmp)
                refresh(app, appId)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onEnabled(context: Context) = WidgetRefresh.ensure(context)

    override fun onDisabled(context: Context) = WidgetRefresh.stop(context)

    companion object {
        private const val ACTION_RUN = "com.ayush.phonellm.WIDGET_ACTION"
        private const val EXTRA_ACTION = "action"
        private val ACTION_IDS = intArrayOf(R.id.widget_action_0, R.id.widget_action_1, R.id.widget_action_2)

        fun component(c: Context) = ComponentName(c, MiniAppWidget::class.java)

        private fun bindActions(context: Context, views: RemoteViews, widgetId: Int, appId: String?) {
            val actions = appId?.let { WidgetSpec.actions(MiniAppStore(context).html(it)) }.orEmpty()
            views.setViewVisibility(R.id.widget_actions, if (actions.isEmpty()) View.GONE else View.VISIBLE)
            ACTION_IDS.forEachIndexed { i, viewId ->
                val a = actions.getOrNull(i)
                views.setViewVisibility(viewId, if (a == null) View.GONE else View.VISIBLE)
                if (a != null) {
                    views.setTextViewText(viewId, a.label)
                    val run = Intent(context, MiniAppWidget::class.java).setAction(ACTION_RUN)
                        .putExtra(ViewerActivity.EXTRA_APP_ID, appId).putExtra(EXTRA_ACTION, i)
                    // Request code unique per widget and button.
                    views.setOnClickPendingIntent(viewId, PendingIntent.getBroadcast(context, widgetId * 8 + i, run, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                }
            }
        }

        fun update(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_miniapp)
            val appId = WidgetLinks.get(context, widgetId)
            val app = appId?.let { id -> MiniAppStore(context).list().firstOrNull { it.id == id } }
            if (app == null) {
                views.setViewVisibility(R.id.widget_snapshot, View.GONE)
                views.setViewVisibility(R.id.widget_title, View.VISIBLE)
                views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_empty))
                val pick = Intent(context, WidgetConfigActivity::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                views.setOnClickPendingIntent(R.id.widget_body, PendingIntent.getActivity(context, widgetId, pick, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else {
                val bmp = Snapshots.load(context, app.id)
                if (bmp != null) {
                    views.setImageViewBitmap(R.id.widget_snapshot, bmp)
                    views.setViewVisibility(R.id.widget_snapshot, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_title, View.GONE)
                } else {
                    views.setViewVisibility(R.id.widget_snapshot, View.GONE)
                    views.setViewVisibility(R.id.widget_title, View.VISIBLE)
                    views.setTextViewText(R.id.widget_title, app.title)
                }
                val open = Intent(context, ViewerActivity::class.java)
                    .setAction("com.ayush.phonellm.OPEN_APP")
                    .putExtra(ViewerActivity.EXTRA_APP_ID, app.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                views.setOnClickPendingIntent(R.id.widget_body, PendingIntent.getActivity(context, widgetId, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            bindActions(context, views, widgetId, app?.id)
            manager.updateAppWidget(widgetId, views)
        }

        /** Redraws every widget that shows [appId]. */
        fun refresh(context: Context, appId: String) {
            val manager = AppWidgetManager.getInstance(context)
            WidgetLinks.widgetsFor(context, appId).forEach { update(context, manager, it) }
        }
    }
}

/** Receives the system's callback after a pin request, with the new widget id, and links it to the mini-app. */
class WidgetPinnedReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val appId = intent.getStringExtra(ViewerActivity.EXTRA_APP_ID)
        android.util.Log.i("PhonePlayground", "pinned callback widgetId=$widgetId appId=$appId")
        if (appId == null) return
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        WidgetLinks.set(context, widgetId, appId)
        WidgetRefresh.ensure(context)
        MiniAppWidget.update(context, AppWidgetManager.getInstance(context), widgetId)
    }
}
