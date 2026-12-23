package com.ddyec.yiclass.ui

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.BadParcelableException
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.data.Backup
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.importer.PdfImporter
import com.ddyec.yiclass.reminder.Reminders
import com.ddyec.yiclass.widget.AgendaWidget
import com.google.gson.JsonObject
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.StringWriter
import java.io.Writer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApplicationTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
    }

    private fun course(): Item = Item().apply {
        title = "大学体育（篮球1）"
        day = 3
        weeks = "4-15"
        start = 840
        end = 940
        location = "未排地点"
        color = 2
    }

    private fun sampleSchedule(): MutableList<Item> {
        val rows = listOf(
            arrayOf<Any>("普通化学II", 1, "4-17周", 510, 610, "致明楼_507", "包新颜", 0),
            arrayOf<Any>("新时代实践教育", 1, "4-17周", 960, 1060, "致明楼_2号多媒体教室", "陈海兵", 2),
            arrayOf<Any>("大学英语(一)", 2, "4-17周", 510, 610, "致明楼_501", "刘丽丽", 1),
            arrayOf<Any>("普通化学实验", 2, "5-12周", 650, 750, "化工学院楼(盐湖大楼)普通化学实验室", "包新颜", 3),
            arrayOf<Any>("高等数学", 2, "4-17周", 840, 940, "菌格楼_2号多媒体教室", "赵文才", 4),
            arrayOf<Any>("生物学基础II", 3, "4-17周", 510, 610, "启真楼_503", "刘同军", 5),
            arrayOf<Any>("人工智能通识", 3, "4-15周", 650, 750, "致明楼_微机室一", "陈磊", 0),
            arrayOf<Any>("大学体育(篮球1)", 3, "4-15周", 840, 940, "未排地点", "杜震", 1),
            arrayOf<Any>("习近平新时代中国特色社会主义思想概论", 3, "10-13周", 1140, 1240, "未排地点", "李华", 3),
            arrayOf<Any>("大学英语(一)", 4, "4-17周", 650, 750, "致明楼_501", "刘丽丽", 1),
            arrayOf<Any>("大学语文", 4, "4-17周", 840, 940, "启真楼_203", "张敏", 2),
            arrayOf<Any>("习近平新时代中国特色社会主义思想概论", 4, "4-17周", 960, 1060, "菌格楼_3号多媒体教室", "李华", 3),
            arrayOf<Any>("高等数学", 5, "4-17周", 510, 610, "菌格楼_2号多媒体教室", "赵文才", 4),
            arrayOf<Any>("习近平新时代中国特色社会主义思想概论", 5, "4-17周", 840, 940, "菌格楼_2号多媒体教室", "李华", 3)
        )
        return rows.map { r ->
            Item().apply {
                title = r[0] as String
                day = r[1] as Int
                weeks = r[2] as String
                start = r[3] as Int
                end = r[4] as Int
                location = r[5] as String
                teacher = r[6] as String
                color = r[7] as Int
            }
        }.toMutableList()
    }

    @Test
    fun assistantDrawerBlocksTouchAndScrollPassThroughToUnderlyingScreens() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        Store(context).use { db -> db.replace(0, sampleSchedule()) }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // 1. On Week Grid: open Assistant and perform horizontal + vertical swipes;
            // underlying displayed Monday must NOT shift weeks!
            val initialMonday = LocalDate.of(2026, 11, 9)
            scenario.onActivity { a ->
                a.pageState = 0
                a.modeState = 0
                a.selectedDateState = initialMonday
                a.mondayState = initialMonday
                a.showAssistantState = true
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("我们应该安排什么？").assertIsDisplayed()

            composeRule.onNode(isDialog()).performTouchInput { swipeLeft() }
            composeRule.onNode(isDialog()).performTouchInput { swipeUp() }
            composeRule.waitForIdle()

            scenario.onActivity { a ->
                assertEquals("Swipe on Assistant leaked to Week Grid!", initialMonday, a.mondayState)
                assertTrue(a.showAssistantState)
            }

            // 2. On scrollable Settings screen: open Assistant and swipe up repeatedly;
            // Settings top header "设置" must stay at top (not scrolled away behind Assistant)!
            scenario.onActivity { a ->
                a.pageState = 2
                a.showAssistantState = true
            }
            composeRule.waitForIdle()
            repeat(3) {
                composeRule.onNode(isDialog()).performTouchInput { swipeUp() }
            }
            composeRule.waitForIdle()
            scenario.onActivity { a -> a.showAssistantState = false }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("外观").assertIsDisplayed()

            // 3. Pulling down on top header dismisses Assistant cleanly
            scenario.onActivity { a -> a.showAssistantState = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("V4.1 Flash").performTouchInput {
                swipeDown(startY = centerY, endY = centerY + 320f)
            }
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertFalse("Pull-down on Assistant header should dismiss drawer", a.showAssistantState)
            }
        }
    }

    @Test
    fun databasePersistsAndRejectsStaleWrites() {
        Store(context).use { db ->
            val first = db.snapshot()
            db.replace(first.revision(), listOf(course()))
            assertEquals(1, db.snapshot().items().size)
            try {
                db.replace(first.revision(), emptyList())
                fail("stale write accepted")
            } catch (_: IllegalStateException) {
            }
        }
        Store(context).use { db ->
            assertEquals("大学体育（篮球1）", db.snapshot().items()[0].title)
        }
    }

    @Test
    fun backupRoundTripPreservesExceptionsAndDriftsTermMonday() {
        val settings = Settings(context)
        settings.put("term", "2026-09-03")
        val c = course()
        c.excludedDates.add("2026-11-04")
        val json = Backup.export(Store.Snapshot(0, listOf(c)), settings)
        val decoded = Backup.decode(json)
        assertEquals("2026-08-31", decoded.term())
        assertTrue(decoded.items()[0].excludedDates.contains("2026-11-04"))
        assertFalse(json.contains("API"))
    }

    private fun legacyBackupExport(snapshot: Store.Snapshot, settings: Settings): String {
        val root = JsonObject()
        root.addProperty("format", "yiclass-native")
        root.addProperty("version", 1)
        root.addProperty("term", settings.term().toString())
        root.addProperty("zone", settings.zone().id)
        root.addProperty("starts", settings.get("starts", ""))
        root.addProperty("ends", settings.get("ends", ""))
        root.add("items", Store.JSON.toJsonTree(snapshot.items()))
        return Store.JSON.toJson(root)
    }

    @Test
    fun backupExportStreamingMatchesLegacyAndRoundTrips() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        settings.put("zone", "Asia/Shanghai")
        settings.put("starts", "480,535,600,655,840,895,960,1015,1140,1195")
        settings.put("ends", "525,580,645,700,885,940,1005,1060,1185,1240")

        val htmlItem = course().apply {
            id = "course-html-1"
            title = "数据结构 <A&B> = 'C'"
            location = "博知楼_101 & 102"
            teacher = "张<老师>"
            notes = "line1\nline2 \"quoted\" & <tag>"
            excludedDates.add("2026-11-04")
        }
        val eventItem = Item().apply {
            id = "event-1"
            type = "EVENT"
            title = "提交实验报告"
            date = "2026-11-10"
            start = 1140
            end = 1200
            done = true
            color = 2
        }
        val snapshot = Store.Snapshot(7, listOf(htmlItem, eventItem))

        val legacyJson = legacyBackupExport(snapshot, settings)
        val legacyBytes = legacyJson.toByteArray(StandardCharsets.UTF_8)
        val stringJson = Backup.export(snapshot, settings)
        assertArrayEquals(legacyBytes, stringJson.toByteArray(StandardCharsets.UTF_8))

        val streamClosed = AtomicBoolean(false)
        val rawBytes = ByteArrayOutputStream()
        val trackingStream = object : OutputStream() {
            override fun write(b: Int) {
                rawBytes.write(b)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                rawBytes.write(b, off, len)
            }

            override fun flush() {
                rawBytes.flush()
            }

            override fun close() {
                streamClosed.set(true)
            }
        }
        Backup.export(snapshot, settings, trackingStream)
        assertFalse("OutputStream overload must flush without closing caller stream", streamClosed.get())
        assertArrayEquals(legacyBytes, rawBytes.toByteArray())

        val writerClosed = AtomicBoolean(false)
        val rawWriter = StringWriter()
        val trackingWriter = object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                rawWriter.write(cbuf, off, len)
            }

            override fun flush() {
                rawWriter.flush()
            }

            override fun close() {
                writerClosed.set(true)
            }
        }
        Backup.export(snapshot, settings, trackingWriter)
        assertFalse("Writer overload must flush without closing caller writer", writerClosed.get())
        assertEquals(legacyJson, rawWriter.toString())

        val decoded = Backup.decode(rawBytes.toString(StandardCharsets.UTF_8))
        assertEquals("2026-08-31", decoded.term())
        assertEquals("Asia/Shanghai", decoded.zone())
        assertEquals(2, decoded.items().size)
        assertEquals(htmlItem.title, decoded.items()[0].title)
        assertTrue(decoded.items()[0].excludedDates.contains("2026-11-04"))
        assertEquals(eventItem.title, decoded.items()[1].title)

        // Null items must emit "items":null
        val nullItemsSnapshot = Store.Snapshot(8, null)
        val nullItemsOut = ByteArrayOutputStream()
        Backup.export(nullItemsSnapshot, settings, nullItemsOut)
        val nullItemsJson = nullItemsOut.toString(StandardCharsets.UTF_8)
        assertTrue("Null snapshot items must write \"items\":null", nullItemsJson.contains("\"items\":null"))
        assertEquals(nullItemsJson, Backup.export(nullItemsSnapshot, settings))

        // Empty items list must match legacy byte-for-byte
        val emptySnapshot = Store.Snapshot(9, emptyList())
        val emptyOut = ByteArrayOutputStream()
        Backup.export(emptySnapshot, settings, emptyOut)
        assertArrayEquals(
            legacyBackupExport(emptySnapshot, settings).toByteArray(StandardCharsets.UTF_8),
            emptyOut.toByteArray()
        )
    }

    @Test
    fun exportBackupStreamsOnWorkerWithoutBlockingStorageExecutor() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        val items = sampleSchedule()
        Store(context).use { db -> db.replace(0, items) }

        val exportUri = Uri.parse("content://com.ddyec.yiclass.test.backup/export.json")
        val writeStarted = CountDownLatch(1)
        val allowWriteToFinish = CountDownLatch(1)
        val writeThreadName = AtomicReference<String>()
        val capturedBytes = ByteArrayOutputStream()
        val blockingOut = object : OutputStream() {
            override fun write(b: Int) {
                onFirstWrite()
                capturedBytes.write(b)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                onFirstWrite()
                capturedBytes.write(b, off, len)
            }

            private fun onFirstWrite() {
                if (writeThreadName.compareAndSet(null, Thread.currentThread().name)) {
                    writeStarted.countDown()
                    assertTrue("Timed out waiting to resume worker write", allowWriteToFinish.await(5, TimeUnit.SECONDS))
                }
            }
        }
        Shadows.shadowOf(context.contentResolver).registerOutputStream(exportUri, blockingOut)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { a -> activity = a }
            // Wait for initial storage load to complete
            activity.storageExecutor.submit {}.get(5, TimeUnit.SECONDS)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            activity.exportBackup(exportUri)
            assertTrue("Expected worker to start streaming backup output", writeStarted.await(5, TimeUnit.SECONDS))
            assertNotEquals("Backup streaming must not run on storageExecutor", "yiclass-storage", writeThreadName.get())
            assertNotEquals("Backup streaming must not run on main thread", Looper.getMainLooper().thread.name, writeThreadName.get())

            // storageExecutor must remain responsive while worker is blocked writing backup JSON
            val storageResponsive = CountDownLatch(1)
            activity.storageExecutor.execute { storageResponsive.countDown() }
            assertTrue(
                "storageExecutor must not be blocked while worker streams backup JSON",
                storageResponsive.await(2, TimeUnit.SECONDS)
            )

            allowWriteToFinish.countDown()
            activity.worker.submit {}.get(5, TimeUnit.SECONDS)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val decoded = Backup.decode(capturedBytes.toString(StandardCharsets.UTF_8))
            assertEquals(items.size, decoded.items().size)
            assertNull("Expected no error message on successful export", activity.errorMessageState)
            val snackbarDelegate = ReflectionHelpers.getField<androidx.compose.runtime.State<String?>>(
                activity,
                "snackbarMessageState\$delegate"
            )
            assertEquals("备份已导出，不包含 API Key", snackbarDelegate.value)

            // Verify null-stream IOException handling is preserved on UI thread
            val nullStreamAuthority = "com.ddyec.yiclass.test.nullbackup"
            val nullStreamProvider = object : ContentProvider() {
                override fun onCreate(): Boolean = true
                override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
                override fun getType(uri: Uri): String? = null
                override fun insert(uri: Uri, values: ContentValues?): Uri? = null
                override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
                override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
                override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = null
            }
            nullStreamProvider.attachInfo(
                context,
                android.content.pm.ProviderInfo().apply { authority = nullStreamAuthority }
            )
            ShadowContentResolver.registerProviderInternal(nullStreamAuthority, nullStreamProvider)
            activity.exportBackup(Uri.parse("content://$nullStreamAuthority/null.json"))
            activity.storageExecutor.submit {}.get(5, TimeUnit.SECONDS)
            activity.worker.submit {}.get(5, TimeUnit.SECONDS)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals("无法写入所选文件", activity.errorMessageState)
        }
    }

    @Test
    fun backupExportStreamingReducesHeapAllocation() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        settings.put("zone", "Asia/Shanghai")

        val threadMxBean = runCatching {
            Class.forName("java.lang.management.ManagementFactory")
                .getMethod("getThreadMXBean")
                .invoke(null)
        }.getOrNull()
        val allocMethod = runCatching {
            Class.forName("com.sun.management.ThreadMXBean")
                .getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        }.getOrNull()
        val tid = Thread.currentThread().id

        fun currentAllocatedBytes(): Long =
            if (threadMxBean != null && allocMethod != null) {
                (allocMethod.invoke(threadMxBean, tid) as Number).toLong()
            } else {
                -1L
            }

        val sink = object : OutputStream() {
            var count = 0L
            override fun write(b: Int) { count++ }
            override fun write(b: ByteArray, off: Int, len: Int) { count += len }
        }

        fun buildItems(count: Int): List<Item> = List(count) { idx ->
            Item().apply {
                id = "bench-item-$idx"
                title = "高等数学与线性代数课程 $idx"
                location = "博知楼_${100 + (idx % 40)}"
                teacher = "教师_${idx % 30}"
                notes = "第${(idx % 16) + 1}周实验与作业说明，包含 <重点> & 备注"
                day = (idx % 7) + 1
                weeks = "1-16"
                start = 480 + (idx % 5) * 110
                end = start + 95
                color = idx % 8
                if (idx % 4 == 0) excludedDates.add("2026-10-01")
            }
        }

        for (size in intArrayOf(500, 2000, 5000)) {
            val snapshot = Store.Snapshot(1L, buildItems(size))
            // Warm up
            repeat(2) {
                sink.write(legacyBackupExport(snapshot, settings).toByteArray(StandardCharsets.UTF_8))
                Backup.export(snapshot, settings, sink)
            }

            val iters = 5
            val legacyTimes = LongArray(iters)
            val streamTimes = LongArray(iters)
            var legacyAllocTotal = 0L
            var streamAllocTotal = 0L

            for (i in 0 until iters) {
                val a0 = currentAllocatedBytes()
                val t0 = System.nanoTime()
                val bytes = legacyBackupExport(snapshot, settings).toByteArray(StandardCharsets.UTF_8)
                sink.write(bytes)
                legacyTimes[i] = System.nanoTime() - t0
                legacyAllocTotal += currentAllocatedBytes() - a0

                val a1 = currentAllocatedBytes()
                val t1 = System.nanoTime()
                Backup.export(snapshot, settings, sink)
                streamTimes[i] = System.nanoTime() - t1
                streamAllocTotal += currentAllocatedBytes() - a1
            }

            legacyTimes.sort()
            streamTimes.sort()
            val legacyMedMs = legacyTimes[iters / 2] / 1_000_000.0
            val streamMedMs = streamTimes[iters / 2] / 1_000_000.0
            val legacyMiB = (legacyAllocTotal / iters) / (1024.0 * 1024.0)
            val streamMiB = (streamAllocTotal / iters) / (1024.0 * 1024.0)
            val ratio = if (streamAllocTotal > 0) legacyAllocTotal.toDouble() / streamAllocTotal.toDouble() else 0.0

            println(
                String.format(
                    "BENCHMARK Backup.export(%d items): legacy=%.2f MiB (%.2f ms) vs streaming=%.2f MiB (%.2f ms), allocReduction=%.2fx",
                    size, legacyMiB, legacyMedMs, streamMiB, streamMedMs, ratio
                )
            )
            if (allocMethod != null && legacyAllocTotal > 0 && streamAllocTotal > 0) {
                assertTrue(
                    "Expected at least 8x allocation reduction for $size items, got ${String.format("%.2fx", ratio)}",
                    ratio >= 8.0
                )
            }
        }
    }

    @Test
    fun composeLightScreensSheetsAndAssistantRender() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        val items = sampleSchedule()
        val event1 = course().apply {
            id = UUID.randomUUID().toString()
            type = "EVENT"
            title = "复习与整理本周笔记"
            date = "2026-11-09"
            start = 1080
            end = 1140
        }
        val event2 = course().apply {
            id = UUID.randomUUID().toString()
            type = "EVENT"
            title = "提交普通化学实验预习报告"
            date = "2026-11-10"
            start = 1140
            end = 1200
            done = true
            color = 1
        }
        items.add(event1)
        items.add(event2)
        Store(context).use { db -> db.replace(0, items) }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // 0. Verify current week header shows TODAY's date (not Monday of the week!)
            val realToday = LocalDate.now(settings.zone())
            val realMonday = realToday.with(DayOfWeek.MONDAY)
            scenario.onActivity { a ->
                a.mondayState = realMonday
                a.selectedDateState = realMonday.plusDays(5) // Even when another day in this week is selected
                a.eveningState = null
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("${realToday.monthValue}月${realToday.dayOfMonth}日").assertIsDisplayed()
            captureActivity(scenario, 412, 915, "v4-week-today-light")

            // 1. Week view (Monday, collapsed night)
            scenario.onActivity { a ->
                a.selectedDateState = LocalDate.of(2026, 11, 9)
                a.mondayState = LocalDate.of(2026, 11, 9)
                a.eveningState = null
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("夜间无课", substring = true).assertIsDisplayed()
            assertTrue(composeRule.onAllNodesWithText("夜间有课", substring = true).fetchSemanticsNodes().isEmpty())
            captureActivity(scenario, 412, 915, "v4-week-light")

            // 2. Wednesday evening collapsed vs expanded
            scenario.onActivity { a ->
                a.selectedDateState = LocalDate.of(2026, 11, 11)
                a.eveningState = null
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("夜间有课 · 点击展开").assertIsDisplayed()
            scenario.onActivity { a -> a.eveningState = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("夜间有课 · 点击收起").assertIsDisplayed()
            captureActivity(scenario, 412, 915, "v3-week-evening-light")

            // 3. Day Timeline View
            scenario.onActivity { a ->
                a.eveningState = null
                a.selectedDateState = LocalDate.of(2026, 11, 9)
                a.modeState = 1
            }
            composeRule.waitForIdle()
            captureActivity(scenario, 412, 915, "v3-day-light")

            // 4. List Catalog View
            scenario.onActivity { a -> a.modeState = 2 }
            composeRule.waitForIdle()
            captureActivity(scenario, 412, 915, "v3-list-light")

            // 5. Agenda Focus View
            scenario.onActivity { a -> a.pageState = 1 }
            composeRule.waitForIdle()
            captureActivity(scenario, 412, 915, "v3-agenda-light")

            // 6. Settings Expressive Theme Studio View
            scenario.onActivity { a -> a.pageState = 2 }
            composeRule.waitForIdle()
            assertTrue(composeRule.onAllNodesWithText("显示在课表页顶部的标题", substring = true).fetchSemanticsNodes().isEmpty())
            assertTrue(composeRule.onAllNodesWithText("数据与密钥保护", substring = true).fetchSemanticsNodes().isEmpty())
            captureActivity(scenario, 412, 915, "v3-settings-light")

            // 7. Live Emerald Theme Preset Verification
            scenario.onActivity { a ->
                a.accentPresetState = 1
                a.pageState = 0
                a.modeState = 0
                a.selectedDateState = LocalDate.of(2026, 11, 9)
            }
            composeRule.waitForIdle()
            captureActivity(scenario, 412, 915, "v3-week-emerald-light")

            // Restore Sapphire preset for remaining captures
            scenario.onActivity { a -> a.accentPresetState = 0 }
            composeRule.waitForIdle()

            // 8. AI Assistant Empty State
            scenario.onActivity { a -> a.showAssistantState = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("我们应该安排什么？").assertIsDisplayed()
            composeRule.onNodeWithText("截图").assertIsDisplayed()
            composeRule.onNodeWithText("文件").assertIsDisplayed()
            captureTopWindow(scenario, 412, 915, "v3-assistant-light")

            // 9. AI Assistant Populated Conversation + Diff Card + Undo Pill
            scenario.onActivity { a ->
                val conv = AssistantHistoryStore.Conversation()
                conv.messages.add(AssistantHistoryStore.Message("user", "帮我把明天上午英语课调到周五下午 16:00"))
                val reply = AssistantHistoryStore.Message("assistant", "已为你调整本周二「大学英语(一)」的单次上课时间，未检测到时间冲突。").apply {
                    summaryLines = arrayListOf("单次调课：大学英语(一) → 周五 16:00–17:40（致明楼 501）")
                }
                conv.messages.add(reply)
                a.conversationState = conv
                a.lastUndoSnapshot = items
                a.lastUndoMsgIdxState = 1
            }
            composeRule.waitForIdle()
            captureTopWindow(scenario, 412, 915, "v3-assistant-chat-light")

            // 10. Close Assistant and capture Course Detail (long lab name!) + Editor sheets
            scenario.onActivity { a ->
                a.showAssistantState = false
                a.pageState = 0
                a.modeState = 0
                // items[3] is "普通化学实验" with long lab location to validate multi-line detail clarity
                a.activeSheetState = ActiveSheet.CourseDetail(items[3], LocalDate.of(2026, 11, 10))
            }
            composeRule.waitForIdle()
            captureTopWindow(scenario, 412, 915, "v3-detail-light")

            scenario.onActivity { a ->
                a.activeSheetState = ActiveSheet.Editor(null, null, false)
            }
            composeRule.waitForIdle()
            captureTopWindow(scenario, 412, 915, "v3-editor-light")

            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.None }
            composeRule.waitForIdle()
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h800dp-night-mdpi")
    fun composeDarkScreensRenderCleanlyOnCompactPhone() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        val items = sampleSchedule()
        items.add(course().apply {
            id = UUID.randomUUID().toString()
            type = "EVENT"
            title = "复习与整理本周笔记"
            date = "2026-11-09"
            start = 1080
            end = 1140
        })
        items.add(course().apply {
            id = UUID.randomUUID().toString()
            type = "EVENT"
            title = "提交实验预习报告"
            date = "2026-11-10"
            start = 1140
            end = 1200
            done = true
            color = 1
        })
        Store(context).use { db -> db.replace(0, items) }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                a.selectedDateState = LocalDate.of(2026, 11, 9)
                a.mondayState = LocalDate.of(2026, 11, 9)
                a.eveningState = null
            }
            composeRule.waitForIdle()
            captureActivity(scenario, 360, 800, "v4-week-dark")

            // Verify Course Detail sheet in Dark mode
            scenario.onActivity { a ->
                a.activeSheetState = ActiveSheet.CourseDetail(items[0], LocalDate.of(2026, 11, 9))
            }
            composeRule.waitForIdle()
            captureTopWindow(scenario, 360, 800, "v3-detail-dark")
            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.None }

            // Verify auto-shrunk 10-period evening fit on compact 360x800 screen
            scenario.onActivity { a ->
                a.selectedDateState = LocalDate.of(2026, 11, 11)
                a.eveningState = true
            }
            composeRule.waitForIdle()
            captureActivity(scenario, 360, 800, "v3-week-evening-dark")

            // Verify dynamic color mode (break band + surfaces + dock cohesion)
            scenario.onActivity { a ->
                a.eveningState = null
                a.dynamicColorState = true
                a.selectedDateState = LocalDate.of(2026, 11, 9)
            }
            composeRule.waitForIdle()
            captureActivity(scenario, 360, 800, "v3-week-dynamic-dark")
            scenario.onActivity { a -> a.dynamicColorState = false }

            scenario.onActivity { a -> a.modeState = 1 }
            composeRule.waitForIdle()
            captureActivity(scenario, 360, 800, "v3-day-dark")

            scenario.onActivity { a -> a.pageState = 1 }
            composeRule.waitForIdle()
            captureActivity(scenario, 360, 800, "v3-agenda-dark")

            // Verify empty Agenda + permission nudge (matching real-device screenshot scenario)
            scenario.onActivity { a ->
                a.itemsState = sampleSchedule()
                a.notificationsEnabledState = false
            }
            composeRule.waitForIdle()
            captureActivity(scenario, 360, 800, "v3-agenda-empty-dark")
            scenario.onActivity { a ->
                a.itemsState = items
                a.notificationsEnabledState = true
            }

            scenario.onActivity { a -> a.pageState = 2 }
            composeRule.waitForIdle()
            captureActivity(scenario, 360, 800, "v3-settings-dark")

            scenario.onActivity { a -> a.showAssistantState = true }
            composeRule.waitForIdle()
            captureTopWindow(scenario, 360, 800, "v3-assistant-dark")
        }
    }

    @Test
    fun androidPdfBoxReadsActualRotatedDocumentWithoutDiamonds() {
        val source = System.getProperty("fixture.pdf", "").orEmpty()
        Assume.assumeFalse(source.isEmpty())
        val imported = PdfImporter().read(context, android.net.Uri.fromFile(File(source)))
        assertEquals(21, imported.items().size)
        for (item in imported.items()) {
            assertFalse(item.title.contains("\uFFFD"))
            assertFalse(item.title.contains("◆"))
            assertFalse(item.title.contains("◇"))
            assertEquals("", item.notes)
        }
        val basketball = imported.items().first { it.title.contains("篮球") }
        assertEquals(3, basketball.day)
        assertEquals(840, basketball.start)
        assertEquals(940, basketball.end)
        assertEquals("4-15周", basketball.weeks)
    }

    @Test
    fun remindersDeliverOnlyOnceAndWidgetHandlesActiveUpcomingAndTomorrow() {
        val settings = Settings(context)
        settings.put("term", LocalDate.now(settings.zone()).with(DayOfWeek.MONDAY).toString())
        val start = LocalDateTime.now(settings.zone()).plusMinutes(14).withSecond(0).withNano(0)
        val event = course().apply {
            type = "EVENT"
            title = "普通化学II"
            location = "致明楼_507"
            date = start.toLocalDate().toString()
            this.start = start.hour * 60 + start.minute
            end = minOf(1440, this.start + 100)
            reminder = 15
        }
        Store(context).use { db -> db.replace(0, listOf(event)) }
        Shadows.shadowOf(context as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        Reminders.refresh(context)
        val alarm = Shadows.shadowOf(context.getSystemService(android.app.AlarmManager::class.java)).nextScheduledAlarm
        assertNotNull(alarm)
        assertTrue(alarm!!.triggerAtTime > System.currentTimeMillis())

        val at = Schedule.reminder(event, start.toLocalDate(), settings.zone()).toEpochMilli()
        Reminders.deliver(context, at)
        Reminders.deliver(context, at)
        assertEquals(
            1,
            Shadows.shadowOf(context.getSystemService(android.app.NotificationManager::class.java)).allNotifications.size
        )

        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val id = widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        AgendaWidget.awaitIdleForTest()
        Store(context).use { db ->
            settings.put("term", "2026-08-31")
            db.replace(db.snapshot().revision(), sampleSchedule())
        }

        // 1. Active in-class mode
        AgendaWidget.updateAt(
            context,
            AppWidgetManager.getInstance(context),
            intArrayOf(id),
            ZonedDateTime.of(2026, 11, 9, 9, 0, 0, 0, settings.zone())
        )
        var widgetView = widgets.getViewFor(id)
        assertEquals("正在上课", widgetView.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals("普通化学II", widgetView.findViewById<TextView>(R.id.widget_content).text.toString())
        assertEquals(View.VISIBLE, widgetView.findViewById<View>(R.id.widget_active_box).visibility)
        assertEquals(View.GONE, widgetView.findViewById<View>(R.id.widget_list_box).visibility)
        captureView(widgetView, 220, 180, "v3-widget-small-active")
        copyScreenshotToDrawable("v3-widget-small-active", "widget_preview_small")

        // 2. Upcoming today (Tuesday 08:09)
        AgendaWidget.updateAt(
            context,
            AppWidgetManager.getInstance(context),
            intArrayOf(id),
            ZonedDateTime.of(2026, 11, 10, 8, 9, 0, 0, settings.zone())
        )
        widgetView = widgets.getViewFor(id)
        assertEquals("今日待上 · 3节", widgetView.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals(View.GONE, widgetView.findViewById<View>(R.id.widget_active_box).visibility)
        assertEquals(View.VISIBLE, widgetView.findViewById<View>(R.id.widget_list_box).visibility)
        assertTrue(widgetView.findViewById<TextView>(R.id.widget_row_1_loc).text.toString().contains("化工学院楼(盐湖大楼)普通化学实验室"))
        captureView(widgetView, 340, 165, "v3-widget-medium")
        val rowIds = intArrayOf(R.id.widget_row_0, R.id.widget_row_1, R.id.widget_row_2)
        val locIds = intArrayOf(R.id.widget_row_0_loc, R.id.widget_row_1_loc, R.id.widget_row_2_loc)
        for (i in 0 until 3) {
            val row = widgetView.findViewById<View>(rowIds[i])
            val loc = widgetView.findViewById<View>(locIds[i])
            val textParent = loc.parent as View
            assertTrue("Row $i overflows", textParent.bottom <= row.height)
            assertTrue("Row $i loc overflows", loc.bottom <= textParent.height)
        }
        captureView(widgetView, 340, 260, "v3-widget-large")
        copyScreenshotToDrawable("v3-widget-medium", "widget_preview_medium")
        copyScreenshotToDrawable("v3-widget-large", "widget_preview_large")

        // 3. Before evening cutoff
        AgendaWidget.updateAt(
            context,
            AppWidgetManager.getInstance(context),
            intArrayOf(id),
            ZonedDateTime.of(2026, 11, 9, 18, 0, 0, 0, settings.zone())
        )
        widgetView = widgets.getViewFor(id)
        assertEquals("今日课程", widgetView.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals("今日没有更多课程", widgetView.findViewById<TextView>(R.id.widget_content).text.toString())

        // 4. After evening cutoff -> tomorrow preview
        AgendaWidget.updateAt(
            context,
            AppWidgetManager.getInstance(context),
            intArrayOf(id),
            ZonedDateTime.of(2026, 11, 9, 20, 45, 0, 0, settings.zone())
        )
        widgetView = widgets.getViewFor(id)
        assertEquals("明日课程 · 3节", widgetView.findViewById<TextView>(R.id.widget_title).text.toString())

        // 5. Debug tomorrow switch
        settings.put("widget_debug_tomorrow", "1")
        AgendaWidget.updateAt(
            context,
            AppWidgetManager.getInstance(context),
            intArrayOf(id),
            ZonedDateTime.of(2026, 11, 9, 9, 0, 0, 0, settings.zone())
        )
        widgetView = widgets.getViewFor(id)
        assertEquals("明日课程 · 3节 (调试)", widgetView.findViewById<TextView>(R.id.widget_title).text.toString())
        settings.put("widget_debug_tomorrow", "0")
    }

    private fun captureTopWindow(
        scenario: ActivityScenario<MainActivity>,
        w: Int,
        h: Int,
        name: String
    ) {
        val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val dlgDecor = dlg?.takeIf { it.isShowing }?.window?.decorView
        if (dlgDecor != null) {
            val scale = 2
            dlgDecor.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            )
            dlgDecor.layout(0, 0, w, h)
            composeRule.waitForIdle()
            val bmp = Bitmap.createBitmap(w * scale, h * scale, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(scale.toFloat(), scale.toFloat())
            scenario.onActivity { a ->
                val baseDecor = a.window.decorView
                baseDecor.draw(canvas)
            }
            dlgDecor.draw(canvas)
            val out = File("build/screenshots/$name.png")
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bmp.recycle()
        } else {
            captureActivity(scenario, w, h, name)
        }
    }

    private fun captureActivity(
        scenario: ActivityScenario<MainActivity>,
        w: Int,
        h: Int,
        name: String
    ) {
        val scale = 2
        scenario.onActivity { a ->
            val decor = a.window.decorView
            decor.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            )
            decor.layout(0, 0, w, h)
        }
        composeRule.waitForIdle()
        scenario.onActivity { a ->
            val decor = a.window.decorView
            val bmp = Bitmap.createBitmap(w * scale, h * scale, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(scale.toFloat(), scale.toFloat())
            decor.draw(canvas)
            val out = File("build/screenshots/$name.png")
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bmp.recycle()
        }
    }

    private fun captureView(view: View, w: Int, h: Int, name: String) {
        val scale = 4
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w * scale, h * scale, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale.toFloat(), scale.toFloat())
        view.draw(canvas)
        val out = File("build/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bmp.recycle()
    }

    private fun createMultiPagePdf(name: String, pages: Int): File {
        val file = File(context.filesDir, name)
        val colors = arrayOf(
            intArrayOf(225, 240, 255),
            intArrayOf(230, 252, 238),
            intArrayOf(255, 243, 224),
            intArrayOf(240, 236, 255),
            intArrayOf(254, 236, 236),
            intArrayOf(228, 250, 255)
        )
        PDDocument().use { doc ->
            for (i in 1..pages) {
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    val rgb = colors[(i - 1) % colors.size]
                    cs.setNonStrokingColor(rgb[0] / 255f, rgb[1] / 255f, rgb[2] / 255f)
                    cs.addRect(28f, 28f, 539f, 786f)
                    cs.fill()
                    cs.setNonStrokingColor(60 / 255f, 90 / 255f, 140 / 255f)
                    cs.addRect(56f, 720f, 483f, 52f)
                    cs.fill()
                    for (row in 0 until 6) {
                        cs.setNonStrokingColor((100 + (i * 17 + row * 11) % 120) / 255f, 130 / 255f, 180 / 255f)
                        cs.addRect(56f, 620f - row * 85f, 483f, 58f)
                        cs.fill()
                    }
                }
            }
            doc.save(file)
        }
        return file
    }

    private fun registerCountingPdfProvider(
        authority: String,
        filesByPath: Map<String, File>,
        openCount: AtomicInteger,
        openedOnMainThread: AtomicBoolean
    ) {
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? = null
            override fun getType(uri: Uri): String = "application/pdf"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                openCount.incrementAndGet()
                if (Thread.currentThread() === Looper.getMainLooper().thread) {
                    openedOnMainThread.set(true)
                }
                val file = filesByPath[uri.path] ?: throw java.io.FileNotFoundException(uri.toString())
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }
        val info = android.content.pm.ProviderInfo().apply {
            this.authority = authority
        }
        provider.attachInfo(context, info)
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private fun waitUntil(timeoutMs: Long = 5000L, onTimeout: () -> String = { "" }, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            if (condition()) return
            Thread.sleep(25)
        }
        composeRule.waitForIdle()
        assertTrue("Condition not met within ${timeoutMs}ms: ${onTimeout()}", condition())
    }

    @Test
    @Config(shadows = [TestShadowPdfRenderer::class, TestShadowPdfRendererPage::class])
    fun pdfReaderCopiesOncePerUriOffMainThreadAndCleansTempFile() {
        TestShadowPdfRenderer.reset()
        val pdfFile = createMultiPagePdf("six-page-schedule.pdf", 6)
        val authority = "com.ddyec.yiclass.testpdf.benchmark"
        val openCount = AtomicInteger(0)
        val openedOnMainThread = AtomicBoolean(false)
        registerCountingPdfProvider(authority, mapOf("/doc.pdf" to pdfFile), openCount, openedOnMainThread)
        val uri = Uri.parse("content://$authority/doc.pdf")

        // Clear any pre-existing preview temp files
        context.cacheDir.listFiles { f -> f.name.startsWith("preview-") && f.name.endsWith(".pdf") }
            ?.forEach { it.delete() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.waitForIdle()
            val mainThreadCpuStartMs = SystemClock.currentThreadTimeMillis()
            val wallStartNs = System.nanoTime()

            scenario.onActivity { a ->
                a.activeSheetState = ActiveSheet.PdfReader(uri)
            }
            waitUntil(onTimeout = {
                "openCount=${openCount.get()} openedRenderers=${TestShadowPdfRenderer.openedRenderers.get()} renderedBitmaps=${TestShadowPdfRenderer.renderedBitmaps.size}"
            }) {
                composeRule.onAllNodesWithText("第 1 / 6 页").fetchSemanticsNodes().isNotEmpty() &&
                    TestShadowPdfRenderer.renderedBitmaps.size >= 1 &&
                    composeRule.onAllNodesWithContentDescription("PDF 页面，第 1 页，共 6 页").fetchSemanticsNodes().isNotEmpty()
            }

            // Perform 5 page turns (pages 1 -> 2 -> 3 -> 4 -> 5 -> 6), waiting for each render to commit
            for (expectedPage in 2..6) {
                val beforeCount = TestShadowPdfRenderer.renderedBitmaps.size
                composeRule.onNodeWithText("下一页").performClick()
                waitUntil {
                    composeRule.onAllNodesWithText("第 $expectedPage / 6 页").fetchSemanticsNodes().isNotEmpty() &&
                        TestShadowPdfRenderer.renderedBitmaps.size > beforeCount &&
                        TestShadowPdfRenderer.renderedBitmaps[beforeCount - 1].isRecycled
                }
            }

            val mainThreadCpuMs = SystemClock.currentThreadTimeMillis() - mainThreadCpuStartMs
            val wallMs = (System.nanoTime() - wallStartNs) / 1_000_000.0
            val bitmaps = TestShadowPdfRenderer.renderedBitmaps.toList()
            val recycledBeforeClose = bitmaps.dropLast(1).count { it.isRecycled }
            println(
                "PDF_BENCHMARK: openInputStreamCalls=${openCount.get()} " +
                    "openedOnMainThread=${openedOnMainThread.get()} " +
                    "openedRendererOnMainThread=${TestShadowPdfRenderer.openedRendererOnMainThread.get()} " +
                    "renderedOnMainThread=${TestShadowPdfRenderer.renderedOnMainThread.get()} " +
                    "renderedBitmaps=${bitmaps.size} " +
                    "recycledPriorBitmaps=$recycledBeforeClose/${(bitmaps.size - 1).coerceAtLeast(0)} " +
                    "mainThreadCpuMs=$mainThreadCpuMs " +
                    "wallMs=${"%.2f".format(wallMs)}"
            )

            // Capture screenshot of rendered PDF reader sheet
            captureTopWindow(scenario, 412, 915, "pdf-reader-sheet")

            assertEquals("PDF stream should be copied once per uri across 5 page turns", 1, openCount.get())
            assertFalse("ContentResolver.openInputStream must not run on main thread", openedOnMainThread.get())
            assertFalse("PdfRenderer constructor must not run on main thread", TestShadowPdfRenderer.openedRendererOnMainThread.get())
            assertFalse("PdfRenderer.Page.render must not run on main thread", TestShadowPdfRenderer.renderedOnMainThread.get())
            assertEquals("Expected 6 rendered bitmaps for 1 open + 5 page turns", 6, bitmaps.size)
            for (i in 0 until bitmaps.size - 1) {
                assertTrue("Replaced bitmap #$i should be recycled", bitmaps[i].isRecycled)
            }
            assertFalse("Currently displayed bitmap should remain active", bitmaps.last().isRecycled)

            // Verify only one temp file exists while open
            val openTempFiles = context.cacheDir.listFiles { f ->
                f.name.startsWith("preview-") && f.name.endsWith(".pdf")
            }.orEmpty()
            assertEquals("Exactly one preview temp file should exist while sheet is open", 1, openTempFiles.size)

            // Close sheet and verify temp file is deleted and final bitmap is recycled
            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.None }
            waitUntil {
                val remaining = context.cacheDir.listFiles { f ->
                    f.name.startsWith("preview-") && f.name.endsWith(".pdf")
                }.orEmpty()
                remaining.isEmpty() &&
                    bitmaps.last().isRecycled &&
                    TestShadowPdfRenderer.openedRenderers.get() == TestShadowPdfRenderer.closedRenderers.get()
            }
        }
    }

    @Test
    @Config(shadows = [TestShadowPdfRenderer::class, TestShadowPdfRendererPage::class])
    fun pdfReaderHandlesRapidTapsOversizedCorruptAndUriSwitch() {
        TestShadowPdfRenderer.reset()
        val doc1 = createMultiPagePdf("rapid-doc1.pdf", 6)
        val doc2 = createMultiPagePdf("rapid-doc2.pdf", 3)
        val corruptFile = File(context.filesDir, "corrupt.pdf").apply { writeText("not a valid pdf") }
        val oversizedFile = File(context.filesDir, "oversized.pdf").apply {
            FileOutputStream(this).use { out ->
                val chunk = ByteArray(1024 * 1024)
                repeat(21) { out.write(chunk) }
            }
        }

        val authority = "com.ddyec.yiclass.testpdf.edges"
        val openCount = AtomicInteger(0)
        val openedOnMainThread = AtomicBoolean(false)
        registerCountingPdfProvider(
            authority,
            mapOf(
                "/doc1.pdf" to doc1,
                "/doc2.pdf" to doc2,
                "/corrupt.pdf" to corruptFile,
                "/oversized.pdf" to oversizedFile
            ),
            openCount,
            openedOnMainThread
        )
        val uri1 = Uri.parse("content://$authority/doc1.pdf")
        val uri2 = Uri.parse("content://$authority/doc2.pdf")
        val corruptUri = Uri.parse("content://$authority/corrupt.pdf")
        val oversizedUri = Uri.parse("content://$authority/oversized.pdf")

        context.cacheDir.listFiles { f -> f.name.startsWith("preview-") && f.name.endsWith(".pdf") }
            ?.forEach { it.delete() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // 1. Rapid page taps with simulated IO render delay
            TestShadowPdfRenderer.renderDelayMs.set(35L)
            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.PdfReader(uri1) }
            waitUntil {
                composeRule.onAllNodesWithText("第 1 / 6 页").fetchSemanticsNodes().isNotEmpty()
            }
            repeat(5) {
                composeRule.onNodeWithText("下一页").performClick()
            }
            waitUntil {
                composeRule.onAllNodesWithText("第 6 / 6 页").fetchSemanticsNodes().isNotEmpty() &&
                    TestShadowPdfRenderer.renderedBitmaps.isNotEmpty() &&
                    TestShadowPdfRenderer.renderedBitmaps.dropLast(1).all { it.isRecycled }
            }
            assertEquals("Rapid taps must not recopy the PDF", 1, openCount.get())
            assertTrue(
                "Rapid taps should not show an error dialog",
                composeRule.onAllNodesWithText("暂时无法完成").fetchSemanticsNodes().isEmpty()
            )

            // 2. Switching uri resets pageIdx to 0 (page 1) and cleans old session
            TestShadowPdfRenderer.renderDelayMs.set(0L)
            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.PdfReader(uri2) }
            waitUntil {
                composeRule.onAllNodesWithText("第 1 / 3 页").fetchSemanticsNodes().isNotEmpty() &&
                    TestShadowPdfRenderer.closedRenderers.get() >= 1
            }
            assertEquals("Switching uri should open the second stream once", 2, openCount.get())

            // Close sheet before error cases
            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.None }
            waitUntil {
                context.cacheDir.listFiles { f -> f.name.startsWith("preview-") && f.name.endsWith(".pdf") }
                    .orEmpty().isEmpty()
            }

            // 3. Oversized PDF (> 20 MB) triggers onError with Chinese message and deletes temp file
            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.PdfReader(oversizedUri) }
            waitUntil {
                composeRule.onAllNodesWithText("PDF 超过 20MB").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("知道了").performClick()
            waitUntil {
                context.cacheDir.listFiles { f -> f.name.startsWith("preview-") && f.name.endsWith(".pdf") }
                    .orEmpty().isEmpty()
            }

            // 4. Corrupt PDF triggers onError with Chinese message and deletes temp file
            scenario.onActivity { a -> a.activeSheetState = ActiveSheet.PdfReader(corruptUri) }
            waitUntil {
                composeRule.onAllNodesWithText("无法预览 PDF").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("知道了").performClick()
            waitUntil {
                context.cacheDir.listFiles { f -> f.name.startsWith("preview-") && f.name.endsWith(".pdf") }
                    .orEmpty().isEmpty() &&
                    TestShadowPdfRenderer.openedRenderers.get() == TestShadowPdfRenderer.closedRenderers.get()
            }
        }
        oversizedFile.delete()
    }

    @Test
    fun mainActivityGuardsCraftedAndMalformedDateIntentExtras() {
        val settings = Settings(context)
        val today = LocalDate.now(settings.zone())
        val todayMonday = today.with(DayOfWeek.MONDAY)

        // 1. Extreme positive year (overflows monday.plusDays(6) in ScheduleNavigatorRow if unguarded)
        val maxYearIntent = Intent(context, MainActivity::class.java)
            .putExtra("date", "+999999999-12-31")
        ActivityScenario.launch<MainActivity>(maxYearIntent).use { scenario ->
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(today, a.selectedDateState)
                assertEquals(todayMonday, a.mondayState)
            }
        }

        // 2. Extreme negative year (can overflow with(DayOfWeek.MONDAY))
        val minYearIntent = Intent(context, MainActivity::class.java)
            .putExtra("date", "-999999999-01-01")
        ActivityScenario.launch<MainActivity>(minYearIntent).use { scenario ->
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(today, a.selectedDateState)
                assertEquals(todayMonday, a.mondayState)
            }
        }

        // 3. Malformed date string
        val malformedIntent = Intent(context, MainActivity::class.java)
            .putExtra("date", "not-a-valid-date")
        ActivityScenario.launch<MainActivity>(malformedIntent).use { scenario ->
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(today, a.selectedDateState)
                assertEquals(todayMonday, a.mondayState)
            }
        }

        // 4. Non-string "date" extra
        val nonStringIntent = Intent(context, MainActivity::class.java)
            .putExtra("date", 20261110)
        ActivityScenario.launch<MainActivity>(nonStringIntent).use { scenario ->
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(today, a.selectedDateState)
                assertEquals(todayMonday, a.mondayState)
            }
        }

        // 5. Intent whose extras throw BadParcelableException on unparceling
        val throwingIntent = object : Intent(context, MainActivity::class.java) {
            override fun getStringExtra(name: String?): String? {
                throw BadParcelableException("Simulated unparcel failure")
            }
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, throwingIntent)
        try {
            controller.create().start().resume().visible()
            composeRule.waitForIdle()
            val activity = controller.get()
            assertEquals(today, activity.selectedDateState)
            assertEquals(todayMonday, activity.mondayState)
        } finally {
            controller.pause().stop().destroy()
        }

        // 6. Valid date from widgets/reminders still selects requested day
        val validDate = LocalDate.of(2026, 11, 10)
        val validIntent = Intent(context, MainActivity::class.java)
            .putExtra("date", validDate.toString())
        ActivityScenario.launch<MainActivity>(validIntent).use { scenario ->
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(validDate, a.selectedDateState)
                assertEquals(validDate.with(DayOfWeek.MONDAY), a.mondayState)
            }
        }
    }

    @Test
    fun mainActivityGuardsInvalidSavedInstanceStateDates() {
        val settings = Settings(context)
        val today = LocalDate.now(settings.zone())
        val todayMonday = today.with(DayOfWeek.MONDAY)

        val malformedState = Bundle().apply {
            putString("selected", "+999999999-12-31")
            putString("monday", "corrupted-monday")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        try {
            controller.create(malformedState).start().resume().visible()
            composeRule.waitForIdle()
            val activity = controller.get()
            assertEquals(today, activity.selectedDateState)
            assertEquals(todayMonday, activity.mondayState)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun copyScreenshotToDrawable(screenshotName: String, drawableName: String) {
        val src = File("build/screenshots/$screenshotName.png")
        val dst = File("src/main/res/drawable-xxxhdpi/$drawableName.png")
        dst.parentFile?.mkdirs()
        if (src.exists()) {
            Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

@Implements(PdfRenderer::class)
class TestShadowPdfRenderer {
    @RealObject
    private lateinit var realRenderer: PdfRenderer

    internal var pageSizes: List<Pair<Int, Int>> = emptyList()
    internal var closed: Boolean = false
    internal var pageOpen: Boolean = false

    @Implementation
    fun __constructor__(input: ParcelFileDescriptor) {
        if (Thread.currentThread() === Looper.getMainLooper().thread) {
            openedRendererOnMainThread.set(true)
        }
        val bytes = FileInputStream(input.fileDescriptor).use { it.readBytes() }
        val doc = try {
            PDDocument.load(bytes)
        } catch (e: Exception) {
            throw IOException("无法预览 PDF", e)
        }
        doc.use { pd ->
            val sizes = ArrayList<Pair<Int, Int>>(pd.numberOfPages)
            for (i in 0 until pd.numberOfPages) {
                val box = pd.getPage(i).mediaBox
                sizes.add(box.width.toInt().coerceAtLeast(1) to box.height.toInt().coerceAtLeast(1))
            }
            pageSizes = sizes
        }
        openedRenderers.incrementAndGet()
    }

    @Implementation
    fun getPageCount(): Int {
        if (closed) throw IllegalStateException("Already closed")
        return pageSizes.size
    }

    @Implementation
    fun openPage(index: Int): PdfRenderer.Page {
        synchronized(this) {
            if (closed) throw IllegalStateException("Already closed")
            if (pageOpen) throw IllegalStateException("Current page not closed")
            if (index < 0 || index >= pageSizes.size) {
                throw IndexOutOfBoundsException("Page $index out of bounds for ${pageSizes.size}")
            }
            pageOpen = true
        }
        val page = Shadow.newInstanceOf(PdfRenderer.Page::class.java)
        val shadowPage = Shadow.extract<TestShadowPdfRendererPage>(page)
        val (w, h) = pageSizes[index]
        shadowPage.init(this, index, w, h)
        return page
    }

    @Implementation
    fun close() {
        synchronized(this) {
            if (closed) return
            if (pageOpen) throw IllegalStateException("Current page not closed")
            closed = true
        }
        closedRenderers.incrementAndGet()
    }

    internal fun onPageClosed() {
        synchronized(this) {
            pageOpen = false
        }
    }

    companion object {
        val renderedBitmaps = CopyOnWriteArrayList<Bitmap>()
        val renderedOnMainThread = AtomicBoolean(false)
        val openedRendererOnMainThread = AtomicBoolean(false)
        val openedRenderers = AtomicInteger(0)
        val closedRenderers = AtomicInteger(0)
        val renderDelayMs = AtomicLong(0L)

        fun reset() {
            renderedBitmaps.clear()
            renderedOnMainThread.set(false)
            openedRendererOnMainThread.set(false)
            openedRenderers.set(0)
            closedRenderers.set(0)
            renderDelayMs.set(0L)
        }
    }
}

@Implements(PdfRenderer.Page::class)
class TestShadowPdfRendererPage {
    private var parent: TestShadowPdfRenderer? = null
    private var pageIndex: Int = 0
    private var pageWidth: Int = 595
    private var pageHeight: Int = 842
    private var closed: Boolean = false

    internal fun init(parent: TestShadowPdfRenderer, index: Int, width: Int, height: Int) {
        this.parent = parent
        this.pageIndex = index
        this.pageWidth = width
        this.pageHeight = height
        this.closed = false
    }

    @Implementation
    fun __constructor__(renderer: PdfRenderer) {
        // Skip native page creation
    }

    @Implementation
    fun getIndex(): Int = pageIndex

    @Implementation
    fun getWidth(): Int = pageWidth

    @Implementation
    fun getHeight(): Int = pageHeight

    @Implementation
    fun render(destination: Bitmap, destClip: Rect?, transform: Matrix?, renderMode: Int) {
        if (closed) throw IllegalStateException("Page already closed")
        if (Thread.currentThread() === Looper.getMainLooper().thread) {
            TestShadowPdfRenderer.renderedOnMainThread.set(true)
        }
        val delay = TestShadowPdfRenderer.renderDelayMs.get()
        if (delay > 0) Thread.sleep(delay)
        val canvas = Canvas(destination)
        val palette = intArrayOf(
            Color.rgb(225, 240, 255),
            Color.rgb(230, 252, 238),
            Color.rgb(255, 243, 224),
            Color.rgb(240, 236, 255),
            Color.rgb(254, 236, 236),
            Color.rgb(228, 250, 255)
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = palette[pageIndex % palette.size]
        canvas.drawRect(36f, 36f, destination.width - 36f, destination.height - 36f, paint)
        paint.color = Color.rgb(44, 82, 130)
        canvas.drawRect(72f, 72f, destination.width - 72f, 168f, paint)
        paint.color = Color.WHITE
        paint.textSize = 48f
        canvas.drawText("YIclass Schedule - Page ${pageIndex + 1}", 104f, 136f, paint)
        for (row in 0 until 6) {
            paint.color = Color.rgb(255, 255, 255)
            val top = 216f + row * 190f
            canvas.drawRect(72f, top, destination.width - 72f, top + 148f, paint)
            paint.color = Color.rgb(55, 65, 81)
            paint.textSize = 36f
            canvas.drawText("Course Slot ${row + 1} (Page ${pageIndex + 1})", 104f, top + 86f, paint)
        }
        TestShadowPdfRenderer.renderedBitmaps.add(destination)
    }

    @Implementation
    fun close() {
        if (!closed) {
            closed = true
            parent?.onPageClosed()
        }
    }
}
