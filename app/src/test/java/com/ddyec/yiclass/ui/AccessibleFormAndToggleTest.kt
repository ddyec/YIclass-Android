package com.ddyec.yiclass.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.PdfTableParser
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.ui.assistant.AssistantOverlay
import com.ddyec.yiclass.ui.schedule.ScheduleScreen
import com.ddyec.yiclass.ui.settings.SettingsScreen
import com.ddyec.yiclass.ui.sheets.AiConfigSheetContent
import com.ddyec.yiclass.ui.sheets.CourseEditorSheetContent
import com.ddyec.yiclass.ui.sheets.PdfImportReviewSheetContent
import com.ddyec.yiclass.ui.sheets.SingleTextSheetContent
import com.ddyec.yiclass.ui.sheets.SlotsEditorSheetContent
import com.ddyec.yiclass.ui.sheets.TermPickerSheetContent
import com.ddyec.yiclass.ui.theme.YIClassTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessibleFormAndToggleTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleItem(
        title: String = "高等数学",
        day: Int = 1,
        start: Int = 510,
        end: Int = 610,
        location: String = "致明楼_201",
        teacher: String = "赵老师"
    ): Item = Item().apply {
        this.title = title
        this.day = day
        this.weeks = "1-16"
        this.start = start
        this.end = end
        this.location = location
        this.teacher = teacher
    }

    private fun hasRole(role: Role): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun hasErrorSemantics(): SemanticsMatcher =
        SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)

    @Test
    fun assistantComposerExposesPersistentContentDescriptionBeforeAndAfterTyping() {
        val emptyArchive = AssistantHistoryStore.ArchiveSummary()
        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                AssistantOverlay(
                    modelBadge = "V4.1 Flash",
                    messages = emptyList(),
                    busy = false,
                    pendingAttachment = null,
                    pendingThumbnail = null,
                    lastUndoMessageIndex = -1,
                    canUndo = false,
                    archive = emptyArchive,
                    zone = ZoneId.of("Asia/Shanghai"),
                    onClose = {},
                    onOpenModelConfig = {},
                    onNewChat = {},
                    onOpenConversation = {},
                    onDeleteConversation = {},
                    onRestoreRevision = {},
                    onPickImage = {},
                    onPickFile = {},
                    onClearAttachment = {},
                    onSend = {},
                    onCancelBusy = {},
                    onUndoLastChange = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Placeholder text should be hidden from accessibility semantics
        assertTrue(
            "Placeholder should not appear as a separate semantics node",
            composeRule.onAllNodesWithText("说说你的安排...").fetchSemanticsNodes().isEmpty()
        )

        val composer = composeRule.onNode(
            hasSetTextAction() and hasContentDescription("输入课程或日程安排")
        )
        composer.assertExists()

        // Type text so placeholder disappears visually; persistent label must remain
        composer.performTextInput("帮我安排周三下午的高等数学")
        composeRule.waitForIdle()

        val afterTyping = composeRule.onNode(
            hasSetTextAction() and hasContentDescription("输入课程或日程安排")
        )
        afterTyping.assertExists()
        afterTyping.assert(hasText("帮我安排周三下午的高等数学"))
    }

    @Test
    fun scheduleSearchBarExposesPersistentContentDescriptionBeforeAndAfterTyping() {
        val termMonday = LocalDate.of(2026, 8, 31)
        val monday = LocalDate.of(2026, 11, 9)
        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                ScheduleScreen(
                    tableTitle = "2026秋课表",
                    items = listOf(sampleItem("高等数学"), sampleItem("大学物理", day = 2)),
                    termMonday = termMonday,
                    zone = ZoneId.of("Asia/Shanghai"),
                    starts = Schedule.STARTS,
                    ends = Schedule.ENDS,
                    mode = 2, // Catalog mode with search bar
                    selectedDate = monday,
                    monday = monday,
                    eveningOverride = null,
                    onModeChange = {},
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

        assertTrue(
            "Search placeholder should be cleared from semantics",
            composeRule.onAllNodesWithText("搜索课程、教室或教师…").fetchSemanticsNodes().isEmpty()
        )

        val searchInput = composeRule.onNode(
            hasSetTextAction() and hasContentDescription("搜索课程、教室或教师")
        )
        searchInput.assertExists()

        searchInput.performTextInput("高数")
        composeRule.waitForIdle()

        val afterTyping = composeRule.onNode(
            hasSetTextAction() and hasContentDescription("搜索课程、教室或教师")
        )
        afterTyping.assertExists()
        afterTyping.assert(hasText("高数"))
    }

    @Test
    fun courseEditorValidatesFieldsInlineWithoutTriggeringAlertDialog() {
        var saved: Item? = null
        var alertError: String? = null

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    CourseEditorSheetContent(
                        original = null,
                        occurrenceDate = null,
                        initialEvent = false,
                        selectedDate = LocalDate.of(2026, 11, 9),
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        onSave = { saved = it },
                        onCancel = {},
                        onError = { alertError = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Submit with blank title and inverted time range (10:00 -> 08:00) + invalid reminder
        composeRule.onNode(hasSetTextAction() and hasText("开始 HH:mm")).apply {
            performScrollTo()
            performTextClearance()
            performTextInput("10:00")
        }
        composeRule.onNode(hasSetTextAction() and hasText("结束 HH:mm")).apply {
            performScrollTo()
            performTextClearance()
            performTextInput("08:00")
        }
        composeRule.onNode(hasSetTextAction() and hasText("提前提醒（分钟，-1为关闭）")).apply {
            performScrollTo()
            performTextClearance()
            performTextInput("9999")
        }

        composeRule.onNodeWithText("保存").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertNull("onSave must not be called on invalid form", saved)
        assertNull("onError (AlertDialog) must not be triggered for form validation", alertError)

        // Title, end time, and reminder fields should expose inline error semantics
        val titleNode = composeRule.onNode(hasSetTextAction() and hasText("名称", substring = true))
        titleNode.assert(hasErrorSemantics())
        titleNode.assert(hasText("请填写课程或日程名称", substring = true))

        val endNode = composeRule.onNode(hasSetTextAction() and hasText("结束 HH:mm", substring = true))
        endNode.assert(hasErrorSemantics())
        endNode.assert(hasText("结束时间必须晚于开始时间", substring = true))

        val reminderNode = composeRule.onNode(hasSetTextAction() and hasText("提前提醒", substring = true))
        reminderNode.assert(hasErrorSemantics())

        // Editing title clears its error state
        titleNode.performScrollTo()
        titleNode.performTextInput("线性代数")
        composeRule.waitForIdle()
        assertNull(
            "Editing the field should clear its error semantics",
            titleNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)
        )
    }

    @Test
    fun termPickerValidatesInlineWithoutTriggeringOnError() {
        var saved: LocalDate? = null
        var alertError: String? = null

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    TermPickerSheetContent(
                        currentTerm = LocalDate.of(2026, 8, 31),
                        onSave = { saved = it },
                        onCancel = {},
                        onError = { alertError = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNode(hasSetTextAction())
        field.performTextClearance()
        field.performTextInput("not-a-date")
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()

        assertNull(saved)
        assertNull(alertError)
        field.assert(hasErrorSemantics())

        // Fixing the date clears the error and allows saving
        field.performTextClearance()
        field.performTextInput("2026-09-02")
        composeRule.waitForIdle()
        assertNull(field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error))

        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()
        assertEquals(LocalDate.of(2026, 8, 31), saved)
    }

    @Test
    fun singleTextSheetValidatesTimezoneInline() {
        var saved: String? = null

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    SingleTextSheetContent(
                        title = "课表时区",
                        label = "IANA 时区，例如 Asia/Shanghai",
                        initialValue = "Asia/Shanghai",
                        validator = { v ->
                            if (v.isEmpty()) "请输入 IANA 时区，例如 Asia/Shanghai"
                            else runCatching { ZoneId.of(v); null }
                                .getOrElse { "无效的时区标识，例如 Asia/Shanghai" }
                        },
                        onSave = { saved = it },
                        onCancel = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNode(hasSetTextAction())
        field.performTextClearance()
        field.performTextInput("Mars/Olympus")
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()

        assertNull(saved)
        field.assert(hasErrorSemantics())
        field.assert(hasText("无效的时区标识", substring = true))

        field.performTextClearance()
        field.performTextInput("UTC")
        composeRule.waitForIdle()
        assertNull(field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error))

        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()
        assertEquals("UTC", saved)
    }

    @Test
    fun slotsEditorExposesContextualDescriptionsAndInlinePoliteOverlapError() {
        val overlappingStarts = Schedule.STARTS.clone()
        val overlappingEnds = Schedule.ENDS.clone()
        // Make period 2 start before period 1 ends (overlap)
        overlappingStarts[1] = overlappingEnds[0] - 15

        var saved = false
        var alertError: String? = null

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    SlotsEditorSheetContent(
                        initialStarts = overlappingStarts,
                        initialEnds = overlappingEnds,
                        onSave = { _, _ -> saved = true },
                        onCancel = {},
                        onError = { alertError = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Period pill buttons expose contextual period index, start/end role, and formatted time
        composeRule.onNodeWithContentDescription("第 1 节开始时间 08:30")
            .assertExists()
            .assert(hasRole(Role.Button))
        composeRule.onNodeWithContentDescription("第 1 节结束时间 09:15")
            .assertExists()
            .assert(hasRole(Role.Button))
        composeRule.onNodeWithContentDescription("第 3 节开始时间 10:50")
            .assertExists()
            .assert(hasRole(Role.Button))
        composeRule.onNodeWithContentDescription("第 3 节结束时间 11:35")
            .assertExists()
            .assert(hasRole(Role.Button))

        // Submitting overlapping periods shows inline error banner with Error + LiveRegion.Polite
        composeRule.onNodeWithText("保存作息").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertFalse("onSave must not be called for overlapping slots", saved)
        assertNull("onError must not be called for overlapping slots", alertError)

        val errorBanner = composeRule.onNode(hasErrorSemantics()).fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            errorBanner.config.getOrNull(SemanticsProperties.LiveRegion)
        )
        val errText = errorBanner.config.getOrNull(SemanticsProperties.Error)
        assertNotNull(errText)
        assertTrue("Error should identify conflicting period 2", errText!!.contains("第 2 节"))

        // Clicking 恢复默认 clears error and allows saving
        composeRule.onNodeWithText("恢复默认").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(hasErrorSemantics()).assertCountEquals(0)

        composeRule.onNodeWithText("保存作息").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(saved)
    }

    @Test
    fun pdfImportReviewMergesCheckboxRowsAndValidatesInline() {
        val items = listOf(
            sampleItem("高等数学", location = "致明楼_201", teacher = "赵老师"),
            sampleItem("大学英语", day = 2, start = 650, end = 750, location = "启真楼_105", teacher = "李老师")
        )
        val result = PdfTableParser.Result(items, emptyList())
        var importedCount = -1
        var alertError: String? = null

        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    PdfImportReviewSheetContent(
                        result = result,
                        fresh = items,
                        initialTerm = LocalDate.of(2026, 8, 31),
                        onViewOriginal = {},
                        onConfirmImport = { _, chosen -> importedCount = chosen.size },
                        onCancel = {},
                        onError = { alertError = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Exactly 2 merged Role.Checkbox nodes, each carrying the course title and toggled on click
        val checkboxes = composeRule.onAllNodes(hasRole(Role.Checkbox))
        checkboxes.assertCountEquals(2)

        val mathRow = composeRule.onNode(hasRole(Role.Checkbox) and hasText("高等数学"))
        val englishRow = composeRule.onNode(hasRole(Role.Checkbox) and hasText("大学英语"))
        mathRow.assertIsOn()
        englishRow.assertIsOn()

        // Uncheck both and enter invalid term date
        mathRow.performClick()
        englishRow.performClick()
        composeRule.waitForIdle()
        mathRow.assertIsOff()
        englishRow.assertIsOff()

        val termField = composeRule.onNode(hasSetTextAction())
        termField.performTextClearance()
        termField.performTextInput("invalid-date")

        composeRule.onNodeWithText("导入所选课程").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(-1, importedCount)
        assertNull(alertError)
        termField.assert(hasErrorSemantics())
        composeRule.onNode(
            hasErrorSemantics() and hasText("请至少选择一条要导入的课程", substring = true)
        ).assertExists()
    }

    @Test
    fun settingsScreenAndAiConfigExposeSingleMergedSwitchNodes() {
        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                var dynamicColor by remember { mutableStateOf(false) }
                var debugTomorrow by remember { mutableStateOf(false) }
                var liveCard by remember { mutableStateOf(true) }

                Box(modifier = Modifier.fillMaxSize()) {
                    SettingsScreen(
                        tableTitle = "2026秋课表",
                        items = emptyList(),
                        termMonday = LocalDate.of(2026, 8, 31),
                        zone = ZoneId.of("Asia/Shanghai"),
                        themeMode = 0,
                        dynamicColor = dynamicColor,
                        accentPreset = 0,
                        modelTierLabel = "V4.1 Flash",
                        notificationsEnabled = true,
                        exactAlarmEnabled = true,
                        widgetDebugTomorrow = debugTomorrow,
                        liveNotificationCard = liveCard,
                        onRenameTable = {},
                        onEditTerm = {},
                        onEditSlots = {},
                        onEditZone = {},
                        onChangeThemeMode = {},
                        onChangeAccentPreset = {},
                        onToggleDynamicColor = { dynamicColor = it },
                        onRequestNotification = {},
                        onRequestExactAlarm = {},
                        onPinWidget = {},
                        onToggleDebugTomorrow = { debugTomorrow = it },
                        onToggleLiveCard = { liveCard = it },
                        onShowPermissionGuide = {},
                        onConfigureAi = {},
                        onImportPdf = {},
                        onExportBackup = {},
                        onRestoreBackup = {},
                        onViewPdf = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Dynamic color row (visible in top appearance section on SDK 35)
        val dynamicSwitch = composeRule.onNode(hasRole(Role.Switch) and hasText("动态配色"))
        dynamicSwitch.assertExists()
        dynamicSwitch.assert(hasText("自动适配 Material You 系统壁纸色系"))
        dynamicSwitch.assertIsOff()
        dynamicSwitch.performClick()
        composeRule.waitForIdle()
        dynamicSwitch.assertIsOn()

        // 2. Scroll to reminders section and verify both Switch rows merge label + role + state
        composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasText("锁屏常驻课表卡片"))
        composeRule.waitForIdle()

        val debugSwitch = composeRule.onNode(hasRole(Role.Switch) and hasText("小组件调试：明日课程"))
        debugSwitch.assertExists()
        debugSwitch.assertIsOff()
        debugSwitch.performClick()
        composeRule.waitForIdle()
        debugSwitch.assertIsOn()

        val liveSwitch = composeRule.onNode(hasRole(Role.Switch) and hasText("锁屏常驻课表卡片"))
        liveSwitch.assertExists()
        liveSwitch.assertIsOn()
        liveSwitch.performClick()
        composeRule.waitForIdle()
        liveSwitch.assertIsOff()

        // Verify no unlabeled Switch nodes exist in the visible tree
        val allSwitches = composeRule.onAllNodes(hasRole(Role.Switch)).fetchSemanticsNodes()
        assertTrue("Expected at least 2 visible Switch rows", allSwitches.size >= 2)
        for (node in allSwitches) {
            val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty()
            assertTrue("Every Switch node must have merged label text", texts.isNotEmpty())
            assertNotNull(node.config.getOrNull(SemanticsProperties.ToggleableState))
        }
    }

    @Test
    fun aiConfigDeepThinkingRowExposesSingleMergedSwitchNode() {
        var savedThinking = false
        var savedFallback = true
        var savedPreferRaw = false
        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    AiConfigSheetContent(
                        currentModel = "deepseek-flash",
                        currentThinking = false,
                        hasSavedKey = false,
                        onSave = { _, thinking, _ -> savedThinking = thinking },
                        onClearKey = {},
                        onCancel = {},
                        currentFallbackToAi = true,
                        currentPreferRawFile = false,
                        onSaveImportPrefs = { fb, raw ->
                            savedFallback = fb
                            savedPreferRaw = raw
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 3 accessible merged Role.Switch rows when fallbackToAi is ON
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(3)
        val thinkingRow = composeRule.onNode(hasRole(Role.Switch) and hasText("深度思考"))
        thinkingRow.assertExists()
        thinkingRow.assert(hasText("开启更深入的冲突检测与排课规划"))
        thinkingRow.assertIsOff()

        val fallbackRow = composeRule.onNode(hasRole(Role.Switch) and hasText("本地识别失败时直接交由 AI"))
        fallbackRow.assertExists()
        fallbackRow.assertIsOn()

        val rawFileRow = composeRule.onNode(hasRole(Role.Switch) and hasText("PDF 优先直传原始文件"))
        rawFileRow.assertExists()
        rawFileRow.assertIsOff()

        thinkingRow.performClick()
        rawFileRow.performClick()
        composeRule.waitForIdle()
        thinkingRow.assertIsOn()
        rawFileRow.assertIsOn()

        // Disabling fallbackToAi hides the dependent preferRawFile toggle
        fallbackRow.performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(2)

        // Re-enable fallbackToAi before saving
        fallbackRow.performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(hasRole(Role.Switch)).assertCountEquals(3)

        composeRule.onNodeWithText("保存配置").performClick()
        composeRule.waitForIdle()
        assertTrue(savedThinking)
        assertTrue(savedFallback)
        assertTrue(savedPreferRaw)
    }

    @Test
    fun courseEditorDatePickerFallsBackSafelyForLegacyExtremeDate() {
        val legacyItem = sampleItem(title = "历史异常日程").apply {
            type = "EVENT"
            date = "+999999999-01-01"
        }
        composeRule.setContent {
            YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    CourseEditorSheetContent(
                        original = legacyItem,
                        occurrenceDate = null,
                        initialEvent = true,
                        selectedDate = LocalDate.of(2026, 9, 7),
                        starts = Schedule.STARTS,
                        ends = Schedule.ENDS,
                        onSave = {},
                        onCancel = {},
                        onError = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("选择日期")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("确定").assertExists()
    }
}
