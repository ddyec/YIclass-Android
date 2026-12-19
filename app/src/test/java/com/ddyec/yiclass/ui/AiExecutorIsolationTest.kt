package com.ddyec.yiclass.ui

import android.content.Context
import android.os.Looper
import android.os.StrictMode
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.ai.LocalDelayedHttpServer
import com.ddyec.yiclass.ai.createLocalAssistantClient
import com.ddyec.yiclass.data.SecretStore
import com.ddyec.yiclass.data.Settings
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
class AiExecutorIsolationTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var previousPolicy: StrictMode.ThreadPolicy

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        context.getSharedPreferences("secrets", 0).edit().clear().commit()
        File(context.filesDir, "assistant-history.json").delete()
        previousPolicy = StrictMode.getThreadPolicy()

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
        val settings = Settings(context)
        settings.put("endpoint", "https://api.deepseek.com")
        settings.put("term", "2026-08-31")
    }

    @After
    fun tearDown() {
        StrictMode.setThreadPolicy(previousPolicy)
        val method = SecretStore::class.java.declaredMethods.firstOrNull { it.name == "setKeyLoaderForTest" }
        method?.isAccessible = true
        method?.invoke(null, null)
    }

    @Test
    fun workerCompletesInMillisecondsWhileAiRequestBlocksAndCancelUnblocksCleanly() {
        val aiRequestArrived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val validBody = """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""

        val networkViolations = CopyOnWriteArrayList<String>()
        val listenerExecutor = Executors.newSingleThreadExecutor()
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectNetwork()
                .penaltyListener(listenerExecutor) { v -> networkViolations.add(v.toString()) }
                .build()
        )

        LocalDelayedHttpServer { _ ->
            aiRequestArrived.countDown()
            releaseServer.await(15, TimeUnit.SECONDS)
            validBody
        }.use { server ->
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    fun drainStorageAndUi() {
                        val latch = CountDownLatch(1)
                        scenario.onActivity { a -> a.storageExecutor.execute { latch.countDown() } }
                        assertTrue("storageExecutor timed out", latch.await(5, TimeUnit.SECONDS))
                        Shadows.shadowOf(Looper.getMainLooper()).idle()
                        composeRule.waitForIdle()
                    }

                    drainStorageAndUi()

                    scenario.onActivity { a ->
                        a.assistantClientFactory = { createLocalAssistantClient(server.port) }
                        a.sendAssistantPrompt("帮我整理一下本周课表")
                    }

                    // Wait for storage read -> UI dispatch -> aiExecutor HTTP request to hit the local server
                    drainStorageAndUi()
                    assertTrue(
                        "Delayed local server did not receive AI request in time",
                        aiRequestArrived.await(5, TimeUnit.SECONDS)
                    )

                    // While the AI request is actively blocked on aiExecutor, a task on worker must complete in ms
                    val workerLatch = CountDownLatch(1)
                    val workerStartNs = System.nanoTime()
                    scenario.onActivity { a ->
                        a.worker.execute { workerLatch.countDown() }
                    }
                    assertTrue(
                        "worker was blocked by the in-flight AI request",
                        workerLatch.await(1, TimeUnit.SECONDS)
                    )
                    val workerWaitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - workerStartNs)
                    assertTrue(
                        "Expected worker task to finish in < 500 ms while AI is blocked, took ${workerWaitMs} ms",
                        workerWaitMs < 500L
                    )
                    println("AiExecutorIsolationTest timing: workerWaitWhileAiBlocked=${workerWaitMs}ms")

                    // Cancel from main thread: must not trigger StrictMode network violation or false error dialog
                    scenario.onActivity { a ->
                        assertTrue("Expected assistantBusyState to be true before cancel", a.assistantBusyState)
                        a.cancelAssistantRequest()
                        assertFalse("Expected assistantBusyState to be false after cancel", a.assistantBusyState)
                    }

                    // Wait briefly for the cancelled socket IOException to unwind on aiExecutor and post to UI
                    val aiDrainLatch = CountDownLatch(1)
                    scenario.onActivity { a ->
                        a.aiExecutor.execute { aiDrainLatch.countDown() }
                    }
                    assertTrue("aiExecutor remained blocked after cancel", aiDrainLatch.await(2, TimeUnit.SECONDS))
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeRule.waitForIdle()

                    scenario.onActivity { a ->
                        assertNull(
                            "Cancelled AI request must not show a false error dialog, got: ${a.errorMessageState}",
                            a.errorMessageState
                        )
                    }
                }
            } finally {
                releaseServer.countDown()
                listenerExecutor.shutdown()
                listenerExecutor.awaitTermination(5, TimeUnit.SECONDS)
            }
        }

        assertTrue(
            "Expected zero StrictMode network violations on main thread, found: $networkViolations",
            networkViolations.isEmpty()
        )
    }

    @Test
    fun onDestroyCancelsActiveAiRequestAndShutsDownAiExecutor() {
        val aiRequestArrived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)

        LocalDelayedHttpServer { _ ->
            aiRequestArrived.countDown()
            releaseServer.await(15, TimeUnit.SECONDS)
            """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""
        }.use { server ->
            try {
                var capturedExecutor: java.util.concurrent.ExecutorService? = null
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    val latch = CountDownLatch(1)
                    scenario.onActivity { a ->
                        capturedExecutor = a.aiExecutor
                        a.storageExecutor.execute { latch.countDown() }
                    }
                    assertTrue(latch.await(5, TimeUnit.SECONDS))
                    Shadows.shadowOf(Looper.getMainLooper()).idle()

                    scenario.onActivity { a ->
                        a.assistantClientFactory = { createLocalAssistantClient(server.port) }
                        a.sendAssistantPrompt("测试销毁取消")
                    }
                    val storageLatch = CountDownLatch(1)
                    scenario.onActivity { a -> a.storageExecutor.execute { storageLatch.countDown() } }
                    assertTrue(storageLatch.await(5, TimeUnit.SECONDS))
                    Shadows.shadowOf(Looper.getMainLooper()).idle()

                    assertTrue(
                        "Delayed local server did not receive AI request in time",
                        aiRequestArrived.await(5, TimeUnit.SECONDS)
                    )
                }

                val executor = capturedExecutor!!
                assertTrue("Expected aiExecutor to be shut down in onDestroy", executor.isShutdown)
                assertTrue(
                    "Expected aiExecutor to terminate promptly after onDestroy cancels active socket",
                    executor.awaitTermination(2, TimeUnit.SECONDS)
                )
            } finally {
                releaseServer.countDown()
            }
        }
    }
}
