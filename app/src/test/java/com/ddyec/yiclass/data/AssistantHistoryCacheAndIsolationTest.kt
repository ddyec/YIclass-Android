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
        val historyLatch = CountDownLatch(1)
        YIApplication.historyExecutor(context).execute { historyLatch.countDown() }
        assertTrue("historyExecutor timed out", historyLatch.await(5, TimeUnit.SECONDS))
        val flushLatch = CountDownLatch(1)
        YIApplication.historyFlushExecutor(context).execute { flushLatch.countDown() }
        assertTrue("historyFlushExecutor timed out", flushLatch.await(5, TimeUnit.SECONDS))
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
            val historyFlushLatch = CountDownLatch(1)
            scenario.onActivity { a ->
                a.historyFlushExecutor.execute { historyFlushLatch.countDown() }
            }
            assertTrue("historyFlushExecutor timed out", historyFlushLatch.await(5, TimeUnit.SECONDS))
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
        val historyLoadThreads = CopyOnWriteArrayList<String>()
        val historyWriteThreads = CopyOnWriteArrayList<String>()
        StoreTestHooks.setOnHistoryLoad {
            loadCount.incrementAndGet()
            historyLoadThreads.add(Thread.currentThread().name)
        }
        StoreTestHooks.setOnHistoryWrite {
            writeCount.incrementAndGet()
            historyWriteThreads.add(Thread.currentThread().name)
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

        assertTrue("Expected history load operations to have executed", historyLoadThreads.isNotEmpty())
        assertTrue(
            "All AssistantHistoryStore reads must run on yiclass-history, never yiclass-storage; saw: $historyLoadThreads",
            historyLoadThreads.all { it == "yiclass-history" }
        )
        assertTrue("Expected history write operations to have executed", historyWriteThreads.isNotEmpty())
        assertTrue(
            "All AssistantHistoryStore writes must run on yiclass-history-flush, never yiclass-history or yiclass-storage; saw: $historyWriteThreads",
            historyWriteThreads.all { it == "yiclass-history-flush" }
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
        var capturedHistoryFlushExecutor: java.util.concurrent.ExecutorService? = null
        val slowTaskStarted = CountDownLatch(1)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        drainActivity(scenario)
        scenario.onActivity { a ->
            capturedHistoryExecutor = a.historyExecutor
            capturedHistoryFlushExecutor = a.historyFlushExecutor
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
        val flushExec = capturedHistoryFlushExecutor!!
        assertFalse("App-scoped historyExecutor must stay alive after onDestroy", exec.isShutdown)
        assertFalse("App-scoped historyExecutor must not terminate after onDestroy", exec.isTerminated)
        assertFalse("App-scoped historyFlushExecutor must stay alive after onDestroy", flushExec.isShutdown)
        assertFalse("App-scoped historyFlushExecutor must not terminate after onDestroy", flushExec.isTerminated)

        // Drain the app-scoped history executor and then the flush executor to verify the queued save reached disk
        val drained = CountDownLatch(1)
        exec.execute { drained.countDown() }
        assertTrue("App-scoped historyExecutor did not drain", drained.await(5, TimeUnit.SECONDS))
        val flushDrained = CountDownLatch(1)
        flushExec.execute { flushDrained.countDown() }
        assertTrue("App-scoped historyFlushExecutor did not drain", flushDrained.await(5, TimeUnit.SECONDS))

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

        val exec = YIApplication.historyFlushExecutor(context)
        val debouncedStore = AssistantHistoryStore(context, exec, 200L)
        debouncedStore.saveConversation(buildConversation(10))
        debouncedStore.recordRevision("批量修订", buildItems(4))
        debouncedStore.saveConversation(buildConversation(10).apply {
            messages.add(AssistantHistoryStore.Message("assistant", "补充回复"))
        })

        assertEquals("Burst mutations must not write synchronously before debounce", 0, writeCount.get())

        // Wait for debounce timer to fire on yiclass-history-flush
        Thread.sleep(320)
        drainHistoryExecutor()

        assertEquals("Burst mutations must coalesce into 1 debounced disk write", 1, writeCount.get())
        assertTrue(
            "Debounced writes must run on yiclass-history-flush; saw: $writeThreads",
            writeThreads.all { it == "yiclass-history-flush" }
        )

        val fromDisk = AssistantHistoryStore(context).load()
        assertEquals(1, fromDisk.conversations.size)
        assertEquals("conv-10", fromDisk.conversations[0].id)
        assertEquals(7, fromDisk.conversations[0].messages.size)
        assertEquals(1, fromDisk.revisions.size)
        assertEquals("批量修订", fromDisk.revisions[0].title)

        writeCount.set(0)
        val copyCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryCopyArchive { copyCount.incrementAndGet() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            drainActivity(scenario)
            writeCount.set(0)
            copyCount.set(0)

            scenario.onActivity { a ->
                a.conversationState = buildConversation(20)
                a.persistAssistantConversation()
                a.flushHistoryAsync()
            }
            drainActivity(scenario)
            assertEquals(1, writeCount.get())
            assertEquals(0, copyCount.get())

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

            scenario.onActivity { a -> a.openAssistant() }
            drainActivity(scenario)
            assertEquals("First openAssistant() must perform 1 disk load", 1, loadCount.get())
            assertEquals("First openAssistant() must perform 0 copyArchive() calls", 0, copyCount.get())

            var archiveBefore: AssistantHistoryStore.ArchiveSummary? = null
            scenario.onActivity { a -> archiveBefore = a.archiveState }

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

            copyCount.set(0)
            scenario.onActivity { a ->
                a.conversationState = buildConversation(2)
                a.persistAssistantConversation()
            }
            drainActivity(scenario)
            assertEquals("persistAssistantConversation() must perform 0 copyArchive() calls", 0, copyCount.get())

            copyCount.set(0)
            scenario.onActivity { a -> a.deleteAssistantConversation("conv-2") }
            drainActivity(scenario)
            assertEquals("deleteAssistantConversation() must perform 0 copyArchive() calls", 0, copyCount.get())

            copyCount.set(0)
            scenario.onActivity { a -> a.restoreAssistantRevision(a.archiveState.revisions[0].id) }
            drainActivity(scenario)
            assertEquals("restoreAssistantRevision() must perform 0 copyArchive() calls", 0, copyCount.get())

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

    @Test
    fun concurrentLoadAndSaveDoNotBlockDuringStalledFlushAndMidFlushMutationPersists() {
        val flushExec = YIApplication.historyFlushExecutor(context)
        val store = AssistantHistoryStore(context, flushExec, 5000L)
        store.saveConversation(buildConversation(1))

        val writeCalls = AtomicInteger(0)
        val firstWriteStarted = CountDownLatch(1)
        val releaseFirstWrite = CountDownLatch(1)
        StoreTestHooks.setOnHistoryWrite {
            if (writeCalls.incrementAndGet() == 1) {
                firstWriteStarted.countDown()
                releaseFirstWrite.await(5, TimeUnit.SECONDS)
            }
        }

        val flushFinished = CountDownLatch(1)
        flushExec.execute {
            store.flush()
            flushFinished.countDown()
        }
        assertTrue("Stalled flush did not reach writeSnapshot()", firstWriteStarted.await(5, TimeUnit.SECONDS))

        val loadStartNs = System.nanoTime()
        val loadedDuringFlush = store.load()
        val loadMs = (System.nanoTime() - loadStartNs) / 1_000_000.0
        assertEquals(1, loadedDuringFlush.conversations.size)
        assertEquals("conv-1", loadedDuringFlush.conversations[0].id)
        assertTrue("Concurrent load() must not block during stalled flush, took ${loadMs}ms", loadMs < 100.0)

        val saveStartNs = System.nanoTime()
        val savedDuringFlush = store.saveConversationSummary(buildConversation(2))
        val saveMs = (System.nanoTime() - saveStartNs) / 1_000_000.0
        assertEquals(2, savedDuringFlush.conversations.size)
        assertEquals("conv-2", savedDuringFlush.conversations[0].id)
        assertTrue("Concurrent saveConversationSummary() must not block during stalled flush, took ${saveMs}ms", saveMs < 100.0)

        releaseFirstWrite.countDown()
        assertTrue("flush() did not complete after release", flushFinished.await(5, TimeUnit.SECONDS))
        assertEquals("Explicit flush() must write initial snapshot and then loop for mid-flush mutation", 2, writeCalls.get())

        val persistedAfterExplicit = AssistantHistoryStore(context).load()
        assertEquals(2, persistedAfterExplicit.conversations.size)
        assertEquals("conv-2", persistedAfterExplicit.conversations[0].id)
        assertEquals("conv-1", persistedAfterExplicit.conversations[1].id)

        // Also verify mid-flush mutation during debounced flushFromTimer() triggers a follow-up flush
        val timerWriteCalls = AtomicInteger(0)
        val timerFirstWriteStarted = CountDownLatch(1)
        val timerReleaseFirstWrite = CountDownLatch(1)
        val timerSecondWriteDone = CountDownLatch(1)
        StoreTestHooks.setOnHistoryWrite {
            val call = timerWriteCalls.incrementAndGet()
            if (call == 1) {
                timerFirstWriteStarted.countDown()
                timerReleaseFirstWrite.await(5, TimeUnit.SECONDS)
            } else if (call == 2) {
                timerSecondWriteDone.countDown()
            }
        }

        val timerStore = AssistantHistoryStore(context, flushExec, 120L)
        timerStore.saveConversation(buildConversation(3))
        assertTrue("Debounced timer flush did not start", timerFirstWriteStarted.await(5, TimeUnit.SECONDS))

        // Mutate while flushFromTimer() is stalled in disk I/O
        timerStore.saveConversation(buildConversation(4))
        timerReleaseFirstWrite.countDown()

        assertTrue("Follow-up timer flush did not persist mid-flush mutation", timerSecondWriteDone.await(5, TimeUnit.SECONDS))
        drainHistoryExecutor()

        val persistedAfterTimer = AssistantHistoryStore(context).load()
        assertTrue(
            "Mid-flush mutation during flushFromTimer() must reach disk",
            persistedAfterTimer.conversations.any { it.id == "conv-4" }
        )

        println(
            String.format(
                "CONCURRENT_FLUSH_LATENCY: loadDuringStalledFlush=%.3fms, saveDuringStalledFlush=%.3fms",
                loadMs, saveMs
            )
        )
    }

    @Test
    fun benchmarkPopulatedArchiveOperationsAfterCaching() {
        val seeder = AssistantHistoryStore(context)
        val items = buildItems(40)
        repeat(30) { seeder.saveConversation(buildConversation(it)) }
        repeat(20) { seeder.recordRevision("修订 $it", items) }

        val exec = YIApplication.historyFlushExecutor(context)
        val iterations = 10

        val loadCount = AtomicInteger(0)
        val writeCount = AtomicInteger(0)
        val copyCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryLoad { loadCount.incrementAndGet() }
        StoreTestHooks.setOnHistoryWrite { writeCount.incrementAndGet() }
        StoreTestHooks.setOnHistoryCopyArchive { copyCount.incrementAndGet() }

        val summaryStore = AssistantHistoryStore(context, exec, 350L)
        val initialSummary = summaryStore.loadSummary()
        assertEquals(30, initialSummary.conversations.size)
        assertEquals(20, initialSummary.revisions.size)
        loadCount.set(0)
        writeCount.set(0)
        copyCount.set(0)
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
        summaryStore.flush()

        assertEquals("Summary path must trigger 0 disk loads after cache warm", 0, loadCount.get())
        assertEquals("Summary path must perform 0 copyArchive() calls", 0, copyCount.get())
        assertEquals("Coalesced summary burst + flush must perform 1 disk write", 1, writeCount.get())
    }

    @Test
    fun streamingJsonDeserializesFullArchiveIdentically() {
        val store = AssistantHistoryStore(context)
        val items = buildItems(40)
        repeat(30) { store.saveConversation(buildConversation(it)) }
        repeat(20) { store.recordRevision("完整修订 $it", items) }

        val inMemory = store.load()
        val fromDisk = AssistantHistoryStore(context).load()

        assertEquals(30, inMemory.conversations.size)
        assertEquals(20, inMemory.revisions.size)
        assertEquals(inMemory.conversations.size, fromDisk.conversations.size)
        assertEquals(inMemory.revisions.size, fromDisk.revisions.size)

        for (i in 0 until 30) {
            val expected = inMemory.conversations[i]
            val actual = fromDisk.conversations[i]
            assertEquals(expected.id, actual.id)
            assertEquals(expected.title, actual.title)
            assertEquals(expected.updatedAt, actual.updatedAt)
            assertEquals(expected.messages.size, actual.messages.size)
            for (m in expected.messages.indices) {
                assertEquals(expected.messages[m].role, actual.messages[m].role)
                assertEquals(expected.messages[m].content, actual.messages[m].content)
                assertEquals(expected.messages[m].attachmentLabel, actual.messages[m].attachmentLabel)
                assertEquals(expected.messages[m].summaryLines, actual.messages[m].summaryLines)
                assertEquals(expected.messages[m].conflicts, actual.messages[m].conflicts)
            }
            assertEquals(expected.modelHistory.size, actual.modelHistory.size)
            for (t in expected.modelHistory.indices) {
                assertEquals(expected.modelHistory[t].role, actual.modelHistory[t].role)
                assertEquals(expected.modelHistory[t].content, actual.modelHistory[t].content)
            }
        }

        for (i in 0 until 20) {
            val expected = inMemory.revisions[i]
            val actual = fromDisk.revisions[i]
            assertEquals(expected.id, actual.id)
            assertEquals(expected.title, actual.title)
            assertEquals(expected.createdAt, actual.createdAt)
            assertEquals(expected.items.size, actual.items.size)
            for (k in expected.items.indices) {
                assertEquals(expected.items[k].id, actual.items[k].id)
                assertEquals(expected.items[k].title, actual.items[k].title)
                assertEquals(expected.items[k].day, actual.items[k].day)
                assertEquals(expected.items[k].weeks, actual.items[k].weeks)
                assertEquals(expected.items[k].start, actual.items[k].start)
                assertEquals(expected.items[k].end, actual.items[k].end)
                assertEquals(expected.items[k].location, actual.items[k].location)
                assertEquals(expected.items[k].teacher, actual.items[k].teacher)
                assertEquals(expected.items[k].notes, actual.items[k].notes)
                assertEquals(expected.items[k].color, actual.items[k].color)
                assertEquals(expected.items[k].excludedDates, actual.items[k].excludedDates)
            }
        }
    }
}
