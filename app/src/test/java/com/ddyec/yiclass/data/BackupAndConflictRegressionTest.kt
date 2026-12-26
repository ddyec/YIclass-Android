package com.ddyec.yiclass.data

import com.ddyec.yiclass.ai.AssistantClient
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Plan
import com.ddyec.yiclass.core.Schedule
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    private fun buildRawBackupJson(emptyItemCount: Int, trailingItemJson: String?): String {
        val sb = StringBuilder(emptyItemCount * 3 + 256)
        sb.append("{\"format\":\"yiclass-native\",\"version\":1,\"term\":\"2026-09-07\",")
        sb.append("\"zone\":\"Asia/Shanghai\",\"starts\":\"\",\"ends\":\"\",\"items\":[")
        for (i in 0 until emptyItemCount) {
            if (i > 0) sb.append(',')
            sb.append("{}")
        }
        if (trailingItemJson != null) {
            if (emptyItemCount > 0) sb.append(',')
            sb.append(trailingItemJson)
        }
        sb.append("]}")
        return sb.toString()
    }

    @Test
    fun backupDecodeFailsFastBeforeInvalidItemPastLimit() {
        val payload = buildRawBackupJson(5001, "{\"day\":\"not-an-int\"}")
        val ex = assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(payload)
        }
        assertEquals("备份条目过多", ex.message)
    }

    @Test
    fun backupDecodeRejects500kEmptyItemsWithoutExhaustingMemory() {
        val payload = buildRawBackupJson(500_000, null)
        val ex = assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(payload)
        }
        assertEquals("备份条目过多", ex.message)
    }

    @Test
    fun backupDecodeHandlesKeyOrderUnknownFieldsNullNonArrayItemsAndTrailingTokens() {
        val validItemJson =
            "{\"id\":\"item-1\",\"title\":\"数据结构\",\"type\":\"COURSE\"," +
                "\"day\":2,\"start\":510,\"end\":610,\"weeks\":\"1-16\",\"date\":\"\"," +
                "\"location\":\"A101\",\"teacher\":\"王老师\",\"notes\":\"\",\"color\":0," +
                "\"reminder\":15,\"done\":false,\"excludedDates\":[]}"
        val reordered =
            "{\"items\":[$validItemJson],\"unknownExtra\":{\"nested\":[1,2,3]}," +
                "\"zone\":\"Asia/Shanghai\",\"term\":\"2026-09-07\",\"version\":1," +
                "\"format\":\"yiclass-native\"}"
        val decoded = Backup.decode(reordered)
        assertEquals(1, decoded.items().size)
        assertEquals("数据结构", decoded.items()[0].title)
        assertEquals("2026-09-07", decoded.term())
        assertEquals("Asia/Shanghai", decoded.zone())

        val nullItems =
            "{\"format\":\"yiclass-native\",\"version\":1,\"term\":\"2026-09-07\"," +
                "\"zone\":\"Asia/Shanghai\",\"items\":null}"
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(nullItems)
        }

        val nonArrayItems =
            "{\"format\":\"yiclass-native\",\"version\":1,\"term\":\"2026-09-07\"," +
                "\"zone\":\"Asia/Shanghai\",\"items\":{}}"
        assertThrows(IllegalArgumentException::class.java) {
            Backup.decode(nonArrayItems)
        }

        val withTrailingToken = "$reordered {}"
        assertThrows(JsonSyntaxException::class.java) {
            Backup.decode(withTrailingToken)
        }
    }

    @Test
    fun assistantPlanDecodeFailsFastOnOversizedItemsAndOperations() {
        val oversizedItems = buildString(5005 * 3 + 64) {
            append("{\"message\":\"bulk\",\"items\":[")
            for (i in 0 until 5001) {
                if (i > 0) append(',')
                append("{}")
            }
            append(",{\"day\":\"not-an-int\"}]}")
        }
        val itemsEx = assertThrows(IllegalArgumentException::class.java) {
            AssistantClient.decodePlan(oversizedItems)
        }
        assertEquals("课程数量超过上限", itemsEx.message)

        val oversizedOps = buildString(105 * 3 + 64) {
            append("{\"message\":\"ops\",\"operations\":[")
            for (i in 0 until 101) {
                if (i > 0) append(',')
                append("{}")
            }
            append(",{\"item\":{\"day\":\"not-an-int\"}}]}")
        }
        val opsEx = assertThrows(IllegalArgumentException::class.java) {
            AssistantClient.decodePlan(oversizedOps)
        }
        assertEquals("一次最多修改100项", opsEx.message)

        val validPlanJson =
            "{\"extra\":[1,2],\"operations\":[{\"action\":\"delete\",\"id\":\"c1\",\"scopeDate\":\"\"}]," +
                "\"message\":\"已删除\"}"
        val plan = AssistantClient.decodePlan(validPlanJson)
        assertNotNull(plan)
        assertEquals("已删除", plan!!.message)
        assertEquals(1, plan.operations.size)
        assertEquals("delete", plan.operations[0].action)
        assertEquals("c1", plan.operations[0].id)
    }

    private fun buildBackupJsonWithTerm(term: String, items: List<Item>): String {
        val root = JsonObject()
        root.addProperty("format", "yiclass-native")
        root.addProperty("version", 1)
        root.addProperty("term", term)
        root.addProperty("zone", "Asia/Shanghai")
        root.addProperty("starts", "")
        root.addProperty("ends", "")
        root.add("items", Store.JSON.toJsonTree(items))
        return Store.JSON.toJson(root)
    }

    @Test
    fun backupDecodeEnforcesSupportedYearBoundsForTermAndItems() {
        val overlapA = Item().apply {
            title = "课程A"
            day = 1
            start = 510
            end = 605
            weeks = "1-16"
        }
        val overlapB = Item().apply {
            title = "课程B"
            day = 1
            start = 510
            end = 605
            weeks = "2-16"
        }

        val rejectedYears = listOf("+999999999-12-27", "-999999999-01-01", "1969-12-31", "1970-01-01", "2101-01-01")
        for (badTerm in rejectedYears) {
            assertThrows(
                "Expected IllegalArgumentException for term=$badTerm",
                IllegalArgumentException::class.java
            ) {
                Backup.decode(buildBackupJsonWithTerm(badTerm, listOf(overlapA, overlapB)))
            }
        }

        for (badDate in listOf("+999999999-12-27", "-999999999-01-01", "1969-12-31", "2101-01-01")) {
            val badItemDate = Item().apply {
                title = "极端日期日程"
                date = badDate
            }
            assertThrows(IllegalArgumentException::class.java) {
                Backup.decode(buildBackupJson(listOf(badItemDate)))
            }

            val badExcluded = Item().apply {
                title = "极端例外日期"
                excludedDates.add(badDate)
            }
            assertThrows(IllegalArgumentException::class.java) {
                Backup.decode(buildBackupJson(listOf(badExcluded)))
            }
        }

        val minBoundary = Backup.decode(buildBackupJsonWithTerm("1970-01-05", listOf(overlapA, overlapB)))
        assertEquals("1970-01-05", minBoundary.term())
        assertEquals(1, Schedule.conflicts(minBoundary.items(), LocalDate.parse(minBoundary.term())).size)

        val maxBoundary = Backup.decode(buildBackupJsonWithTerm("2100-12-27", listOf(overlapA, overlapB)))
        assertEquals("2100-12-27", maxBoundary.term())
        assertEquals(1, Schedule.conflicts(maxBoundary.items(), LocalDate.parse(maxBoundary.term())).size)
    }

    @Test
    fun settingsTermFallsBackOnCorruptedOrOutOfRangePersistedTerm() {
        val settings = Settings(RuntimeEnvironment.getApplication())
        val expectedFallback = LocalDate.now().with(java.time.DayOfWeek.MONDAY)

        for (bad in listOf("+999999999-12-27", "-999999999-01-01", "1969-12-31", "2101-01-01", "not-a-date", "")) {
            settings.put("term", bad)
            assertEquals("Expected fallback for persisted term=$bad", expectedFallback, settings.term())
        }

        settings.put("term", "1970-01-05")
        assertEquals(LocalDate.of(1970, 1, 5), settings.term())

        settings.put("term", "2100-12-27")
        assertEquals(LocalDate.of(2100, 12, 27), settings.term())
    }

    @Test
    fun backupDecodeRejectsOutOfRangeItemAndExcludedDates() {
        val term = LocalDate.of(2026, 9, 7)
        val overflowDate = term.plusDays(4294967296L * 7L).toString() // +82316574-01-24
        val badDates = listOf(overflowDate, "+999999999-01-01", "1969-12-31", "2101-01-01")
        for (badDate in badDates) {
            val datedItem = Item().apply {
                title = "异常日期日程"
                type = "EVENT"
                date = badDate
            }
            assertThrows(IllegalArgumentException::class.java) {
                Backup.decode(buildBackupJson(listOf(datedItem)))
            }

            val excludedItem = Item().apply {
                title = "异常例外日期课程"
                excludedDates.add(badDate)
            }
            assertThrows(IllegalArgumentException::class.java) {
                Backup.decode(buildBackupJson(listOf(excludedItem)))
            }
        }
    }

    @Test
    fun datePickerInitialMillisFallsBackSafelyForExtremeOrOutOfRangeDates() {
        val selectedDate = LocalDate.of(2026, 9, 7)
        val expectedFallbackMillis =
            selectedDate.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()

        assertEquals(
            LocalDate.of(2026, 10, 1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
            com.ddyec.yiclass.ui.sheets.resolveDatePickerInitialMillis("2026-10-01", selectedDate)
        )
        assertEquals(
            expectedFallbackMillis,
            com.ddyec.yiclass.ui.sheets.resolveDatePickerInitialMillis("+999999999-01-01", selectedDate)
        )
        assertEquals(
            expectedFallbackMillis,
            com.ddyec.yiclass.ui.sheets.resolveDatePickerInitialMillis("+82316574-01-24", selectedDate)
        )
        assertEquals(
            expectedFallbackMillis,
            com.ddyec.yiclass.ui.sheets.resolveDatePickerInitialMillis("1969-12-31", selectedDate)
        )
        assertEquals(
            expectedFallbackMillis,
            com.ddyec.yiclass.ui.sheets.resolveDatePickerInitialMillis("2101-01-01", selectedDate)
        )
        assertEquals(
            expectedFallbackMillis,
            com.ddyec.yiclass.ui.sheets.resolveDatePickerInitialMillis("not-a-date", selectedDate)
        )
    }
}
