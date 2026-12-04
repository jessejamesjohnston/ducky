package com.merrimentlabs.ducky.update

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.merrimentlabs.ducky.ui.browserIntent
import com.merrimentlabs.ducky.R
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The opt-in weekly check (Settings, About, off by default). Scheduled only while the switch is
 * on; turning it off cancels the job, so with the switch off Ducky never asks GitHub on its own.
 *
 * It uses Android's own job scheduler. The job survives a restart (RECEIVE_BOOT_COMPLETED) and
 * waits for a battery that isn't low and for a network connection, so a week that starts offline
 * runs once a connection returns (the constraint needs ACCESS_NETWORK_STATE, which only tells
 * Android's scheduler whether a network exists).
 */
object WeeklyUpdateCheck {
    /**
     * Far from the low ids WorkManager (behind the widgets) hands out in the same id space; a job
     * it scheduled under this id would replace this one (lint's SpecifyJobSchedulerIdRange warns of
     * exactly that). [sync] also treats a pending job under this id as the weekly check only when
     * it runs [UpdateCheckJob].
     */
    const val JOB_ID = 2_026_112_901
    val INTERVAL_MS: Long = TimeUnit.DAYS.toMillis(7)

    /**
     * The job may run only in the last day of each week: without a window, Android may run a
     * periodic job at any point in its first period, minutes after the switch goes on. With it,
     * the first check comes 6 to 7 days after the switch is turned on, never at once.
     */
    val FLEX_MS: Long = TimeUnit.DAYS.toMillis(1)

    /**
     * Puts the schedule in line with the switch, as stored: at app start and after an update, since
     * Android can drop the job (a force stop cancels an app's jobs) while the switch still says on.
     * Asks GitHub nothing.
     */
    fun syncWithSwitch(context: Context) = sync(context, UpdatePrefs(context).weekly)

    /**
     * Schedules the weekly job when [enabled], cancels it otherwise. Never throws: it runs as the
     * timer screen opens, and a scheduler that refuses must not stop that; the next start tries again.
     */
    fun sync(context: Context, enabled: Boolean) {
        runCatching { syncOrThrow(context, enabled) }
            .onFailure { Log.w("UpdateCheck", "Couldn't schedule the weekly check", it) }
    }

    private fun syncOrThrow(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val pending = scheduler.getPendingJob(JOB_ID)
        val ours = pending?.service?.className == UpdateCheckJob::class.java.name
        if (!enabled) {
            if (ours) scheduler.cancel(JOB_ID)
            return
        }
        // Scheduled once; switching on again keeps the week already counting. A job scheduled by an
        // earlier test build (no network constraint, no window) is replaced: schedule() under the
        // same id does that.
        if (ours && pending.requiredNetwork != null && pending.flexMillis == FLEX_MS) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, UpdateCheckJob::class.java))
            .setPeriodic(INTERVAL_MS, FLEX_MS)
            .setPersisted(true)
            .setRequiresBatteryNotLow(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        scheduler.schedule(job)
    }

    /**
     * One weekly check: a newer version posts one quiet notification that opens the release page,
     * once per version. When no notification can be shown (the permission refused, Ducky's
     * notifications switched off, or the "App updates" channel blocked) GitHub is not asked at all, and the version stays unannounced
     * so a later week tells the person once notifications are allowed.
     *
     * @return The version announced, or null.
     */
    suspend fun run(context: Context, checker: UpdateChecker): String? {
        val prefs = UpdatePrefs(context)
        if (!prefs.weekly || !canNotify(context)) return null
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: return null
        val found = checker.check(installed) as? UpdateCheckResult.Available ?: return null
        if (prefs.lastAnnounced == found.version || !notify(context, found.version)) return null
        prefs.lastAnnounced = found.version
        return found.version
    }

    private fun canNotify(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        // The channel exists once a version was announced; the person may have blocked it since.
        return manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notify(context: Context, version: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.update_notification_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
        // A fixed address, never one from GitHub's answer; the browser opens it.
        val open = browserIntent(UpdateChecker.RELEASES_PAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(context, NOTIFICATION_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_system_update)
            .setContentTitle(context.getString(R.string.update_notification_title, version))
            .setContentText(context.getString(R.string.update_notification_text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        return true
    }

    const val CHANNEL = "updates"
    const val NOTIFICATION_ID = 4301
}

/**
 * Runs [WeeklyUpdateCheck.run] when the scheduler starts the weekly job.
 *
 * Lint asks for a WorkManager job-id range once an app has its own JobService. Setting one means
 * replacing WorkManager's start-up configuration, which the widgets depend on; instead the job's
 * id sits far above the low ids WorkManager hands out, and
 * [WeeklyUpdateCheck.sync] checks that a pending job under it is this one.
 */
@SuppressLint("SpecifyJobSchedulerIdRange")
class UpdateCheckJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            try {
                WeeklyUpdateCheck.run(applicationContext, UpdateChecker.factory())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Nothing here may end the app; next week asks again.
                Log.w("UpdateCheck", "The weekly check failed", e)
            } finally {
                // A failed week isn't retried: the next one asks again.
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/**
 * After the app is updated, puts the weekly schedule back in line with the switch. Android keeps
 * persisted jobs across an update as a rule; this makes sure, and asks GitHub nothing.
 */
class ScheduleAfterUpdate : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        WeeklyUpdateCheck.syncWithSwitch(context)
    }
}
