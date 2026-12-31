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

    override fun onEnabled(context: Context) = WidgetRefresh.ensure(context)

    override fun onDisabled(context: Context) = WidgetRefresh.stop(context)

    companion object {
        fun component(c: Context) = ComponentName(c, MiniAppWidget::class.java)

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
                views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, widgetId, pick, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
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
                views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, widgetId, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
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
