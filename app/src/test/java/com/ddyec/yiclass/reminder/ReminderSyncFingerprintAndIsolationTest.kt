package com.ddyec.yiclass.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.R
import com.ddyec.yiclass.YIApplication
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.data.SecretStore
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.data.StoreTestHooks
import com.ddyec.yiclass.ui.ActiveSheet
import com.ddyec.yiclass.ui.MainActivity
import com.ddyec.yiclass.widget.AgendaWidget
import com.ddyec.yiclass.widget.WidgetTestHooks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
class ReminderSyncFingerprintAndIsolationTest {

    private lateinit var context: Context
    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        StoreTestHooks.reset()
        ReminderTestHooks.reset()
        WidgetTestHooks.reset()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        context.getSharedPreferences("delivered", 0).edit().clear().commit()
        context.getSharedPreferences("secrets", 0).edit().clear().commit()
        File(context.filesDir, "assistant-history.json").delete()
    }

    @After
    fun tearDown() {
        StoreTestHooks.reset()
        ReminderTestHooks.reset()
        WidgetTestHooks.reset()
        val method = SecretStore::class.java.declaredMethods.firstOrNull { it.name == "setKeyLoaderForTest" }
        method?.isAccessible = true
        method?.invoke(null, null)
    }

    private fun sampleCourse(
        id: String = "course-1",
        title: String = "高等数学",
        day: Int = 1,
        start: Int = 510, // 08:30
        end: Int = 610,   // 10:10
        reminder: Int = 15
    ): Item = Item().apply {
        this.id = id
        this.title = title
        this.day = day
        this.weeks = "1-18周"
        this.start = start
        this.end = end
        this.location = "致明楼_101"
        this.teacher = "张老师"
        this.notes = ""
        this.reminder = reminder
    }

    private fun clockAt(localDateTime: String, zone: ZoneId = shanghai): Clock {
        val instant = LocalDateTime.parse(localDateTime).atZone(zone).toInstant()
        return Clock.fixed(instant, zone)
    }

    @Test
    fun fingerprintResyncsOnEveryStateChangeAndSkipsWhenUnchanged() {
        val settings = Settings(context)
        settings.put("term", "2026-09-07") // Monday
        settings.put("zone", "Asia/Shanghai")
        val items = listOf(sampleCourse(start = 510, end = 610, reminder = 15))
        Store(context).use { it.replace(0L, items) }

        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val widgetId = widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        AgendaWidget.awaitIdleForTest()

        val syncCalls = AtomicInteger(0)
        val widgetCalls = AtomicInteger(0)
        ReminderTestHooks.setOnSyncExecuted { syncCalls.incrementAndGet() }
        WidgetTestHooks.setOnRefreshAll { widgetCalls.incrementAndGet() }

        // 07:30 on Monday 2026-09-07 (before 08:15 reminder boundary, no active class)
        ReminderTestHooks.setClock(clockAt("2026-09-07T07:30:00"))

        // Initial sync runs
        assertTrue(Reminders.refreshIfNeeded(context, 1L, items))
        assertEquals(1, syncCalls.get())
        assertEquals(1, widgetCalls.get())

        // Same minute & state -> skipped
        assertFalse(Reminders.refreshIfNeeded(context, 1L, items))
        assertEquals(1, syncCalls.get())
        assertEquals(1, widgetCalls.get())

        // Later minute still before next transition (08:15) and no active class -> skipped
        ReminderTestHooks.setClock(clockAt("2026-09-07T07:45:00"))
        assertFalse(Reminders.refreshIfNeeded(context, 1L, items))
        assertEquals(1, syncCalls.get())
        assertEquals(1, widgetCalls.get())

        // 1. Store revision bump -> full sync
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(2, syncCalls.get())
        assertEquals(2, widgetCalls.get())

        // 2. Setting change: term -> full sync
        settings.put("term", "2026-08-31")
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(3, syncCalls.get())

        // 3. Setting change: zone -> full sync
        settings.put("zone", "Asia/Tokyo")
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(4, syncCalls.get())
        settings.put("zone", "Asia/Shanghai")
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(5, syncCalls.get())

        // 4. Setting change: ends -> full sync
        settings.put("ends", "500,560,660,720,890,950,1010,1070,1190,1260")
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(6, syncCalls.get())

        // 5. Setting change: live_card -> full sync
        settings.put("live_card", "1")
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(7, syncCalls.get())

        // 6. Setting change: widget_debug_tomorrow -> full sync
        settings.put("widget_debug_tomorrow", "1")
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(8, syncCalls.get())
        settings.put("widget_debug_tomorrow", "0")
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(9, syncCalls.get())

        // 7. Notification permission change -> full sync
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(10, syncCalls.get())

        // 8. Exact-alarm permission change -> full sync
        val initialExact = context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        ShadowAlarmManager.setCanScheduleExactAlarms(!initialExact)
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(11, syncCalls.get())
        ShadowAlarmManager.setCanScheduleExactAlarms(initialExact)
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(12, syncCalls.get())

        // 9. Transition boundary crossing (08:15 reminder time) -> full sync
        ReminderTestHooks.setClock(clockAt("2026-09-07T08:15:00"))
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(13, syncCalls.get())

        // 10. Active class minute advance (08:30 -> 08:31) -> full sync & widget countdown updates
        ReminderTestHooks.setClock(clockAt("2026-09-07T08:30:00"))
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(14, syncCalls.get())
        val timeViewBefore = widgets.getViewFor(widgetId).findViewById<TextView>(R.id.widget_time)
        assertTrue(
            "Expected 1小时40分 countdown at 08:30, got ${timeViewBefore.text}",
            timeViewBefore.text.toString().contains("剩1小时40分")
        )

        // Same active minute (08:30:30) -> skipped
        ReminderTestHooks.setClock(clockAt("2026-09-07T08:30:30"))
        assertFalse(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(14, syncCalls.get())

        // Next active minute (08:31:00) -> full sync & updated countdown
        ReminderTestHooks.setClock(clockAt("2026-09-07T08:31:00"))
        assertTrue(Reminders.refreshIfNeeded(context, 2L, items))
        assertEquals(15, syncCalls.get())
        val timeViewAfter = widgets.getViewFor(widgetId).findViewById<TextView>(R.id.widget_time)
        assertTrue(
            "Expected 1小时39分 countdown at 08:31, got ${timeViewAfter.text}",
            timeViewAfter.text.toString().contains("剩1小时39分")
        )
    }

    @Test
    fun syncFailureInvalidatesCachedFingerprintSoNextCallRetriesCleanly() {
        val settings = Settings(context)
        settings.put("term", "2026-09-07")
        val items = listOf(sampleCourse())
        ReminderTestHooks.setClock(clockAt("2026-09-07T07:30:00"))

        val shouldFail = AtomicBoolean(true)
        val syncAttempts = AtomicInteger(0)
        ReminderTestHooks.setOnSyncExecuted {
            syncAttempts.incrementAndGet()
            if (shouldFail.get()) {
                throw IllegalStateException("Simulated Binder IPC failure")
            }
        }

        // First attempt throws and must leave fingerprint invalidated
        try {
            Reminders.refreshIfNeeded(context, 1L, items)
            fail("Expected simulated exception")
        } catch (e: IllegalStateException) {
            assertEquals("Simulated Binder IPC failure", e.message)
        }
        assertEquals(1, syncAttempts.get())

        // Subsequent attempt with identical state must retry and succeed
        shouldFail.set(false)
        assertTrue(Reminders.refreshIfNeeded(context, 1L, items))
        assertEquals(2, syncAttempts.get())

        // After succeeding, identical state is cached and skipped
        assertFalse(Reminders.refreshIfNeeded(context, 1L, items))
        assertEquals(2, syncAttempts.get())
    }

    @Test
    fun rapidBackToBackRequestsCoalesceToLatestSnapshot() {
        val settings = Settings(context)
        settings.put("term", "2026-09-07")
        ReminderTestHooks.setClock(clockAt("2026-09-07T07:30:00"))

        val executor = YIApplication.reminderExecutor(context)
        val gateEntered = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        val syncCount = AtomicInteger(0)
        val lastSyncedTitle = AtomicReference<String>("")

        ReminderTestHooks.setOnSyncExecuted {
            syncCount.incrementAndGet()
        }

        // Block the single-threaded reminder executor so queued requests pile up
        executor.execute {
            gateEntered.countDown()
            assertTrue(releaseGate.await(5, TimeUnit.SECONDS))
        }
        assertTrue("Gate did not enter", gateEntered.await(5, TimeUnit.SECONDS))

        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val widgetId = widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        AgendaWidget.awaitIdleForTest()

        // Enqueue 5 rapid updates with increasing revisions while executor is busy
        val lastCallbackRan = CountDownLatch(1)
        for (rev in 1L..5L) {
            val title = "课程版本-$rev"
            val callback = if (rev == 5L) Runnable {
                lastSyncedTitle.set(title)
                lastCallbackRan.countDown()
            } else null
            Reminders.enqueueRefresh(
                context,
                executor,
                rev,
                listOf(sampleCourse(title = title)),
                callback,
                null
            )
        }

        releaseGate.countDown()
        assertTrue("Latest coalesced callback timed out", lastCallbackRan.await(5, TimeUnit.SECONDS))

        val drainLatch = CountDownLatch(1)
        executor.execute { drainLatch.countDown() }
        assertTrue("reminderExecutor drain timed out", drainLatch.await(5, TimeUnit.SECONDS))

        assertEquals("5 rapid back-to-back requests must coalesce into 1 sync", 1, syncCount.get())
        assertEquals("课程版本-5", lastSyncedTitle.get())
        val view = widgets.getViewFor(widgetId)
        val contentView = view.findViewById<TextView>(R.id.widget_row_0_title)
        assertEquals("课程版本-5", contentView.text.toString())
    }

    @Test
    fun blockedReminderExecutorDoesNotBlockStorageExecutorInteractiveActions() {
        val settings = Settings(context)
        settings.put("term", "2026-09-07")
        val initial = listOf(
            sampleCourse(id = "c-0", title = "高等数学", day = 1),
            sampleCourse(id = "c-1", title = "大学英语", day = 2),
            sampleCourse(id = "c-2", title = "线性代数", day = 3),
            sampleCourse(id = "c-3", title = "物理实验", day = 4)
        )
        Store(context).use { it.replace(0L, initial) }

        ReminderTestHooks.setClock(clockAt("2026-09-07T07:30:00"))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainStorage() {
                val latch = CountDownLatch(1)
                scenario.onActivity { a -> a.storageExecutor.execute { latch.countDown() } }
                assertTrue("storageExecutor blocked behind reminderExecutor", latch.await(3, TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            fun drainWorker() {
                val latch = CountDownLatch(1)
                scenario.onActivity { a -> a.worker.execute { latch.countDown() } }
                assertTrue("worker timed out", latch.await(3, TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            fun confirmReview() {
                drainStorage()
                drainWorker()
                scenario.onActivity { a ->
                    val prompt = a.reviewPromptState
                    assertNotNull("Expected review prompt", prompt)
                    a.reviewPromptState = null
                    prompt!!.onConfirm()
                }
                drainStorage()
            }

            drainStorage()
            val initialReminderDrain = CountDownLatch(1)
            scenario.onActivity { a -> a.reminderExecutor.execute { initialReminderDrain.countDown() } }
            assertTrue(initialReminderDrain.await(5, TimeUnit.SECONDS))

            // Block reminderExecutor completely
            val reminderBlocked = CountDownLatch(1)
            val unblockReminder = CountDownLatch(1)
            scenario.onActivity { a ->
                a.reminderExecutor.execute {
                    reminderBlocked.countDown()
                    unblockReminder.await(10, TimeUnit.SECONDS)
                }
            }
            assertTrue("reminderExecutor did not enter blocked state", reminderBlocked.await(3, TimeUnit.SECONDS))

            try {
                // 1. toggleItemDone completes immediately on storageExecutor while reminderExecutor is blocked
                scenario.onActivity { a -> a.toggleItemDone("c-0") }
                drainStorage()
                scenario.onActivity { a ->
                    assertTrue(a.itemsState.first { it.id == "c-0" }.done)
                }

                // 2. saveEditorDraft completes immediately on storageExecutor
                val edited = initial[1].copy().apply { title = "大学英语(改)" }
                scenario.onActivity { a -> a.saveEditorDraft("c-1", null, edited) }
                confirmReview()
                scenario.onActivity { a ->
                    assertEquals("大学英语(改)", a.itemsState.first { it.id == "c-1" }.title)
                }

                // 3. deleteOccurrence completes immediately on storageExecutor
                scenario.onActivity { a -> a.deleteOccurrence("c-2", LocalDate.of(2026, 9, 9)) }
                confirmReview()
                scenario.onActivity { a ->
                    assertTrue(a.itemsState.first { it.id == "c-2" }.excludedDates.contains("2026-09-09"))
                }

                // 4. deleteSeries completes immediately on storageExecutor
                scenario.onActivity { a -> a.deleteSeries("c-3") }
                confirmReview()
                scenario.onActivity { a ->
                    assertTrue(a.itemsState.none { it.id == "c-3" })
                }

                // 5. sendAssistantPrompt starts on storageExecutor without blocking (no API key -> prompts AiConfig)
                lateinit var activityRef: MainActivity
                scenario.onActivity { a ->
                    activityRef = a
                    a.sendAssistantPrompt("帮我看看明天有什么课")
                }
                val promptStorageLatch = CountDownLatch(1)
                activityRef.storageExecutor.execute { promptStorageLatch.countDown() }
                assertTrue(
                    "sendAssistantPrompt storage check blocked behind reminderExecutor",
                    promptStorageLatch.await(3, TimeUnit.SECONDS)
                )
                val mainLooper = Shadows.shadowOf(Looper.getMainLooper())
                var steps = 0
                while (activityRef.assistantBusyState && steps < 20) {
                    mainLooper.runOneTask()
                    steps++
                }
                assertFalse("sendAssistantPrompt should have finished storage check", activityRef.assistantBusyState)
                assertEquals(ActiveSheet.AiConfig, activityRef.activeSheetState)
                // Reset YIModalSheet state before any idle()/onActivity() to avoid Robolectric modal-sheet hang
                activityRef.activeSheetState = ActiveSheet.None
                mainLooper.idle()
            } finally {
                unblockReminder.countDown()
            }

            // Verify reminderExecutor drains cleanly after unblocking
            val postUnblock = CountDownLatch(1)
            scenario.onActivity { a -> a.reminderExecutor.execute { postUnblock.countDown() } }
            assertTrue("reminderExecutor failed to drain after unblock", postUnblock.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun reminderReceiverAndRestoreReceiverForceSyncEvenWhenFingerprintMatches() {
        val settings = Settings(context)
        val today = LocalDate.of(2026, 9, 7)
        settings.put("term", today.toString())
        settings.put("zone", "Asia/Shanghai")

        val item = sampleCourse(id = UUID.randomUUID().toString(), start = 510, end = 610, reminder = 15)
        Store(context).use { it.replace(0L, listOf(item)) }
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        AgendaWidget.awaitIdleForTest()

        ReminderTestHooks.setClock(clockAt("2026-09-07T07:30:00"))

        val syncCalls = AtomicInteger(0)
        val widgetCalls = AtomicInteger(0)
        ReminderTestHooks.setOnSyncExecuted { syncCalls.incrementAndGet() }
        WidgetTestHooks.setOnRefreshAll { widgetCalls.incrementAndGet() }

        // Prime the fingerprint cache
        assertTrue(Reminders.refreshIfNeeded(context))
        assertEquals(1, syncCalls.get())
        assertEquals(1, widgetCalls.get())

        // Unchanged gated call is skipped
        assertFalse(Reminders.refreshIfNeeded(context))
        assertEquals(1, syncCalls.get())

        // 1. ReminderReceiver MUST force sync even though fingerprint matches
        val reminderReceiver = ReminderReceiver()
        reminderReceiver.onReceive(
            context,
            Intent(context, ReminderReceiver::class.java).putExtra("at", 0L)
        )
        Thread.getAllStackTraces().keys
            .filter { it.name == "reminders" && it.isAlive }
            .forEach { it.join(3000) }
        val deadline1 = System.currentTimeMillis() + 3000
        while (syncCalls.get() < 2 && System.currentTimeMillis() < deadline1) {
            Thread.sleep(10)
        }
        assertEquals("ReminderReceiver must force a reminder sync", 2, syncCalls.get())
        assertEquals("ReminderReceiver must update widgets", 2, widgetCalls.get())
        assertNotNull(
            Shadows.shadowOf(context.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm()
        )

        // 2. RestoreReceiver MUST force sync even though fingerprint still matches
        val restoreReceiver = RestoreReceiver()
        restoreReceiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        Thread.getAllStackTraces().keys
            .filter { it.name == "restore-reminders" && it.isAlive }
            .forEach { it.join(3000) }
        val deadline2 = System.currentTimeMillis() + 3000
        while (syncCalls.get() < 3 && System.currentTimeMillis() < deadline2) {
            Thread.sleep(10)
        }
        assertEquals("RestoreReceiver must force a reminder sync", 3, syncCalls.get())
        assertEquals("RestoreReceiver must update widgets", 3, widgetCalls.get())
        assertNotNull(
            Shadows.shadowOf(context.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm()
        )
    }

    @Test
    fun warmResumeAfterSettingChangeTriggersFullSyncOnDedicatedReminderThread() {
        val settings = Settings(context)
        settings.put("term", "2026-09-07")
        settings.put("zone", "Asia/Shanghai")
        Store(context).use { it.replace(0L, listOf(sampleCourse())) }

        ReminderTestHooks.setClock(clockAt("2026-09-07T07:30:00"))
        val syncCalls = AtomicInteger(0)
        val syncThreadName = AtomicReference<String>("")
        ReminderTestHooks.setOnSyncExecuted {
            syncCalls.incrementAndGet()
            syncThreadName.set(Thread.currentThread().name)
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainAll() {
                val storageLatch = CountDownLatch(1)
                scenario.onActivity { a -> a.storageExecutor.execute { storageLatch.countDown() } }
                assertTrue(storageLatch.await(5, TimeUnit.SECONDS))
                val reminderLatch = CountDownLatch(1)
                scenario.onActivity { a -> a.reminderExecutor.execute { reminderLatch.countDown() } }
                assertTrue(reminderLatch.await(5, TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            drainAll()
            assertEquals(1, syncCalls.get())
            assertEquals("yiclass-reminder", syncThreadName.get())

            // Unchanged warm resume -> 0 syncs
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            drainAll()
            assertEquals(1, syncCalls.get())

            // Change live_card setting -> warm resume triggers full sync
            settings.put("live_card", "1")
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            drainAll()
            assertEquals(2, syncCalls.get())
            assertEquals("yiclass-reminder", syncThreadName.get())
        }
    }
}
