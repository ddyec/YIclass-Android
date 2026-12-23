package com.ddyec.yiclass.ai

import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.time.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal fun createLocalAssistantClient(port: Int): AssistantClient {
    return AssistantClient { rawUrl ->
        val parsed = URI.create(rawUrl)
        val localUri = URI("http", null, "127.0.0.1", port, parsed.path, parsed.query, null)
        localUri.toURL().openConnection() as HttpURLConnection
    }
}

internal class LocalDelayedHttpServer(
    private val onRequest: (requestIndex: Int) -> String
) : Closeable {
    private val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val acceptExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "local-http-accept").apply { isDaemon = true }
    }
    private val handlerExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "local-http-handler").apply { isDaemon = true }
    }
    private val running = AtomicBoolean(true)
    val port: Int get() = serverSocket.localPort

    init {
        acceptExecutor.execute {
            var count = 0
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: IOException) {
                    break
                }
                val idx = count++
                handlerExecutor.execute { handle(socket, idx) }
            }
        }
    }

    private fun handle(socket: Socket, index: Int) {
        socket.use { s ->
            try {
                val input = BufferedInputStream(s.getInputStream())
                val headerBytes = ByteArrayOutputStream()
                var prev3 = -1
                var prev2 = -1
                var prev1 = -1
                while (true) {
                    val b = input.read()
                    if (b == -1) break
                    headerBytes.write(b)
                    if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                        break
                    }
                    prev3 = prev2
                    prev2 = prev1
                    prev1 = b
                }
                val headerText = headerBytes.toString(StandardCharsets.US_ASCII.name())
                val contentLength = headerText.lineSequence()
                    .firstOrNull { it.lowercase().startsWith("content-length:") }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.toIntOrNull() ?: 0
                if (contentLength > 0) {
                    val buf = ByteArray(minOf(contentLength, 4096))
                    var remaining = contentLength
                    while (remaining > 0) {
                        val read = input.read(buf, 0, minOf(buf.size, remaining))
                        if (read <= 0) break
                        remaining -= read
                    }
                }

                val responseBody = onRequest(index).toByteArray(StandardCharsets.UTF_8)
                val headers = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/json; charset=utf-8\r\n")
                    append("Content-Length: ").append(responseBody.size).append("\r\n")
                    append("Connection: close\r\n")
                    append("\r\n")
                }.toByteArray(StandardCharsets.US_ASCII)

                val out = s.getOutputStream()
                out.write(headers)
                out.write(responseBody)
                out.flush()
            } catch (_: IOException) {
                // Expected when client disconnects mid-request
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        acceptExecutor.shutdownNow()
        handlerExecutor.shutdownNow()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantClientCancellationTest {

    @Test
    fun cancelBeforeProposeAbortsWithoutOpeningConnection() {
        val opened = AtomicBoolean(false)
        val client = AssistantClient { _ ->
            opened.set(true)
            throw AssertionError("Connection should not be opened after cancel()")
        }
        client.cancel()
        assertTrue(client.isCancelled)

        val settings = Settings(RuntimeEnvironment.getApplication())
        var thrown: Exception? = null
        try {
            client.propose("测试取消", Store.Snapshot(0, emptyList()), settings, "sk-test", emptyList())
        } catch (e: Exception) {
            thrown = e
        }

        assertNotNull("Expected IOException when proposing on a cancelled client", thrown)
        assertTrue("Expected IOException, got ${thrown?.javaClass?.name}", thrown is IOException)
        assertFalse("Connection factory must not be called when already cancelled", opened.get())
    }

    @Test
    fun cancelUnblocksInFlightProposePromptlyComparedToDelayedResponse() {
        val delayMs = 2_500L
        val requestReceived = CountDownLatch(1)
        val releaseBlockedServer = CountDownLatch(1)
        val validBody = """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""

        LocalDelayedHttpServer { idx ->
            if (idx == 0) {
                // First call: hold open until released (simulating a stalled 90s read)
                requestReceived.countDown()
                releaseBlockedServer.await(15, TimeUnit.SECONDS)
            } else {
                // Second call: uncancelled baseline delay
                Thread.sleep(delayMs)
            }
            validBody
        }.use { server ->
            val callerExecutor = Executors.newSingleThreadExecutor()
            try {
                val settings = Settings(RuntimeEnvironment.getApplication())
                settings.put("endpoint", "https://api.deepseek.com")
                settings.put("term", "2026-08-31")

                // 1. Measure cancelled request wait time (after fix: socket disconnect unblocks immediately)
                val cancellableClient = createLocalAssistantClient(server.port)
                val failureRef = AtomicReference<Throwable?>(null)
                val doneLatch = CountDownLatch(1)
                callerExecutor.execute {
                    try {
                        cancellableClient.propose(
                            "慢请求测试",
                            Store.Snapshot(0, emptyList()),
                            settings,
                            "sk-test",
                            emptyList()
                        )
                    } catch (t: Throwable) {
                        failureRef.set(t)
                    } finally {
                        doneLatch.countDown()
                    }
                }

                assertTrue(
                    "Local server did not receive AI request in time",
                    requestReceived.await(5, TimeUnit.SECONDS)
                )

                val cancelStartNs = System.nanoTime()
                cancellableClient.cancel()
                assertTrue(
                    "AssistantClient.propose did not unblock promptly after cancel()",
                    doneLatch.await(2, TimeUnit.SECONDS)
                )
                val cancelledWaitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - cancelStartNs)

                assertNotNull("Expected propose() to abort with exception on cancel()", failureRef.get())
                assertTrue(
                    "Expected cancelled propose() to unblock in < 1000 ms, took ${cancelledWaitMs} ms",
                    cancelledWaitMs < 1_000L
                )

                // 2. Measure uncancelled baseline wait time against the same delayed server
                val baselineClient = createLocalAssistantClient(server.port)
                val baselineStartNs = System.nanoTime()
                val result = baselineClient.propose(
                    "正常等待测试",
                    Store.Snapshot(0, emptyList()),
                    settings,
                    "sk-test",
                    emptyList()
                )
                val uncancelledWaitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - baselineStartNs)

                assertNotNull(result)
                assertNotNull(result.plan())
                assertTrue(result.previewItems().isEmpty())
                assertEquals(LocalDate.of(2026, 8, 31), result.termDate())
                assertTrue(
                    "Expected uncancelled request to wait at least ${delayMs - 200} ms, took ${uncancelledWaitMs} ms",
                    uncancelledWaitMs >= delayMs - 200L
                )
                println(
                    "AssistantClientCancellationTest timing: uncancelled=${uncancelledWaitMs}ms, cancelled=${cancelledWaitMs}ms"
                )
            } finally {
                releaseBlockedServer.countDown()
                callerExecutor.shutdownNow()
            }
        }
    }

    @Test
    fun proposeReturnsValidatedPreviewItemsAndTermDate() {
        val addBody = """{"choices":[{"message":{"content":"{\"message\":\"已新增课程\",\"operations\":[{\"action\":\"add\",\"item\":{\"title\":\"高等数学\",\"type\":\"COURSE\",\"day\":1,\"start\":510,\"end\":610,\"weeks\":\"1-16\",\"location\":\"教学楼101\"}}]}"}}]}"""
        LocalDelayedHttpServer { _ -> addBody }.use { server ->
            val settings = Settings(RuntimeEnvironment.getApplication())
            settings.put("endpoint", "https://api.deepseek.com")
            settings.put("term", "2026-08-31")

            val existing = Item().apply {
                id = "existing-1"
                title = "线性代数"
                weeks = "1-16"
                day = 2
                start = 510
                end = 555
            }
            val client = createLocalAssistantClient(server.port)
            val result = client.propose(
                "添加高数",
                Store.Snapshot(1, listOf(existing)),
                settings,
                "sk-test",
                emptyList()
            )

            assertEquals("已新增课程", result.plan().message)
            assertEquals(LocalDate.of(2026, 8, 31), result.termDate())
            assertEquals(2, result.previewItems().size)
            assertEquals("existing-1", result.previewItems()[0].id)
            assertEquals("高等数学", result.previewItems()[1].title)
            assertEquals("教学楼101", result.previewItems()[1].location)
        }
    }

    @Test
    fun proposeDoesNotFollowHttp307Redirect() {
        val originHits = AtomicInteger(0)
        val targetHits = AtomicInteger(0)
        val validBody = """{"choices":[{"message":{"content":"{\"message\":\"redirected\",\"operations\":[]}"}}]}"""

        LocalDelayedHttpServer { _ ->
            targetHits.incrementAndGet()
            validBody
        }.use { targetServer ->
            val redirectLocation = "http://127.0.0.1:${targetServer.port}/chat/completions"
            val redirectResponse = buildString {
                append("HTTP/1.1 307 Temporary Redirect\r\n")
                append("Location: ").append(redirectLocation).append("\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }.toByteArray(StandardCharsets.US_ASCII)

            LocalRawHttpServer {
                originHits.incrementAndGet()
                redirectResponse
            }.use { originServer ->
                val settings = Settings(RuntimeEnvironment.getApplication())
                settings.put("endpoint", "https://api.deepseek.com")
                settings.put("term", "2026-08-31")

                val existing = Item().apply {
                    id = "existing-1"
                    title = "线性代数"
                    weeks = "1-16"
                    day = 2
                    start = 510
                    end = 555
                }
                val client = createLocalAssistantClient(originServer.port)
                var thrown: Exception? = null
                try {
                    client.propose(
                        "查看课表",
                        Store.Snapshot(1, listOf(existing)),
                        settings,
                        "sk-test",
                        emptyList()
                    )
                } catch (e: Exception) {
                    thrown = e
                }

                assertEquals("Origin server should receive the initial request", 1, originHits.get())
                assertEquals("Redirect target server must not receive any request", 0, targetHits.get())
                assertNotNull("Expected IOException on HTTP 307 redirect", thrown)
                assertTrue("Expected IOException, got ${thrown?.javaClass?.name}", thrown is IOException)
                assertTrue(
                    "Expected error message to contain HTTP 307, got: ${thrown?.message}",
                    thrown?.message?.contains("307") == true
                )
            }
        }
    }
}

private class LocalRawHttpServer(
    private val onRequest: () -> ByteArray
) : Closeable {
    private val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val acceptExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "local-raw-http-accept").apply { isDaemon = true }
    }
    private val handlerExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "local-raw-http-handler").apply { isDaemon = true }
    }
    private val running = AtomicBoolean(true)
    val port: Int get() = serverSocket.localPort

    init {
        acceptExecutor.execute {
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: IOException) {
                    break
                }
                handlerExecutor.execute { handle(socket) }
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            try {
                val input = BufferedInputStream(s.getInputStream())
                val headerBytes = ByteArrayOutputStream()
                var prev3 = -1
                var prev2 = -1
                var prev1 = -1
                while (true) {
                    val b = input.read()
                    if (b == -1) break
                    headerBytes.write(b)
                    if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                        break
                    }
                    prev3 = prev2
                    prev2 = prev1
                    prev1 = b
                }
                val headerText = headerBytes.toString(StandardCharsets.US_ASCII.name())
                val contentLength = headerText.lineSequence()
                    .firstOrNull { it.lowercase().startsWith("content-length:") }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.toIntOrNull() ?: 0
                if (contentLength > 0) {
                    val buf = ByteArray(minOf(contentLength, 4096))
                    var remaining = contentLength
                    while (remaining > 0) {
                        val read = input.read(buf, 0, minOf(buf.size, remaining))
                        if (read <= 0) break
                        remaining -= read
                    }
                }

                val out = s.getOutputStream()
                out.write(onRequest())
                out.flush()
            } catch (_: IOException) {
                // Expected when client disconnects mid-request
            }
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        acceptExecutor.shutdownNow()
        handlerExecutor.shutdownNow()
    }
}
