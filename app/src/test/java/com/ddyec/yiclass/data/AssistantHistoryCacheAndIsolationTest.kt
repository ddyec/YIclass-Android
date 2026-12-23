package com.ddyec.yiclass.data

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.YIApplication
import com.ddyec.yiclass.ai.AssistantClient
import com.ddyec.yiclass.ai.LocalDelayedHttpServer
import com.ddyec.yiclass.ai.createLocalAssistantClient
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.Schedule
import com.ddyec.yiclass.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
class AssistantHistoryCacheAndIsolationTest {

    private lateinit var context: Context

    private fun drainHistoryExecutor() {
        val latch = CountDownLatch(1)
        YIApplication.historyExecutor(context).execute { latch.countDown() }
        assertTrue("historyExecutor timed out", latch.await(5, TimeUnit.SECONDS))
    }

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        drainHistoryExecutor()
        StoreTestHooks.reset()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        context.getSharedPreferences("secrets", 0).edit().clear().commit()
        File(context.filesDir, "assistant-history.json").delete()
        File(context.filesDir, "yiclass-schedule.json").delete()
    }

    @After
    fun tearDown() {
        drainHistoryExecutor()
        StoreTestHooks.reset()
        val method = SecretStore::class.java.declaredMethods.firstOrNull { it.name == "setKeyLoaderForTest" }
        method?.isAccessible = true
        method?.invoke(null, null)
    }

    private fun buildItems(count: Int = 40): List<Item> = (0 until count).map { idx ->
        Item().apply {
            id = "course-$idx"
            title = "高等数学 $idx"
            day = (idx % 5) + 1
            weeks = "1-18周"
            start = 510 + (idx % 4) * 120
            end = start + 100
            location = "致明楼_${101 + idx}"
            teacher = "教师$idx"
            notes = "课程备注内容 $idx"
            color = idx % 6
            excludedDates = hashSetOf("2026-09-14", "2026-10-01")
        }
    }

    private fun buildConversation(idx: Int): AssistantHistoryStore.Conversation =
        AssistantHistoryStore.Conversation().apply {
            id = "conv-$idx"
            title = "课表调整对话 $idx"
            updatedAt = 1700000000000L + idx * 1000L
            repeat(6) { m ->
                messages.add(
                    AssistantHistoryStore.Message(
                        if (m % 2 == 0) "user" else "assistant",
                        "消息内容 $idx-$m：请帮我调整周三上午的课程安排并检查冲突。"
                    ).apply {
                        summaryLines = arrayListOf("修改：高等数学 $m", "新增：大学英语 $m")
                        conflicts = arrayListOf("周三 08:30 冲突")
                    }
                )
                modelHistory.add(
                    AssistantClient.Turn(
                        if (m % 2 == 0) "user" else "assistant",
                        "Turn payload $idx-$m"
                    )
                )
            }
        }

    private fun drainActivity(scenario: ActivityScenario<MainActivity>) {
        repeat(4) {
            val storageLatch = CountDownLatch(1)
            val historyLatch = CountDownLatch(1)
            val workerLatch = CountDownLatch(1)
            val aiLatch = CountDownLatch(1)
            scenario.onActivity { a ->
                a.storageExecutor.execute { storageLatch.countDown() }
                a.historyExecutor.execute { historyLatch.countDown() }
                a.worker.execute { workerLatch.countDown() }
                a.aiExecutor.execute { aiLatch.countDown() }
            }
            assertTrue("storageExecutor timed out", storageLatch.await(5, TimeUnit.SECONDS))
            assertTrue("historyExecutor timed out", historyLatch.await(5, TimeUnit.SECONDS))
            assertTrue("worker timed out", workerLatch.await(5, TimeUnit.SECONDS))
            assertTrue("aiExecutor timed out", aiLatch.await(5, TimeUnit.SECONDS))
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun storeCachesArchiveInMemoryAndInvalidatesOnExternalModification() {
        val store = AssistantHistoryStore(context)
        val loadCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryLoad { loadCount.incrementAndGet() }

        // Initial load hits disk once
        val initial = store.load()
        assertEquals(0, initial.conversations.size)
        assertEquals(1, loadCount.get())

        // Subsequent loads & mutations hit disk 0 additional times
        store.load()
        val afterSave = store.saveConversation(buildConversation(1))
        val afterRev = store.recordRevision("测试修订", buildItems(5))
        val afterDelete = store.deleteConversation("conv-1")
        assertEquals(1, loadCount.get())
        assertEquals(1, afterSave.conversations.size)
        assertEquals(1, afterRev.revisions.size)
        assertEquals(5, afterRev.revisions[0].items.size)
        assertEquals(0, afterDelete.conversations.size)

        // External write via a separate store instance invalidates the cache on next load
        val external = AssistantHistoryStore(context)
        external.saveConversation(buildConversation(99))
        loadCount.set(0)

        val reloaded = store.load()
        assertEquals("External file change must trigger disk reload", 1, loadCount.get())
        assertEquals(1, reloaded.conversations.size)
        assertEquals("conv-99", reloaded.conversations[0].id)

        // Second load after external reload is cached again
        store.load()
        assertEquals(1, loadCount.get())
    }

    @Test
    fun storeReturnsDefensiveCopiesAndPreservesJsonCompatibilityAndLimits() {
        val store = AssistantHistoryStore(context)
        val conv = buildConversation(1).apply {
            messages[0].conflicts = ArrayList((0 until Schedule.MAX_CONFLICTS + 10).map { "冲突 $it" })
        }
        val items = buildItems(5)

        val savedArchive = store.saveConversation(conv)
        val revArchive = store.recordRevision("备份", items)

        // Mutating caller inputs must not affect cached store state
        conv.messages.clear()
        items[0].title = "被外部修改的标题"
        items[0].excludedDates.clear()

        // Mutating returned Archive must not affect cached store state
        savedArchive.conversations.clear()
        revArchive.revisions[0].items[0].title = "被外部修改的修订项"

        val cached = store.load()
        assertEquals(1, cached.conversations.size)
        assertEquals(6, cached.conversations[0].messages.size)
        assertEquals(Schedule.MAX_CONFLICTS, cached.conversations[0].messages[0].conflicts.size)
        assertEquals("高等数学 0", cached.revisions[0].items[0].title)
        assertEquals(2, cached.revisions[0].items[0].excludedDates.size)
        assertNotSame(cached.conversations, revArchive.conversations)
        assertNotSame(cached.revisions, revArchive.revisions)

        // Enforce MAX_CONVERSATIONS = 30 and MAX_REVISIONS = 20 and verify fresh disk deserialization
        repeat(35) { store.saveConversation(buildConversation(10 + it)) }
        repeat(25) { store.recordRevision("修订 $it", buildItems(3)) }

        val freshFromDisk = AssistantHistoryStore(context).load()
        assertEquals(30, freshFromDisk.conversations.size)
        assertEquals(20, freshFromDisk.revisions.size)
        assertEquals("conv-44", freshFromDisk.conversations[0].id)
        assertEquals("修订 24", freshFromDisk.revisions[0].title)
        assertEquals(3, freshFromDisk.revisions[0].items.size)
        assertEquals("高等数学 0", freshFromDisk.revisions[0].items[0].title)
    }

    @Test
    fun summaryMethodsAndTargetedLookupsAvoidCopyArchiveAndPreserveIsolation() {
        val store = AssistantHistoryStore(context)
        val copyCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryCopyArchive { copyCount.incrementAndGet() }

        val initial = store.loadSummary()
        assertEquals(0, initial.conversations.size)
        assertEquals(0, initial.revisions.size)

        val conv = buildConversation(1)
        val afterSave = store.saveConversationSummary(conv)
        assertEquals(1, afterSave.conversations.size)
        assertEquals("conv-1", afterSave.conversations[0].id)
        assertEquals("课表调整对话 1", afterSave.conversations[0].title)

        val items = buildItems(7)
        val afterRev = store.recordRevisionSummary("备份点", items)
        assertEquals(1, afterRev.revisions.size)
        val revSummary = afterRev.revisions[0]
        assertEquals("备份点", revSummary.title)
        assertEquals(7, revSummary.itemCount)

        // Summary lists must be immutable
        try {
            (afterRev.conversations as MutableList).clear()
            fail("ArchiveSummary.conversations must be unmodifiable")
        } catch (_: UnsupportedOperationException) {
        }
        try {
            (afterRev.revisions as MutableList).clear()
            fail("ArchiveSummary.revisions must be unmodifiable")
        } catch (_: UnsupportedOperationException) {
        }

        // Targeted conversation lookup returns defensive copy without copyArchive()
        val fetchedConv = store.getConversation("conv-1")
        assertNotNull(fetchedConv)
        assertEquals(6, fetchedConv!!.messages.size)
        assertEquals(6, fetchedConv.modelHistory.size)
        fetchedConv.messages.clear()
        fetchedConv.modelHistory.clear()
        val fetchedConvAgain = store.getConversation("conv-1")
        assertEquals(6, fetchedConvAgain!!.messages.size)
        assertEquals(6, fetchedConvAgain.modelHistory.size)
        assertNull(store.getConversation("nonexistent"))
        assertNull(store.getConversation(null))

        // Targeted revision lookup returns defensive copies of items and excludedDates
        val fetchedItems = store.getRevisionItems(revSummary.id)
        assertNotNull(fetchedItems)
        assertEquals(7, fetchedItems!!.size)
        assertEquals("高等数学 0", fetchedItems[0].title)
        fetchedItems[0].title = "外部篡改"
        fetchedItems[0].excludedDates.clear()
        fetchedItems.clear()
        val fetchedItemsAgain = store.getRevisionItems(revSummary.id)
        assertEquals(7, fetchedItemsAgain!!.size)
        assertEquals("高等数学 0", fetchedItemsAgain[0].title)
        assertEquals(2, fetchedItemsAgain[0].excludedDates.size)
        assertNull(store.getRevisionItems("nonexistent"))
        assertNull(store.getRevisionItems(null))

        val afterDelete = store.deleteConversationSummary("conv-1")
        assertEquals(0, afterDelete.conversations.size)
        assertNull(store.getConversation("conv-1"))

        assertEquals(
            "Summary methods and targeted lookups must perform 0 copyArchive() calls",
            0,
            copyCount.get()
        )
    }

    @Test
    fun mainActivityAssistantWorkflowsAvoidRedundantLoadsAndIsolateHistoryExecutor() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        Store(context).use { it.replace(0, buildItems(10)) }

        // Seed history on disk before launching MainActivity
        val seeder = AssistantHistoryStore(context)
        seeder.saveConversation(buildConversation(1))
        seeder.saveConversation(buildConversation(2))
        seeder.recordRevision("初始备份", buildItems(10))

        // Configure SecretStore for AI review apply test
        val kg = KeyGenerator.getInstance("AES").apply { init(256) }
        val testKey = kg.generateKey()
        val loaderInterface = SecretStore::class.java.declaredClasses.first { it.simpleName == "KeyLoader" }
        val proxyLoader = java.lang.reflect.Proxy.newProxyInstance(
            loaderInterface.classLoader,
            arrayOf(loaderInterface)
        ) { _, _, _ -> testKey }
        val setLoader = SecretStore::class.java.getDeclaredMethod("setKeyLoaderForTest", loaderInterface)
        setLoader.isAccessible = true
        setLoader.invoke(null, proxyLoader)
        SecretStore(context).save("sk-test-key")
        settings.put("endpoint", "https://api.deepseek.com")

        val loadCount = AtomicInteger(0)
        val writeCount = AtomicInteger(0)
        val copyCount = AtomicInteger(0)
        val historyIoThreads = CopyOnWriteArrayList<String>()
        StoreTestHooks.setOnHistoryLoad {
            loadCount.incrementAndGet()
            historyIoThreads.add(Thread.currentThread().name)
        }
        StoreTestHooks.setOnHistoryWrite {
            writeCount.incrementAndGet()
            historyIoThreads.add(Thread.currentThread().name)
        }
        StoreTestHooks.setOnHistoryCopyArchive { copyCount.incrementAndGet() }

        val addPlanBody = """
            {"choices":[{"message":{"content":"{\"message\":\"已为您新增课程。\",\"operations\":[{\"action\":\"add\",\"id\":\"\",\"scopeDate\":\"\",\"item\":{\"title\":\"线性代数\",\"type\":\"COURSE\",\"day\":2,\"start\":510,\"end\":610,\"weeks\":\"1-16\",\"date\":\"\",\"location\":\"博远楼_301\",\"teacher\":\"孙老师\",\"notes\":\"\",\"reminder\":15,\"color\":2}}]}"}}]}
        """.trimIndent()

        LocalDelayedHttpServer { _ -> addPlanBody }.use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                drainActivity(scenario)
                assertEquals("Cold start must perform 0 history disk loads", 0, loadCount.get())
                assertEquals("Cold start must perform 0 copyArchive() calls", 0, copyCount.get())

                // 1. First openAssistant() lazily loads history once; second open with unchanged stamp triggers 0 disk loads
                scenario.onActivity { a -> a.openAssistant() }
                drainActivity(scenario)
                assertEquals("First openAssistant() must perform exactly 1 disk load", 1, loadCount.get())
                assertEquals("openAssistant() must perform 0 copyArchive() calls", 0, copyCount.get())
                scenario.onActivity { a ->
                    assertEquals(2, a.archiveState.conversations.size)
                    assertEquals(1, a.archiveState.revisions.size)
                    assertEquals(10, a.archiveState.revisions[0].itemCount)
                }

                loadCount.set(0)
                scenario.onActivity { a -> a.openAssistant() }
                drainActivity(scenario)
                assertEquals("Repeated openAssistant() with matching stamp must trigger 0 disk loads", 0, loadCount.get())

                // 2. Saving a conversation triggers 0 post-write disk loads and 0 copyArchive() calls
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a ->
                    a.conversationState = buildConversation(3)
                    a.persistAssistantConversation()
                    a.flushHistoryAsync()
                }
                drainActivity(scenario)
                assertEquals("persistAssistantConversation() must trigger 0 disk loads", 0, loadCount.get())
                assertEquals("persistAssistantConversation() + flush must trigger 1 disk write", 1, writeCount.get())
                assertEquals("persistAssistantConversation() must perform 0 copyArchive() calls", 0, copyCount.get())
                scenario.onActivity { a ->
                    assertEquals(3, a.archiveState.conversations.size)
                    assertEquals("conv-3", a.archiveState.conversations[0].id)
                }

                // 2b. Opening a historical conversation fetches only that entry on historyExecutor
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a ->
                    a.conversationState = AssistantHistoryStore.Conversation()
                    a.openAssistantConversation("conv-3")
                }
                drainActivity(scenario)
                assertEquals("openAssistantConversation() must trigger 0 disk loads", 0, loadCount.get())
                assertEquals("openAssistantConversation() must perform 0 copyArchive() calls", 0, copyCount.get())
                scenario.onActivity { a ->
                    assertEquals("conv-3", a.conversationState.id)
                    assertEquals(6, a.conversationState.messages.size)
                    assertEquals(6, a.conversationState.modelHistory.size)
                }

                // 3. Deleting a conversation triggers 0 post-write disk loads and 0 copyArchive() calls
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a ->
                    a.deleteAssistantConversation("conv-3")
                    a.flushHistoryAsync()
                }
                drainActivity(scenario)
                assertEquals("deleteAssistantConversation() must trigger 0 disk loads", 0, loadCount.get())
                assertEquals("deleteAssistantConversation() + flush must trigger 1 disk write", 1, writeCount.get())
                assertEquals("deleteAssistantConversation() must perform 0 copyArchive() calls", 0, copyCount.get())
                scenario.onActivity { a ->
                    assertEquals(2, a.archiveState.conversations.size)
                }

                // 4. Restoring a revision fetches only that revision's items and triggers 0 disk loads / 0 copyArchive() calls
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a ->
                    val rev = a.archiveState.revisions[0]
                    a.restoreAssistantRevision(rev.id)
                }
                drainActivity(scenario)
                scenario.onActivity { a -> a.flushHistoryAsync() }
                drainActivity(scenario)
                assertEquals("restoreAssistantRevision() must trigger 0 disk loads", 0, loadCount.get())
                assertEquals("restoreAssistantRevision() + flush must trigger 1 disk write", 1, writeCount.get())
                assertEquals("restoreAssistantRevision() must perform 0 copyArchive() calls", 0, copyCount.get())
                scenario.onActivity { a ->
                    assertEquals(2, a.archiveState.revisions.size)
                    assertEquals("恢复前备份", a.archiveState.revisions[0].title)
                    assertEquals(10, a.archiveState.revisions[0].itemCount)
                    assertEquals(10, a.itemsState.size)
                }

                // 5. Applying an AI review + closing assistant coalesces burst writes into 1 disk write with 0 copyArchive() calls
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a ->
                    a.assistantClientFactory = { createLocalAssistantClient(server.port) }
                    a.conversationState = AssistantHistoryStore.Conversation()
                    a.sendAssistantPrompt("帮我加一节线性代数")
                }
                val deadline = System.currentTimeMillis() + 5000
                while (System.currentTimeMillis() < deadline) {
                    drainActivity(scenario)
                    var ready = false
                    scenario.onActivity { a ->
                        ready = !a.assistantBusyState && (a.reviewPromptState != null || a.errorMessageState != null)
                    }
                    if (ready) break
                    Thread.sleep(20)
                }
                // Flush the reply persistence from sendAssistantPrompt() before confirming the review
                // so the test deterministically verifies coalescing of review apply + assistant close
                // without racing the 350ms debounce timer across the HTTP/polling phase.
                scenario.onActivity { a -> a.flushHistoryAsync() }
                drainActivity(scenario)
                assertEquals("AI prompt must trigger 0 disk loads", 0, loadCount.get())
                writeCount.set(0)
                scenario.onActivity { a ->
                    val prompt = a.reviewPromptState
                    assertNotNull("Expected AI review prompt (error=${a.errorMessageState})", prompt)
                    a.reviewPromptState = null
                    prompt!!.onConfirm()
                }
                drainActivity(scenario)
                scenario.onActivity { a -> a.closeAssistant() }
                drainActivity(scenario)
                assertEquals("AI review apply must trigger 0 disk loads", 0, loadCount.get())
                assertEquals(
                    "AI review apply + assistant close must coalesce into 1 disk write",
                    1,
                    writeCount.get()
                )
                assertEquals("AI review apply + close must perform 0 copyArchive() calls", 0, copyCount.get())
                scenario.onActivity { a ->
                    assertEquals(3, a.archiveState.revisions.size)
                }

                // 6. Verify schedule mutations on storageExecutor are not blocked while historyExecutor is stalled
                val blockHistoryStarted = CountDownLatch(1)
                val releaseHistory = CountDownLatch(1)
                val storageCompleted = CountDownLatch(1)
                scenario.onActivity { a ->
                    a.historyExecutor.execute {
                        blockHistoryStarted.countDown()
                        releaseHistory.await(5, TimeUnit.SECONDS)
                    }
                }
                assertTrue(blockHistoryStarted.await(5, TimeUnit.SECONDS))
                val startNs = System.nanoTime()
                scenario.onActivity { a ->
                    a.storageExecutor.execute {
                        a.store.revision()
                        storageCompleted.countDown()
                    }
                }
                assertTrue(
                    "storageExecutor must not be blocked by stalled historyExecutor",
                    storageCompleted.await(1, TimeUnit.SECONDS)
                )
                val waitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
                releaseHistory.countDown()
                assertTrue("Expected storageExecutor to finish quickly while historyExecutor blocked, took ${waitMs}ms", waitMs < 500L)
            }
        }

        assertTrue("Expected history I/O operations to have executed", historyIoThreads.isNotEmpty())
        assertTrue(
            "All AssistantHistoryStore I/O must run on yiclass-history, never yiclass-storage; saw: $historyIoThreads",
            historyIoThreads.all { it == "yiclass-history" }
        )

        StoreTestHooks.reset()
        drainHistoryExecutor()
        val persistedAfterReview = AssistantHistoryStore(context).load()
        assertEquals(3, persistedAfterReview.revisions.size)
        assertEquals(3, persistedAfterReview.conversations.size)
        assertTrue(
            "Persisted conversation must include confirmation system turn",
            persistedAfterReview.conversations[0].modelHistory.any {
                it.content.contains("用户已确认并应用了上述课表修改")
            }
        )
    }

    @Test
    fun onDestroyFlushesQueuedHistoryWritesBeforeShutdown() {
        Store(context).use { it.replace(0, buildItems(5)) }

        var capturedHistoryExecutor: java.util.concurrent.ExecutorService? = null
        val slowTaskStarted = CountDownLatch(1)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        drainActivity(scenario)
        scenario.onActivity { a ->
            capturedHistoryExecutor = a.historyExecutor
            // Enqueue a simulated 500ms disk task followed by a conversation save right before activity destruction
            a.historyExecutor.execute {
                slowTaskStarted.countDown()
                Thread.sleep(500)
            }
            a.conversationState = buildConversation(777)
            a.persistAssistantConversation()
        }
        assertTrue("Slow history task did not start", slowTaskStarted.await(5, TimeUnit.SECONDS))

        val destroyStartNs = System.nanoTime()
        scenario.close()
        val destroyElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - destroyStartNs)

        assertTrue(
            "MainActivity.onDestroy() must return without blocking on the 500ms historyExecutor task, took ${destroyElapsedMs}ms",
            destroyElapsedMs < 350L
        )

        val exec = capturedHistoryExecutor!!
        assertFalse("App-scoped historyExecutor must stay alive after onDestroy", exec.isShutdown)
        assertFalse("App-scoped historyExecutor must not terminate after onDestroy", exec.isTerminated)

        // Drain the app-scoped executor and verify the queued save was flushed to disk
        val drained = CountDownLatch(1)
        exec.execute { drained.countDown() }
        assertTrue("App-scoped historyExecutor did not drain", drained.await(5, TimeUnit.SECONDS))

        val persisted = AssistantHistoryStore(context).load()
        assertTrue(
            "Queued conversation save must still reach assistant-history.json once historyExecutor drains",
            persisted.conversations.any { it.id == "conv-777" }
        )
    }

    @Test
    fun burstMutationsCoalesceIntoSingleDiskWriteAndSkipRedundantCleanSaves() {
        Store(context).use { it.replace(0, buildItems(5)) }

        // Part A: Direct store coalescing over debounce window
        val writeCount = AtomicInteger(0)
        val writeThreads = CopyOnWriteArrayList<String>()
        StoreTestHooks.setOnHistoryWrite {
            writeCount.incrementAndGet()
            writeThreads.add(Thread.currentThread().name)
        }

        val exec = YIApplication.historyExecutor(context)
        val debouncedStore = AssistantHistoryStore(context, exec, 200L)
        debouncedStore.saveConversation(buildConversation(10))
        debouncedStore.recordRevision("批量修订", buildItems(4))
        debouncedStore.saveConversation(buildConversation(10).apply {
            messages.add(AssistantHistoryStore.Message("assistant", "补充回复"))
        })

        // No disk write should have occurred synchronously during the burst
        assertEquals("Burst mutations must not write synchronously before debounce", 0, writeCount.get())

        // Wait for debounce timer to fire on yiclass-history
        Thread.sleep(320)
        drainHistoryExecutor()

        assertEquals("Burst mutations must coalesce into 1 debounced disk write", 1, writeCount.get())
        assertTrue(writeThreads.all { it == "yiclass-history" })

        val fromDisk = AssistantHistoryStore(context).load()
        assertEquals(1, fromDisk.conversations.size)
        assertEquals("conv-10", fromDisk.conversations[0].id)
        assertEquals(7, fromDisk.conversations[0].messages.size)
        assertEquals(1, fromDisk.revisions.size)
        assertEquals("批量修订", fromDisk.revisions[0].title)

        // Part B: MainActivity dirty tracking skips redundant saves on close, switch, and reset
        writeCount.set(0)
        val copyCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryCopyArchive { copyCount.incrementAndGet() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            drainActivity(scenario)
            writeCount.set(0)
            copyCount.set(0)

            // Save once and flush (0 copyArchive() calls)
            scenario.onActivity { a ->
                a.conversationState = buildConversation(20)
                a.persistAssistantConversation()
                a.flushHistoryAsync()
            }
            drainActivity(scenario)
            assertEquals(1, writeCount.get())
            assertEquals(0, copyCount.get())

            // Closing, opening an existing conversation, resetting, and closing again without edits must skip saves
            writeCount.set(0)
            copyCount.set(0)
            scenario.onActivity { a ->
                a.closeAssistant()
                a.openAssistantConversation(a.archiveState.conversations[0].id)
                a.resetAssistantConversation()
                a.closeAssistant()
                a.flushHistoryAsync()
            }
            drainActivity(scenario)
            assertEquals("Clean close/switch/reset must trigger 0 disk writes", 0, writeCount.get())
            assertEquals("Clean close/switch/reset must trigger 0 archive copies", 0, copyCount.get())
        }
    }

    @Test
    fun mainActivitySingleCopyHandoffAndZeroCopyOnUnchangedStamp() {
        Store(context).use { it.replace(0, buildItems(5)) }
        val seeder = AssistantHistoryStore(context)
        seeder.saveConversation(buildConversation(1))
        seeder.recordRevision("初始修订", buildItems(5))

        val loadCount = AtomicInteger(0)
        val copyCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryLoad { loadCount.incrementAndGet() }
        StoreTestHooks.setOnHistoryCopyArchive { copyCount.incrementAndGet() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            drainActivity(scenario)
            assertEquals("Cold start must perform 0 history disk loads", 0, loadCount.get())
            assertEquals("Cold start must perform 0 copyArchive() calls", 0, copyCount.get())

            // First openAssistant() loads summary once with 0 copyArchive() calls
            scenario.onActivity { a -> a.openAssistant() }
            drainActivity(scenario)
            assertEquals("First openAssistant() must perform 1 disk load", 1, loadCount.get())
            assertEquals("First openAssistant() must perform 0 copyArchive() calls", 0, copyCount.get())

            var archiveBefore: AssistantHistoryStore.ArchiveSummary? = null
            scenario.onActivity { a -> archiveBefore = a.archiveState }

            // Repeated openAssistant / refreshHistoryArchive with unchanged stamp must do 0 loads, 0 copies, and skip UI reassignment
            loadCount.set(0)
            copyCount.set(0)
            scenario.onActivity { a ->
                a.openAssistant()
                a.refreshHistoryArchive()
            }
            drainActivity(scenario)
            assertEquals("Unchanged stamp refresh must perform 0 disk loads", 0, loadCount.get())
            assertEquals("Unchanged stamp refresh must perform 0 copyArchive() calls", 0, copyCount.get())
            scenario.onActivity { a ->
                assertSame("archiveState must not be reassigned when stamp is unchanged", archiveBefore, a.archiveState)
            }

            // persistAssistantConversation -> 0 copyArchive()
            copyCount.set(0)
            scenario.onActivity { a ->
                a.conversationState = buildConversation(2)
                a.persistAssistantConversation()
            }
            drainActivity(scenario)
            assertEquals("persistAssistantConversation() must perform 0 copyArchive() calls", 0, copyCount.get())

            // deleteAssistantConversation -> 0 copyArchive()
            copyCount.set(0)
            scenario.onActivity { a -> a.deleteAssistantConversation("conv-2") }
            drainActivity(scenario)
            assertEquals("deleteAssistantConversation() must perform 0 copyArchive() calls", 0, copyCount.get())

            // restoreAssistantRevision -> 0 copyArchive()
            copyCount.set(0)
            scenario.onActivity { a -> a.restoreAssistantRevision(a.archiveState.revisions[0].id) }
            drainActivity(scenario)
            assertEquals("restoreAssistantRevision() must perform 0 copyArchive() calls", 0, copyCount.get())

            // After flushing asynchronously, stamp remains stable so refreshHistoryArchive() still performs 0 loads and 0 copies
            scenario.onActivity { a -> a.flushHistoryAsync() }
            drainActivity(scenario)
            loadCount.set(0)
            copyCount.set(0)
            scenario.onActivity { a -> a.refreshHistoryArchive() }
            drainActivity(scenario)
            assertEquals("Refresh after background flush must perform 0 disk loads", 0, loadCount.get())
            assertEquals("Refresh after background flush must still perform 0 copyArchive() calls", 0, copyCount.get())
        }
    }

    private fun currentThreadAllocatedBytes(): Long {
        return runCatching {
            val factoryClass = Class.forName("java.lang.management.ManagementFactory")
            val bean = factoryClass.getMethod("getThreadMXBean").invoke(null) ?: return -1L
            val sunInterface = Class.forName("com.sun.management.ThreadMXBean")
            if (!sunInterface.isInstance(bean)) return -1L
            val supported = sunInterface.getMethod("isThreadAllocatedMemorySupported").invoke(bean) as? Boolean
            if (supported == true) {
                val method = sunInterface.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
                (method.invoke(bean, Thread.currentThread().id) as? Long) ?: -1L
            } else {
                -1L
            }
        }.getOrDefault(-1L)
    }

    @Test
    fun benchmarkPopulatedArchiveOperationsAfterCaching() {
        // Seed populated archive: 30 conversations and 20 revisions of 40 items
        val seeder = AssistantHistoryStore(context)
        val items = buildItems(40)
        repeat(30) { seeder.saveConversation(buildConversation(it)) }
        repeat(20) { seeder.recordRevision("修订 $it", items) }

        val exec = YIApplication.historyExecutor(context)
        val iterations = 10

        // Warm up JIT
        val warmupStore = AssistantHistoryStore(context, exec, 350L)
        repeat(3) { i ->
            warmupStore.load()
            warmupStore.loadSummary()
            warmupStore.saveConversation(buildConversation(500 + i))
            warmupStore.saveConversationSummary(buildConversation(510 + i))
            warmupStore.recordRevision("预热 $i", items)
            warmupStore.recordRevisionSummary("预热摘要 $i", items)
        }
        warmupStore.flush()

        val loadCount = AtomicInteger(0)
        val writeCount = AtomicInteger(0)
        val copyCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryLoad { loadCount.incrementAndGet() }
        StoreTestHooks.setOnHistoryWrite { writeCount.incrementAndGet() }
        StoreTestHooks.setOnHistoryCopyArchive { copyCount.incrementAndGet() }

        // BEFORE: full-archive copyArchive() path (load / saveConversation / deleteConversation / recordRevision)
        val legacyStore = AssistantHistoryStore(context, exec, 350L)
        legacyStore.load() // warm cache
        loadCount.set(0)
        writeCount.set(0)
        copyCount.set(0)
        val beforeAllocStart = currentThreadAllocatedBytes()
        val beforeStart = System.nanoTime()
        repeat(iterations) { i ->
            legacyStore.load()
            val saved = legacyStore.saveConversation(buildConversation(100 + i))
            assertEquals(30, saved.conversations.size)
            val rev = legacyStore.recordRevision("旧修订 $i", items)
            assertEquals(20, rev.revisions.size)
            legacyStore.deleteConversation("conv-${100 + i}")
        }
        val beforeMs = (System.nanoTime() - beforeStart) / 1_000_000.0
        val beforeAllocEnd = currentThreadAllocatedBytes()
        val beforeAllocBytes = if (beforeAllocStart >= 0 && beforeAllocEnd >= 0) beforeAllocEnd - beforeAllocStart else -1L
        val beforeCopies = copyCount.get()
        assertEquals("Legacy path must trigger 0 disk loads after cache warm", 0, loadCount.get())
        assertEquals("Legacy path performs 1 copyArchive() per operation", iterations * 4, beforeCopies)
        legacyStore.flush()

        // Re-seed back to 30 conversations so AFTER starts with the exact same populated archive size
        seeder.saveConversation(buildConversation(999))

        // AFTER: summary snapshot + targeted lookup path (0 copyArchive() calls)
        val summaryStore = AssistantHistoryStore(context, exec, 350L)
        val initialSummary = summaryStore.loadSummary()
        assertEquals(30, initialSummary.conversations.size)
        assertEquals(20, initialSummary.revisions.size)
        loadCount.set(0)
        writeCount.set(0)
        copyCount.set(0)
        val afterAllocStart = currentThreadAllocatedBytes()
        val afterStart = System.nanoTime()
        repeat(iterations) { i ->
            val sum = summaryStore.loadSummary()
            assertTrue(sum.conversations.size >= 29)
            val saved = summaryStore.saveConversationSummary(buildConversation(200 + i))
            assertEquals(30, saved.conversations.size)
            val rev = summaryStore.recordRevisionSummary("新修订 $i", items)
            assertEquals(20, rev.revisions.size)
            assertEquals(40, rev.revisions[0].itemCount)
            val opened = summaryStore.getConversation("conv-${200 + i}")
            assertNotNull(opened)
            val restored = summaryStore.getRevisionItems(rev.revisions[0].id)
            assertEquals(40, restored!!.size)
            summaryStore.deleteConversationSummary("conv-${200 + i}")
        }
        val afterMs = (System.nanoTime() - afterStart) / 1_000_000.0
        val afterAllocEnd = currentThreadAllocatedBytes()
        val afterAllocBytes = if (afterAllocStart >= 0 && afterAllocEnd >= 0) afterAllocEnd - afterAllocStart else -1L
        val afterCopies = copyCount.get()
        summaryStore.flush()

        assertEquals("Summary path must trigger 0 disk loads after cache warm", 0, loadCount.get())
        assertEquals("Summary path must perform 0 copyArchive() calls", 0, afterCopies)
        assertEquals("Coalesced summary burst + flush must perform 1 disk write", 1, writeCount.get())
        assertTrue(
            "Expected summary path (${String.format("%.2f", afterMs)}ms) to be faster than full-archive copy path (${String.format("%.2f", beforeMs)}ms)",
            afterMs < beforeMs
        )
        if (beforeAllocBytes > 0 && afterAllocBytes > 0) {
            assertTrue(
                "Expected summary path (${afterAllocBytes / 1024}KB) to allocate significantly less than full-archive copy path (${beforeAllocBytes / 1024}KB)",
                afterAllocBytes < beforeAllocBytes / 3
            )
        }

        println(
            String.format(
                "SUMMARY_BENCHMARK (30 convs, 20 revs x 40 items, %d iters): " +
                    "before(copyArchive)=%.2fms (alloc=%dKB, copies=%d) vs " +
                    "after(summary+targeted)=%.2fms (alloc=%dKB, copies=%d)",
                iterations,
                beforeMs,
                if (beforeAllocBytes >= 0) beforeAllocBytes / 1024 else -1L,
                beforeCopies,
                afterMs,
                if (afterAllocBytes >= 0) afterAllocBytes / 1024 else -1L,
                afterCopies
            )
        )
    }
}
