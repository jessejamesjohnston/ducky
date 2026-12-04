package com.merrimentlabs.ducky.update

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The weekly check: scheduled only while it is on, with its constraints, announcing each version
 * once, and asking GitHub nothing when it is off or no notification could be shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WeeklyUpdateCheckTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val notifications get() = shadowOf(manager)

    @Before fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    @After fun realGitHub() { UpdateChecker.factory = { UpdateChecker() } }

    @Test
    fun onItIsAWeeklyJobThatSurvivesARestartAndWaitsForBatteryAndAConnection() {
        WeeklyUpdateCheck.sync(app, true)
        val job = scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)!!
        assertTrue(job.isPeriodic)
        assertEquals(7L * 24 * 60 * 60 * 1000, job.intervalMillis)
        // Only in the last day of each week: switching on never checks at once; the first check is 6 to 7 days later.
        assertEquals(24L * 60 * 60 * 1000, job.flexMillis)
        assertTrue("survives a restart", job.isPersisted)
        assertTrue("waits for a battery that isn't low", job.isRequireBatteryNotLow)
        assertAnyConnection(job)
        assertEquals(UpdateCheckJob::class.java.name, job.service.className)
    }

    @Test
    fun aSchedulerThatThrowsNeverStopsTheCaller() {
        // sync runs as the timer screen opens; a refusing scheduler must not stop that.
        val refusing = object : android.content.ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getSystemService(name: String): Any? =
                if (name == android.content.Context.JOB_SCHEDULER_SERVICE) throw IllegalStateException("scheduler refused") else super.getSystemService(name)
        }
        UpdatePrefs(app).weekly = true
        WeeklyUpdateCheck.syncWithSwitch(refusing)
        WeeklyUpdateCheck.sync(refusing, false)
        assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
    }

    @Test
    fun aJobFromBeforeTheConnectionConstraintIsReplaced() {
        // The first 0.29.0 test builds scheduled the job without a network requirement or a window.
        scheduler.schedule(
            JobInfo.Builder(WeeklyUpdateCheck.JOB_ID, ComponentName(app, UpdateCheckJob::class.java))
                .setPeriodic(WeeklyUpdateCheck.INTERVAL_MS).setPersisted(true).setRequiresBatteryNotLow(true).build()
        )
        assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)!!.requiredNetwork)
        UpdatePrefs(app).weekly = true
        WeeklyUpdateCheck.syncWithSwitch(app)
        val job = scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)!!
        assertAnyConnection(job)
        assertEquals(WeeklyUpdateCheck.FLEX_MS, job.flexMillis)
        assertTrue(job.isPeriodic && job.isPersisted)
        assertEquals(1, scheduler.allPendingJobs.size)
    }

    /** NETWORK_TYPE_ANY: a connection that reaches the internet, over any transport, metered or not. */
    private fun assertAnyConnection(job: JobInfo) {
        val network = job.requiredNetwork
        assertNotNull("waits for a connection", network)
        assertTrue(network!!.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertFalse("any transport", network.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI))
        assertFalse("metered too", network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
    }

    @Test
    fun offCancelsIt() {
        WeeklyUpdateCheck.sync(app, true)
        WeeklyUpdateCheck.sync(app, false)
        assertNull(scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID))
    }

    @Test
    fun switchingOnAgainKeepsTheWeekAlreadyCounting() {
        WeeklyUpdateCheck.sync(app, true)
        WeeklyUpdateCheck.sync(app, true)
        assertEquals(1, scheduler.allPendingJobs.size)
    }

    @Test
    fun anotherJobUnderTheSameIdIsReplacedWhenOnAndLeftAloneWhenOff() {
        // WorkManager (behind the widgets) numbers its jobs in the same space; one under this id is not the weekly check.
        val other = ComponentName(app, "androidx.work.impl.background.systemjob.SystemJobService")
        scheduler.schedule(JobInfo.Builder(WeeklyUpdateCheck.JOB_ID, other).setOverrideDeadline(1).build())
        WeeklyUpdateCheck.sync(app, false)
        assertEquals("off leaves another job alone", other.className, scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)?.service?.className)
        WeeklyUpdateCheck.sync(app, true)
        assertEquals(UpdateCheckJob::class.java.name, scheduler.getPendingJob(WeeklyUpdateCheck.JOB_ID)?.service?.className)
    }

    @Test
    fun aNewerVersionIsAnnouncedOnceQuietlyAndOpensTheFixedReleasePage() {
        UpdatePrefs(app).weekly = true
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0","html_url":"https://example.com/elsewhere"}""")
        assertEquals("9.0.0", runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        val posted = notifications.allNotifications.single()
        assertEquals("Ducky 9.0.0 is available", posted.extras.getString("android.title"))
        assertEquals("Opens the release page on GitHub", posted.extras.getCharSequence("android.text")?.toString())
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(WeeklyUpdateCheck.CHANNEL).importance)
        val opens = shadowOf(posted.contentIntent).savedIntent
        assertEquals(Intent.ACTION_VIEW, opens.action)
        assertEquals("https://github.com/jessejamesjohnston/ducky/releases/latest", opens.dataString)
        assertNull("the same version again is not announced again", runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertEquals(1, notifications.allNotifications.size)
    }

    @Test
    fun upToDateOrFailedAnnouncesNothing() {
        UpdatePrefs(app).weekly = true
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, FakeGitHub(body = """{"tag_name":"v0.0.1"}""").checker) })
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, FakeGitHub(code = 500).checker) })
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun offItAsksNothingEvenIfTheJobRuns() {
        UpdatePrefs(app).weekly = false
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
    }

    @Test
    fun withoutTheNotificationPermissionGitHubIsNotAskedAndTheVersionWaits() {
        UpdatePrefs(app).weekly = true
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
        assertFalse(UpdatePrefs(app).lastAnnounced == "9.0.0")
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun withDuckysNotificationsSwitchedOffGitHubIsNotAsked() {
        UpdatePrefs(app).weekly = true
        notifications.setNotificationsEnabled(false)
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
    }

    @Test
    fun withTheAppUpdatesChannelBlockedGitHubIsNotAsked() {
        UpdatePrefs(app).weekly = true
        manager.createNotificationChannel(android.app.NotificationChannel(WeeklyUpdateCheck.CHANNEL, "App updates", NotificationManager.IMPORTANCE_NONE))
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        assertNull(runBlocking { WeeklyUpdateCheck.run(app, github.checker) })
        assertTrue("nothing was contacted", github.asked.isEmpty())
        assertNull(UpdatePrefs(app).lastAnnounced)
    }

    @Test
    fun theJobRunsTheCheckAndFinishes() {
        UpdatePrefs(app).weekly = true
        val github = FakeGitHub(body = """{"tag_name":"v9.0.0"}""")
        UpdateChecker.factory = { github.checker }
        val controller = Robolectric.buildService(UpdateCheckJob::class.java).create()
        // JobParameters has no public constructor; the job only hands it back to jobFinished.
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val params = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, android.app.job.JobParameters::class.java) as android.app.job.JobParameters
        assertTrue("works on in the background", controller.get().onStartJob(params))
        val deadline = System.currentTimeMillis() + 5_000
        while (notifications.allNotifications.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(1, github.asked.size)
        assertNotNull(notifications.allNotifications.singleOrNull())
        val finished = System.currentTimeMillis() + 5_000
        while (!shadowOf(controller.get()).isJobFinished && System.currentTimeMillis() < finished) Thread.sleep(10)
        assertTrue("the job tells the scheduler it is done", shadowOf(controller.get()).isJobFinished)
        assertFalse("a failed week is not rescheduled early", shadowOf(controller.get()).isRescheduleNeeded)
        assertFalse("a stopped week is not retried", controller.get().onStopJob(params))
        controller.destroy()
    }
}
