package com.smokianlord.skinclubgwfinder.background

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.smokianlord.skinclubgwfinder.data.ActivityLog
import com.smokianlord.skinclubgwfinder.data.DataStore
import com.smokianlord.skinclubgwfinder.model.AppSettings
import com.smokianlord.skinclubgwfinder.scanner.ScannerEngine
import com.smokianlord.skinclubgwfinder.scanner.WebRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

/**
 * The daily Refresh while the app is closed: the same quick check as the Refresh button, never a Deep Search. An
 * alarm at the set time starts a job, which waits for a connection. Nothing runs in between.
 */
object BackgroundChecks {
    private const val ID = 2601
    private const val TRY_AGAIN_MS = 15 * 60_000L

    val guard = ListGuard()

    // Both are used on the main thread only.
    private var openApp: (suspend () -> Boolean)? = null
    private var running: Job? = null

    /** The app was opened. A check that still runs stops, and the next ones are [ownCheck], made by the app. */
    fun appOpened(ownCheck: suspend () -> Boolean) {
        guard.appOpened()
        openApp = ownCheck
        running?.cancel()
    }

    fun appClosing(ownCheck: suspend () -> Boolean) {
        if (openApp === ownCheck) openApp = null
    }

    /** Sets the alarm for the next daily Refresh, or takes it away when background checks are off. */
    fun schedule(context: Context, settings: AppSettings) {
        try {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val alarm = PendingIntent.getBroadcast(
                context, ID, Intent(context, BackgroundCheckReceiver::class.java).setAction(BackgroundCheckReceiver.DAILY),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (!settings.backgroundChecks) {
                alarms.cancel(alarm)
                context.getSystemService(JobScheduler::class.java).cancel(ID)
                return
            }
            val at = DailyRefresh.next(settings.dailyRefresh, ZonedDateTime.now()).toInstant().toEpochMilli()
            // Both also reach a sleeping phone; without the exact one Android may take up to an hour longer.
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm)
        } catch (e: Exception) {
            ActivityLog.write("WARN", "The daily Refresh could not be set: ${e.message}")
        }
    }

    /** Starts a check as soon as there is a connection. It ends at once when today's Refresh is already done. */
    fun start(context: Context) {
        try {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val job = JobInfo.Builder(ID, ComponentName(context, BackgroundCheckService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(TRY_AGAIN_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            // An ordinary job waits until a sleeping phone is picked up. Android may refuse an expedited one.
            if (Build.VERSION.SDK_INT >= 31) {
                if (jobs.schedule(job.setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS) return
                job.setExpedited(false)
            }
            jobs.schedule(job.build())
        } catch (e: Exception) {
            ActivityLog.write("WARN", "The daily Refresh could not be started: ${e.message}")
        }
    }

    /** False = nothing could be read; try again later. */
    suspend fun run(context: Context): Boolean {
        openApp?.let { return it() }
        running = currentCoroutineContext()[Job]
        return try { refreshWhileClosed(context) } finally { running = null }
    }

    private suspend fun refreshWhileClosed(context: Context): Boolean {
        val check = guard.startCheck() ?: return true
        val store = withContext(Dispatchers.IO) { DataStore(context) }
        val settings = withContext(Dispatchers.IO) { store.loadSettings() }
        if (!settings.backgroundChecks) return true
        val (owner, data) = guard.background(check) {
            withContext(Dispatchers.IO) { store.activeProfile().userId.let { it to store.loadForUser(it, settings) } }
        } ?: return true
        if (!DailyRefresh.due(data.lastScan, settings.dailyRefresh, ZonedDateTime.now())) return true

        ActivityLog.write("APP", "Daily Refresh started in the background")
        WebRenderer.init(context)
        ScannerEngine.quickRefresh = true
        val result = try {
            ScannerEngine.applyScanResults(data, withContext(Dispatchers.IO) { ScannerEngine.refreshSaved(data, settings) })
        } finally {
            ScannerEngine.quickRefresh = false
        }
        if (result.lastScan == data.lastScan) return false
        guard.background(check) { withContext(Dispatchers.IO) { store.saveForUser(owner, result, settings) } } ?: return true
        if (!data.lastScan.isNullOrBlank()) Alerts.showChanges(context, settings, result, Alerts.activeKeys(data))
        Alerts.showWins(context, settings, result, Alerts.wonKeys(data))
        ActivityLog.write("APP", "Daily Refresh finished")
        return true
    }
}

class BackgroundCheckService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running: Job? = null
    private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        running = scope.launch {
            var again = false
            try {
                again = !BackgroundChecks.run(applicationContext)
            } catch (_: CancellationException) {
                // The app was opened, and refreshes by itself, or Android stopped the job.
            } catch (e: Exception) {
                ActivityLog.write("WARN", "Daily Refresh failed: ${e.message}")
                again = true
            }
            if (!stopped) jobFinished(params, again)
        }
        return true
    }

    // The connection is gone, or Android needs the phone for something else. True = start it again later.
    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        running?.cancel()
        return true
    }
}

/** The daily alarm, and what makes Android forget or misplace it: a restart, an update, another time zone. */
class BackgroundCheckReceiver : BroadcastReceiver() {
    companion object { const val DAILY = "com.smokianlord.skinclubgwfinder.DAILY_REFRESH" }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action !in setOf(DAILY, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIMEZONE_CHANGED)) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = DataStore(app).loadSettings()
                if (settings.backgroundChecks) {
                    // After a restart or update the Refresh may have been missed; the job sees whether it was.
                    if (intent.action != Intent.ACTION_TIMEZONE_CHANGED) BackgroundChecks.start(app)
                    BackgroundChecks.schedule(app, settings)
                }
            } catch (e: Exception) {
                ActivityLog.write("WARN", "The daily Refresh could not be set: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }
}
