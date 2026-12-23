package com.ddyec.yiclass.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.ui.assistant.AssistantRecompositionProbe
import com.ddyec.yiclass.ui.components.DockRecompositionProbe
import com.ddyec.yiclass.ui.components.ScheduleCardRecompositionProbe
import com.ddyec.yiclass.ui.components.YIFormat
import com.ddyec.yiclass.ui.schedule.GridCardHeightTier
import com.ddyec.yiclass.ui.schedule.WeekGridRecompositionProbe
import com.ddyec.yiclass.ui.schedule.WeekGridStage
import com.ddyec.yiclass.ui.theme.LocalYIColors
import com.ddyec.yiclass.ui.theme.YIClassTheme
import com.ddyec.yiclass.ui.theme.YIExtendedColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecompositionOptimizationTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
    }

    private fun seedItems() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        val items = (1..12).map { i ->
            Item().apply {
                id = "ev-$i"
                type = "EVENT"
                title = "待办事项 $i"
                date = "2026-11-${10 + (i % 15)}"
                start = 540 + (i % 6) * 60
                end = start + 50
                location = "致明楼_${100 + i}"
                color = i % 6
            }
        }
        Store(context).use { db -> db.replace(0, items) }
    }

    @Test
    fun togglingDockCompactRecomposesDockWithoutRecomposingActiveScreen() {
        seedItems()
        val screenCompositions = AtomicInteger(0)
        val dockCompositions = AtomicInteger(0)

        try {
            DockRecompositionProbe.onDockComposed = { dockCompositions.incrementAndGet() }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                // Verify on AgendaScreen (page 1) with real scroll gestures
                scenario.onActivity { a ->
                    a.pageState = 1
                    a.onActiveScreenComposed = { screenCompositions.incrementAndGet() }
                }
                composeRule.waitForIdle()

                val screenBeforeScroll = screenCompositions.get()
                val dockBeforeScroll = dockCompositions.get()

                composeRule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = centerY - 300f) }
                composeRule.waitForIdle()
                composeRule.onRoot().performTouchInput { swipeDown(startY = centerY, endY = centerY + 300f) }
                composeRule.waitForIdle()

                val scrollScreenDelta = screenCompositions.get() - screenBeforeScroll
                val scrollDockDelta = dockCompositions.get() - dockBeforeScroll
                println("AFTER_METRICS_SCROLL: scroll_screen_delta=$scrollScreenDelta scroll_dock_delta=$scrollDockDelta")
                assertEquals("Scrolling to toggle dockCompact must not recompose AgendaScreen", 0, scrollScreenDelta)
                assertTrue("FloatingGlassDock must recompose when dockCompact toggles on scroll", scrollDockDelta >= 2)

                // Verify direct dockCompact toggles across ScheduleScreen (0), AgendaScreen (1), SettingsScreen (2)
                for (page in listOf(0, 1, 2)) {
                    scenario.onActivity { a -> a.pageState = page }
                    composeRule.waitForIdle()

                    val screenBefore = screenCompositions.get()
                    val dockBefore = dockCompositions.get()

                    scenario.onActivity { a -> a.dockCompactState.value = true }
                    composeRule.waitForIdle()
                    scenario.onActivity { a -> a.dockCompactState.value = false }
                    composeRule.waitForIdle()

                    assertEquals(
                        "Toggling dockCompact on page $page must not recompose active screen",
                        0,
                        screenCompositions.get() - screenBefore
                    )
                    assertTrue(
                        "FloatingGlassDock must recompose on page $page when dockCompact toggles",
                        dockCompositions.get() - dockBefore >= 2
                    )
                }
            }
        } finally {
            DockRecompositionProbe.onDockComposed = null
        }
    }

    @Test
    fun typingInAssistantComposerSkipsOverlayBackdropAndMessageBubbles() {
        seedItems()
        val overlayCompositions = AtomicInteger(0)
        val backdropCompositions = AtomicInteger(0)
        val bubbleCompositions = AtomicInteger(0)
        val composerCompositions = AtomicInteger(0)

        try {
            AssistantRecompositionProbe.onOverlayComposed = { overlayCompositions.incrementAndGet() }
            AssistantRecompositionProbe.onBackdropComposed = { backdropCompositions.incrementAndGet() }
            AssistantRecompositionProbe.onMessageBubbleComposed = { bubbleCompositions.incrementAndGet() }
            AssistantRecompositionProbe.onComposerComposed = { composerCompositions.incrementAndGet() }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { a ->
                    val conv = AssistantHistoryStore.Conversation()
                    conv.messages.add(AssistantHistoryStore.Message("user", "帮我看看周三下午有没有课"))
                    conv.messages.add(AssistantHistoryStore.Message("assistant", "周三下午14:00-15:40有大学体育。"))
                    a.conversationState = conv
                    a.showAssistantState = true
                }
                composeRule.waitForIdle()

                val beforeOverlay = overlayCompositions.get()
                val beforeBackdrop = backdropCompositions.get()
                val beforeBubbles = bubbleCompositions.get()
                val beforeComposer = composerCompositions.get()

                val inputNode = composeRule.onNode(hasSetTextAction())
                for (ch in listOf("明", "天", "加", "一", "课")) {
                    inputNode.performTextInput(ch)
                    composeRule.waitForIdle()
                }

                val overlayDelta = overlayCompositions.get() - beforeOverlay
                val backdropDelta = backdropCompositions.get() - beforeBackdrop
                val bubblesDelta = bubbleCompositions.get() - beforeBubbles
                val composerDelta = composerCompositions.get() - beforeComposer
                println(
                    "AFTER_METRICS_TYPING: type_overlay_delta=$overlayDelta " +
                        "type_backdrop_delta=$backdropDelta " +
                        "type_bubbles_delta=$bubblesDelta " +
                        "type_composer_delta=$composerDelta"
                )

                assertEquals("Typing must not recompose AssistantOverlay", 0, overlayDelta)
                assertEquals("Typing must not recompose ambient backdrop Canvas", 0, backdropDelta)
                assertEquals("Typing must not recompose MessageBubble items", 0, bubblesDelta)
                assertTrue("AssistantComposerBar must recompose for each typed character", composerDelta >= 5)

                // Verify new-chat button still clears composer draft
                composeRule.onNodeWithContentDescription("新对话").performClick()
                composeRule.waitForIdle()
                composeRule.onNode(hasSetTextAction()).assert(hasText(""))
            }
        } finally {
            AssistantRecompositionProbe.onOverlayComposed = null
            AssistantRecompositionProbe.onBackdropComposed = null
            AssistantRecompositionProbe.onMessageBubbleComposed = null
            AssistantRecompositionProbe.onComposerComposed = null
        }
    }

    @Test
    fun draggingAssistantSheetSkipsOverlayRecompositionAndDismissesPastThreshold() {
        seedItems()
        val overlayCompositions = AtomicInteger(0)
        val backdropCompositions = AtomicInteger(0)

        try {
            AssistantRecompositionProbe.onOverlayComposed = { overlayCompositions.incrementAndGet() }
            AssistantRecompositionProbe.onBackdropComposed = { backdropCompositions.incrementAndGet() }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { a ->
                    val conv = AssistantHistoryStore.Conversation()
                    conv.messages.add(AssistantHistoryStore.Message("user", "测试拖拽"))
                    a.conversationState = conv
                    a.showAssistantState = true
                }
                composeRule.waitForIdle()

                val beforeOverlay = overlayCompositions.get()
                val beforeBackdrop = backdropCompositions.get()

                // Pull down on the grabber pill below dismiss threshold across multiple frames and release to spring back
                composeRule.onNode(isDialog()).performTouchInput {
                    val startX = centerX
                    val startY = top + 28f
                    down(Offset(startX, startY))
                    for (step in 1..6) {
                        moveBy(Offset(0f, 12f), delayMillis = 16L)
                    }
                    up()
                }
                composeRule.waitForIdle()

                val dragOverlayDelta = overlayCompositions.get() - beforeOverlay
                val dragBackdropDelta = backdropCompositions.get() - beforeBackdrop
                println("AFTER_METRICS_DRAG: drag_overlay_delta=$dragOverlayDelta drag_backdrop_delta=$dragBackdropDelta")

                assertEquals("Dragging assistant sheet must not recompose AssistantOverlay", 0, dragOverlayDelta)
                assertEquals("Dragging assistant sheet must not recompose ambient backdrop", 0, dragBackdropDelta)

                // Pull down past dismiss threshold still closes the assistant
                composeRule.onNode(isDialog()).performTouchInput {
                    val startX = centerX
                    val startY = top + 28f
                    down(Offset(startX, startY))
                    for (step in 1..10) {
                        moveBy(Offset(0f, 25f), delayMillis = 16L)
                    }
                    up()
                }
                composeRule.waitForIdle()
                scenario.onActivity { a ->
                    assertFalse("Pulling past threshold should close assistant", a.showAssistantState)
                }
            }
        } finally {
            AssistantRecompositionProbe.onOverlayComposed = null
            AssistantRecompositionProbe.onBackdropComposed = null
        }
    }

    @Test
    fun yiClassThemeMemoizesColorSchemeAndExtendedColorsWhenInputsUnchanged() {
        var tick by mutableIntStateOf(0)
        var presetId by mutableIntStateOf(0)
        var themeMode by mutableIntStateOf(1)
        val seenSchemes = mutableListOf<ColorScheme>()
        val seenExtended = mutableListOf<YIExtendedColors>()

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val currentTick = tick
                    YIClassTheme(
                        themeMode = themeMode,
                        dynamicColor = false,
                        accentPresetId = presetId
                    ) {
                        seenSchemes.add(MaterialTheme.colorScheme)
                        seenExtended.add(LocalYIColors.current)
                        Text("tick=$currentTick")
                    }
                }
            }
            composeRule.waitForIdle()
            assertEquals(1, seenSchemes.size)

            // Force parent recomposition with identical theme inputs
            tick = 1
            composeRule.waitForIdle()
            assertEquals(2, seenSchemes.size)
            assertSame("ColorScheme must be memoized when theme inputs do not change", seenSchemes[0], seenSchemes[1])
            assertSame("YIExtendedColors must be memoized when theme inputs do not change", seenExtended[0], seenExtended[1])

            // Change accent preset -> must allocate new theme objects
            presetId = 1
            composeRule.waitForIdle()
            assertEquals(3, seenSchemes.size)
            assertNotSame("ColorScheme must update when accentPresetId changes", seenSchemes[1], seenSchemes[2])
            assertNotSame("YIExtendedColors must update when accentPresetId changes", seenExtended[1], seenExtended[2])

            // Change themeMode -> must allocate new theme objects
            themeMode = 2
            composeRule.waitForIdle()
            assertEquals(4, seenSchemes.size)
            assertNotSame("ColorScheme must update when themeMode changes", seenSchemes[2], seenSchemes[3])
            assertNotSame("YIExtendedColors must update when themeMode changes", seenExtended[2], seenExtended[3])
        }
    }

    @Test
    fun cleanLocationReusesPrecompiledRegexAndFormatsConsistently() {
        val regexField = YIFormat::class.java.getDeclaredField("WHITESPACE_REGEX")
        regexField.isAccessible = true
        val initialRegex = regexField.get(YIFormat) as Regex

        assertEquals("致明楼 507", YIFormat.cleanLocation("致明楼_507"))
        assertEquals("致明楼 2号多媒体教室", YIFormat.cleanLocation("  致明楼__2号多媒体教室  "))
        assertEquals("启真楼 503", YIFormat.cleanLocation("启真楼\t\t503"))
        assertEquals("教学楼 A 101", YIFormat.cleanLocation(" \t教学楼_A\n  101\r\n "))
        assertEquals("", YIFormat.cleanLocation(null))
        assertEquals("", YIFormat.cleanLocation("   \t\n  "))
        assertEquals("", YIFormat.cleanLocation("___"))

        val afterRegex = regexField.get(YIFormat) as Regex
        assertSame("YIFormat.cleanLocation must reuse a single precompiled Regex instance", initialRegex, afterRegex)
    }

    @Test
    fun gridCardHeightTierMatchesDiscreteThresholds() {
        assertEquals(GridCardHeightTier.COMPACT, GridCardHeightTier.fromHeight(40.dp))
        assertEquals(GridCardHeightTier.COMPACT, GridCardHeightTier.fromHeight(57.9.dp))
        assertEquals(GridCardHeightTier.STANDARD, GridCardHeightTier.fromHeight(58.dp))
        assertEquals(GridCardHeightTier.STANDARD, GridCardHeightTier.fromHeight(91.9.dp))
        assertEquals(GridCardHeightTier.MEDIUM, GridCardHeightTier.fromHeight(92.dp))
        assertEquals(GridCardHeightTier.MEDIUM, GridCardHeightTier.fromHeight(127.9.dp))
        assertEquals(GridCardHeightTier.TALL, GridCardHeightTier.fromHeight(128.dp))

        assertTrue(GridCardHeightTier.COMPACT.isCompact)
        assertFalse(GridCardHeightTier.COMPACT.isMedium)
        assertFalse(GridCardHeightTier.COMPACT.isTall)

        assertFalse(GridCardHeightTier.STANDARD.isCompact)
        assertFalse(GridCardHeightTier.STANDARD.isMedium)
        assertFalse(GridCardHeightTier.STANDARD.isTall)

        assertFalse(GridCardHeightTier.MEDIUM.isCompact)
        assertTrue(GridCardHeightTier.MEDIUM.isMedium)
        assertFalse(GridCardHeightTier.MEDIUM.isTall)

        assertFalse(GridCardHeightTier.TALL.isCompact)
        assertTrue(GridCardHeightTier.TALL.isMedium)
        assertTrue(GridCardHeightTier.TALL.isTall)
    }

    @Test
    fun togglingEveningClassesInWeekGridSkipsPerFrameGridAndCardRecompositions() {
        val termMonday = LocalDate.of(2026, 8, 31)
        val monday = LocalDate.of(2026, 11, 9)
        val starts = Schedule.STARTS
        val ends = Schedule.ENDS

        // Build 28 realistic weekly items across Mon..Sun:
        // - 2-period courses, 1-period courses, an overlapping pair on Monday periods 1-2,
        //   and evening courses in periods 9-10.
        val items = mutableListOf<Item>()
        var idCounter = 1
        fun addCourse(
            day: Int,
            startPeriod: Int,
            endPeriod: Int,
            title: String,
            location: String = "致明楼_${100 + idCounter}"
        ): Item {
            val item = Item().apply {
                id = "c-${idCounter++}"
                type = "COURSE"
                this.title = title
                this.day = day
                weeks = "1-18"
                start = starts[startPeriod]
                end = ends[endPeriod]
                this.location = location
                teacher = "教师$day"
                color = (idCounter - 1) % 6
            }
            items.add(item)
            return item
        }

        // Overlapping conflict pair on Monday periods 0..1
        val overlapA = addCourse(day = 1, startPeriod = 0, endPeriod = 1, title = "重叠课程甲")
        val overlapB = addCourse(day = 1, startPeriod = 0, endPeriod = 1, title = "重叠课程乙")
        // Single 2-period course on Tuesday periods 0..1
        val singleCourse = addCourse(day = 2, startPeriod = 0, endPeriod = 1, title = "高等数学")
        // Fill remaining days to reach 33 visible items (29 daytime + 4 evening)
        for (d in 1..7) {
            if (d != 1 && d != 2) {
                addCourse(day = d, startPeriod = 0, endPeriod = 1, title = "早课D$d")
            }
            addCourse(day = d, startPeriod = 2, endPeriod = 3, title = "上午课D$d")
            addCourse(day = d, startPeriod = 4, endPeriod = 5, title = "下午课D$d")
            addCourse(day = d, startPeriod = 6, endPeriod = 6, title = "单节选修D$d")
            if (d <= 4) {
                addCourse(day = d, startPeriod = 8, endPeriod = 9, title = "晚间研讨D$d")
            }
        }
        assertEquals(33, items.size)

        val gridContentCompositions = AtomicInteger(0)
        val breakBandCompositions = AtomicInteger(0)
        val cardCompositions = ConcurrentHashMap<String, AtomicInteger>()
        val stackedConflictCardCompositions = ConcurrentHashMap<String, AtomicInteger>()
        val accessibleCardCompositions = ConcurrentHashMap<String, AtomicInteger>()
        var eveningOverride by mutableStateOf<Boolean?>(false)
        var clickedItemId: String? = null
        var clickedDate: LocalDate? = null

        try {
            WeekGridRecompositionProbe.onGridContentComposed = { gridContentCompositions.incrementAndGet() }
            WeekGridRecompositionProbe.onBreakBandComposed = { breakBandCompositions.incrementAndGet() }
            WeekGridRecompositionProbe.onGridCourseCardComposed = { id ->
                cardCompositions.computeIfAbsent(id) { AtomicInteger(0) }.incrementAndGet()
            }
            WeekGridRecompositionProbe.onStackedConflictCardComposed = { id ->
                stackedConflictCardCompositions.computeIfAbsent(id) { AtomicInteger(0) }.incrementAndGet()
            }
            ScheduleCardRecompositionProbe.onAccessibleScheduleCardComposed = { id ->
                accessibleCardCompositions.computeIfAbsent(id) { AtomicInteger(0) }.incrementAndGet()
            }

            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                WeekGridStage(
                                    items = items,
                                    termMonday = termMonday,
                                    zone = ZoneId.of("Asia/Shanghai"),
                                    starts = starts,
                                    ends = ends,
                                    monday = monday,
                                    selectedDate = monday,
                                    eveningOverride = eveningOverride,
                                    onSelectDate = {},
                                    onShiftWeek = {},
                                    onToggleEvening = { eveningOverride = it },
                                    onOpenDetail = { item, date ->
                                        clickedItemId = item.id
                                        clickedDate = date
                                    }
                                )
                            }
                        }
                    }
                }
                composeRule.waitForIdle()

                // Verify initial collapsed (8-period) layout geometry (overlapping courses stack into one full-column card after PR #35)
                val singleBefore = composeRule.onNode(hasContentDescription(singleCourse.title, substring = true))
                    .fetchSemanticsNode().boundsInRoot
                val overlapBefore = composeRule.onNode(hasContentDescription(overlapA.title, substring = true))
                    .fetchSemanticsNode().boundsInRoot
                assertEquals("Stacked conflict card shares top with single 2-period card", singleBefore.top, overlapBefore.top, 1f)
                assertEquals("Stacked conflict card shares height with single 2-period card", singleBefore.height, overlapBefore.height, 1f)
                assertTrue(
                    "StackedConflictCourseCard must record initial composition for overlapA",
                    (stackedConflictCardCompositions[overlapA.id]?.get() ?: 0) >= 1
                )

                // Step frame-by-frame through the full spring animation when expanding evening classes
                composeRule.mainClock.autoAdvance = false
                try {
                    val gridBeforeToggle = gridContentCompositions.get()
                    val breakBeforeToggle = breakBandCompositions.get()

                    // Trigger toggle (frame 0) and flush snapshot so toggle composition runs before animation frames
                    composeRule.runOnIdle {
                        eveningOverride = true
                        Snapshot.sendApplyNotifications()
                    }
                    composeRule.mainClock.advanceTimeByFrame()
                    if (gridContentCompositions.get() == gridBeforeToggle) {
                        composeRule.mainClock.advanceTimeBy(16L)
                    }
                    composeRule.waitForIdle()

                    val gridAfterToggleFrame = gridContentCompositions.get()
                    val breakAfterToggleFrame = breakBandCompositions.get()
                    val cardsSnapshotAfterToggle = cardCompositions.mapValues { it.value.get() }
                    val stackedSnapshotAfterToggle = stackedConflictCardCompositions.mapValues { it.value.get() }
                    val accessibleSnapshotAfterToggle = accessibleCardCompositions.mapValues { it.value.get() }

                    // Drive 45 spring animation frames (~720ms > 550ms settle time)
                    repeat(45) {
                        composeRule.mainClock.advanceTimeBy(16L)
                    }
                    composeRule.waitForIdle()

                    val gridAnimDelta = gridContentCompositions.get() - gridAfterToggleFrame
                    val breakAnimDelta = breakBandCompositions.get() - breakAfterToggleFrame
                    val maxCardAnimDelta = cardCompositions.entries.maxOfOrNull { (id, count) ->
                        count.get() - (cardsSnapshotAfterToggle[id] ?: 0)
                    } ?: 0
                    val totalCardAnimDelta = cardCompositions.entries.sumOf { (id, count) ->
                        count.get() - (cardsSnapshotAfterToggle[id] ?: 0)
                    }
                    val maxStackedAnimDelta = stackedConflictCardCompositions.entries.maxOfOrNull { (id, count) ->
                        count.get() - (stackedSnapshotAfterToggle[id] ?: 0)
                    } ?: 0
                    val maxAccessibleAnimDelta = accessibleCardCompositions.entries.maxOfOrNull { (id, count) ->
                        count.get() - (accessibleSnapshotAfterToggle[id] ?: 0)
                    } ?: 0

                    println(
                        "AFTER_METRICS_WEEK_GRID_EXPAND: toggle_grid=${gridAfterToggleFrame - gridBeforeToggle} " +
                            "anim_grid_delta=$gridAnimDelta anim_break_delta=$breakAnimDelta " +
                            "max_card_anim_delta=$maxCardAnimDelta total_card_anim_delta=$totalCardAnimDelta " +
                            "max_stacked_anim_delta=$maxStackedAnimDelta " +
                            "max_accessible_anim_delta=$maxAccessibleAnimDelta"
                    )

                    assertEquals(
                        "WeekGridStage grid content must perform 0 recompositions on intermediate rowH animation frames",
                        0,
                        gridAnimDelta
                    )
                    assertEquals(
                        "BreakBand must perform 0 recompositions on intermediate rowH animation frames",
                        0,
                        breakAnimDelta
                    )
                    assertTrue(
                        "Each GridCourseCard must recompose at most once during rowH animation (threshold crossing only), got $maxCardAnimDelta",
                        maxCardAnimDelta <= 1
                    )
                    assertTrue(
                        "Each StackedConflictCourseCard must recompose at most once during rowH animation (threshold crossing only), got $maxStackedAnimDelta",
                        maxStackedAnimDelta <= 1
                    )
                    assertTrue(
                        "Each AccessibleScheduleCard must recompose at most once during rowH animation, got $maxAccessibleAnimDelta",
                        maxAccessibleAnimDelta <= 1
                    )
                    assertEquals(
                        "WeekGridStage grid content should recompose only once for the toggle itself",
                        1,
                        gridAfterToggleFrame - gridBeforeToggle
                    )
                    assertTrue(
                        "BreakBand should only compose newly added evening band on toggle",
                        breakAfterToggleFrame - breakBeforeToggle <= 2
                    )

                    // Verify expanded (10-period) layout geometry shrunk smoothly and evening items appeared
                    val singleAfterExpand = composeRule.onNode(hasContentDescription(singleCourse.title, substring = true))
                        .fetchSemanticsNode().boundsInRoot
                    val overlapAfterExpand = composeRule.onNode(hasContentDescription(overlapA.title, substring = true))
                        .fetchSemanticsNode().boundsInRoot

                    assertTrue(
                        "Expanding to 10 periods must shrink 2-period card height (${singleBefore.height} -> ${singleAfterExpand.height})",
                        singleAfterExpand.height < singleBefore.height - 5f
                    )
                    assertEquals("Stacked conflict card shares top after expand", singleAfterExpand.top, overlapAfterExpand.top, 1f)
                    assertEquals("Stacked conflict card shares height after expand", singleAfterExpand.height, overlapAfterExpand.height, 1f)
                    composeRule.onNode(hasContentDescription("晚间研讨D1", substring = true)).assertExists()

                    // Collapse evening classes back to 8 periods and verify animation recompositions + exact return coordinates
                    val gridBeforeCollapse = gridContentCompositions.get()
                    composeRule.runOnIdle {
                        eveningOverride = false
                        Snapshot.sendApplyNotifications()
                    }
                    composeRule.mainClock.advanceTimeByFrame()
                    if (gridContentCompositions.get() == gridBeforeCollapse) {
                        composeRule.mainClock.advanceTimeBy(16L)
                    }
                    composeRule.waitForIdle()

                    val gridAfterCollapseFrame = gridContentCompositions.get()
                    val breakAfterCollapseFrame = breakBandCompositions.get()
                    val cardsSnapshotAfterCollapse = cardCompositions.mapValues { it.value.get() }
                    val stackedSnapshotAfterCollapse = stackedConflictCardCompositions.mapValues { it.value.get() }

                    repeat(45) {
                        composeRule.mainClock.advanceTimeBy(16L)
                    }
                    composeRule.waitForIdle()

                    val collapseGridAnimDelta = gridContentCompositions.get() - gridAfterCollapseFrame
                    val collapseBreakAnimDelta = breakBandCompositions.get() - breakAfterCollapseFrame
                    val collapseMaxCardAnimDelta = cardCompositions.entries.maxOfOrNull { (id, count) ->
                        count.get() - (cardsSnapshotAfterCollapse[id] ?: 0)
                    } ?: 0
                    val collapseMaxStackedAnimDelta = stackedConflictCardCompositions.entries.maxOfOrNull { (id, count) ->
                        count.get() - (stackedSnapshotAfterCollapse[id] ?: 0)
                    } ?: 0

                    assertEquals("Collapse intermediate frames must trigger 0 grid recompositions", 0, collapseGridAnimDelta)
                    assertEquals("Collapse intermediate frames must trigger 0 BreakBand recompositions", 0, collapseBreakAnimDelta)
                    assertTrue(
                        "Collapse intermediate frames must trigger <= 1 recomposition per card, got $collapseMaxCardAnimDelta",
                        collapseMaxCardAnimDelta <= 1
                    )
                    assertTrue(
                        "Collapse intermediate frames must trigger <= 1 recomposition per stacked conflict card, got $collapseMaxStackedAnimDelta",
                        collapseMaxStackedAnimDelta <= 1
                    )

                    val singleAfterCollapse = composeRule.onNode(hasContentDescription(singleCourse.title, substring = true))
                        .fetchSemanticsNode().boundsInRoot
                    assertEquals("Card top coordinate must return to original after collapse", singleBefore.top, singleAfterCollapse.top, 1.5f)
                    assertEquals("Card height must return to original after collapse", singleBefore.height, singleAfterCollapse.height, 1.5f)
                } finally {
                    composeRule.mainClock.autoAdvance = true
                }

                // Verify stable click callback still delivers exact item & date
                composeRule.onNode(hasContentDescription(singleCourse.title, substring = true)).performClick()
                composeRule.waitForIdle()
                assertEquals(singleCourse.id, clickedItemId)
                assertEquals(monday.plusDays(1), clickedDate)
            }
        } finally {
            WeekGridRecompositionProbe.onGridContentComposed = null
            WeekGridRecompositionProbe.onBreakBandComposed = null
            WeekGridRecompositionProbe.onGridCourseCardComposed = null
            WeekGridRecompositionProbe.onStackedConflictCardComposed = null
            ScheduleCardRecompositionProbe.onAccessibleScheduleCardComposed = null
        }
    }
}
