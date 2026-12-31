package com.ayush.phonellm

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Re-draws every placed widget about every 30 minutes, so widgets showing the time, battery or
 * calendar stay current while the app is closed. Each mini-app is rendered off screen with the
 * passive bridge: it sees only what the user already allowed and never asks.
 */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        // Forget links to widgets the launcher has since removed.
        val live = android.appwidget.AppWidgetManager.getInstance(ctx).getAppWidgetIds(MiniAppWidget.component(ctx)).toSet()
        WidgetLinks.prune(ctx, live)
        val appIds = WidgetLinks.allApps(ctx)
        if (appIds.isEmpty()) {
            WidgetRefresh.stop(ctx)
            return Result.success()
        }
        for (id in appIds) {
            val bmp = withTimeoutOrNull(15_000) {
                suspendCancellableCoroutine { cont -> Snapshots.render(ctx, id) { if (cont.isActive) cont.resume(it) } }
            }
            if (bmp != null) Snapshots.save(ctx, id, bmp)
            MiniAppWidget.refresh(ctx, id)
        }
        return Result.success()
    }
}

object WidgetRefresh {
    private const val NAME = "widget-refresh"

    /** Safe to call often: an existing schedule is kept. */
    fun ensure(context: Context) {
        val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(30, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}
