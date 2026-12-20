package com.ddyec.yiclass.ai

import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Plan
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantClientCompactionTest {

    private fun buildCourse(index: Int): Item = Item().apply {
        id = String.format("course-%02d-0000-0000-0000-0000000000%02d", index, index)
        title = "高等数学$index"
        type = "COURSE"
        day = (index % 5) + 1
        start = 510 + (index % 4) * 120
        end = start + 100
        weeks = "1-16"
        location = "博知楼_${100 + index}"
        teacher = "张老师"
        notes = ""
        date = ""
        color = 0
        reminder = 15
        done = false
        excludedDates = HashSet()
    }

    private fun buildPastCompletedEvent(index: Int, today: LocalDate): Item = Item().apply {
        id = String.format("event-%03d-0000-0000-0000-00000000%04d", index, index)
        title = "历史会议$index"
        type = "EVENT"
        date = today.minusDays(10L + index).toString()
        day = LocalDate.parse(date).dayOfWeek.value
        start = 840
        end = 900
        weeks = "1-20"
        location = "会议室_${index % 10}"
        teacher = ""
        notes = ""
        color = 0
        reminder = 15
        done = true
        excludedDates = HashSet()
    }

    private class CapturingHttpURLConnection(
        rawUrl: String,
        private val responseJson: String,
        private val onWriteChunk: (() -> Unit)? = null
    ) : HttpURLConnection(URI.create(rawUrl).toURL()) {
        val capturedOutput = ByteArrayOutputStream()
        val writeCalls = AtomicInteger(0)
        val chunkedStreamingEnabled = AtomicBoolean(false)
        val disconnected = AtomicBoolean(false)

        override fun setChunkedStreamingMode(chunklen: Int) {
            chunkedStreamingEnabled.set(true)
            super.setChunkedStreamingMode(chunklen)
        }

        override fun getOutputStream(): OutputStream {
            return object : OutputStream() {
                override fun write(b: Int) {
                    writeCalls.incrementAndGet()
                    onWriteChunk?.invoke()
                    capturedOutput.write(b)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    writeCalls.incrementAndGet()
                    onWriteChunk?.invoke()
                    capturedOutput.write(b, off, len)
                }
            }
        }

        override fun getResponseCode(): Int = 200

        override fun getInputStream(): InputStream {
            return ByteArrayInputStream(responseJson.toByteArray(StandardCharsets.UTF_8))
        }

        override fun disconnect() {
            disconnected.set(true)
        }

        override fun usingProxy(): Boolean = false

        override fun connect() = Unit
    }

    @Test
    fun benchmark50ActiveCoursesAnd300PastCompletedEventsReducesPayloadByAtLeast89Percent() {
        val today = LocalDate.of(2026, 10, 15)
        val allItems = ArrayList<Item>(350)
        for (i in 1..50) {
            allItems.add(buildCourse(i))
        }
        for (i in 1..300) {
            allItems.add(buildPastCompletedEvent(i, today))
        }

        val baselineBytes = Store.JSON.toJson(allItems).toByteArray(StandardCharsets.UTF_8).size
        val projection = AssistantClient.projectSchedule(allItems, "我这周二有什么课？", today)
        val compactBytes = Store.JSON.toJson(projection.items()).toByteArray(StandardCharsets.UTF_8).size
        val reductionRatio = 1.0 - (compactBytes.toDouble() / baselineBytes.toDouble())

        println(
            "Schedule payload benchmark: baseline=${baselineBytes}B, compact=${compactBytes}B, " +
                "reduction=${"%.1f".format(reductionRatio * 100)}%, omitted=${projection.omittedCount()}"
        )

        assertEquals(50, projection.items().size())
        assertEquals(300, projection.omittedCount())
        assertTrue("Expected baseline > 75,000 bytes, got $baselineBytes", baselineBytes > 75_000)
        assertTrue("Expected compact payload <= 9,251 bytes, got $compactBytes", compactBytes <= 9_251)
        assertTrue(
            "Expected at least 89% reduction, got ${"%.2f".format(reductionRatio * 100)}%",
            reductionRatio >= 0.89
        )
    }

    @Test
    fun compactItemOmitsDefaultFieldsAndPreservesNonDefaultFieldsVerbatim() {
        val defaultItem = Item().apply {
            id = "item-default"
            title = "线性代数"
            type = "COURSE"
            day = 2
            start = 510
            end = 610
            weeks = "1-16"
            location = ""
            teacher = ""
            notes = ""
            date = ""
            color = 0
            reminder = 15
            done = false
            excludedDates = HashSet()
        }

        val compactDefault = AssistantClient.compactItem(defaultItem)
        assertEquals("item-default", compactDefault.get("id").asString)
        assertEquals("线性代数", compactDefault.get("title").asString)
        assertEquals("COURSE", compactDefault.get("type").asString)
        assertEquals(2, compactDefault.get("day").asInt)
        assertEquals(510, compactDefault.get("start").asInt)
        assertEquals(610, compactDefault.get("end").asInt)
        assertEquals("1-16", compactDefault.get("weeks").asString)
        assertFalse("Empty location must be omitted", compactDefault.has("location"))
        assertFalse("Empty teacher must be omitted", compactDefault.has("teacher"))
        assertFalse("Empty notes must be omitted", compactDefault.has("notes"))
        assertFalse("Empty date must be omitted", compactDefault.has("date"))
        assertFalse("Empty excludedDates must be omitted", compactDefault.has("excludedDates"))
        assertFalse("Default done=false must be omitted", compactDefault.has("done"))
        assertFalse("Default color=0 must be omitted", compactDefault.has("color"))
        assertFalse("Default reminder=15 must be omitted", compactDefault.has("reminder"))

        val customItem = Item().apply {
            id = "item-custom"
            title = "期中考试"
            type = "EVENT"
            day = 5
            start = 840
            end = 960
            weeks = "1-20"
            location = "致明楼_305"
            teacher = "王老师"
            notes = "带计算器"
            date = "2026-10-20"
            color = 4
            reminder = 30
            done = true
            excludedDates = hashSetOf("2026-10-27", "2026-10-20")
        }

        val compactCustom = AssistantClient.compactItem(customItem)
        assertEquals("item-custom", compactCustom.get("id").asString)
        assertEquals("期中考试", compactCustom.get("title").asString)
        assertEquals("EVENT", compactCustom.get("type").asString)
        assertEquals(5, compactCustom.get("day").asInt)
        assertEquals(840, compactCustom.get("start").asInt)
        assertEquals(960, compactCustom.get("end").asInt)
        assertEquals("1-20", compactCustom.get("weeks").asString)
        assertEquals("致明楼_305", compactCustom.get("location").asString)
        assertEquals("王老师", compactCustom.get("teacher").asString)
        assertEquals("带计算器", compactCustom.get("notes").asString)
        assertEquals("2026-10-20", compactCustom.get("date").asString)
        assertEquals(4, compactCustom.get("color").asInt)
        assertEquals(30, compactCustom.get("reminder").asInt)
        assertTrue(compactCustom.get("done").asBoolean)
        val excluded = compactCustom.getAsJsonArray("excludedDates")
        assertNotNull(excluded)
        assertEquals(2, excluded.size())
        assertEquals("2026-10-20", excluded.get(0).asString)
        assertEquals("2026-10-27", excluded.get(1).asString)
    }

    @Test
    fun activeFilterOmitsInactiveItemsByDefaultAndIncludesThemForHistoricalOrClearPrompts() {
        val settings = Settings(RuntimeEnvironment.getApplication())
        settings.put("endpoint", "https://api.deepseek.com")
        settings.put("term", "2026-08-31")
        val today = LocalDate.now(settings.zone())

        val activeCourse = buildCourse(1)
        val recentEvent = Item().apply {
            id = "recent-event"
            title = "近期讨论"
            type = "EVENT"
            date = today.minusDays(3).toString()
            day = LocalDate.parse(date).dayOfWeek.value
            start = 600
            end = 660
            done = false
        }
        val upcomingEvent = Item().apply {
            id = "upcoming-event"
            title = "下周汇报"
            type = "EVENT"
            date = today.plusDays(4).toString()
            day = LocalDate.parse(date).dayOfWeek.value
            start = 900
            end = 960
            done = false
        }
        val oldEvent = Item().apply {
            id = "old-event"
            title = "上月讲座"
            type = "EVENT"
            date = today.minusDays(20).toString()
            day = LocalDate.parse(date).dayOfWeek.value
            start = 840
            end = 900
            done = false
        }
        val completedCourse = buildCourse(2).apply {
            id = "done-course"
            title = "已结课选修"
            done = true
        }
        val allItems = listOf(activeCourse, recentEvent, upcomingEvent, oldEvent, completedCourse)
        val snapshot = Store.Snapshot(1, allItems)
        val okResponse = """{"choices":[{"message":{"content":"{\"message\":\"好的\",\"operations\":[]}"}}]}"""

        // 1. Standard current-week prompt: omits oldEvent and completedCourse, includes omitted-count note
        lateinit var standardConn: CapturingHttpURLConnection
        val standardClient = AssistantClient { url ->
            standardConn = CapturingHttpURLConnection(url, okResponse)
            standardConn
        }
        val standardPlan = standardClient.propose("我这周有什么安排？", snapshot, settings, "sk-test", emptyList())
        assertEquals("好的", standardPlan.message)

        val standardBody = JsonParser.parseString(
            standardConn.capturedOutput.toString(StandardCharsets.UTF_8.name())
        ).asJsonObject
        val standardMessages = standardBody.getAsJsonArray("messages")
        val standardUserPrompt = standardMessages.get(standardMessages.size() - 1).asJsonObject.get("content").asString
        assertTrue(standardUserPrompt.contains("高等数学1"))
        assertTrue(standardUserPrompt.contains("近期讨论"))
        assertTrue(standardUserPrompt.contains("下周汇报"))
        assertFalse("Old single-date event should be omitted by default", standardUserPrompt.contains("上月讲座"))
        assertFalse("Completed item should be omitted by default", standardUserPrompt.contains("已结课选修"))
        assertTrue("Prompt should include omitted-count note", standardUserPrompt.contains("已省略 2 项"))

        // 2. Historical / completed prompt: includes all items in compact form and no omitted-count note
        lateinit var historyConn: CapturingHttpURLConnection
        val historyClient = AssistantClient { url ->
            historyConn = CapturingHttpURLConnection(url, okResponse)
            historyConn
        }
        historyClient.propose("帮我查看已完成和历史日程", snapshot, settings, "sk-test", emptyList())
        val historyBody = JsonParser.parseString(
            historyConn.capturedOutput.toString(StandardCharsets.UTF_8.name())
        ).asJsonObject
        val historyMessages = historyBody.getAsJsonArray("messages")
        val historyUserPrompt = historyMessages.get(historyMessages.size() - 1).asJsonObject.get("content").asString
        assertTrue(historyUserPrompt.contains("上月讲座"))
        assertTrue(historyUserPrompt.contains("已结课选修"))
        assertTrue(historyUserPrompt.contains("\"done\":true"))
        assertFalse("Full projection should not include omitted-count note", historyUserPrompt.contains("已省略"))
        assertFalse("Compact projection should still omit default reminder=15", historyUserPrompt.contains("\"reminder\":15"))

        // 3. Explicit past date prompt also bypasses filter
        val pastDate = today.minusDays(20).toString()
        assertTrue(AssistantClient.requiresAllItems("查一下 $pastDate 有什么事", today))
        assertTrue(AssistantClient.requiresAllItems("清空全部课表", today))
        assertFalse(AssistantClient.requiresAllItems("帮我把周三的课调到周四", today))
    }

    @Test
    fun assistantHistorySummaryAndLegacyPlanCompactionStayUnder1000Bytes() {
        val plan = Plan().apply {
            message = "已为您批量添加 20 门新学期课程安排。"
            operations = ArrayList()
        }
        val summaryLines = ArrayList<String>()
        for (i in 1..20) {
            val item = buildCourse(i)
            val op = Plan.Operation().apply {
                action = "add"
                id = ""
                scopeDate = ""
                this.item = item
            }
            plan.operations.add(op)
            summaryLines.add("＋ 新增：${item.title} · 周一 1-16 08:30–10:10 · ${item.location}")
        }

        val rawPlanJson = Store.JSON.toJson(plan)
        val rawBytes = rawPlanJson.toByteArray(StandardCharsets.UTF_8).size
        val compactSummary = AssistantClient.formatAssistantHistorySummary(plan.message, summaryLines)
        val compactBytes = compactSummary.toByteArray(StandardCharsets.UTF_8).size

        assertTrue("Expected raw 20-op Plan JSON > 5,000 bytes, got $rawBytes", rawBytes > 5_000)
        assertTrue("Expected compact summary < 1,000 bytes, got $compactBytes", compactBytes < 1_000)
        assertTrue(compactSummary.contains("已为您批量添加 20 门新学期课程安排"))
        assertTrue(compactSummary.contains("共 20 项"))

        // Verify AssistantClient compacts legacy raw Plan JSON turns in outbound request history
        val settings = Settings(RuntimeEnvironment.getApplication())
        settings.put("endpoint", "https://api.deepseek.com")
        settings.put("term", "2026-08-31")
        val okResponse = """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""
        lateinit var conn: CapturingHttpURLConnection
        val client = AssistantClient { url ->
            conn = CapturingHttpURLConnection(url, okResponse)
            conn
        }

        val legacyHistory = listOf(
            AssistantClient.Turn("user", "请导入全部课程"),
            AssistantClient.Turn("assistant", rawPlanJson)
        )
        client.propose("把高等数学1改到周五", Store.Snapshot(1, listOf(buildCourse(1))), settings, "sk-test", legacyHistory)

        val body = JsonParser.parseString(
            conn.capturedOutput.toString(StandardCharsets.UTF_8.name())
        ).asJsonObject
        val messages = body.getAsJsonArray("messages")
        val replayedAssistant = messages.get(2).asJsonObject.get("content").asString
        val replayedBytes = replayedAssistant.toByteArray(StandardCharsets.UTF_8).size
        assertTrue("Legacy raw Plan turn must be compacted under 1,000 bytes, got $replayedBytes", replayedBytes < 1_000)
        assertFalse("Legacy raw Plan turn must not replay raw JSON operations", replayedAssistant.contains("\"operations\""))
        assertTrue(replayedAssistant.contains("已为您批量添加 20 门新学期课程安排"))
    }

    @Test
    fun proposeStreamsUtf8JsonDirectlyWithoutChunkedEncodingAndPreservesCancellation() {
        val settings = Settings(RuntimeEnvironment.getApplication())
        settings.put("endpoint", "https://api.deepseek.com")
        settings.put("term", "2026-08-31")
        val okResponse = """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""

        // 1. Verify streamed UTF-8 JSON with multi-byte CJK + large attachment without chunked mode
        lateinit var conn: CapturingHttpURLConnection
        val client = AssistantClient { url ->
            conn = CapturingHttpURLConnection(url, okResponse)
            conn
        }
        val largeAttachment = AssistantClient.Attachment(
            "课表通知.txt",
            "text/plain",
            null,
            "课程安排通知：".repeat(2_000)
        )
        val plan = client.propose(
            "帮我整理这份课表",
            largeAttachment,
            Store.Snapshot(1, listOf(buildCourse(1))),
            settings,
            "sk-test",
            emptyList()
        )
        assertEquals("ok", plan.message)
        assertFalse("Chunked streaming must not be enabled by default", conn.chunkedStreamingEnabled.get())
        assertTrue(
            "Expected buffered streaming to perform multiple writes for large payload, got ${conn.writeCalls.get()}",
            conn.writeCalls.get() > 1
        )
        val parsed = JsonParser.parseString(
            conn.capturedOutput.toString(StandardCharsets.UTF_8.name())
        ).asJsonObject
        assertEquals("json_object", parsed.getAsJsonObject("response_format").get("type").asString)
        assertTrue(parsed.getAsJsonArray("messages").size() >= 2)

        // 2. Verify cancellation during streaming write propagates IOException cleanly
        lateinit var cancellingClient: AssistantClient
        cancellingClient = AssistantClient { url ->
            CapturingHttpURLConnection(url, okResponse) {
                cancellingClient.cancel()
                throw IOException("socket closed on cancel")
            }
        }
        var thrown: Throwable? = null
        try {
            cancellingClient.propose(
                "测试流式写入取消",
                largeAttachment,
                Store.Snapshot(1, listOf(buildCourse(1))),
                settings,
                "sk-test",
                emptyList()
            )
        } catch (t: Throwable) {
            thrown = t
        }
        assertNotNull("Expected IOException when cancelled during streaming write", thrown)
        assertTrue("Expected IOException, got ${thrown?.javaClass?.name}", thrown is IOException)
    }
}
