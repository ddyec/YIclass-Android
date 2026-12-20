package com.ddyec.yiclass.ui

import android.content.Context
import android.os.Looper
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantModalAccessibilityTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        Settings(context).put("term", "2026-08-31")
        Store(context).use { db ->
            val item = Item().apply {
                title = "高等数学"
                day = 1
                weeks = "1-18"
                start = 510
                end = 610
                location = "致明楼_201"
                teacher = "赵老师"
            }
            db.replace(0, listOf(item))
        }
    }

    private fun collectSubtreeTexts(node: SemanticsNode, out: MutableList<String>) {
        node.config.getOrNull(SemanticsProperties.Text)?.forEach { out.add(it.text) }
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { out.add(it) }
        node.children.forEach { collectSubtreeTexts(it, out) }
    }

    private fun hasAncestorWithLiveRegion(node: SemanticsNode, mode: LiveRegionMode): Boolean {
        var cur: SemanticsNode? = node
        while (cur != null) {
            if (cur.config.getOrNull(SemanticsProperties.LiveRegion) == mode) return true
            cur = cur.parent
        }
        return false
    }

    private fun waitUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            if (condition()) return
            Thread.sleep(20L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
        assertTrue("Condition not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun assistantOverlayRendersInModalDialogWithPaneTitleAndIsolatesBackgroundScreens() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (page in 0..2) {
                scenario.onActivity { a ->
                    a.pageState = page
                    a.selectedDateState = LocalDate.of(2026, 11, 9)
                    a.mondayState = LocalDate.of(2026, 11, 9)
                    a.showAssistantState = true
                }
                composeRule.waitForIdle()

                val dialogNode = composeRule.onNode(isDialog()).fetchSemanticsNode()
                val dialogTexts = mutableListOf<String>()
                collectSubtreeTexts(dialogNode, dialogTexts)

                // Assistant modal root exposes paneTitle and assistant content inside Dialog window
                val paneNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "AI 课表助手")
                ).fetchSemanticsNodes()
                assertEquals("Assistant Dialog should expose paneTitle on page $page", 1, paneNodes.size)
                assertTrue(
                    "Assistant prompt should be inside Dialog tree",
                    dialogTexts.any { it.contains("我们应该安排什么？") }
                )

                // Background ScheduleScreen, AgendaScreen, SettingsScreen, and FloatingGlassDock nodes
                // must NOT be reachable inside the modal Dialog traversal tree
                assertFalse(
                    "Background ScheduleScreen course must not be inside Assistant Dialog",
                    dialogTexts.any { it.contains("高等数学") }
                )
                assertFalse(
                    "Background SettingsScreen heading must not be inside Assistant Dialog",
                    dialogTexts.any { it == "外观" }
                )
                assertFalse(
                    "Background FloatingGlassDock tabs must not be inside Assistant Dialog",
                    dialogTexts.any { it == "课表" || it == "日程" || it == "设置" }
                )

                scenario.onActivity { a -> a.showAssistantState = false }
                composeRule.waitForIdle()
            }
        }
    }

    @Test
    fun systemBackAndScrimTapDismissAssistantDialog() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // 1. Open Assistant and dismiss via system Back on the Dialog
            scenario.onActivity { a -> a.showAssistantState = true }
            composeRule.waitForIdle()
            composeRule.onNode(isDialog()).assertIsDisplayed()

            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull("Assistant should be backed by a platform Dialog", dialog)
            assertTrue("Assistant Dialog should be showing", dialog!!.isShowing)

            scenario.onActivity {
                dialog.onBackPressed()
            }
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertFalse("System back press must dismiss Assistant Dialog", a.showAssistantState)
            }

            // 2. Reopen Assistant and dismiss by tapping the scrim
            scenario.onActivity { a -> a.showAssistantState = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("assistant_scrim").performClick()
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertFalse("Tapping scrim must dismiss Assistant Dialog", a.showAssistantState)
            }
        }
    }

    @Test
    fun showToastWhileAssistantOpenRendersInsideDialogWithPoliteLiveRegion() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a -> a.showAssistantState = true }
            composeRule.waitForIdle()

            // Trigger toast while AssistantOverlay is open (same path as undo/validation toasts)
            scenario.onActivity { a -> a.showToast("已撤销本次修改") }
            waitUntil {
                composeRule.onAllNodesWithText("已撤销本次修改").fetchSemanticsNodes().isNotEmpty()
            }

            // Snackbar must be rendered inside the Dialog window (above assistant UI, not behind it)
            val snackbarNode = composeRule.onNode(
                hasText("已撤销本次修改") and hasAnyAncestor(isDialog())
            ).fetchSemanticsNode()
            assertTrue(
                "Snackbar inside Assistant Dialog must expose LiveRegionMode.Polite",
                hasAncestorWithLiveRegion(snackbarNode, LiveRegionMode.Polite)
            )

            // Only one SnackbarHost live-region container should be mounted at a time
            val allToastNodes = composeRule.onAllNodesWithText("已撤销本次修改").fetchSemanticsNodes()
            assertEquals("Only one SnackbarHost must render the toast", 1, allToastNodes.size)
        }
    }

    @Test
    fun busyBannerAndLoadingAlertDialogExposePoliteLiveRegion() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // 1. Assistant busy banner exposes LiveRegionMode.Polite
            scenario.onActivity { a ->
                val conv = AssistantHistoryStore.Conversation()
                conv.messages.add(AssistantHistoryStore.Message("user", "帮我整理课表"))
                a.conversationState = conv
                a.assistantBusyState = true
                a.showAssistantState = true
            }
            composeRule.waitForIdle()

            val busyNode = composeRule.onNodeWithText("正在整理课表方案…").fetchSemanticsNode()
            assertEquals(
                LiveRegionMode.Polite,
                busyNode.config.getOrNull(SemanticsProperties.LiveRegion)
            )

            // 2. Loading AlertDialog status row exposes LiveRegionMode.Polite
            scenario.onActivity { a ->
                a.assistantBusyState = false
                a.showAssistantState = false
                a.loadingMessageState = "识别课程、星期、节次和单双周…"
            }
            composeRule.waitForIdle()

            val loadingNode = composeRule.onNodeWithText("识别课程、星期、节次和单双周…").fetchSemanticsNode()
            assertTrue(
                "Loading AlertDialog status row must expose LiveRegionMode.Polite",
                hasAncestorWithLiveRegion(loadingNode, LiveRegionMode.Polite)
            )
        }
    }

    @Test
    fun nestedHistoryAndAiConfigSheetsRenderAboveAssistantDialogAndDismissCleanly() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a -> a.showAssistantState = true }
            composeRule.waitForIdle()
            val assistantDialog = ShadowDialog.getLatestDialog()
            assertNotNull("Assistant should open a platform Dialog", assistantDialog)

            // 1. Open showHistory modal bottom sheet from inside AssistantOverlay
            composeRule.onNodeWithContentDescription("历史记录").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("历史记录").assertIsDisplayed()

            val historyDialog = ShadowDialog.getLatestDialog()
            assertNotNull("History ModalBottomSheet should open its own Dialog window", historyDialog)
            assertTrue("History sheet Dialog must be distinct from Assistant Dialog", historyDialog !== assistantDialog)
            scenario.onActivity { historyDialog!!.onBackPressed() }
            composeRule.waitForIdle()
            // Assistant Dialog remains open and interactive after history dismisses
            composeRule.onNodeWithText("我们应该安排什么？").assertIsDisplayed()

            // 2. Open ActiveSheet.AiConfig from inside AssistantOverlay
            composeRule.onNodeWithContentDescription("切换 AI 模型").performClick()
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(ActiveSheet.AiConfig, a.activeSheetState)
            }
            composeRule.onNodeWithText("DeepSeek AI 助手").assertIsDisplayed()

            // Dismiss AiConfig sheet and confirm AssistantOverlay stays open and focused
            val aiConfigDialog = ShadowDialog.getLatestDialog()
            assertNotNull("AiConfig ModalBottomSheet should open above Assistant Dialog", aiConfigDialog)
            assertTrue("AiConfig sheet Dialog must be distinct from Assistant Dialog", aiConfigDialog !== assistantDialog)
            scenario.onActivity { aiConfigDialog!!.onBackPressed() }
            composeRule.waitForIdle()
            scenario.onActivity { a ->
                assertEquals(ActiveSheet.None, a.activeSheetState)
                assertTrue("Assistant Dialog must remain open after AiConfig dismisses", a.showAssistantState)
            }
            composeRule.onNodeWithText("我们应该安排什么？").assertIsDisplayed()
        }
    }
}
