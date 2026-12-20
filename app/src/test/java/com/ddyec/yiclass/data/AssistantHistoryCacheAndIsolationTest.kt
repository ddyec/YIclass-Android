package com.ddyec.yiclass.data

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ActivityScenario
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
import org.junit.Assert.assertTrue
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

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        StoreTestHooks.reset()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        context.getSharedPreferences("secrets", 0).edit().clear().commit()
        File(context.filesDir, "assistant-history.json").delete()
        File(context.filesDir, "yiclass-schedule.json").delete()
    }

    @After
    fun tearDown() {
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
        val historyIoThreads = CopyOnWriteArrayList<String>()
        StoreTestHooks.setOnHistoryLoad {
            loadCount.incrementAndGet()
            historyIoThreads.add(Thread.currentThread().name)
        }
        StoreTestHooks.setOnHistoryWrite {
            writeCount.incrementAndGet()
            historyIoThreads.add(Thread.currentThread().name)
        }

        val addPlanBody = """
            {"choices":[{"message":{"content":"{\"message\":\"已为您新增课程。\",\"operations\":[{\"action\":\"add\",\"id\":\"\",\"scopeDate\":\"\",\"item\":{\"title\":\"线性代数\",\"type\":\"COURSE\",\"day\":2,\"start\":510,\"end\":610,\"weeks\":\"1-16\",\"date\":\"\",\"location\":\"博远楼_301\",\"teacher\":\"孙老师\",\"notes\":\"\",\"reminder\":15,\"color\":2}}]}"}}]}
        """.trimIndent()

        LocalDelayedHttpServer { _ -> addPlanBody }.use { server ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                drainActivity(scenario)
                assertEquals("Cold start must perform exactly 1 initial history load", 1, loadCount.get())

                // 1. Opening assistant with unchanged stamp triggers 0 disk loads
                loadCount.set(0)
                scenario.onActivity { a -> a.openAssistant() }
                drainActivity(scenario)
                assertEquals("openAssistant() with matching stamp must trigger 0 disk loads", 0, loadCount.get())

                // 2. Saving a conversation triggers 0 post-write disk loads
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a ->
                    a.conversationState = buildConversation(3)
                    a.persistAssistantConversation()
                }
                drainActivity(scenario)
                assertEquals("persistAssistantConversation() must trigger 0 disk loads", 0, loadCount.get())
                assertEquals("persistAssistantConversation() must trigger 1 disk write", 1, writeCount.get())
                scenario.onActivity { a ->
                    assertEquals(3, a.archiveState.conversations.size)
                    assertEquals("conv-3", a.archiveState.conversations[0].id)
                }

                // 3. Deleting a conversation triggers 0 post-write disk loads
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a -> a.deleteAssistantConversation("conv-3") }
                drainActivity(scenario)
                assertEquals("deleteAssistantConversation() must trigger 0 disk loads", 0, loadCount.get())
                assertEquals("deleteAssistantConversation() must trigger 1 disk write", 1, writeCount.get())
                scenario.onActivity { a ->
                    assertEquals(2, a.archiveState.conversations.size)
                }

                // 4. Restoring a revision triggers 0 post-write disk loads
                loadCount.set(0)
                writeCount.set(0)
                scenario.onActivity { a ->
                    val rev = a.archiveState.revisions[0]
                    a.restoreAssistantRevision(rev)
                }
                drainActivity(scenario)
                assertEquals("restoreAssistantRevision() must trigger 0 disk loads", 0, loadCount.get())
                assertEquals("restoreAssistantRevision() must trigger 1 disk write", 1, writeCount.get())
                scenario.onActivity { a ->
                    assertEquals(2, a.archiveState.revisions.size)
                    assertEquals("恢复前备份", a.archiveState.revisions[0].title)
                }

                // 5. Applying an AI review triggers 0 post-write disk loads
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
                scenario.onActivity { a ->
                    val prompt = a.reviewPromptState
                    assertNotNull("Expected AI review prompt (error=${a.errorMessageState})", prompt)
                    a.reviewPromptState = null
                    prompt!!.onConfirm()
                }
                drainActivity(scenario)
                assertEquals("AI review apply must trigger 0 disk loads", 0, loadCount.get())
                assertTrue("AI review apply must persist conversation + revision", writeCount.get() >= 2)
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
    }

    @Test
    fun onDestroyFlushesQueuedHistoryWritesBeforeShutdown() {
        Store(context).use { it.replace(0, buildItems(5)) }

        var capturedHistoryExecutor: java.util.concurrent.ExecutorService? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            drainActivity(scenario)
            scenario.onActivity { a ->
                capturedHistoryExecutor = a.historyExecutor
                // Enqueue a slight delay followed by a conversation save right before activity destruction
                a.historyExecutor.execute { Thread.sleep(60) }
                a.conversationState = buildConversation(777)
                a.persistAssistantConversation()
            }
        }

        val exec = capturedHistoryExecutor!!
        assertTrue("Expected historyExecutor to be shut down in onDestroy", exec.isShutdown)
        assertTrue("Expected historyExecutor to have terminated after onDestroy flush", exec.isTerminated)

        val persisted = AssistantHistoryStore(context).load()
        assertTrue(
            "Queued conversation save must be flushed to disk before onDestroy exits",
            persisted.conversations.any { it.id == "conv-777" }
        )
    }

    @Test
    fun benchmarkPopulatedArchiveOperationsAfterCaching() {
        // Seed populated archive: 30 conversations and 20 revisions of 40 items
        val seeder = AssistantHistoryStore(context)
        val items = buildItems(40)
        repeat(30) { seeder.saveConversation(buildConversation(it)) }
        repeat(20) { seeder.recordRevision("修订 $it", items) }

        val store = AssistantHistoryStore(context)
        val loadCount = AtomicInteger(0)
        StoreTestHooks.setOnHistoryLoad { loadCount.incrementAndGet() }

        // Cold initial load (1 disk read)
        val initial = store.load()
        assertEquals(30, initial.conversations.size)
        assertEquals(20, initial.revisions.size)
        assertEquals(1, loadCount.get())

        val iterations = 10

        // 1. Open (cached load / stamp check)
        loadCount.set(0)
        val openStart = System.nanoTime()
        repeat(iterations) {
            store.load()
        }
        val openMs = (System.nanoTime() - openStart) / 1_000_000.0 / iterations
        val openLoads = loadCount.get()
        assertEquals("Cached open must trigger 0 disk loads", 0, openLoads)

        // 2. Save (returns Archive directly, 0 disk loads)
        loadCount.set(0)
        val saveStart = System.nanoTime()
        repeat(iterations) { i ->
            val updated = store.saveConversation(buildConversation(100 + i))
            assertEquals(30, updated.conversations.size)
        }
        val saveMs = (System.nanoTime() - saveStart) / 1_000_000.0 / iterations
        val saveLoads = loadCount.get()
        assertEquals("Cached saveConversation must trigger 0 disk loads", 0, saveLoads)

        // 3. Delete (returns Archive directly, 0 disk loads)
        loadCount.set(0)
        val delStart = System.nanoTime()
        repeat(iterations) { i ->
            store.deleteConversation("conv-${100 + i}")
        }
        val delMs = (System.nanoTime() - delStart) / 1_000_000.0 / iterations
        val delLoads = loadCount.get()
        assertEquals("Cached deleteConversation must trigger 0 disk loads", 0, delLoads)

        // 4. Revision (direct Item.copy(), returns Archive directly, 0 disk loads)
        loadCount.set(0)
        val revStart = System.nanoTime()
        repeat(iterations) { i ->
            val updated = store.recordRevision("优化后修订 $i", items)
            assertEquals(20, updated.revisions.size)
            assertEquals(40, updated.revisions[0].items.size)
        }
        val revMs = (System.nanoTime() - revStart) / 1_000_000.0 / iterations
        val revLoads = loadCount.get()
        assertEquals("Cached recordRevision must trigger 0 disk loads", 0, revLoads)

        println(
            String.format(
                "POST_FIX_BENCHMARK (30 convs, 20 revs x 40 items, %d iters): " +
                    "open=%.2fms (loads=%d), save=%.2fms (loads=%d), " +
                    "delete=%.2fms (loads=%d), revision=%.2fms (loads=%d)",
                iterations, openMs, openLoads, saveMs, saveLoads, delMs, delLoads, revMs, revLoads
            )
        )
    }
}
