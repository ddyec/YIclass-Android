package com.ddyec.yiclass.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ddyec.yiclass.ai.AssistantClient
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.ui.agenda.AgendaScreen
import com.ddyec.yiclass.ui.assistant.AssistantOverlay
import com.ddyec.yiclass.ui.components.FloatingGlassDock
import com.ddyec.yiclass.ui.schedule.ScheduleScreen
import com.ddyec.yiclass.ui.schedule.WeekGridStage
import com.ddyec.yiclass.ui.settings.SettingsScreen
import com.ddyec.yiclass.ui.theme.YIAccentPresets
import com.ddyec.yiclass.ui.theme.YIClassTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TouchTargetAndConflictSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val termMonday = LocalDate.of(2026, 8, 31)
    private val monday = LocalDate.of(2026, 11, 9)
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun sampleCourse(
        id: String,
        title: String,
        day: Int = 1,
        start: Int = 510,
        end: Int = 610,
        location: String = "致明楼_201",
        teacher: String = "赵老师",
        color: Int = 0
    ): Item = Item().apply {
        this.id = id
        this.title = title
        this.day = day
        this.weeks = "1-18"
        this.start = start
        this.end = end
        this.location = location
        this.teacher = teacher
        this.color = color
    }

    private fun sampleEvent(
        id: String = "evt-1",
        title: String = "提交实验报告",
        date: LocalDate = LocalDate.now(zone),
        done: Boolean = false
    ): Item = Item().apply {
        this.id = id
        this.type = "EVENT"
        this.title = title
        this.date = date.toString()
        this.start = 900
        this.end = 960
        this.location = "化工楼_302"
        this.done = done
        this.color = 2
    }

    private fun assertMinTouchBounds(
        interaction: SemanticsNodeInteraction,
        label: String,
        minWidth: Dp = 48.dp,
        minHeight: Dp = 48.dp
    ): Rect {
        val node = interaction.fetchSemanticsNode("Missing node: $label")
        return assertNodeMinTouchBounds(node, label, minWidth, minHeight)
    }

    private fun assertNodeMinTouchBounds(
        node: SemanticsNode,
        label: String,
        minWidth: Dp = 48.dp,
        minHeight: Dp = 48.dp
    ): Rect {
        val bounds = node.boundsInRoot
        val widthDp = with(composeRule.density) { bounds.width.toDp() }
        val heightDp = with(composeRule.density) { bounds.height.toDp() }
        assertTrue(
            "$label width was ${widthDp.value}dp, expected >= ${minWidth.value}dp",
            widthDp >= minWidth - 0.5.dp
        )
        assertTrue(
            "$label height was ${heightDp.value}dp, expected >= ${minHeight.value}dp",
            heightDp >= minHeight - 0.5.dp
        )
        return bounds
    }

    private fun assertNoHorizontalOverlap(leftRect: Rect, rightRect: Rect, pairLabel: String) {
        val overlapPx = leftRect.right - rightRect.left
        assertTrue(
            "Expected no horizontal overlap for $pairLabel, but overlapped by ${overlapPx}px " +
                "(left.right=${leftRect.right}, right.left=${rightRect.left})",
            overlapPx <= 1f
        )
    }

    @Test
    fun scheduleScreenControlsMeet48dpBoundsWithoutOverlapOn360dp() {
        var mode by mutableIntStateOf(0)
        val items = listOf(
            sampleCourse("c1", "高等数学", day = 1, start = 510, end = 610),
            sampleCourse("c2", "大学英语", day = 2, start = 650, end = 750)
        )

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                ScheduleScreen(
                    tableTitle = "我的课表",
                    items = items,
                    termMonday = termMonday,
                    zone = zone,
                    starts = Schedule.STARTS,
                    ends = Schedule.ENDS,
                    mode = mode,
                    selectedDate = monday,
                    monday = monday,
                    eveningOverride = false,
                    onModeChange = { mode = it },
                    onSelectDate = {},
                    onShiftWeek = {},
                    onMoveDay = {},
                    onJumpToday = {},
                    onToggleEvening = {},
                    onOpenTools = {},
                    onOpenWeekPicker = {},
                    onAddCourse = {},
                    onAddEventForDay = {},
                    onOpenDetail = { _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        // Top bar: CompactPillButton ("本周") + add button ("添加课程")
        val jumpRect = assertMinTouchBounds(composeRule.onNodeWithText("本周"), "本周 CompactPillButton")
        val addRect = assertMinTouchBounds(composeRule.onNodeWithContentDescription("添加课程"), "添加课程 button")
        assertNoHorizontalOverlap(jumpRect, addRect, "本周 vs 添加课程")

        // Navigator row: step arrows, week picker, and ExpressiveSegmentedControl ("周", "日", "列表")
        val prevRect = assertMinTouchBounds(composeRule.onNodeWithContentDescription("上一周"), "上一周 arrow")
        val pickerRect = assertMinTouchBounds(composeRule.onNodeWithContentDescription("跳转周次"), "跳转周次 picker")
        val nextRect = assertMinTouchBounds(composeRule.onNodeWithContentDescription("下一周"), "下一周 arrow")
        val segWeekRect = assertMinTouchBounds(composeRule.onNodeWithText("周"), "Segment 周")
        val segDayRect = assertMinTouchBounds(composeRule.onNodeWithText("日"), "Segment 日")
        val segListRect = assertMinTouchBounds(composeRule.onNodeWithText("列表"), "Segment 列表")

        assertNoHorizontalOverlap(prevRect, pickerRect, "上一周 vs 跳转周次")
        assertNoHorizontalOverlap(pickerRect, nextRect, "跳转周次 vs 下一周")
        assertNoHorizontalOverlap(nextRect, segWeekRect, "下一周 vs Segment 周")
        assertNoHorizontalOverlap(segWeekRect, segDayRect, "Segment 周 vs 日")
        assertNoHorizontalOverlap(segDayRect, segListRect, "Segment 日 vs 列表")

        // Switch to CatalogListStage and verify clear-search button >= 48dp x 48dp
        composeRule.onNodeWithText("列表").performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasSetTextAction()).performTextInput("数学")
        composeRule.waitForIdle()

        val clearNode = composeRule.onNodeWithContentDescription("清空搜索")
        assertMinTouchBounds(clearNode, "清空搜索 button")
        clearNode.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("大学英语").assertIsDisplayed()
    }

    @Test
    fun weekGridStageStacksConflictingCoursesAndOpensModalBottomSheet() {
        val c1 = sampleCourse("c1", "高等数学", day = 1, start = 510, end = 610, location = "致明楼_201", teacher = "赵老师", color = 0)
        val c2 = sampleCourse("c2", "大学英语", day = 1, start = 510, end = 610, location = "启真楼_501", teacher = "刘老师", color = 3)
        var openedCourse: Item? = null
        var openedDate: LocalDate? = null

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WeekGridStage(
                        items = listOf(c1, c2),
                        termMonday = termMonday,
                        zone = zone,
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        monday = monday,
                        selectedDate = monday,
                        eveningOverride = false,
                        onSelectDate = {},
                        onShiftWeek = {},
                        onToggleEvening = {},
                        onOpenDetail = { item, date ->
                            openedCourse = item
                            openedDate = date
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Single stacked conflict card occupies full day column width (> 40dp) and >= 48dp height
        val stackedCard = composeRule.onNode(
            hasClickAction() and hasContentDescription("另有 1 门冲突课程", substring = true)
        )
        stackedCard.assertIsDisplayed()
        stackedCard.assert(hasText("+1"))
        assertMinTouchBounds(
            stackedCard,
            "Stacked conflict course card",
            minWidth = 40.dp,
            minHeight = 48.dp
        )

        // Tapping stacked card opens ModalBottomSheet listing both overlapping courses as >= 48dp rows
        stackedCard.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("时间冲突 · 共 2 门课程").assertIsDisplayed()
        val row1 = composeRule.onNode(
            hasClickAction() and hasText("高等数学", substring = true) and hasText("赵老师", substring = true)
        )
        val row2 = composeRule.onNode(
            hasClickAction() and hasText("大学英语", substring = true) and hasText("刘老师", substring = true)
        )
        assertMinTouchBounds(row1, "Conflict sheet row 1 (高等数学)", minWidth = 240.dp, minHeight = 48.dp)
        assertMinTouchBounds(row2, "Conflict sheet row 2 (大学英语)", minWidth = 240.dp, minHeight = 48.dp)

        // Tapping second course opens its detail view
        row2.performClick()
        composeRule.waitForIdle()
        assertEquals("c2", openedCourse?.id)
        assertEquals(monday, openedDate)
    }

    @Test
    fun assistantScreenCancelAndRemoveButtonsMeet48dpBounds() {
        var cancelled = 0
        var removed = 0
        val attachment = AssistantClient.Attachment("timetable.jpg", "image/jpeg", "AAAA", null)

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                AssistantOverlay(
                    modelBadge = "快速模型",
                    messages = emptyList(),
                    busy = true,
                    pendingAttachment = attachment,
                    pendingThumbnail = null,
                    lastUndoMessageIndex = -1,
                    canUndo = false,
                    archive = AssistantHistoryStore.ArchiveSummary(),
                    zone = zone,
                    onClose = {},
                    onOpenModelConfig = {},
                    onNewChat = {},
                    onOpenConversation = {},
                    onDeleteConversation = {},
                    onRestoreRevision = {},
                    onPickImage = {},
                    onPickFile = {},
                    onClearAttachment = { removed++ },
                    onSend = {},
                    onCancelBusy = { cancelled++ },
                    onUndoLastChange = {}
                )
            }
        }
        composeRule.waitForIdle()

        val cancelBtn = composeRule.onNode(hasClickAction() and hasText("取消"))
        assertMinTouchBounds(cancelBtn, "Assistant 取消 button")
        cancelBtn.performClick()
        assertEquals(1, cancelled)

        val removeBtn = composeRule.onNode(hasClickAction() and hasText("移除"))
        assertMinTouchBounds(removeBtn, "Assistant 移除 button")
        removeBtn.performClick()
        assertEquals(1, removed)
    }

    @Test
    fun floatingGlassDockTabsAndOrbMeet48dpBoundsInExpandedAndCompactModes() {
        var compact by mutableStateOf(false)

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloatingGlassDock(
                        selectedPage = 0,
                        pendingEventCount = 2,
                        compactProvider = { compact },
                        onSelectPage = {},
                        onOpenAssistant = {}
                    )
                }
            }
        }

        // Expanded mode
        composeRule.waitForIdle()
        val expSchedule = assertMinTouchBounds(composeRule.onNode(hasClickAction() and hasContentDescription("课表")), "Expanded dock 课表")
        val expAgenda = assertMinTouchBounds(composeRule.onNode(hasClickAction() and hasContentDescription("日程")), "Expanded dock 日程")
        val expSettings = assertMinTouchBounds(composeRule.onNode(hasClickAction() and hasContentDescription("设置")), "Expanded dock 设置")
        val expOrb = assertMinTouchBounds(composeRule.onNodeWithContentDescription("打开AI课表助手"), "Expanded dock AI orb")
        assertNoHorizontalOverlap(expSchedule, expAgenda, "Expanded 课表 vs 日程")
        assertNoHorizontalOverlap(expAgenda, expSettings, "Expanded 日程 vs 设置")
        assertNoHorizontalOverlap(expSettings, expOrb, "Expanded 设置 vs AI orb")

        // Compact scroll mode
        compact = true
        composeRule.waitForIdle()
        val cmpSchedule = assertMinTouchBounds(composeRule.onNode(hasClickAction() and hasContentDescription("课表")), "Compact dock 课表")
        val cmpAgenda = assertMinTouchBounds(composeRule.onNode(hasClickAction() and hasContentDescription("日程")), "Compact dock 日程")
        val cmpSettings = assertMinTouchBounds(composeRule.onNode(hasClickAction() and hasContentDescription("设置")), "Compact dock 设置")
        val cmpOrb = assertMinTouchBounds(composeRule.onNodeWithContentDescription("打开AI课表助手"), "Compact dock AI orb")
        assertNoHorizontalOverlap(cmpSchedule, cmpAgenda, "Compact 课表 vs 日程")
        assertNoHorizontalOverlap(cmpAgenda, cmpSettings, "Compact 日程 vs 设置")
        assertNoHorizontalOverlap(cmpSettings, cmpOrb, "Compact 设置 vs AI orb")
    }

    @Test
    fun settingsScreenSwatchesAndSegmentedControlMeet48dpBoundsWithoutOverlapOn360dp() {
        var selectedPreset by mutableIntStateOf(0)

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = selectedPreset) {
                SettingsScreen(
                    tableTitle = "我的课表",
                    items = listOf(sampleCourse("c1", "高等数学")),
                    termMonday = termMonday,
                    zone = zone,
                    themeMode = 1,
                    dynamicColor = false,
                    accentPreset = selectedPreset,
                    modelTierLabel = "快速模型",
                    notificationsEnabled = true,
                    exactAlarmEnabled = true,
                    widgetDebugTomorrow = false,
                    liveNotificationCard = false,
                    onRenameTable = {},
                    onEditTerm = {},
                    onEditSlots = {},
                    onEditZone = {},
                    onChangeThemeMode = {},
                    onChangeAccentPreset = { selectedPreset = it },
                    onToggleDynamicColor = {},
                    onRequestNotification = {},
                    onRequestExactAlarm = {},
                    onPinWidget = {},
                    onToggleDebugTomorrow = {},
                    onToggleLiveCard = {},
                    onShowPermissionGuide = {},
                    onConfigureAi = {},
                    onImportPdf = {},
                    onExportBackup = {},
                    onRestoreBackup = {},
                    onViewPdf = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Segmented theme control
        assertMinTouchBounds(composeRule.onNodeWithText("跟随系统"), "Settings 跟随系统 segment")
        assertMinTouchBounds(composeRule.onNodeWithText("浅色"), "Settings 浅色 segment")
        assertMinTouchBounds(composeRule.onNodeWithText("深色"), "Settings 深色 segment")

        // All 5 accent color swatches >= 48dp x 48dp and non-overlapping on 360dp viewport
        val swatchRects = YIAccentPresets.map { preset ->
            assertMinTouchBounds(
                composeRule.onNodeWithContentDescription(preset.name),
                "Accent swatch ${preset.name}"
            )
        }
        for (i in 0 until swatchRects.lastIndex) {
            assertNoHorizontalOverlap(
                swatchRects[i],
                swatchRects[i + 1],
                "Swatch ${YIAccentPresets[i].name} vs ${YIAccentPresets[i + 1].name}"
            )
        }
    }

    @Test
    fun agendaScreenCheckboxMeets48dpBoundsAndDoesNotTriggerRowClick() {
        var toggled = 0
        var opened = 0
        val evt = sampleEvent(title = "提交实验报告")

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                AgendaScreen(
                    items = listOf(evt),
                    zone = zone,
                    notificationsEnabled = true,
                    exactAlarmEnabled = true,
                    onRequestPermission = {},
                    onAddEvent = {},
                    onToggleDone = { toggled++ },
                    onOpenDetail = { opened++ }
                )
            }
        }
        composeRule.waitForIdle()

        val checkbox = composeRule.onNodeWithContentDescription("标记完成：提交实验报告")
        assertMinTouchBounds(checkbox, "Agenda checkbox")
        checkbox.performClick()
        composeRule.waitForIdle()

        assertEquals(1, toggled)
        assertEquals(0, opened)
    }
}
