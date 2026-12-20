package com.ddyec.yiclass.data

import android.appwidget.AppWidgetManager
import android.content.ContentValues
import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.R
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.reminder.Reminders
import com.ddyec.yiclass.ui.MainActivity
import com.ddyec.yiclass.ui.sheets.CourseEditorSheetContent
import com.ddyec.yiclass.ui.theme.YIClassTheme
import com.ddyec.yiclass.widget.AgendaWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
class StoreAndBackupSanitizationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
    }

    private fun backupPayload(titleJson: String, locationJson: String = ""): String =
        "{\"format\":\"yiclass-native\",\"version\":1,\"term\":\"2026-09-07\"," +
            "\"zone\":\"Asia/Shanghai\",\"starts\":\"\",\"ends\":\"\"," +
            "\"items\":[{\"id\":\"test-1\",\"title\":\"$titleJson\",\"type\":\"COURSE\"," +
            "\"day\":1,\"start\":510,\"end\":555,\"weeks\":\"1-16\",\"date\":\"\"," +
            "\"location\":\"$locationJson\",\"teacher\":\"\",\"notes\":\"\",\"color\":0," +
            "\"reminder\":15,\"done\":false,\"excludedDates\":[]}]}"

    private fun validItem(id: String = "valid-1", title: String = "高等数学"): Item =
        Item().apply {
            this.id = id
            this.title = title
            day = 1
            start = 510
            end = 555
            weeks = "1-16"
            location = "致明楼_201"
            teacher = "赵老师"
            notes = ""
        }

    @Test
    fun backupDecodeRejectsSymbolOnlyTitlesAndPreservesMixedTitles() {
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(backupPayload("\\u2605"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(backupPayload("\\uFEFF"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(backupPayload("  \\u2605\\uFEFF  "))
        }

        val decoded = Backup.decode(backupPayload("\\u2605 高等数学", "\\u25C6 致明楼_201"))
        assertEquals(1, decoded.items().size)
        assertEquals("高等数学", decoded.items()[0].title)
        assertEquals("致明楼_201", decoded.items()[0].location)
    }

    @Test
    fun storeReplaceRejectsSymbolOnlyTitlesTransactionallyAndNormalizesValidTitles() {
        Store(context).use { store ->
            // Seed one valid item so we can verify failed replace leaves existing rows & revision intact.
            store.replace(0L, listOf(validItem("seed-1", "普通化学")))
            val before = store.snapshot()
            assertEquals(1L, before.revision())
            assertEquals(1, before.items().size)

            for (badTitle in listOf("\u2605", "\uFEFF", " \u2605\uFEFF ")) {
                val bad = validItem("bad-1", badTitle)
                assertThrows(IllegalArgumentException::class.java) {
                    store.replace(before.revision(), listOf(bad))
                }
            }

            val afterFailed = store.snapshot()
            assertEquals(1L, afterFailed.revision())
            assertEquals(1, afterFailed.items().size)
            assertEquals("普通化学", afterFailed.items()[0].title)

            // Valid mixed title normalizes cleanly and persists.
            val mixed = validItem("mixed-1", "★ 高等数学").apply {
                location = "◆ 致明楼_501"
                teacher = "\uFEFF 李老师"
                notes = "☆ 预习第一章"
            }
            store.replace(afterFailed.revision(), listOf(mixed))
            val afterSuccess = store.snapshot()
            assertEquals(2L, afterSuccess.revision())
            assertEquals(1, afterSuccess.items().size)
            assertEquals("高等数学", afterSuccess.items()[0].title)
            assertEquals("致明楼_501", afterSuccess.items()[0].location)
            assertEquals("李老师", afterSuccess.items()[0].teacher)
            assertEquals("预习第一章", afterSuccess.items()[0].notes)
        }
    }

    @Test
    fun legacyCorruptRowsDoNotCrashSnapshotMainActivityRemindersOrWidget() {
        val settings = Settings(context)
        settings.put("term", "2026-09-07")

        Store(context).use { store ->
            // Initialize schema and insert one valid item.
            store.replace(0L, listOf(validItem("valid-1", "大学英语")))

            // Manually inject corrupt rows directly into SQLite (schema v2 after PR #14).
            val db = store.writableDatabase
            assertEquals(2, db.version)
            val corruptRows = listOf(
                "legacy-star" to "{\"id\":\"legacy-star\",\"title\":\"\\u2605\",\"type\":\"COURSE\",\"day\":1,\"start\":510,\"end\":555,\"weeks\":\"1-16\",\"date\":\"\",\"location\":\"\",\"teacher\":\"\",\"notes\":\"\",\"color\":0,\"reminder\":15,\"done\":false,\"excludedDates\":[]}",
                "legacy-bom" to "{\"id\":\"legacy-bom\",\"title\":\"\\uFEFF\",\"type\":\"COURSE\",\"day\":1,\"start\":510,\"end\":555,\"weeks\":\"1-16\",\"date\":\"\",\"location\":\"\",\"teacher\":\"\",\"notes\":\"\",\"color\":0,\"reminder\":15,\"done\":false,\"excludedDates\":[]}",
                "legacy-malformed-json" to "{not valid json",
                "legacy-null-json" to "null"
            )
            for ((id, payload) in corruptRows) {
                val cv = ContentValues().apply {
                    put("id", id)
                    put("payload", payload)
                }
                db.insertOrThrow("items", null, cv)
            }

            // Store.snapshot() must skip corrupt rows and preserve the valid row.
            val snap = store.snapshot()
            assertEquals(1, snap.items().size)
            assertEquals("大学英语", snap.items()[0].title)
        }

        // Reminders.refresh() and AgendaWidget.updateAt() must recover cleanly.
        Reminders.refresh(context)
        val widgets = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val widgetId = widgets.createWidget(AgendaWidget::class.java, R.layout.agenda_widget)
        val widgetExecutor: Executor = ReflectionHelpers.getStaticField(AgendaWidget::class.java, "widgetExecutor")
        val widgetLatch = CountDownLatch(1)
        widgetExecutor.execute { widgetLatch.countDown() }
        assertTrue("widgetExecutor timed out", widgetLatch.await(5, TimeUnit.SECONDS))
        AgendaWidget.updateAt(
            context,
            AppWidgetManager.getInstance(context),
            intArrayOf(widgetId),
            ZonedDateTime.of(2026, 9, 7, 8, 40, 0, 0, settings.zone())
        )
        assertNotNull(widgets.getViewFor(widgetId))

        // MainActivity.onCreate() + async storage sync must not crash and must load the valid row.
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val latch = CountDownLatch(1)
            scenario.onActivity { a ->
                a.storageExecutor.execute { latch.countDown() }
            }
            assertTrue("storageExecutor timed out", latch.await(5, TimeUnit.SECONDS))
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(1, a.itemsState.size)
                assertEquals("大学英语", a.itemsState[0].title)
            }
        }
    }

    @Test
    fun courseEditorRejectsSymbolOnlyTitleAndNormalizesMixedTitle() {
        var saved: Item? = null
        var lastError: String? = null

        composeRule.setContent {
            YIClassTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CourseEditorSheetContent(
                        original = null,
                        occurrenceDate = null,
                        initialEvent = false,
                        selectedDate = LocalDate.of(2026, 9, 7),
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        onSave = { saved = it },
                        onCancel = {},
                        onError = { lastError = it }
                    )
                }
            }
        }

        // 1. Symbol-only title is rejected with an inline validation error (not detached AlertDialog).
        composeRule.onNodeWithText("名称").performScrollTo().performTextReplacement("\u2605")
        composeRule.onNodeWithText("保存").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNull("Symbol-only title must not be saved", saved)
        assertNull("Form validation should stay inline instead of calling onError", lastError)
        composeRule.onNodeWithText("请填写课程或日程名称").assertExists()

        // 2. Mixed decorative symbol + normal text is normalized cleanly and saved.
        lastError = null
        composeRule.onNodeWithText("名称").performScrollTo().performTextReplacement("★ 高等数学")
        composeRule.onNodeWithText("保存").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNull("Unexpected validation error: $lastError", lastError)
        assertNotNull("Expected sanitized item to be saved", saved)
        assertEquals("高等数学", saved!!.title)
    }
}
