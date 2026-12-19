package com.ddyec.yiclass.ui

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.ui.agenda.FocusProgressCard
import com.ddyec.yiclass.ui.schedule.GridCourseCard
import com.ddyec.yiclass.ui.schedule.TimelineEntryRow
import com.ddyec.yiclass.ui.schedule.WeekGridStage
import com.ddyec.yiclass.ui.sheets.PdfReaderSheetContent
import com.ddyec.yiclass.ui.theme.YIClassTheme
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessibilityComponentsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        PDFBoxResourceLoader.init(context)
    }

    private fun sampleItem(
        title: String = "高等数学",
        day: Int = 1,
        start: Int = 510,
        end: Int = 610,
        location: String = "致明楼_201",
        teacher: String = "赵老师",
        done: Boolean = false,
        color: Int = 1
    ): Item = Item().apply {
        this.title = title
        this.day = day
        this.weeks = "1-18"
        this.start = start
        this.end = end
        this.location = location
        this.teacher = teacher
        this.done = done
        this.color = color
    }

    private fun waitUntil(timeoutMs: Long = 10_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            if (condition()) return
            Thread.sleep(25L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
        assertTrue("Condition not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun focusProgressCardExposesMaterial3ProgressSemanticsAndMergedTextInLightAndDark() {
        val next = sampleItem(title = "提交实验报告", start = 900, end = 960).apply { type = "EVENT" }
        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(modifier = Modifier.padding(16.dp)) {
                    FocusProgressCard(
                        total = 4,
                        completed = 2,
                        nextEvent = next,
                        onAddEvent = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val progressNode = composeRule.onNode(
            hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f))
        )
        progressNode.assertExists()
        progressNode.assert(hasContentDescription("已完成 2 项", substring = true))
        progressNode.assert(hasContentDescription("共 4 项", substring = true))
        progressNode.assert(hasContentDescription("50%", substring = true))
        progressNode.assert(hasText("2/4"))
        progressNode.assert(hasText("已完成"))
    }

    @Test
    fun focusProgressCardHandlesZeroTotalAndDarkTheme() {
        composeRule.setContent {
            YIClassTheme(themeMode = 2, dynamicColor = false, accentPresetId = 1) {
                FocusProgressCard(
                    total = 0,
                    completed = 0,
                    nextEvent = null,
                    onAddEvent = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0f, 0f..1f)))
            .assertExists()
            .assert(hasContentDescription("已完成 0 项，共 0 项，完成率 0%", substring = true))
    }

    @Test
    fun gridCourseCardMergesSemanticsAndExposesExplicitLiveConflictDoneStates() {
        val liveConflict = sampleItem(title = "大学英语", location = "致明楼_501", done = false)
        val completed = sampleItem(title = "普通化学", location = "启真楼_302", done = true)
        var clicked = 0

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(modifier = Modifier.padding(8.dp)) {
                    GridCourseCard(
                        item = liveConflict,
                        dayLabel = "周一 11月9日",
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        conflict = true,
                        live = true,
                        cardHeight = 96.dp,
                        modifier = Modifier.width(64.dp).height(96.dp),
                        onClick = { clicked++ }
                    )
                    GridCourseCard(
                        item = completed,
                        dayLabel = "周二 11月10日",
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        conflict = false,
                        live = false,
                        cardHeight = 96.dp,
                        modifier = Modifier.width(64.dp).height(96.dp),
                        onClick = { clicked++ }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Exactly two focusable clickable course cards (no extra focus stops)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(2)

        val liveConflictNode = composeRule.onNode(hasContentDescription("大学英语", substring = true))
        liveConflictNode.assertExists()
        liveConflictNode.assert(hasContentDescription("周一 11月9日", substring = true))
        liveConflictNode.assert(hasContentDescription("08:30-10:10", substring = true))
        liveConflictNode.assert(hasContentDescription("致明楼 501", substring = true))
        liveConflictNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "正在上课，时间冲突")
        )
        liveConflictNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        )
        // Explicit visible status chips inside merged card
        liveConflictNode.assert(hasText("上课"))
        liveConflictNode.assert(hasText("冲突"))
        liveConflictNode.performClick()
        assertEquals(1, clicked)

        val doneNode = composeRule.onNode(hasContentDescription("普通化学", substring = true))
        doneNode.assertExists()
        doneNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已完成")
        )
        doneNode.assert(hasText("已完成"))
    }

    @Test
    fun timelineEntryRowMergesTimeAndCardIntoSingleFocusableElementWithStateDescription() {
        val item = sampleItem(
            title = "人工智能通识",
            start = 650,
            end = 750,
            location = "致明楼_微机室一",
            teacher = "陈磊",
            done = true
        )
        var clicked = 0

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    TimelineEntryRow(
                        item = item,
                        dayLabel = "11月11日 周三",
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        isLast = false,
                        live = true,
                        conflict = true,
                        onClick = { clicked++ }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Single merged clickable focus stop — times and decorative timeline dots are not separate focus stops
        val clickableNodes = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertEquals("TimelineEntryRow should expose a single focusable node", 1, clickableNodes.size)

        val rowNode = composeRule.onNode(hasClickAction())
        rowNode.assert(hasContentDescription("11月11日 周三", substring = true))
        rowNode.assert(hasContentDescription("10:50-12:30", substring = true))
        rowNode.assert(hasContentDescription("人工智能通识", substring = true))
        rowNode.assert(hasContentDescription("致明楼 微机室一", substring = true))
        rowNode.assert(hasContentDescription("陈磊", substring = true))
        rowNode.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "正在上课，时间冲突，已完成"
            )
        )
        // Start/end time text is merged into the same node, not a sibling node
        rowNode.assert(hasText("10:50"))
        rowNode.assert(hasText("12:30"))
        rowNode.assert(hasText("时间冲突"))
        rowNode.assert(hasText("已完成"))
        rowNode.assert(hasText("正在上课"))

        rowNode.performClick()
        assertEquals(1, clicked)
    }

    @Test
    fun weekGridStageHidesDecorativeGridAndGroupsCoursesUnderSemanticDayHeadings() {
        val termMonday = LocalDate.of(2026, 8, 31)
        val monday = LocalDate.of(2026, 11, 9)
        val items = listOf(
            sampleItem(title = "高等数学", day = 1, start = 510, end = 610, location = "致明楼_201"),
            sampleItem(title = "大学物理", day = 3, start = 840, end = 940, location = "启真楼_105")
        )

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WeekGridStage(
                        items = items,
                        termMonday = termMonday,
                        zone = ZoneId.of("Asia/Shanghai"),
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        monday = monday,
                        selectedDate = monday,
                        eveningOverride = false,
                        onSelectDate = {},
                        onShiftWeek = {},
                        onToggleEvening = {},
                        onOpenDetail = { _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 7 semantic day headings exist (Monday through Sunday)
        val headings = composeRule.onAllNodes(isHeading()).fetchSemanticsNodes()
        assertEquals("Expected 7 semantic day headings in WeekGridStage", 7, headings.size)

        composeRule.onNode(
            isHeading() and hasContentDescription("周一 11月9日，共 1 项安排")
        ).assertExists()
        composeRule.onNode(
            isHeading() and hasContentDescription("周二 11月10日，无课程")
        ).assertExists()
        composeRule.onNode(
            isHeading() and hasContentDescription("周三 11月11日，共 1 项安排")
        ).assertExists()

        // Each day column is a traversal group with sequential traversalIndex 0..6
        for (d in 0 until 7) {
            val colNode = composeRule.onNodeWithTag("week_day_column_$d").fetchSemanticsNode()
            assertEquals(true, colNode.config.getOrNull(SemanticsProperties.IsTraversalGroup))
            assertEquals(d.toFloat(), colNode.config.getOrNull(SemanticsProperties.TraversalIndex))
        }

        // Decorative break band ("午 休") and disconnected left period axis ("08:30" standalone) are hidden
        assertTrue(
            "BreakBand label should be hidden from accessibility",
            composeRule.onAllNodesWithText("午 休").fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            "Left period axis numbers should be hidden from accessibility",
            composeRule.onAllNodesWithText("08:30").fetchSemanticsNodes().isEmpty()
        )
    }

    private fun createTextPdf(name: String, pages: List<List<String>>): File {
        val file = tempFolder.newFile(name)
        PDDocument().use { doc ->
            for (lines in pages) {
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                if (lines.isNotEmpty()) {
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA, 12f)
                        cs.setLeading(16f)
                        cs.newLineAtOffset(40f, 750f)
                        for (line in lines) {
                            cs.showText(line)
                            cs.newLine()
                        }
                        cs.endText()
                    }
                }
            }
            doc.save(file)
        }
        return file
    }

    @Test
    @Config(shadows = [TestShadowPdfRenderer::class, TestShadowPdfRendererPage::class])
    fun pdfReaderSupportsPreviewAndStructuredTextModesWithLiveRegionAndDynamicDescriptions() {
        TestShadowPdfRenderer.reset()
        val pdfFile = createTextPdf(
            "dual-mode.pdf",
            listOf(
                listOf("Page 1: Calculus Monday 08:30 Room 201"),
                listOf("Page 2: Physics Wednesday 14:00 Room 105")
            )
        )
        val uri = Uri.fromFile(pdfFile)

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    PdfReaderSheetContent(uri = uri, onClose = {}, onError = {})
                }
            }
        }

        // 1. Preview mode loads with dynamic page-index contentDescription & Polite liveRegion
        waitUntil {
            composeRule.onAllNodesWithContentDescription("PDF 页面，第 1 页，共 2 页")
                .fetchSemanticsNodes().isNotEmpty()
        }

        val pageIndicator = composeRule.onNodeWithText("第 1 / 2 页").fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            pageIndicator.config.getOrNull(SemanticsProperties.LiveRegion)
        )
        assertNotNull(pageIndicator.config.getOrNull(SemanticsProperties.ContentDescription))
        assertTrue(
            pageIndicator.config[SemanticsProperties.ContentDescription]
                .any { it.contains("第 1 页，共 2 页") }
        )

        // 2. Next page updates dynamic contentDescription & liveRegion announcement
        composeRule.onNodeWithText("下一页").performClick()
        waitUntil {
            composeRule.onAllNodesWithContentDescription("PDF 页面，第 2 页，共 2 页")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("第 2 / 2 页").assertIsDisplayed()

        // 3. Switch to structured text mode via ExpressiveSegmentedControl
        composeRule.onNodeWithText("结构化文本").performClick()
        waitUntil {
            composeRule.onAllNodesWithText("Page 2: Physics Wednesday 14:00 Room 105", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("第 2 页文本内容").assert(isHeading())

        // 4. Navigate back to Page 1 while in structured text mode
        composeRule.onNodeWithText("上一页").performClick()
        waitUntil {
            composeRule.onAllNodesWithText("Page 1: Calculus Monday 08:30 Room 201", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("第 1 页文本内容").assert(isHeading())
    }

    @Test
    @Config(shadows = [TestShadowPdfRenderer::class, TestShadowPdfRendererPage::class])
    fun pdfReaderShowsScannedPdfFallbackInTextModeWhenNoTextExists() {
        TestShadowPdfRenderer.reset()
        val blankPdf = createTextPdf("scanned-image-only.pdf", listOf(emptyList()))
        val uri = Uri.fromFile(blankPdf)

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    PdfReaderSheetContent(uri = uri, onClose = {}, onError = {})
                }
            }
        }

        waitUntil {
            composeRule.onAllNodesWithText("第 1 / 1 页").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("结构化文本").performClick()
        waitUntil {
            composeRule.onAllNodesWithText("扫描图片型 PDF", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }
}
