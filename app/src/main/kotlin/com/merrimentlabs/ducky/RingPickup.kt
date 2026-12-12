package com.merrimentlabs.ducky

import android.annotation.SuppressLint
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import java.util.concurrent.TimeUnit

/**
 * Android 14 only: lets opening the app ([TimerController.rearm]) pick up a saved ring whose
 * process a force-stop ended, and leave every other saved ring alone.
 *
 * A force-stop removes the app's alarms and its jobs at once (seen on an API 34 emulator; in the
 * platform source AlarmManagerService and JobSchedulerService both act on
 * ACTION_PACKAGE_RESTARTED, which a force-stop sends, as does clearing the app's data). A swipe
 * from Recents that ends the process leaves both, and the jobs also outlast a killed process, an
 * update and a reboot (all seen on an API 34 emulator); by the platform source they outlast a
 * reclaim and a crash too. Every path that saves or picks up a ring schedules a job, the marker.
 * The job does nothing: it lapses 7 days after it was last scheduled, runs once and returns.
 *
 * The marker gone means the app's jobs were wiped (a force-stop, or app data cleared or restored
 * from a backup) or it was never armed (scheduling failed) or it lapsed. The marker present means
 * no force-stop happened since the ring started, and the saved ring is left alone, whether it is
 * playing, about to be restarted by Android, or was stopped with its clear not written. The
 * system's stop-app path (Stop in the Task Manager, `am stop-app`) ends the process and the ring
 * service with no restart and leaves the marker (seen on an API 34 emulator): that ring stays
 * saved with nothing playing, a Stop over silence, as before this pickup existed.
 *
 * The marker is a job, not an alarm checked through its PendingIntent: after a force-stop the
 * timer's own FIRE PendingIntent was still findable (seen on an API 34 emulator; read from the
 * platform source, Android 14 removes an app's PendingIntents on a force-stop only when the app is
 * uninstalled), so an alarm marker could read as present after the very force-stop it is there to
 * detect. The job list is the scheduler's own record.
 */
internal object RingPickup {
    /**
     * A fixed id above the ids WorkManager (behind the widgets) hands out, which count up from 0,
     * and different from the weekly update check's.
     */
    const val MARKER_JOB_ID = 2_026_121_101

    /**
     * Longer than any ring is left playing. The marker is never canceled (a Stop whose clear could
     * not be written leaves a saved ring that must stay silent); it lapses on its own.
     */
    val MARKER_LIFETIME_MS: Long = TimeUnit.DAYS.toMillis(7)

    private const val TAG = "RingPickup"

    /**
     * Android 15 and newer send BOOT_COMPLETED to a force-stopped app when it is opened again, and
     * the boot path rings or clears the saved ring there. Android 14 sends nothing (seen on an API
     * 34 emulator), so the pickup, and the marker it reads, run on 14 only.
     */
    fun applies(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM

    /**
     * Schedules the marker, replacing any earlier one. Called by every path that saves a ring
     * (`ringLocked`: a FIRE, boot, update, a clock change, Test alarm) and by the pickup, before
     * their service start. The retry FIRE and Android's own restart of the ring service do not call
     * it: they start a ring one of those paths already saved and marked. Best-effort: a scheduler
     * that refuses must not stop a ring from starting.
     */
    fun armMarker(context: Context) {
        if (!applies()) return
        runCatching {
            val job = JobInfo.Builder(MARKER_JOB_ID, ComponentName(context, RingMarkerJob::class.java))
                .setMinimumLatency(MARKER_LIFETIME_MS)
                // A reboot must not read as a force-stop: the boot path rings the saved ring itself.
                .setPersisted(true)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }.onFailure { Log.w(TAG, "couldn't schedule the ring marker", it) }
    }

    /**
     * Whether the marker is gone. A read that fails counts as present: a ring left silent behind
     * its Stop is the lesser fault, ringing one the person stopped is not.
     */
    fun markerGone(context: Context): Boolean = runCatching {
        context.getSystemService(JobScheduler::class.java).getPendingJob(MARKER_JOB_ID)
            ?.service?.className != RingMarkerJob::class.java.name
    }.getOrElse {
        Log.w(TAG, "couldn't read the ring marker", it)
        false
    }
}

/**
 * The marker's job ([RingPickup]). Only its being scheduled matters; when it lapses it does nothing.
 * Its id is above WorkManager's, like the weekly update check's.
 */
@SuppressLint("SpecifyJobSchedulerIdRange")
class RingMarkerJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean = false
    override fun onStopJob(params: JobParameters): Boolean = false
}
