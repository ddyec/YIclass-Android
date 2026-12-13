package com.ddyec.yiclass.ui

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.UUID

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

            composeRule.onRoot().performTouchInput { swipeLeft() }
            composeRule.onRoot().performTouchInput { swipeUp() }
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
                composeRule.onRoot().performTouchInput { swipeUp() }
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
            captureActivity(scenario, 412, 915, "v3-assistant-light")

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
            captureActivity(scenario, 412, 915, "v3-assistant-chat-light")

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
            captureActivity(scenario, 360, 800, "v3-assistant-dark")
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

    private fun copyScreenshotToDrawable(screenshotName: String, drawableName: String) {
        val src = File("build/screenshots/$screenshotName.png")
        val dst = File("src/main/res/drawable-xxxhdpi/$drawableName.png")
        dst.parentFile?.mkdirs()
        if (src.exists()) {
            Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
