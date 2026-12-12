package com.merrimentlabs.ducky

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * TimerController paths the main suite does not reach: the request* entry points (which
 * outlive their caller), settings writes, and what happens when storage refuses a write or
 * the ring service cannot start.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ControllerEdgeCasesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val application = context as Application
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val realWidgetRefresher = TimerController.widgetRefresher
    @Volatile private var renders = 0
    private var readOnlyDir: File? = null
    private val controllerMutex =
        TimerController::class.java.getDeclaredField("mutex").apply { isAccessible = true }
            .get(null) as kotlinx.coroutines.sync.Mutex

    @Before
    fun reset() {
        TimerController.widgetRefresher = { renders++ }
        runBlocking {
            TimerStore.clearTimer(context)
            TimerStore.setVibrate(context, true)
        }
    }

    @After
    fun restore() {
        readOnlyDir?.setWritable(true)
        // A request* command may still be running under the controller's lock: let it finish.
        runBlocking { controllerMutex.lock(); controllerMutex.unlock() }
        TimerController.resetWidgetDelivery()
        TimerController.widgetRefresher = realWidgetRefresher
        runBlocking {
            TimerStore.clearTimer(context)
            TimerStore.setVibrate(context, true)
        }
    }

    private fun state() = runBlocking { TimerStore.state(context) }

    private fun fireAlarms() =
        shadowOf(alarmManager).scheduledAlarms.filter { it.getType() == AlarmManager.RTC_WAKEUP }

    private fun ringServiceStarted(): Boolean =
        shadowOf(application).nextStartedService?.component?.className == AlarmRingService::class.java.name

    /** Like [ringServiceStarted], but leaves the start in the queue, so it is safe to poll. */
    private fun ringServiceStartRequested(): Boolean =
        shadowOf(application).peekNextStartedService()?.component?.className == AlarmRingService::class.java.name

    private fun ringServiceStopped(): Boolean =
        shadowOf(application).nextStoppedService?.component?.className == AlarmRingService::class.java.name

    /** Waits (real time, main looper idled) for [done]; the request* work runs on Default. */
    private fun awaitTrue(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!done()) {
            if (System.currentTimeMillis() > deadline) fail("condition not reached in 5 s")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun ringNow(): Long = runBlocking {
        TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L)
        TimerController.onAlarmFired(context)
        notificationManager.notify(
            TimerController.ALARM_NOTIFICATION_ID,
            NotificationCompat.Builder(context, TimerController.ALARM_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_timer).build()
        )
        assertTrue(ringServiceStarted())
        TimerStore.state(context).ringingSinceMillis
    }

    /**
     * The file behind the process-wide timer DataStore. It was created from the first test's
     * files dir in this JVM, not this test's, so it is read out of the store itself.
     */
    private fun dataStoreFile(): File {
        fun find(o: Any?, depth: Int): File? {
            if (o == null || depth > 5) return null
            if (o is File) return o
            if (o is Lazy<*>) return if (o.isInitialized()) find(o.value, depth + 1) else null
            if (!o.javaClass.name.startsWith("androidx.datastore")) return null
            var c: Class<*>? = o.javaClass
            while (c != null && c != Any::class.java) {
                for (f in c.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                    val v = runCatching { f.isAccessible = true; f.get(o) }.getOrNull()
                    find(v, depth + 1)?.let { return it }
                }
                c = c.superclass
            }
            return null
        }
        return requireNotNull(find(context.timerDataStore, 0)) { "DataStore file not found" }
    }

    /** Storage full, as far as DataStore can tell: its directory refuses the scratch file. */
    private fun failWrites() {
        state() // the store is open and its state cached before writes start failing
        val dir = dataStoreFile().parentFile!!
        assertTrue(dir.setWritable(false))
        readOnlyDir = dir
    }

    private fun allowWrites() {
        readOnlyDir?.setWritable(true)
        readOnlyDir = null
    }

    // ---- request* entry points ----

    @Test
    fun `requestTestAlarm rings from idle with no duration`() {
        TimerController.requestTestAlarm(context)
        awaitTrue { state().isRinging }
        assertEquals(0L, state().totalMillis)
        // The state is saved before the service is started, on the request's own thread, so the
        // ringing state can be visible here a moment before the start call is made.
        awaitTrue { ringServiceStartRequested() }
    }

    @Test
    fun `requestStopRing acts only on its own session`() {
        val session = ringNow()
        TimerController.requestStopRing(context, session + 1L)
        TimerController.requestStopRing(context, session)
        awaitTrue { !state().isRinging }
        // The state is saved before the service is stopped, on the command's own thread.
        awaitTrue { ringServiceStopped() }
        assertNull(shadowOf(notificationManager).getNotification(TimerController.ALARM_NOTIFICATION_ID))
    }

    @Test
    fun `requestExtendRing turns the ring into a fresh minute`() {
        val session = ringNow()
        TimerController.requestExtendRing(context, session)
        awaitTrue { fireAlarms().isNotEmpty() }
        val s = state()
        assertFalse(s.isRinging)
        assertEquals(TimerController.EXTEND_MILLIS, s.totalMillis)
        assertEquals(s.endTimeMillis, fireAlarms().single().triggerAtMs)
    }

    @Test
    fun `requestSettingsWrite lands the write and re-renders widgets only when asked`() {
        TimerController.requestSettingsWrite(context) { TimerStore.setVibrate(it, false) }
        awaitTrue { runBlocking { !TimerStore.settings(context).vibrate } }
        Thread.sleep(100)
        assertEquals(0, renders)

        TimerController.requestSettingsWrite(context, refreshWidgets = true) {
            TimerStore.setVibrate(it, true)
        }
        awaitTrue { renders > 0 }
        assertTrue(runBlocking { TimerStore.settings(context).vibrate })
    }

    // ---- Storage refuses writes ----

    @Test
    fun `stop silences the ring even when storage refuses the write`() {
        val session = ringNow()
        failWrites()
        runBlocking { TimerController.stopRinging(context, session) }

        assertTrue(ringServiceStopped())
        assertNull(shadowOf(notificationManager).getNotification(TimerController.ALARM_NOTIFICATION_ID))
        // The persisted ring stays, so Stop on the timer screen can try again.
        assertTrue(state().isRinging)

        allowWrites()
        runBlocking { TimerController.stopRinging(context, session) }
        assertFalse(state().isRinging)
    }

    @Test
    fun `cancel retires the alarm and the ring even when storage refuses the write`() {
        val session = ringNow()
        failWrites()
        runBlocking { TimerController.cancel(context) }

        assertTrue(ringServiceStopped())
        assertTrue(fireAlarms().isEmpty())
        assertEquals(session, state().ringingSinceMillis)
    }

    @Test
    fun `+1 min that cannot be written leaves the ring playing, and its Stop working`() {
        val session = ringNow()
        failWrites()
        runBlocking { TimerController.extendRing(context, session) }
        assertFalse("the ring was not silenced", ringServiceStopped())
        assertEquals(session, state().ringingSinceMillis)
        assertTrue(fireAlarms().isEmpty())

        // Storage back: the same +1 min goes through, once.
        allowWrites()
        runBlocking { TimerController.extendRing(context, session) }
        assertTrue(ringServiceStopped())
        val s = state()
        assertFalse(s.isRinging)
        assertEquals(TimerController.EXTEND_MILLIS, s.totalMillis)
    }

    @Test
    fun `a display tick whose timestamp cannot be written still redraws and keeps its chain`() {
        val end = System.currentTimeMillis() + 900_000L
        runBlocking { TimerStore.setTimer(context, end, 900_000L) }
        val rendersBefore = renders
        failWrites()
        val before = System.currentTimeMillis()

        // Thrown out of the receiver's coroutine, this would end the process on every tick.
        runBlocking { TimerController.onTick(context) }

        val ticks = shadowOf(alarmManager).scheduledAlarms.filter { it.getType() == AlarmManager.RTC }
        // total/90 = 10 s, inside the 3..15 s clamp.
        assertTrue("the next tick is armed", ticks.single().triggerAtMs >= before + 10_000L)
        awaitTrue { renders > rendersBefore }
        assertEquals("the deadline is untouched", end, state().endTimeMillis)
    }

    @Test
    fun `a FIRE whose ring cannot be written arms a retry instead of going silent`() {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L) }
        failWrites()
        val before = System.currentTimeMillis()
        runBlocking { TimerController.onAlarmFired(context) }
        val after = System.currentTimeMillis()

        assertFalse(state().isRinging)
        assertNull(shadowOf(application).nextStartedService)
        val retry = fireAlarms().single().triggerAtMs
        assertTrue(retry in before + 5_000L..after + 5_000L)

        // The retry, once storage recovers, rings.
        allowWrites()
        runBlocking { TimerController.onAlarmFired(context) }
        assertTrue(state().isRinging)
    }

    @Test
    fun `a boot ring that cannot be written arms a retry instead of going silent`() =
        recoveryRingRetries { TimerController.rescheduleAfterBoot(context) }

    @Test
    fun `an update's ring that cannot be written arms a retry instead of going silent`() =
        recoveryRingRetries { TimerController.onPackageReplaced(context) }

    /** A deadline that passed while the phone was off (or updating), found with storage full. */
    private fun recoveryRingRetries(recover: suspend () -> Unit) {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 60_000L, 120_000L) }
        failWrites()
        val before = System.currentTimeMillis()
        runBlocking { recover() }
        val after = System.currentTimeMillis()

        assertFalse(state().isRinging)
        val retry = fireAlarms().single().triggerAtMs
        assertTrue(retry in before + 5_000L..after + 5_000L)

        allowWrites()
        runBlocking { TimerController.onAlarmFired(context) }
        assertTrue(state().isRinging)
        assertTrue(ringServiceStarted())
    }

    @Test
    fun `a cancellation from the ring start propagates and is not retried`() {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L) }
        val canceling = object : ContextWrapper(context) {
            override fun startForegroundService(service: Intent?): ComponentName? =
                throw CancellationException("caller went away")
        }
        val thrown = runCatching { runBlocking { TimerController.onAlarmFired(canceling) } }
            .exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertTrue(fireAlarms().isEmpty()) // no retry armed for a cancellation
    }

    @Test
    fun `a ring service that refuses to start arms a retry`() {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L) }
        val refusing = object : ContextWrapper(context) {
            override fun startForegroundService(service: Intent?): ComponentName? =
                throw IllegalStateException("not allowed to start a foreground service")
        }
        val before = System.currentTimeMillis()
        runBlocking { TimerController.onAlarmFired(refusing) }
        assertNotNull(fireAlarms().singleOrNull { it.triggerAtMs >= before + 5_000L })
    }

    @Test
    fun `the retry after a refused ring service start rings the same session`() {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L) }
        val refusing = object : ContextWrapper(context) {
            override fun startForegroundService(service: Intent?): ComponentName? =
                throw IllegalStateException("not allowed to start a foreground service")
        }
        runBlocking { TimerController.onAlarmFired(refusing) }
        // The ring was saved before the start threw: every surface already offers its Stop.
        val session = state().ringingSinceMillis
        assertTrue(session > 0L)
        assertTrue("a retry is armed", fireAlarms().isNotEmpty())
        // The retry alarm fires (a plain context now, the service can start).
        val rendersBefore = renders
        runBlocking { TimerController.onAlarmFired(context) }
        awaitTrue { renders > rendersBefore } // widgets show the ring, with its Stop and +1 min
        val started = shadowOf(application).nextStartedService
        assertEquals(AlarmRingService::class.java.name, started?.component?.className)
        assertEquals("the Stop already shown still reaches it",
            session, started!!.getLongExtra(TimerController.EXTRA_RING_SESSION, 0L))
        assertEquals(session, state().ringingSinceMillis)
    }

    @Test
    fun `a retry FIRE after a Stop whose clear could not be written does not start the ring again`() {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L) }
        val refusing = object : ContextWrapper(context) {
            override fun startForegroundService(service: Intent?): ComponentName? =
                throw IllegalStateException("not allowed to start a foreground service")
        }
        runBlocking { TimerController.onAlarmFired(refusing) }
        val session = state().ringingSinceMillis
        assertTrue("a retry is armed", fireAlarms().isNotEmpty())
        failWrites()
        runBlocking { TimerController.stopRinging(context, session) }
        assertEquals("the clear was not written", session, state().ringingSinceMillis)
        // Whatever FIRE is still armed lands.
        repeat(fireAlarms().size) { runBlocking { TimerController.onAlarmFired(context) } }
        assertNull("the stopped ring started again", shadowOf(application).nextStartedService)
    }

    @Test
    fun `a FIRE during a ring that is playing changes nothing`() {
        val session = ringNow()
        AlarmRingService.running = true
        try {
            runBlocking { TimerController.onAlarmFired(context) }
        } finally {
            AlarmRingService.running = false
        }
        assertEquals(null, shadowOf(application).nextStartedService)
        assertEquals(session, state().ringingSinceMillis)
    }

    @Test
    fun `a saved ring older than the stale window is not restarted by a FIRE`() {
        runBlocking {
            TimerStore.setRinging(context, System.currentTimeMillis() - TimerController.STALE_RING_MS - 1_000L)
            TimerController.onAlarmFired(context)
        }
        assertEquals(null, shadowOf(application).nextStartedService)
    }

    // Android 14 after a force-stop (measured on an API 34 emulator): the alarm is gone,
    // the FIRE PendingIntent is not, and the relaunch gets no BOOT_COMPLETED. A passed deadline
    // then sat behind an idle-looking screen until a clock change rang it by surprise.

    @Test
    fun `opening the app rings a deadline its lost alarm never rang, as a relaunch on 15+ does`() {
        runBlocking {
            TimerStore.setTimer(context, System.currentTimeMillis() - 9 * 60_000L, 10 * 60_000L)
            TimerController.rearm(context)
        }
        assertTrue(state().isRinging)
        assertTrue(ringServiceStarted())
        assertEquals("the total survives for the alarm screen", 10 * 60_000L, state().totalMillis)
    }

    @Test
    fun `opening the app clears a lost deadline older than the stale window`() {
        runBlocking {
            TimerStore.setTimer(context, System.currentTimeMillis() - TimerController.STALE_RING_MS - 60_000L, 60_000L)
            TimerController.rearm(context)
        }
        val s = state()
        assertFalse(s.isRinging)
        assertEquals(0L, s.endTimeMillis)
        assertEquals(0L, s.totalMillis)
        assertNull(shadowOf(application).nextStartedService)
    }

    // Storage full when a timer nothing will ring for is found: the clear cannot be written. Thrown
    // out of the scope that found it, that ends the process, on every launch or boot until space
    // is freed from outside the app.

    @Test
    fun `opening the app with a long-lost deadline that cannot be cleared does not throw`() =
        aStaleTimerThatCannotBeClearedIsLeftForLater(ringing = false) { TimerController.rearm(context) }

    @Test
    fun `a boot that finds a long-lost deadline it cannot clear does not throw`() =
        aStaleTimerThatCannotBeClearedIsLeftForLater(ringing = false) { TimerController.rescheduleAfterBoot(context) }

    @Test
    fun `a boot that finds a long-stale ring it cannot clear does not throw`() =
        aStaleTimerThatCannotBeClearedIsLeftForLater(ringing = true) { TimerController.rescheduleAfterBoot(context) }

    @Test
    fun `an update that finds a long-lost deadline it cannot clear does not throw`() =
        aStaleTimerThatCannotBeClearedIsLeftForLater(ringing = false) { TimerController.onPackageReplaced(context) }

    @Test
    fun `a clock change that finds a lost deadline it cannot clear does not throw`() =
        aStaleTimerThatCannotBeClearedIsLeftForLater(ringing = false) { TimerController.onTimeChanged(context) }

    private fun aStaleTimerThatCannotBeClearedIsLeftForLater(ringing: Boolean, found: suspend () -> Unit) {
        val longAgo = System.currentTimeMillis() - TimerController.STALE_RING_MS - 60_000L
        runBlocking {
            if (ringing) TimerStore.setRinging(context, longAgo) else TimerStore.setTimer(context, longAgo, 60_000L)
        }
        val before = state()
        failWrites()

        runBlocking { found() }

        assertNull("nothing rings for it", shadowOf(application).nextStartedService)
        assertTrue("no alarm is armed for it", fireAlarms().isEmpty())
        assertEquals("the saved timer is as it was", before, state())
        // Storage back: the next time it is found, it is cleared.
        allowWrites()
        runBlocking { found() }
        val after = state()
        assertFalse(after.isRinging)
        assertEquals(0L, after.endTimeMillis)
    }

    @Test
    fun `opening the app leaves a deadline that just passed to its FIRE`() {
        val end = System.currentTimeMillis() - 1_000L
        runBlocking { TimerStore.setTimer(context, end, 60_000L); TimerController.rearm(context) }
        assertFalse(state().isRinging)
        assertEquals(end, state().endTimeMillis)
    }

    @Test
    fun `re-arming leaves idle, paused and passed timers without an alarm`() {
        runBlocking { TimerController.rearm(context) }
        runBlocking { TimerStore.setPaused(context, 30_000L); TimerController.rearm(context) }
        runBlocking {
            TimerStore.setTimer(context, System.currentTimeMillis() - 1_000L, 60_000L)
            TimerController.rearm(context)
        }
        assertTrue(fireAlarms().isEmpty())
    }

    // ---- Android 14: a ring cut off by a force-stop, picked up when the app is opened ----
    // Seen on an API 34 emulator: a force-stop removes the app's alarms and jobs at once, the FIRE
    // PendingIntent stays findable, and the reopened app gets no BOOT_COMPLETED; a swipe from
    // Recents that ends the process keeps the alarms and the jobs, and a killed process, an
    // update and a reboot keep the jobs. By the platform source a reclaim or a crash keeps the
    // jobs too. Robolectric models none of it: the helpers below do. It never creates the ring
    // service either, so `AlarmRingService.running` stays false: every ring here looks like one
    // nothing in this process is playing.

    private val jobScheduler get() = context.getSystemService(JobScheduler::class.java)

    /** The process ends some other way than a force-stop: memory is gone, alarms and jobs stay. */
    private fun processEnds() {
        AlarmRingService.running = false
    }

    /** A force-stop: the process, every alarm and every job are gone; PendingIntents are not. */
    @Suppress("DEPRECATION") // Robolectric 4.17 has no getter for an alarm's PendingIntent, only the field.
    private fun forceStop() {
        processEnds()
        shadowOf(alarmManager).scheduledAlarms.mapNotNull { it.operation }.forEach(alarmManager::cancel)
        jobScheduler.cancelAll()
    }

    /** Every ring service start requested since the last call, in order, as their sessions. */
    private fun ringStarts(): List<Long> = generateSequence { shadowOf(application).nextStartedService }
        .filter { it.component?.className == AlarmRingService::class.java.name }
        .map { it.getLongExtra(TimerController.EXTRA_RING_SESSION, 0L) }
        .toList()

    @Test
    @Config(sdk = [34])
    fun `row 1, API 34, force-stop mid-ring, opened within the hour - the ring sounds again on its own session`() {
        val session = ringNow()
        forceStop()
        runBlocking { TimerController.rearm(context) }
        assertEquals("one start, on the saved session", listOf(session), ringStarts())
        assertEquals(session, state().ringingSinceMillis)
        // Stop drawn for that session on any surface reaches the ring that is sounding.
        runBlocking { TimerController.stopRinging(context, session) }
        assertTrue(ringServiceStopped())
        assertFalse(state().isRinging)
    }

    @Test
    @Config(sdk = [34])
    fun `row 1, API 34, a picked-up ring takes +1 min from its own session`() {
        val session = ringNow()
        forceStop()
        runBlocking { TimerController.rearm(context) }
        assertEquals(listOf(session), ringStarts())
        runBlocking { TimerController.extendRing(context, session) }
        assertTrue(ringServiceStopped())
        val s = state()
        assertFalse(s.isRinging)
        assertEquals(TimerController.EXTEND_MILLIS, s.totalMillis)
        assertEquals(s.endTimeMillis, fireAlarms().single().triggerAtMs)
    }

    @Test
    @Config(sdk = [34])
    fun `row 2, API 34, force-stop mid-ring, opened after the hour - no ring and the saved ring is cleared`() {
        ringNow()
        runBlocking { TimerStore.setRinging(context, System.currentTimeMillis() - TimerController.STALE_RING_MS - 60_000L) }
        forceStop()
        runBlocking { TimerController.rearm(context) }
        assertEquals(emptyList<Long>(), ringStarts())
        val s = state()
        assertFalse("the saved ring is cleared", s.isRinging)
        assertEquals(0L, s.totalMillis)
    }

    @Test
    @Config(sdk = [34])
    fun `row 2, API 34, a stale picked-up ring whose clear cannot be written does not throw and does not ring`() {
        ringNow()
        runBlocking { TimerStore.setRinging(context, System.currentTimeMillis() - TimerController.STALE_RING_MS - 60_000L) }
        forceStop()
        val before = state()
        failWrites()
        runBlocking { TimerController.rearm(context) }
        assertEquals(emptyList<Long>(), ringStarts())
        assertEquals("the saved ring is left for the next opening", before, state())
        allowWrites()
        runBlocking { TimerController.rearm(context) }
        assertFalse("cleared once storage is back", state().isRinging)
        assertEquals(emptyList<Long>(), ringStarts())
    }

    @Test
    @Config(sdk = [34])
    fun `row 3, API 34, Stop or Cancel whose clear failed, same process, opened - silent`() {
        for (end in listOf<suspend (Long) -> Unit>(
            { TimerController.stopRinging(context, it) },
            { TimerController.cancel(context) },
        )) {
            val session = ringNow()
            failWrites()
            runBlocking { end(session) }
            assertTrue(ringServiceStopped())
            assertEquals("the clear was not written", session, state().ringingSinceMillis)
            runBlocking { TimerController.rearm(context) }
            assertEquals(emptyList<Long>(), ringStarts())
            allowWrites()
            runBlocking { TimerStore.clearTimer(context) }
        }
    }

    @Test
    @Config(sdk = [34])
    fun `row 4, API 34, Stop or Cancel whose clear failed, then the process ends, opened within the hour - silent`() {
        for (end in listOf<suspend (Long) -> Unit>(
            { TimerController.stopRinging(context, it) },
            { TimerController.cancel(context) },
        )) {
            val session = ringNow()
            failWrites()
            runBlocking { end(session) }
            assertEquals("the clear was not written", session, state().ringingSinceMillis)
            processEnds()
            // Storage may be back by the time the app is opened: the outcome must not depend on it.
            allowWrites()
            runBlocking { TimerController.rearm(context) }
            assertEquals(emptyList<Long>(), ringStarts())
            assertEquals(session, state().ringingSinceMillis)
            runBlocking { TimerStore.clearTimer(context) }
        }
    }

    @Test
    @Config(sdk = [34])
    fun `row 5, API 34, opened between the ring service start and its onCreate - no second start`() {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L) }
        runBlocking { TimerController.onAlarmFired(context) }
        val session = state().ringingSinceMillis
        runBlocking { TimerController.rearm(context) }
        assertEquals("only the FIRE's own start", listOf(session), ringStarts())
    }

    @Test
    @Config(sdk = [34])
    fun `row 5, API 34, opened again right after a pickup started the ring - no second start`() {
        val session = ringNow()
        forceStop()
        runBlocking { TimerController.rearm(context) }
        runBlocking { TimerController.rearm(context) }
        assertEquals(listOf(session), ringStarts())
    }

    @Test
    @Config(sdk = [34])
    fun `row 6, API 34, process killed mid-ring with its sticky restart pending - no start and the ring is kept`() {
        val session = ringNow()
        processEnds()
        runBlocking { TimerController.rearm(context) }
        assertEquals(emptyList<Long>(), ringStarts())
        assertEquals(session, state().ringingSinceMillis)
    }

    @Test
    @Config(sdk = [34])
    fun `row 6, API 34, a ring older than the hour killed with its sticky restart pending - not cleared`() {
        ringNow()
        val old = System.currentTimeMillis() - TimerController.STALE_RING_MS - 60_000L
        runBlocking { TimerStore.setRinging(context, old) }
        processEnds()
        runBlocking { TimerController.rearm(context) }
        assertEquals(emptyList<Long>(), ringStarts())
        assertEquals(old, state().ringingSinceMillis)
    }

    @Test
    @Config(sdk = [34])
    fun `row 7, API 34, +1 min during a ring is unchanged and a later opening starts nothing`() {
        val session = ringNow()
        runBlocking { TimerController.extendRing(context, session) }
        assertTrue(ringServiceStopped())
        val s = state()
        assertFalse(s.isRinging)
        assertEquals(TimerController.EXTEND_MILLIS, s.totalMillis)
        processEnds()
        runBlocking { TimerController.rearm(context) }
        assertEquals(emptyList<Long>(), ringStarts())
        assertEquals(s.endTimeMillis, fireAlarms().single().triggerAtMs)
    }

    @Test
    @Config(sdk = [34])
    fun `row 7, API 34, +1 min that cannot be written leaves the ring playing and a later opening starts nothing`() {
        val session = ringNow()
        failWrites()
        runBlocking { TimerController.extendRing(context, session) }
        assertFalse("the ring was not silenced", ringServiceStopped())
        assertEquals(session, state().ringingSinceMillis)
        assertTrue(fireAlarms().isEmpty())
        runBlocking { TimerController.rearm(context) }
        assertEquals(emptyList<Long>(), ringStarts())
        assertEquals(session, state().ringingSinceMillis)
    }

    @Test
    @Config(sdk = [34])
    fun `row 8, API 34, the boot path ringing after the marker is gone, then opening the app, starts nothing more`() =
        recoveryRingThenOpen { TimerController.rescheduleAfterBoot(context) }

    @Test
    @Config(sdk = [34])
    fun `row 8, API 34, the update path ringing after the marker is gone, then opening the app, starts nothing more`() =
        recoveryRingThenOpen { TimerController.onPackageReplaced(context) }

    /**
     * The boot or update path ringing a saved ring whose marker a force-stop removed. On Android 14
     * neither a reboot nor an update removes the marker (seen on an API 34 emulator), and neither
     * broadcast follows a force-stop on its own: a stronger case than Android 14 delivers.
     */
    private fun recoveryRingThenOpen(recover: suspend () -> Unit) {
        ringNow()
        forceStop()
        runBlocking { recover() }
        val starts = ringStarts()
        assertEquals("the recovery path rings once, on a new session", listOf(state().ringingSinceMillis), starts)
        runBlocking { TimerController.rearm(context) }
        assertEquals(emptyList<Long>(), ringStarts())
    }

    @Test
    @Config(sdk = [34])
    fun `row 9, API 34, Stop whose clear failed, then a force-stop, opened within the hour - rings again, as 15+ does through boot`() {
        val session = ringNow()
        failWrites()
        runBlocking { TimerController.stopRinging(context, session) }
        assertTrue(ringServiceStopped())
        forceStop()
        allowWrites()
        runBlocking { TimerController.rearm(context) }
        assertEquals(listOf(session), ringStarts())
    }

    @Test
    @Config(sdk = [34])
    fun `row 1, API 34, a pickup whose service start is refused arms a retry`() {
        ringNow()
        forceStop()
        val refusing = object : ContextWrapper(context) {
            override fun startForegroundService(service: Intent?): ComponentName? =
                throw IllegalStateException("not allowed to start a foreground service")
        }
        val before = System.currentTimeMillis()
        runBlocking { TimerController.rearm(refusing) }
        assertNotNull("a retry FIRE is armed", fireAlarms().singleOrNull { it.triggerAtMs >= before + 5_000L })
    }

    /** A job scheduler that throws on every call (a refused binder call into the system). */
    private fun brokenJobScheduler(): Context = object : ContextWrapper(context) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.JOB_SCHEDULER_SERVICE) throw IllegalStateException("scheduler refused") else super.getSystemService(name)
    }

    @Test
    @Config(sdk = [34])
    fun `row 11, API 34, a ring whose marker cannot be scheduled still starts`() {
        runBlocking { TimerStore.setTimer(context, System.currentTimeMillis() - 1L, 60_000L) }
        runBlocking { TimerController.onAlarmFired(brokenJobScheduler()) }
        assertEquals(listOf(state().ringingSinceMillis), ringStarts())
        assertTrue("no retry needed", fireAlarms().isEmpty())
    }

    @Test
    @Config(sdk = [34])
    fun `row 12, API 34, a marker that cannot be read counts as present - nothing starts`() {
        val session = ringNow()
        forceStop()
        runBlocking { TimerController.rearm(brokenJobScheduler()) }
        assertEquals(emptyList<Long>(), ringStarts())
        assertEquals(session, state().ringingSinceMillis)
    }

    @Test
    @Config(sdk = [35])
    fun `row 10, API 35, a ring start schedules no marker job`() {
        ringNow()
        assertEquals(emptyList<Int>(), jobScheduler.allPendingJobs.map { it.id })
    }

    @Test
    @Config(sdk = [35])
    fun `row 10, API 35, opening the app with a saved ring and no service does nothing`() = openingLeavesASavedRingAlone()

    @Test
    @Config(sdk = [36])
    fun `row 10, API 36, opening the app with a saved ring and no service does nothing`() = openingLeavesASavedRingAlone()

    /** Android 15 and newer: the boot broadcast on the reopen after a force-stop owns the saved ring. */
    private fun openingLeavesASavedRingAlone() {
        for (since in listOf(
            System.currentTimeMillis() - 60_000L,
            System.currentTimeMillis() - TimerController.STALE_RING_MS - 60_000L,
        )) {
            runBlocking { TimerStore.setTimer(context, 0L, 60_000L); TimerStore.setRinging(context, since) }
            val before = state()
            runBlocking { TimerController.rearm(context) }
            assertEquals(emptyList<Long>(), ringStarts())
            assertEquals(before, state())
        }
    }

    @Test
    fun `onTimeChanged with nothing set requests no render`() {
        runBlocking { TimerController.onTimeChanged(context) }
        Thread.sleep(100)
        assertEquals(0, renders)
        assertTrue(fireAlarms().isEmpty())
    }
}
