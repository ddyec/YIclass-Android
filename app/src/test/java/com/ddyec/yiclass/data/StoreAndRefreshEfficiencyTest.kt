package com.ddyec.yiclass.data

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.reminder.ReminderReceiver
import com.ddyec.yiclass.reminder.Reminders
import com.ddyec.yiclass.ui.MainActivity
import com.ddyec.yiclass.widget.AgendaLargeWidget
import com.ddyec.yiclass.widget.AgendaMediumWidget
import com.ddyec.yiclass.widget.AgendaWidget
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
class StoreAndRefreshEfficiencyTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        StoreTestHooks.reset()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        context.getSharedPreferences("delivered", 0).edit().clear().commit()
        File(context.filesDir, "assistant-history.json").delete()
    }

    @After
    fun tearDown() {
        StoreTestHooks.reset()
    }

    private fun drainWidgetExecutor() {
        val field = AgendaWidget::class.java.getDeclaredField("widgetExecutor")
        field.isAccessible = true
        val executor = field.get(null) as java.util.concurrent.Executor
        val latch = CountDownLatch(1)
        executor.execute { latch.countDown() }
        assertTrue("widgetExecutor timed out", latch.await(5, TimeUnit.SECONDS))
    }

    private fun buildSchedule(count: Int = 20): List<Item> {
        return (0 until count).map { idx ->
            Item().apply {
                id = "course-$idx"
                title = "高等数学 $idx"
                day = (idx % 5) + 1
                weeks = "1-18周"
                start = 510 + (idx % 4) * 120
                end = start + 100
                location = "致明楼_${101 + idx}"
                teacher = "教师$idx"
                notes = ""
                color = idx % 6
            }
        }
    }

    @Test
    fun coldStartWithAllThreeWidgetProvidersRunsSingleSnapshotAndHistoryLoad() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        Store(context).use { it.replace(0, buildSchedule(15)) }

        // Seed assistant history so load() performs real JSON deserialization
        val historyStore = AssistantHistoryStore(context)
        val conv = AssistantHistoryStore.Conversation().apply {
            messages.add(AssistantHistoryStore.Message("user", "帮我查看下周课表"))
            messages.add(AssistantHistoryStore.Message("assistant", "下周共有15门课程。"))
        }
        historyStore.saveConversation(conv)

        // Register all 3 widget providers and wait for initial createWidget broadcasts to settle
        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        widgets.createWidget(AgendaMediumWidget::class.java, R.layout.agenda_widget)
        widgets.createWidget(AgendaLargeWidget::class.java, R.layout.agenda_widget)
        drainWidgetExecutor()

        val snapshotCalls = AtomicInteger(0)
        val historyLoadCalls = AtomicInteger(0)
        StoreTestHooks.setOnSnapshot { snapshotCalls.incrementAndGet() }
        StoreTestHooks.setOnHistoryLoad { historyLoadCalls.incrementAndGet() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainStorage() {
                val latch = CountDownLatch(1)
                scenario.onActivity { a -> a.storageExecutor.execute { latch.countDown() } }
                assertTrue("storageExecutor timed out", latch.await(5, TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            drainStorage()

            assertEquals(
                "Cold start across onCreate, onResume, Reminders.refresh, and 3 widgets must run 1 Store.snapshot()",
                1,
                snapshotCalls.get()
            )
            assertEquals(
                "Cold start must run 1 AssistantHistoryStore.load()",
                1,
                historyLoadCalls.get()
            )

            scenario.onActivity { a ->
                assertEquals(15, a.itemsState.size)
            }

            // Warm resume when storage has not changed should not re-read snapshot or history
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            drainStorage()

            assertEquals(
                "Warm resume with unchanged revision must not re-run Store.snapshot()",
                1,
                snapshotCalls.get()
            )
            assertEquals(
                "Warm resume with unchanged history must not re-run AssistantHistoryStore.load()",
                1,
                historyLoadCalls.get()
            )
        }
    }

    @Test
    fun reminderReceiverWithAllThreeWidgetProvidersRunsSingleSnapshot() {
        val settings = Settings(context)
        val todayMonday = LocalDate.now(settings.zone()).with(DayOfWeek.MONDAY)
        settings.put("term", todayMonday.toString())

        val start = LocalDateTime.now(settings.zone()).plusMinutes(14).withSecond(0).withNano(0)
        val event = Item().apply {
            id = UUID.randomUUID().toString()
            type = "EVENT"
            title = "普通化学II"
            location = "致明楼_507"
            date = start.toLocalDate().toString()
            this.start = start.hour * 60 + start.minute
            end = minOf(1440, this.start + 100)
            reminder = 15
        }
        Store(context).use { it.replace(0, listOf(event)) }
        Shadows.shadowOf(context as Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)

        // Register all 3 widget providers and wait for initial createWidget broadcasts to settle
        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val idSmall = widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        val idMedium = widgets.createWidget(AgendaMediumWidget::class.java, R.layout.agenda_widget)
        val idLarge = widgets.createWidget(AgendaLargeWidget::class.java, R.layout.agenda_widget)
        drainWidgetExecutor()

        val snapshotCalls = AtomicInteger(0)
        StoreTestHooks.setOnSnapshot { snapshotCalls.incrementAndGet() }

        val at = Schedule.reminder(event, start.toLocalDate(), settings.zone()).toEpochMilli()
        val receiver = ReminderReceiver()
        receiver.onReceive(context, Intent(context, ReminderReceiver::class.java).putExtra("at", at))

        // Wait for the background "reminders" thread started by ReminderReceiver.onReceive
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline) {
            val nm = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
            val am = Shadows.shadowOf(context.getSystemService(AlarmManager::class.java))
            if (nm.allNotifications.isNotEmpty()
                && am.peekNextScheduledAlarm() != null
                && widgets.getViewFor(idSmall) != null
                && widgets.getViewFor(idMedium) != null
                && widgets.getViewFor(idLarge) != null
            ) {
                break
            }
            Thread.sleep(20)
        }
        // Join any remaining reminders thread cleanly
        Thread.getAllStackTraces().keys
            .filter { it.name == "reminders" && it.isAlive }
            .forEach { it.join(3000) }

        assertEquals(
            "ReminderReceiver with 3 active widget providers must execute exactly 1 Store.snapshot()",
            1,
            snapshotCalls.get()
        )
        assertEquals(
            1,
            Shadows.shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.size
        )
        assertNotNull(
            Shadows.shadowOf(context.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm()
        )
        assertNotNull(widgets.getViewFor(idSmall))
        assertNotNull(widgets.getViewFor(idMedium))
        assertNotNull(widgets.getViewFor(idLarge))
    }

    @Test
    fun agendaWidgetRefreshAllRunsSingleSnapshotAcrossAllProvidersAndZeroWhenNoWidgets() {
        Store(context).use { it.replace(0, buildSchedule(10)) }
        val snapshotCalls = AtomicInteger(0)
        StoreTestHooks.setOnSnapshot { snapshotCalls.incrementAndGet() }

        // No widgets registered -> 0 snapshots
        AgendaWidget.refreshAll(context)
        assertEquals("refreshAll with no active widgets should run 0 snapshots", 0, snapshotCalls.get())

        // All 3 providers active -> 1 snapshot total
        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        widgets.createWidget(AgendaMediumWidget::class.java, R.layout.agenda_widget)
        widgets.createWidget(AgendaLargeWidget::class.java, R.layout.agenda_widget)
        drainWidgetExecutor()
        snapshotCalls.set(0)

        AgendaWidget.refreshAll(context)
        assertEquals("refreshAll across 3 providers should run 1 snapshot", 1, snapshotCalls.get())
    }

    @Test
    fun mainActivityOpenReviewUsesLightweightRevisionQueryWithoutSnapshot() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        val initial = buildSchedule(12)
        Store(context).use { it.replace(0, initial) }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainStorage() {
                val latch = CountDownLatch(1)
                scenario.onActivity { a -> a.storageExecutor.execute { latch.countDown() } }
                assertTrue(latch.await(5, TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            fun drainWorker() {
                val latch = CountDownLatch(1)
                scenario.onActivity { a -> a.worker.execute { latch.countDown() } }
                assertTrue(latch.await(5, TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            drainStorage()

            val snapshotCalls = AtomicInteger(0)
            val revisionCalls = AtomicInteger(0)
            StoreTestHooks.setOnSnapshot { snapshotCalls.incrementAndGet() }
            StoreTestHooks.setOnRevision { revisionCalls.incrementAndGet() }

            val applied = AtomicBoolean(false)
            scenario.onActivity { a ->
                val base = a.snapshot
                a.openReview("保存前检查", base, base.items(), "测试保存", settings.term()) {
                    applied.set(true)
                }
            }
            drainWorker()

            scenario.onActivity { a ->
                val prompt = a.reviewPromptState
                assertNotNull("Expected review prompt to be shown", prompt)
                prompt!!.onConfirm()
            }
            drainStorage()

            assertTrue("Expected onApplyOnStorage callback to run when revision matches", applied.get())
            assertEquals("openReview must not call Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("openReview must check freshness via Store.revision()", 1, revisionCalls.get())

            // Now bump revision externally and verify openReview rejects stale base via Store.revision()
            val appliedStale = AtomicBoolean(false)
            Store(context).use { it.replace(1, initial) }
            snapshotCalls.set(0)
            revisionCalls.set(0)

            scenario.onActivity { a ->
                val staleBase = Store.Snapshot(1, initial)
                a.openReview("保存前检查", staleBase, initial, "测试陈旧版本", settings.term()) {
                    appliedStale.set(true)
                }
            }
            drainWorker()

            scenario.onActivity { a ->
                a.reviewPromptState!!.onConfirm()
            }
            drainStorage()

            assertEquals("Stale openReview must not apply", false, appliedStale.get())
            assertEquals("Stale openReview must not call Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("Stale openReview must call Store.revision()", 1, revisionCalls.get())
        }
    }

    @Test
    fun legacyV1DatabaseUpgradesSafelyAndCleansSymbolsAndPdfImportNotes() {
        val dbFile = context.getDatabasePath("yiclass.db")
        dbFile.parentFile?.mkdirs()

        // Create a v1 database directly with dirty legacy rows (symbols + legacy PDF import notes)
        val dirty1 = Item().apply {
            id = "legacy-1"
            title = "◆高等数学◇\uFFFD"
            location = "★致明楼_201☆"
            teacher = "■赵老师□"
            notes = "由本地 PDF 导入（自动识别）"
            day = 1
            weeks = "1-16周"
            start = 510
            end = 610
        }
        val dirty2 = Item().apply {
            id = "legacy-2"
            title = "●大学英语○"
            location = "致明楼_501"
            teacher = "刘老师"
            notes = "由本地PDF导入"
            day = 2
            weeks = "1-16周"
            start = 650
            end = 750
        }
        val clean = Item().apply {
            id = "legacy-3"
            title = "物理实验"
            location = "实验楼_101"
            teacher = "王老师"
            notes = "自带实验报告"
            day = 3
            weeks = "1-16周"
            start = 840
            end = 940
        }

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE items(id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
            db.execSQL("CREATE TABLE meta(revision INTEGER NOT NULL)")
            db.execSQL("INSERT INTO meta VALUES(7)")
            for (item in listOf(dirty1, dirty2, clean)) {
                val cv = ContentValues().apply {
                    put("id", item.id)
                    put("payload", Store.JSON.toJson(item))
                }
                db.insertOrThrow("items", null, cv)
            }
            db.version = 1
        }

        // Opening via Store must upgrade v1 -> v2 without throwing and clean legacy rows once
        Store(context).use { store ->
            assertEquals(7L, store.revision())
            val snap = store.snapshot()
            assertEquals(7L, snap.revision())
            assertEquals(3, snap.items().size)

            assertEquals("高等数学", snap.items()[0].title)
            assertEquals("致明楼_201", snap.items()[0].location)
            assertEquals("赵老师", snap.items()[0].teacher)
            assertEquals("", snap.items()[0].notes)

            assertEquals("大学英语", snap.items()[1].title)
            assertEquals("", snap.items()[1].notes)

            assertEquals("物理实验", snap.items()[2].title)
            assertEquals("自带实验报告", snap.items()[2].notes)
        }

        // Verify persisted rows in SQLite are now clean and DB version is 2
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(2, db.version)
            db.rawQuery("SELECT payload FROM items WHERE id = 'legacy-1'", null).use { c ->
                assertTrue(c.moveToFirst())
                val persisted = Store.JSON.fromJson(c.getString(0), Item::class.java)
                assertEquals("高等数学", persisted.title)
                assertEquals("", persisted.notes)
            }
        }
    }

    @Test
    fun replaceSanitizesOnWriteAndStillEnforcesItemValidation() {
        Store(context).use { store ->
            val dirty = Item().apply {
                id = "write-clean-1"
                title = "◆线性代数◇"
                location = "★启真楼_101"
                teacher = "☆李老师"
                notes = "由本地 PDF 导入"
                day = 4
                weeks = "1-16周"
                start = 510
                end = 610
            }
            store.replace(0, listOf(dirty))
            val snap = store.snapshot()
            assertEquals(1L, snap.revision())
            assertEquals("线性代数", snap.items()[0].title)
            assertEquals("启真楼_101", snap.items()[0].location)
            assertEquals("李老师", snap.items()[0].teacher)
            assertEquals("", snap.items()[0].notes)

            // Invalid item (title containing only stripped symbols -> empty after sanitize) must be rejected
            val invalid = Item().apply {
                id = "invalid-1"
                title = "◆◇"
                day = 1
                weeks = "1-16周"
                start = 510
                end = 610
            }
            try {
                store.replace(1, listOf(invalid))
                fail("Expected invalid item to be rejected by Item.validate()")
            } catch (_: IllegalArgumentException) {
            }
            // Revision must remain unchanged after failed write
            assertEquals(1L, store.revision())
        }
    }

    @Test
    fun benchmarkSnapshotAndRevisionReadLatencyOnRealisticSchedule() {
        val schedule = buildSchedule(40)
        Store(context).use { store ->
            store.replace(0, schedule)
            // Warm up
            repeat(5) {
                store.snapshot()
                store.revision()
            }

            val iterations = 50
            val snapStart = System.nanoTime()
            repeat(iterations) {
                val s = store.snapshot()
                assertEquals(40, s.items().size)
            }
            val snapAvgMs = (System.nanoTime() - snapStart) / 1_000_000.0 / iterations

            val revStart = System.nanoTime()
            repeat(iterations) {
                assertEquals(1L, store.revision())
            }
            val revAvgMs = (System.nanoTime() - revStart) / 1_000_000.0 / iterations

            println(
                String.format(
                    "BENCHMARK Store(40 items, %d iters): snapshot avg=%.3f ms, revision avg=%.3f ms",
                    iterations,
                    snapAvgMs,
                    revAvgMs
                )
            )
            assertTrue("Expected revision() to be faster than snapshot()", revAvgMs < snapAvgMs)
        }
    }

    private fun readRowIds(store: Store): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        store.readableDatabase.rawQuery("SELECT id, rowid FROM items ORDER BY rowid", null).use { c ->
            while (c.moveToNext()) {
                result[c.getString(0)] = c.getLong(1)
            }
        }
        return result
    }

    @Test
    fun targetedStoreMutationsPreserveRowIdOrderRejectStaleAndInvalidAndIsolateCaller() {
        val schedule = buildSchedule(5)
        Store(context).use { store ->
            store.replace(0L, schedule)
            val initialRowIds = readRowIds(store)
            assertEquals(listOf("course-0", "course-1", "course-2", "course-3", "course-4"), initialRowIds.keys.toList())

            val replaceCalls = AtomicInteger(0)
            val writeCounts = mutableListOf<Int>()
            StoreTestHooks.setOnReplace { replaceCalls.incrementAndGet() }
            StoreTestHooks.setOnRowWrites { writeCounts.add(it) }

            // 1. toggleDone flips done, increments revision, preserves rowid order, writes 1 row
            val toggled = store.toggleDone(1L, "course-2")
            assertNotNull(toggled)
            assertEquals(true, toggled!!.done)
            assertEquals(2L, store.revision())
            assertEquals(initialRowIds, readRowIds(store))
            assertEquals(listOf(1), writeCounts)

            // 2. upsert existing row cleans symbols & legacy PDF notes, preserves rowid, isolates caller
            val edited = schedule[1].copy().apply {
                title = "★ 高等数学(修订)"
                notes = "由本地 PDF 导入"
            }
            val persistedEdit = store.upsert(2L, edited)
            edited.title = "调用方后续修改"
            edited.excludedDates.add("2026-09-14")
            assertEquals("高等数学(修订)", persistedEdit.title)
            assertEquals("", persistedEdit.notes)
            assertEquals(3L, store.revision())
            assertEquals(initialRowIds, readRowIds(store))
            val snapAfterEdit = store.snapshot()
            assertEquals("高等数学(修订)", snapAfterEdit.items()[1].title)
            assertTrue(snapAfterEdit.items()[1].excludedDates.isEmpty())
            assertEquals(listOf(1, 1), writeCounts)

            // 3. Stale revision is rejected with exact error message
            try {
                store.upsert(2L, schedule[0])
                fail("Expected stale revision to throw")
            } catch (e: IllegalStateException) {
                assertEquals("课表已改变，请重新预览后保存", e.message)
            }
            try {
                store.toggleDone(2L, "course-0")
                fail("Expected stale revision to throw")
            } catch (e: IllegalStateException) {
                assertEquals("课表已改变，请重新预览后保存", e.message)
            }
            try {
                store.delete(2L, "course-0")
                fail("Expected stale revision to throw")
            } catch (e: IllegalStateException) {
                assertEquals("课表已改变，请重新预览后保存", e.message)
            }
            assertEquals(3L, store.revision())

            // 4. Invalid item is rejected without bumping revision or mutating DB
            val invalid = schedule[0].copy().apply { title = "◆◇" }
            try {
                store.upsert(3L, invalid)
                fail("Expected invalid item to throw")
            } catch (_: IllegalArgumentException) {
            }
            assertEquals(3L, store.revision())

            // 5. delete removes only the targeted row and increments revision
            store.delete(3L, "course-3")
            assertEquals(4L, store.revision())
            val idsAfterDelete = readRowIds(store)
            assertEquals(listOf("course-0", "course-1", "course-2", "course-4"), idsAfterDelete.keys.toList())
            assertEquals(initialRowIds["course-0"], idsAfterDelete["course-0"])
            assertEquals(initialRowIds["course-2"], idsAfterDelete["course-2"])
            assertEquals(initialRowIds["course-4"], idsAfterDelete["course-4"])
            assertEquals(listOf(1, 1, 1), writeCounts)

            // 6. applyChanges with 1 update + 1 insert writes 2 rows and preserves existing rowid
            val modifiedOriginal = schedule[0].copy().apply { excludedDates.add("2026-09-07") }
            val extra = Item().apply {
                id = "course-extra"
                title = "补课"
                day = 6
                weeks = "1-16"
                start = 600
                end = 700
            }
            store.applyChanges(4L, listOf(modifiedOriginal, extra), emptyList())
            assertEquals(5L, store.revision())
            val idsAfterApply = readRowIds(store)
            assertEquals(
                listOf("course-0", "course-1", "course-2", "course-4", "course-extra"),
                idsAfterApply.keys.toList()
            )
            assertEquals(initialRowIds["course-0"], idsAfterApply["course-0"])
            assertEquals(listOf(1, 1, 1, 2), writeCounts)
            assertEquals("Targeted mutations must never call Store.replace()", 0, replaceCalls.get())
        }
    }

    @Test
    fun mainActivityInteractiveMutationsAvoidFullSnapshotAndFullTableRewrite() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        val initial = buildSchedule(25)
        Store(context).use { it.replace(0L, initial) }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainStorage() {
                val latch = CountDownLatch(1)
                scenario.onActivity { a -> a.storageExecutor.execute { latch.countDown() } }
                assertTrue("storageExecutor timed out", latch.await(5, TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }

            fun drainWorker() {
                val latch = CountDownLatch(1)
                scenario.onActivity { a -> a.worker.execute { latch.countDown() } }
                assertTrue("worker timed out", latch.await(5, TimeUnit.SECONDS))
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

            // Warm initial cache
            drainStorage()

            val snapshotCalls = AtomicInteger(0)
            val replaceCalls = AtomicInteger(0)
            val writeCounts = mutableListOf<Int>()
            StoreTestHooks.setOnSnapshot { snapshotCalls.incrementAndGet() }
            StoreTestHooks.setOnReplace { replaceCalls.incrementAndGet() }
            StoreTestHooks.setOnRowWrites { writeCounts.add(it) }

            // 1. Task toggle (AgendaScreen / CourseDetail onToggleDone)
            scenario.onActivity { a -> a.toggleItemDone("course-0") }
            drainStorage()
            scenario.onActivity { a ->
                assertEquals(true, a.itemsState.first { it.id == "course-0" }.done)
                assertEquals(2L, a.snapshot.revision())
            }
            assertEquals("Warm toggle must run 0 Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("Warm toggle must run 0 Store.replace()", 0, replaceCalls.get())
            assertEquals(listOf(1), writeCounts)

            // 2. Edit series (Editor onSave without occurrence) + caller isolation
            val editedDraft = initial[1].copy().apply { title = "★ 线性代数(改)" }
            scenario.onActivity { a -> a.saveEditorDraft("course-1", null, editedDraft) }
            editedDraft.title = "外部突变"
            confirmReview()
            scenario.onActivity { a ->
                assertEquals("线性代数(改)", a.itemsState[1].title)
                assertEquals(3L, a.snapshot.revision())
            }
            assertEquals("Warm series edit must run 0 Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("Warm series edit must run 0 Store.replace()", 0, replaceCalls.get())
            assertEquals(listOf(1, 1), writeCounts)

            // 3. Edit single occurrence (Editor onSave with occurrence -> 2 rows written)
            val occDraft = initial[2].copy().apply {
                title = "高等数学调课"
                date = "2026-09-09"
            }
            scenario.onActivity { a -> a.saveEditorDraft("course-2", LocalDate.of(2026, 9, 9), occDraft) }
            confirmReview()
            scenario.onActivity { a ->
                assertTrue(a.itemsState.first { it.id == "course-2" }.excludedDates.contains("2026-09-09"))
                assertEquals(26, a.itemsState.size)
                assertEquals(4L, a.snapshot.revision())
            }
            assertEquals("Warm occurrence edit must run 0 Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("Warm occurrence edit must run 0 Store.replace()", 0, replaceCalls.get())
            assertEquals(listOf(1, 1, 2), writeCounts)

            // 4. Delete single occurrence (CourseDetail onDeleteOccurrence -> 1 row written)
            scenario.onActivity { a -> a.deleteOccurrence("course-3", LocalDate.of(2026, 9, 10)) }
            confirmReview()
            scenario.onActivity { a ->
                assertTrue(a.itemsState.first { it.id == "course-3" }.excludedDates.contains("2026-09-10"))
                assertEquals(5L, a.snapshot.revision())
            }
            assertEquals("Warm delete occurrence must run 0 Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("Warm delete occurrence must run 0 Store.replace()", 0, replaceCalls.get())
            assertEquals(listOf(1, 1, 2, 1), writeCounts)

            // 5. Delete series (CourseDetail onDeleteSeries -> 1 row deleted)
            scenario.onActivity { a -> a.deleteSeries("course-4") }
            confirmReview()
            scenario.onActivity { a ->
                assertTrue(a.itemsState.none { it.id == "course-4" })
                assertEquals(25, a.itemsState.size)
                assertEquals(6L, a.snapshot.revision())
            }
            assertEquals("Warm delete series must run 0 Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("Warm delete series must run 0 Store.replace()", 0, replaceCalls.get())
            assertEquals(listOf(1, 1, 2, 1, 1), writeCounts)

            // 6. PDF append import (onConfirmImport -> only chosen rows written)
            val imported = (0 until 3).map { idx ->
                Item().apply {
                    id = "pdf-import-$idx"
                    title = "导入课程 $idx"
                    day = idx + 1
                    weeks = "1-16"
                    start = 1080
                    end = 1170
                }
            }
            scenario.onActivity { a -> a.confirmPdfImport(LocalDate.of(2026, 9, 7), imported) }
            confirmReview()
            scenario.onActivity { a ->
                assertEquals(28, a.itemsState.size)
                assertEquals(7L, a.snapshot.revision())
            }
            assertEquals("Warm PDF import must run 0 Store.snapshot()", 0, snapshotCalls.get())
            assertEquals("Warm PDF import must run 0 Store.replace()", 0, replaceCalls.get())
            assertEquals(listOf(1, 1, 2, 1, 1, 3), writeCounts)
        }
    }

    private fun legacyReplaceBaseline(store: Store, expected: Long, items: List<Item>) {
        val sanitized = ArrayList<Item>(items.size)
        val ids = HashSet<String>()
        for (raw in items) {
            val i = Store.JSON.fromJson(Store.JSON.toJson(raw), Item::class.java)
            if (i.title != null) i.title = com.ddyec.yiclass.core.PdfTableParser.cleanSymbols(i.title).trim()
            if (i.location != null) i.location = com.ddyec.yiclass.core.PdfTableParser.cleanSymbols(i.location).trim()
            if (i.teacher != null) i.teacher = com.ddyec.yiclass.core.PdfTableParser.cleanSymbols(i.teacher).trim()
            if (i.notes != null) i.notes = com.ddyec.yiclass.core.PdfTableParser.cleanSymbols(i.notes)
            i.validate()
            if (!ids.add(i.id)) throw IllegalArgumentException("重复课程ID")
            sanitized.add(i)
        }
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            val revision = android.database.DatabaseUtils.longForQuery(db, "SELECT revision FROM meta", null)
            if (revision != expected) throw IllegalStateException("课表已改变，请重新预览后保存")
            db.delete("items", null, null)
            for (i in sanitized) {
                val v = ContentValues()
                v.put("id", i.id)
                v.put("payload", Store.JSON.toJson(i))
                db.insertOrThrow("items", null, v)
            }
            db.execSQL("UPDATE meta SET revision=revision+1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun medianMs(samplesNanos: LongArray): Double {
        val sorted = samplesNanos.sortedArray()
        return sorted[sorted.size / 2] / 1_000_000.0
    }

    @Test
    fun benchmarkTargetedRowMutationsAndOptimizedBulkReplaceOn40And200Items() {
        for (size in listOf(40, 200)) {
            context.deleteDatabase("yiclass.db")
            val schedule = buildSchedule(size)
            val iterations = 15
            Store(context).use { store ->
                var rev = 0L
                store.replace(rev++, schedule)

                // Warm up
                repeat(3) {
                    legacyReplaceBaseline(store, rev++, schedule)
                    store.replace(rev++, schedule)
                    store.toggleDone(rev++, "course-0")
                    store.upsert(rev++, schedule[0])
                }

                val legacyTimes = LongArray(iterations)
                val bulkTimes = LongArray(iterations)
                val toggleTimes = LongArray(iterations)
                val editTimes = LongArray(iterations)

                val edited = schedule[size / 2].copy().apply { title = "高等数学(已编辑)" }

                for (i in 0 until iterations) {
                    val t0 = System.nanoTime()
                    legacyReplaceBaseline(store, rev++, schedule)
                    legacyTimes[i] = System.nanoTime() - t0

                    val t1 = System.nanoTime()
                    store.replace(rev++, schedule)
                    bulkTimes[i] = System.nanoTime() - t1

                    val t2 = System.nanoTime()
                    store.toggleDone(rev++, "course-${size / 2}")
                    toggleTimes[i] = System.nanoTime() - t2

                    val t3 = System.nanoTime()
                    store.upsert(rev++, edited)
                    editTimes[i] = System.nanoTime() - t3
                }

                val legacyMed = medianMs(legacyTimes)
                val bulkMed = medianMs(bulkTimes)
                val toggleMed = medianMs(toggleTimes)
                val editMed = medianMs(editTimes)

                println(
                    String.format(
                        "BENCHMARK Write(%d items, %d iters): legacyReplace median=%.3f ms, optimizedReplace median=%.3f ms, toggleDone median=%.3f ms, singleUpsert median=%.3f ms",
                        size,
                        iterations,
                        legacyMed,
                        bulkMed,
                        toggleMed,
                        editMed
                    )
                )

                assertTrue(
                    "Expected toggleDone ($toggleMed ms) to be faster than legacyReplace ($legacyMed ms) for $size items",
                    toggleMed < legacyMed
                )
                assertTrue(
                    "Expected singleUpsert ($editMed ms) to be faster than legacyReplace ($legacyMed ms) for $size items",
                    editMed < legacyMed
                )
                assertTrue(
                    "Expected optimizedReplace ($bulkMed ms) to be faster than legacyReplace ($legacyMed ms) for $size items",
                    bulkMed < legacyMed
                )
            }
        }
    }

    @Test
    fun storeJsonSerializationExcludesTransientWeekMaskCacheFields() {
        val term = LocalDate.of(2026, 8, 31)
        val item = Item().apply {
            id = "gson-cache-test"
            title = "高等数学"
            location = "致明楼_501"
            teacher = "张老师"
            notes = "带教材"
            day = 1
            weeks = "1-16(单)"
            start = 510
            end = 605
        }
        val jsonBefore = Store.JSON.toJson(item)
        assertTrue(item.on(term, term))
        val jsonAfter = Store.JSON.toJson(item)

        assertEquals("Populating transient week bitmask cache must not alter Gson JSON", jsonBefore, jsonAfter)
        assertTrue(!jsonAfter.contains("cachedWeeks"))
        assertTrue(!jsonAfter.contains("cachedWeekMask"))

        val roundTripped = Store.JSON.fromJson(jsonAfter, Item::class.java)
        assertTrue(roundTripped.on(term, term))
        assertEquals(jsonBefore, Store.JSON.toJson(roundTripped))
    }
}
