package dev.mu300.companion.widget

import android.content.Context
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.mu300.companion.data.AppPrefs
import dev.mu300.companion.data.Gateway
import java.util.concurrent.TimeUnit

object WidgetUpdater {
    val KEY = stringPreferencesKey("data")
    private const val WORK = "mu300-widget"
    private const val WORK_NOW = "mu300-widget-now"
    private const val LAST = "widget_last"

    /** The last snapshot any widget showed, kept for the offline case. */
    fun last(context: Context): WidgetData =
        WidgetData.fromJson(context.getSharedPreferences("mu300", Context.MODE_PRIVATE).getString(LAST, null))

    suspend fun push(context: Context, data: WidgetData) {
        // "refreshing" is a passing hint, never kept as the last snapshot
        if (!data.refreshing) {
            context.getSharedPreferences("mu300", Context.MODE_PRIVATE).edit().putString(LAST, data.toJson()).apply()
        }
        val mgr = GlanceAppWidgetManager(context)
        val ids = mgr.getGlanceIds(StatusWidget::class.java)
        if (ids.isEmpty()) return
        val json = data.toJson()
        ids.forEach { id ->
            updateAppWidgetState(context, id) { it[KEY] = json }
            StatusWidget().update(context, id)
        }
    }

    suspend fun hasWidgets(context: Context) =
        GlanceAppWidgetManager(context).getGlanceIds(StatusWidget::class.java).isNotEmpty()

    /** Logs in, reads one snapshot and two counter samples, and shows them; keeps the last values on failure. */
    suspend fun refresh(context: Context) {
        val prefs = AppPrefs(context)
        val creds = prefs.credentials()
        if (creds == null) {
            push(context, WidgetData(configured = false))
            return
        }
        try {
            val gw = Gateway.open(context, creds, onPin = { prefs.setPin(creds.host, it) }, timeoutSec = 15)
            val s = gw.status()
            val rates = runCatching { gw.rateOnce(s.dataDevice) }.getOrNull()
            push(context, WidgetData.from(s, rates))
        } catch (e: Exception) {
            // the values stay, marked offline; a rate from then is not a rate now
            push(context, last(context).copy(configured = true, online = false, down = null, up = null, error = e.message))
        }
    }

    /** A refresh as soon as WorkManager can run it (the refresh icon, a widget just added, a new login). */
    fun refreshSoon(context: Context) {
        val req = OneTimeWorkRequestBuilder<RefreshWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.KEEP, req)
    }

    fun schedule(context: Context) {
        val minutes = AppPrefs(context).widgetMinutes.toLong()
        val req = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }
}

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!WidgetUpdater.hasWidgets(applicationContext)) return Result.success()
        WidgetUpdater.refresh(applicationContext)
        return Result.success()
    }
}
