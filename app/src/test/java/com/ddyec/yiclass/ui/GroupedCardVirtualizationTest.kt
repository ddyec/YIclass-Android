package com.ddyec.yiclass.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.ui.agenda.AgendaRecompositionProbe
import com.ddyec.yiclass.ui.agenda.AgendaScreen
import com.ddyec.yiclass.ui.components.GroupedCardPosition
import com.ddyec.yiclass.ui.components.groupedCardItems
import com.ddyec.yiclass.ui.schedule.CatalogListStage
import com.ddyec.yiclass.ui.schedule.DayTimelineStage
import com.ddyec.yiclass.ui.schedule.ScheduleVirtualizationProbe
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupedCardVirtualizationTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val termMonday: LocalDate = LocalDate.of(2026, 8, 31)
    private val starts = intArrayOf(480, 535, 600, 655, 840, 895, 960, 1015, 1140, 1195)
    private val ends = intArrayOf(525, 580, 645, 700, 885, 940, 1005, 1060, 1185, 1240)

    private fun buildAgendaEvents(count: Int): List<Item> = (1..count).map { i ->
        Item().apply {
            id = "agenda-$i"
            type = "EVENT"
            title = "待办事项 $i"
            date = "2026-11-${10 + (i % 15)}"
            start = 540 + (i % 8) * 60
            end = start + 45
            location = "致明楼_${100 + i}"
            color = i % 6
            done = false
        }
    }

    private fun buildCatalogItemsInSingleDay(count: Int): List<Item> = (1..count).map { i ->
        Item().apply {
            id = "course-$i"
            type = if (i % 5 == 0) "EVENT" else "COURSE"
            title = "高等课程 $i"
            day = 1
            weeks = "1-16周"
            start = 480 + (i % 10) * 50
            end = start + 45
            location = "教学楼_${200 + i}"
            teacher = "教师$i"
            color = i % 6
        }
    }

    @Test
    fun agendaScreenVirtualizes50ItemsAndIsolatesToggleRecomposition() {
        val initialEvents = buildAgendaEvents(50)
        var itemsState by mutableStateOf(initialEvents)
        val composedIds = CopyOnWriteArrayList<String>()

        try {
            AgendaRecompositionProbe.onTaskRowComposed = { id -> composedIds.add(id) }

            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                            AgendaScreen(
                                items = itemsState,
                                zone = zone,
                                notificationsEnabled = true,
                                exactAlarmEnabled = true,
                                onRequestPermission = {},
                                onAddEvent = {},
                                onToggleDone = { target ->
                                    itemsState = itemsState.map { existing ->
                                        if (existing.id == target.id) {
                                            Item().apply {
                                                id = existing.id
                                                type = existing.type
                                                title = existing.title
                                                date = existing.date
                                                start = existing.start
                                                end = existing.end
                                                location = existing.location
                                                color = existing.color
                                                done = !existing.done
                                            }
                                        } else {
                                            existing
                                        }
                                    }
                                },
                                onOpenDetail = {}
                            )
                        }
                    }
                }
                composeRule.waitForIdle()

                val initialUniqueComposed = composedIds.toSet().size
                val initialTotalComposed = composedIds.size
                composedIds.clear()

                // Toggle the first visible open item; it moves out of open and the new top item shifts to TOP.
                composeRule.onNodeWithContentDescription("标记完成：待办事项 1").performClick()
                composeRule.waitForIdle()

                val toggleRecomposedCount = composedIds.size
                val toggleUniqueIds = composedIds.toSet()
                println(
                    "AFTER_METRICS_AGENDA: initial_unique=$initialUniqueComposed " +
                        "initial_total=$initialTotalComposed " +
                        "toggle_recomposed=$toggleRecomposedCount " +
                        "toggle_unique_ids=${toggleUniqueIds.size}"
                )

                assertTrue(
                    "Expected virtualized initial composition (< 20 of 50 rows), got $initialUniqueComposed",
                    initialUniqueComposed in 1..19
                )
                assertTrue(
                    "Expected isolated recomposition on single checkbox toggle (<= 4 rows), got $toggleRecomposedCount",
                    toggleRecomposedCount <= 4
                )
                composeRule.onNodeWithText("待完成 · 49").assertIsDisplayed()
            }
        } finally {
            AgendaRecompositionProbe.onTaskRowComposed = null
        }
    }

    @Test
    fun catalogListStageVirtualizes50ItemsUpfrontAndSupportsFiltering() {
        val catalogItems = buildCatalogItemsInSingleDay(50)
        val composedIds = CopyOnWriteArrayList<String>()

        try {
            ScheduleVirtualizationProbe.onCatalogRowComposed = { id -> composedIds.add(id) }

            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                            CatalogListStage(
                                items = catalogItems,
                                termMonday = termMonday,
                                monday = termMonday,
                                onOpenDetail = {}
                            )
                        }
                    }
                }
                composeRule.waitForIdle()

                val initialUniqueComposed = composedIds.toSet().size
                println("AFTER_METRICS_CATALOG: initial_unique=$initialUniqueComposed initial_total=${composedIds.size}")

                assertTrue(
                    "Expected virtualized catalog composition (< 20 of 50 rows), got $initialUniqueComposed",
                    initialUniqueComposed in 1..19
                )

                // Verify search filtering updates the virtualized day group accurately
                composeRule.onNode(hasSetTextAction()).performTextInput("高等课程 42")
                composeRule.waitForIdle()
                composeRule.onNodeWithText("教师42", substring = true).assertIsDisplayed()
                composeRule.onNodeWithText("1 项").assertIsDisplayed()
            }
        } finally {
            ScheduleVirtualizationProbe.onCatalogRowComposed = null
        }
    }

    @Test
    fun dayTimelineStageMemoizesOverlapGroupsAcrossUnrelatedRecompositions() {
        val selectedDate = termMonday
        val overlappingItems = listOf(
            Item().apply {
                id = "c1"
                type = "COURSE"
                title = "高等数学"
                day = 1
                weeks = "1-16周"
                start = 480
                end = 580
                color = 0
            },
            Item().apply {
                id = "c2"
                type = "COURSE"
                title = "线性代数"
                day = 1
                weeks = "1-16周"
                start = 520
                end = 620
                color = 1
            },
            Item().apply {
                id = "c3"
                type = "COURSE"
                title = "大学物理"
                day = 1
                weeks = "1-16周"
                start = 840
                end = 940
                color = 2
            }
        )
        var unrelatedTick by mutableIntStateOf(0)
        val overlapCalls = AtomicInteger(0)

        try {
            ScheduleVirtualizationProbe.onOverlapGroupsCalled = { overlapCalls.incrementAndGet() }

            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                            val tick = unrelatedTick
                            // Changing lambda identity forces DayTimelineStage to recompose while dayItems stays identical.
                            val dynamicOnAdd: () -> Unit = { if (tick < 0) Unit }
                            Column {
                                Text("tick=$tick")
                                DayTimelineStage(
                                    items = overlappingItems,
                                    termMonday = termMonday,
                                    zone = zone,
                                    starts = starts,
                                    ends = ends,
                                    monday = termMonday,
                                    selectedDate = selectedDate,
                                    onSelectDate = {},
                                    onMoveDay = {},
                                    onAddEvent = dynamicOnAdd,
                                    onOpenDetail = { _, _ -> }
                                )
                            }
                        }
                    }
                }
                composeRule.waitForIdle()

                val initialCalls = overlapCalls.get()
                assertEquals("Expected overlapGroups to run once initially", 1, initialCalls)
                // Both overlapping courses show the conflict badge
                composeRule.onAllNodesWithText("时间冲突").assertCountEquals(2)

                for (i in 1..5) {
                    unrelatedTick = i
                    composeRule.waitForIdle()
                }

                val extraCalls = overlapCalls.get() - initialCalls
                println("AFTER_METRICS_TIMELINE: initial_overlap_calls=$initialCalls extra_overlap_calls=$extraCalls")
                assertEquals("Unrelated recompositions must trigger zero extra overlapGroups calls", 0, extraCalls)
                composeRule.onAllNodesWithText("时间冲突").assertCountEquals(2)
            }
        } finally {
            ScheduleVirtualizationProbe.onOverlapGroupsCalled = null
        }
    }

    @Test
    fun groupedCardItemsAssignsPositionsAndStacksWithZeroVerticalGap() {
        val observedPositions = mutableMapOf<String, GroupedCardPosition>()

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    YIClassTheme(themeMode = 1, dynamicColor = false, accentPresetId = 0) {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            groupedCardItems(
                                items = listOf("only"),
                                key = { _, id -> "single_$id" }
                            ) { _, id, pos ->
                                observedPositions[id] = pos
                                Text(
                                    text = id,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("row_$id")
                                )
                            }
                            groupedCardItems(
                                items = listOf("first", "second", "third", "fourth"),
                                key = { _, id -> "multi_$id" }
                            ) { _, id, pos ->
                                observedPositions[id] = pos
                                Text(
                                    text = id,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .padding(horizontal = 16.dp)
                                        .testTag("row_$id")
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(GroupedCardPosition.SINGLE, observedPositions["only"])
            assertEquals(GroupedCardPosition.TOP, observedPositions["first"])
            assertEquals(GroupedCardPosition.MIDDLE, observedPositions["second"])
            assertEquals(GroupedCardPosition.MIDDLE, observedPositions["third"])
            assertEquals(GroupedCardPosition.BOTTOM, observedPositions["fourth"])

            val firstBounds = composeRule.onNodeWithTag("row_first").getUnclippedBoundsInRoot()
            val secondBounds = composeRule.onNodeWithTag("row_second").getUnclippedBoundsInRoot()
            val thirdBounds = composeRule.onNodeWithTag("row_third").getUnclippedBoundsInRoot()
            val fourthBounds = composeRule.onNodeWithTag("row_fourth").getUnclippedBoundsInRoot()

            assertTrue(
                "Adjacent rows in a grouped card must stack with zero vertical gap (first.bottom=${firstBounds.bottom}, second.top=${secondBounds.top})",
                abs((secondBounds.top - firstBounds.bottom).value) < 0.5f
            )
            assertTrue(
                "Adjacent rows in a grouped card must stack with zero vertical gap (second.bottom=${secondBounds.bottom}, third.top=${thirdBounds.top})",
                abs((thirdBounds.top - secondBounds.bottom).value) < 0.5f
            )
            assertTrue(
                "Adjacent rows in a grouped card must stack with zero vertical gap (third.bottom=${thirdBounds.bottom}, fourth.top=${fourthBounds.top})",
                abs((fourthBounds.top - thirdBounds.bottom).value) < 0.5f
            )
        }
    }
}
