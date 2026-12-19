package com.ddyec.yiclass.data

import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Plan
import com.ddyec.yiclass.core.Schedule
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupAndConflictRegressionTest {

    @Before
    fun setup() {
        val ctx = RuntimeEnvironment.getApplication()
        File(ctx.filesDir, "assistant-history.json").delete()
    }

    private fun buildBackupJson(items: List<Item>): String {
        val root = JsonObject()
        root.addProperty("format", "yiclass-native")
        root.addProperty("version", 1)
        root.addProperty("term", "2026-09-07")
        root.addProperty("zone", "Asia/Shanghai")
        root.addProperty("starts", "")
        root.addProperty("ends", "")
        root.add("items", Store.JSON.toJsonTree(items))
        return Store.JSON.toJson(root)
    }

    private fun makeOverlappingItems(count: Int): List<Item> =
        (0 until count).map { idx ->
            Item().apply {
                title = "重叠课程$idx"
                day = 1
                start = 510
                end = 610
                weeks = "1-20"
            }
        }

    @Test
    fun overlappingItemsThroughBackupDecodePlanPreviewAndConflictsAreBoundedAndFast() {
        val items = makeOverlappingItems(1000)
        val decoded = Backup.decode(buildBackupJson(items))
        val plan = Plan().apply { this.items = decoded.items() }
        val term = LocalDate.of(2026, 9, 7)
        val previewed = plan.preview(emptyList(), term)

        val t0 = System.nanoTime()
        val conflicts = Schedule.conflicts(previewed, term)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

        assertTrue("Expected <= 100 conflicts, got ${conflicts.size}", conflicts.size <= Schedule.MAX_CONFLICTS)
        assertEquals(Schedule.MAX_CONFLICTS, conflicts.size)
        assertTrue("Expected < 200ms, took ${elapsedMs}ms", elapsedMs < 200)
    }

    @Test
    fun backupDecodeRejectsHugeWeeksString() {
        val hugeWeeks = Item().apply {
            title = "恶意周次"
            weeks = java.lang.String.join(",", Collections.nCopies(50000, "1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(buildBackupJson(listOf(hugeWeeks)))
        }
    }

    @Test
    fun backupDecodeRejectsOversizedFieldsAndExcludedDates() {
        val oversizedLocation = Item().apply {
            title = "超长地点"
            location = "A".repeat(Item.MAX_LOCATION_LENGTH + 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(buildBackupJson(listOf(oversizedLocation)))
        }

        val oversizedExcluded = Item().apply {
            title = "超多例外日期"
            val base = LocalDate.of(2026, 9, 7)
            for (i in 0..Item.MAX_EXCLUDED_DATES) {
                excludedDates.add(base.plusDays(i.toLong()).toString())
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(buildBackupJson(listOf(oversizedExcluded)))
        }
    }

    @Test
    fun assistantHistoryStoreCapsPersistedConflicts() {
        val store = AssistantHistoryStore(RuntimeEnvironment.getApplication())
        val conv = AssistantHistoryStore.Conversation().apply {
            title = "冲突测试"
            val msg = AssistantHistoryStore.Message("assistant", "已更新").apply {
                conflicts = (0 until 500).map { "2026-09-07：课程$it 与 课程B 时间冲突" }.toMutableList()
            }
            messages.add(msg)
        }
        store.saveConversation(conv)

        val loaded = store.load()
        assertEquals(1, loaded.conversations.size)
        assertEquals(Schedule.MAX_CONFLICTS, loaded.conversations[0].messages[0].conflicts.size)
    }
}
