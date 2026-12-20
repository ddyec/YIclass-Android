package com.ddyec.yiclass.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.ui.assistant.AssistantRecompositionProbe
import com.ddyec.yiclass.ui.components.DockRecompositionProbe
import com.ddyec.yiclass.ui.components.YIFormat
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
                composeRule.onRoot().performTouchInput {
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
                composeRule.onRoot().performTouchInput {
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
}
