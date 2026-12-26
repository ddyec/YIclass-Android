package com.ddyec.yiclass.ai

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.util.Base64
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.data.Backup
import com.ddyec.yiclass.data.SecretStore
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.importer.PdfImporter
import com.ddyec.yiclass.ui.MainActivity
import com.google.gson.JsonParser
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpreadsheetAndDirectAiFallbackTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("yiclass.db")
        context.getSharedPreferences("preferences", 0).edit().clear().commit()
        context.getSharedPreferences("secrets", 0).edit().clear().commit()
        File(context.filesDir, "assistant-history.json").delete()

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
        SecretStore(context).save("sk-test-secret-key")
    }

    @After
    fun tearDown() {
        val method = SecretStore::class.java.declaredMethods.firstOrNull { it.name == "setKeyLoaderForTest" }
        method?.isAccessible = true
        method?.invoke(null, null)
    }

    private fun makeScriptedClient(
        requests: CopyOnWriteArrayList<String>,
        handler: (attempt: Int) -> Pair<Int, String>
    ): AssistantClient {
        val counter = AtomicInteger(0)
        return AssistantClient { rawUrl ->
            val out = ByteArrayOutputStream()
            val attemptRef = AtomicInteger(0)
            object : HttpURLConnection(URI.create(rawUrl).toURL()) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy(): Boolean = false

                override fun getOutputStream(): OutputStream = object : OutputStream() {
                    override fun write(b: Int) { out.write(b) }
                    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len) }
                    override fun close() {
                        requests.add(out.toString(StandardCharsets.UTF_8.name()))
                        attemptRef.set(counter.incrementAndGet())
                        super.close()
                    }
                }

                override fun getResponseCode(): Int = handler(attemptRef.get()).first

                override fun getInputStream(): InputStream =
                    ByteArrayInputStream(handler(attemptRef.get()).second.toByteArray(StandardCharsets.UTF_8))

                override fun getErrorStream(): InputStream =
                    ByteArrayInputStream(handler(attemptRef.get()).second.toByteArray(StandardCharsets.UTF_8))
            }
        }
    }

    @Test
    fun chatFilePartAutomaticallyFallsBackToPageImagesOnHttp400() {
        val captured = CopyOnWriteArrayList<String>()
        val okReply =
            """{"choices":[{"message":{"content":"{\"message\":\"已识别 2 页课表\",\"operations\":[]}"}}]}"""
        val errReply =
            """{"error":{"message":"Invalid content part type: file"}}"""

        val client = makeScriptedClient(captured) { attempt ->
            if (attempt == 1) 400 to errReply else 200 to okReply
        }

        val settings = Settings(context)
        settings.put("endpoint", "https://api.deepseek.com")
        settings.put("term", "2026-08-31")

        val pdfFile = AssistantClient.ChatFile(
            "课表.pdf",
            "application/pdf",
            Base64.encodeToString("%PDF-1.7 sample".toByteArray(), Base64.NO_WRAP)
        )
        val fallbackPage1 = AssistantClient.ChatImage("image/jpeg", "AAAA")
        val fallbackPage2 = AssistantClient.ChatImage("image/jpeg", "BBBB")
        val attachment = AssistantClient.Attachment(
            "课表.pdf",
            "application/pdf",
            null,
            "辅助文本",
            emptyList(),
            listOf(pdfFile),
            listOf(fallbackPage1, fallbackPage2),
            true,
            "本地规则未能完整解析此 PDF 课表格式"
        )

        val result = client.propose(
            AssistantClient.buildDirectFileRecognitionPrompt("课表.pdf", false, false, true),
            attachment,
            Store.Snapshot(1L, emptyList()),
            settings,
            "sk-test-secret-key",
            emptyList()
        )

        assertEquals("已识别 2 页课表", result.plan().message)
        assertEquals("Expected 1 file request + 1 fallback image retry", 2, captured.size)

        val req1User = JsonParser.parseString(captured[0]).asJsonObject
            .getAsJsonArray("messages").last().asJsonObject
        val req1Parts = req1User.getAsJsonArray("content")
        assertEquals("text", req1Parts[0].asJsonObject.get("type").asString)
        assertEquals("file", req1Parts[1].asJsonObject.get("type").asString)
        assertEquals("课表.pdf", req1Parts[1].asJsonObject.getAsJsonObject("file").get("filename").asString)
        assertTrue(
            req1Parts[1].asJsonObject.getAsJsonObject("file").get("file_data").asString
                .startsWith("data:application/pdf;base64,")
        )

        val req2User = JsonParser.parseString(captured[1]).asJsonObject
            .getAsJsonArray("messages").last().asJsonObject
        val req2Parts = req2User.getAsJsonArray("content")
        assertEquals(3, req2Parts.size())
        assertEquals("text", req2Parts[0].asJsonObject.get("type").asString)
        assertEquals("image_url", req2Parts[1].asJsonObject.get("type").asString)
        assertEquals("image_url", req2Parts[2].asJsonObject.get("type").asString)
    }

    @Test
    fun proposeParsesYIClassV3TimetableTransferJsonDirectly() {
        val captured = CopyOnWriteArrayList<String>()
        val transferJson = """
            {
              "name": "2026级动物医学2班课表",
              "courses": [
                {
                  "name": "动物解剖与组织胚胎学",
                  "location": "启真楼_201",
                  "teacher": "贾跃宁,陈付菊",
                  "schedules": [
                    {
                      "weekday": 5,
                      "periods": [1, 2],
                      "weekPattern": [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val wrapped = com.google.gson.JsonObject().apply {
            val choice = com.google.gson.JsonObject().apply {
                val msg = com.google.gson.JsonObject().apply {
                    addProperty("content", transferJson)
                }
                add("message", msg)
            }
            val arr = com.google.gson.JsonArray().apply { add(choice) }
            add("choices", arr)
        }.toString()

        val client = makeScriptedClient(captured) { _ -> 200 to wrapped }
        val settings = Settings(context)
        settings.put("endpoint", "https://api.deepseek.com")
        settings.put("term", "2026-08-31")

        val result = client.propose(
            "请导入课表",
            Store.Snapshot(1L, emptyList()),
            settings,
            "sk-test-secret-key",
            emptyList()
        )

        assertEquals(1, result.previewItems().size)
        val item = result.previewItems()[0]
        assertEquals("动物解剖与组织胚胎学", item.title)
        assertEquals("启真楼_201", item.location)
        assertEquals("贾跃宁,陈付菊", item.teacher)
        assertEquals(5, item.day)
        assertEquals("1-16", item.weeks)
        assertEquals(settings.starts()[0], item.start)
        assertEquals(settings.ends()[1], item.end)
        assertTrue(result.plan().message.contains("2026级动物医学2班课表"))
    }

    @Test
    fun directFileRecognitionPromptAndErrorHintWorkCorrectly() {
        val prompt = AssistantClient.buildDirectFileRecognitionPrompt(
            "2026级动物医学2班课表.pdf",
            false,
            true,
            false
        )
        assertTrue(prompt.contains("一/二/三/四/五"))
        assertTrue(prompt.contains("YIClass 标准课表 JSON"))

        val captured = CopyOnWriteArrayList<String>()
        val client = makeScriptedClient(captured) { _ ->
            422 to """{"error":{"message":"file type unsupported for key sk-test-secret-key"}}"""
        }
        val settings = Settings(context)
        settings.put("endpoint", "https://api.deepseek.com")
        settings.put("term", "2026-08-31")

        val rawOnly = AssistantClient.Attachment(
            "legacy.xls",
            "application/vnd.ms-excel",
            null,
            null,
            emptyList(),
            listOf(AssistantClient.ChatFile("legacy.xls", "application/vnd.ms-excel", "AAAA")),
            emptyList(),
            true,
            "本地暂不支持"
        )
        var caught: IOException? = null
        try {
            client.propose("识别", rawOnly, Store.Snapshot(1L, emptyList()), settings, "sk-test-secret-key", emptyList())
        } catch (e: IOException) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught!!.message!!.contains("file 类型"))
        assertFalse("API key must be redacted from error message", caught.message!!.contains("sk-test-secret-key"))
        assertTrue(caught.message!!.contains("[已隐藏]"))
    }

    @Test
    fun spreadsheetUploadDeliversExtractedTableDirectlyToAiAndExposesJsonExport() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("xl/workbook.xml"))
            zos.write(
                """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="2班课表" r:id="rId1"/></sheets></workbook>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/_rels/workbook.xml.rels"))
            zos.write(
                """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zos.write(
                """<worksheet><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>节次</t></is></c><c r="B1" t="inlineStr"><is><t>星期一</t></is></c></row><row r="2"><c r="A2" t="inlineStr"><is><t>一</t></is></c><c r="B2" t="inlineStr"><is><t>分析化学Ⅱ 1-16周 致明楼_513</t></is></c></row></sheetData></worksheet>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()
        }
        val xlsxUri = Uri.parse("content://com.ddyec.yiclass.test.spreadsheet/2026课表.xlsx")
        Shadows.shadowOf(context.contentResolver).registerInputStream(xlsxUri, ByteArrayInputStream(baos.toByteArray()))

        val capturedRequests = CopyOnWriteArrayList<String>()
        val aiResponse = """
            {"choices":[{"message":{"content":"{\"message\":\"已根据表格生成课表\",\"items\":[{\"title\":\"分析化学Ⅱ\",\"type\":\"COURSE\",\"day\":1,\"start\":480,\"end\":580,\"weeks\":\"1-16\",\"date\":\"\",\"location\":\"致明楼_513\",\"teacher\":\"\",\"notes\":\"\",\"reminder\":15,\"color\":0}]}"}}]}
        """.trimIndent()

        val exportUri = Uri.parse("content://com.ddyec.yiclass.test.spreadsheet/exported.json")
        val exportedBytes = ByteArrayOutputStream()
        Shadows.shadowOf(context.contentResolver).registerOutputStream(exportUri, exportedBytes)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainAll() {
                repeat(4) {
                    val l1 = CountDownLatch(1)
                    val l2 = CountDownLatch(1)
                    val l3 = CountDownLatch(1)
                    scenario.onActivity { a ->
                        a.worker.execute { l1.countDown() }
                        a.storageExecutor.execute { l2.countDown() }
                        a.aiExecutor.execute { l3.countDown() }
                    }
                    l1.await(5, TimeUnit.SECONDS)
                    l2.await(5, TimeUnit.SECONDS)
                    l3.await(5, TimeUnit.SECONDS)
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                }
            }
            drainAll()

            scenario.onActivity { a ->
                a.assistantClientFactory = { makeScriptedClient(capturedRequests) { _ -> 200 to aiResponse } }
                a.showAssistantState = true
                a.handleAssistantFile(xlsxUri)
            }

            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                drainAll()
                var done = false
                scenario.onActivity { a ->
                    done = !a.assistantBusyState && (a.reviewPromptState != null || a.errorMessageState != null)
                }
                if (done) break
                Thread.sleep(20)
            }

            assertEquals("Expected spreadsheet upload to auto-deliver to AI", 1, capturedRequests.size)
            val sentUserContent = JsonParser.parseString(capturedRequests[0]).asJsonObject
                .getAsJsonArray("messages").last().asJsonObject.get("content").asString
            assertTrue("Extracted table row must be sent inside untrusted_attachment", sentUserContent.contains("行2: A=一 | B=分析化学Ⅱ 1-16周 致明楼_513"))
            assertTrue(sentUserContent.contains("<untrusted_attachment"))

            var exportItems: List<Item>? = null
            scenario.onActivity { a ->
                assertNotNull("Expected review dialog with JSON export items (err=${a.errorMessageState})", a.reviewPromptState)
                exportItems = a.reviewPromptState?.exportItems
                assertNotNull(exportItems)
                assertEquals(1, exportItems!!.size)
                assertEquals("分析化学Ⅱ", exportItems!![0].title)
                a.exportPlanItemsJson(exportUri, exportItems!!)
            }
            drainAll()

            val decoded = Backup.decode(exportedBytes.toString(StandardCharsets.UTF_8.name()))
            assertEquals(1, decoded.items().size)
            assertEquals("分析化学Ⅱ", decoded.items()[0].title)
        }
    }

    private fun createSimpleNonTimetablePdfBytes(lines: List<String>): ByteArray {
        PDFBoxResourceLoader.init(context)
        val out = ByteArrayOutputStream()
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 12f)
                cs.setLeading(14f)
                cs.newLineAtOffset(20f, 750f)
                for (line in lines) {
                    cs.showText(line)
                    cs.newLine()
                }
                cs.endText()
            }
            doc.save(out)
        }
        return out.toByteArray()
    }

    @Test
    fun lazyFallbackSupplierRunsZeroTimesOnHttp200AndOnceOnHttp400And422() {
        val okReply =
            """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""
        val errReply =
            """{"error":{"message":"Invalid content part type: file"}}"""
        val settings = Settings(context).apply {
            put("endpoint", "https://api.deepseek.com")
            put("term", "2026-08-31")
        }
        val pdfFile = AssistantClient.ChatFile(
            "课表.pdf",
            "application/pdf",
            Base64.encodeToString("%PDF-1.7 sample".toByteArray(), Base64.NO_WRAP)
        )

        // 1. HTTP 200: supplier must run 0 times
        val captured200 = CopyOnWriteArrayList<String>()
        val supplierCalls200 = AtomicInteger(0)
        val client200 = makeScriptedClient(captured200) { _ -> 200 to okReply }
        val attachment200 = AssistantClient.Attachment(
            "课表.pdf",
            "application/pdf",
            null,
            "辅助文本",
            emptyList(),
            listOf(pdfFile),
            emptyList(),
            true,
            "本地规则未能完整解析此 PDF 课表格式",
            java.util.function.Supplier {
                supplierCalls200.incrementAndGet()
                listOf(AssistantClient.ChatImage("image/jpeg", "AAAA"))
            }
        )
        val res200 = client200.propose(
            "识别",
            attachment200,
            Store.Snapshot(1L, emptyList()),
            settings,
            "sk-test-secret-key",
            emptyList()
        )
        assertEquals("ok", res200.plan().message)
        assertEquals("Supplier must not run on HTTP 200", 0, supplierCalls200.get())
        assertEquals(1, captured200.size)

        // 2. HTTP 400 and HTTP 422: supplier must run once and retry with image_url parts
        for (status in listOf(400, 422)) {
            val capturedRetry = CopyOnWriteArrayList<String>()
            val supplierCalls = AtomicInteger(0)
            val clientRetry = makeScriptedClient(capturedRetry) { attempt ->
                if (attempt == 1) status to errReply else 200 to okReply
            }
            val attachmentRetry = AssistantClient.Attachment(
                "课表.pdf",
                "application/pdf",
                null,
                "辅助文本",
                emptyList(),
                listOf(pdfFile),
                emptyList(),
                true,
                "本地规则未能完整解析此 PDF 课表格式",
                java.util.function.Supplier {
                    supplierCalls.incrementAndGet()
                    listOf(
                        AssistantClient.ChatImage("image/jpeg", "IMG1"),
                        AssistantClient.ChatImage("image/jpeg", "IMG2")
                    )
                }
            )
            val resRetry = clientRetry.propose(
                "识别",
                attachmentRetry,
                Store.Snapshot(1L, emptyList()),
                settings,
                "sk-test-secret-key",
                emptyList()
            )
            assertEquals("ok", resRetry.plan().message)
            assertEquals("Supplier must run once on HTTP $status retry", 1, supplierCalls.get())
            assertEquals("Expected 1 file request + 1 image retry on HTTP $status", 2, capturedRetry.size)
            val retryParts = JsonParser.parseString(capturedRetry[1]).asJsonObject
                .getAsJsonArray("messages").last().asJsonObject
                .getAsJsonArray("content")
            assertEquals(3, retryParts.size())
            assertEquals("image_url", retryParts[1].asJsonObject.get("type").asString)
            assertEquals("image_url", retryParts[2].asJsonObject.get("type").asString)
        }
    }

    @Test
    fun lazyFallbackSupplierChecksCancellationBeforeAndAfterRendering() {
        val errReply = """{"error":{"message":"file unsupported"}}"""
        val okReply = """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""
        val settings = Settings(context).apply {
            put("endpoint", "https://api.deepseek.com")
            put("term", "2026-08-31")
        }
        val pdfFile = AssistantClient.ChatFile(
            "课表.pdf",
            "application/pdf",
            Base64.encodeToString("%PDF-1.7 sample".toByteArray(), Base64.NO_WRAP)
        )

        // Cancel during the initial HTTP 400 response -> supplier must not run at all
        val capturedBefore = CopyOnWriteArrayList<String>()
        val supplierCallsBefore = AtomicInteger(0)
        lateinit var clientBefore: AssistantClient
        clientBefore = makeScriptedClient(capturedBefore) { _ ->
            clientBefore.cancel()
            400 to errReply
        }
        val attachmentBefore = AssistantClient.Attachment(
            "课表.pdf",
            "application/pdf",
            null,
            null,
            emptyList(),
            listOf(pdfFile),
            emptyList(),
            true,
            null,
            java.util.function.Supplier {
                supplierCallsBefore.incrementAndGet()
                listOf(AssistantClient.ChatImage("image/jpeg", "IMG"))
            }
        )
        var thrownBefore: IOException? = null
        try {
            clientBefore.propose("识别", attachmentBefore, Store.Snapshot(1L, emptyList()), settings, "sk-test-secret-key", emptyList())
        } catch (e: IOException) {
            thrownBefore = e
        }
        assertNotNull(thrownBefore)
        assertEquals(0, supplierCallsBefore.get())
        assertEquals(1, capturedBefore.size)

        // Cancel during supplier execution -> retry HTTP request must not be sent
        val capturedAfter = CopyOnWriteArrayList<String>()
        val supplierCallsAfter = AtomicInteger(0)
        val clientAfter = makeScriptedClient(capturedAfter) { attempt ->
            if (attempt == 1) 422 to errReply else 200 to okReply
        }
        val attachmentAfter = AssistantClient.Attachment(
            "课表.pdf",
            "application/pdf",
            null,
            null,
            emptyList(),
            listOf(pdfFile),
            emptyList(),
            true,
            null,
            java.util.function.Supplier {
                supplierCallsAfter.incrementAndGet()
                clientAfter.cancel()
                listOf(AssistantClient.ChatImage("image/jpeg", "IMG"))
            }
        )
        var thrownAfter: IOException? = null
        try {
            clientAfter.propose("识别", attachmentAfter, Store.Snapshot(1L, emptyList()), settings, "sk-test-secret-key", emptyList())
        } catch (e: IOException) {
            thrownAfter = e
        }
        assertNotNull(thrownAfter)
        assertEquals(1, supplierCallsAfter.get())
        assertEquals("Retry request must not be sent after cancellation during lazy rendering", 1, capturedAfter.size)
    }

    @Test
    fun importPdfFallbackReadsUriOnceParsesPdfOnceAndSkipsBase64InDefaultMode() {
        val pdfBytes = createSimpleNonTimetablePdfBytes(listOf("Scanned-like non-standard timetable", "Math Mon 08:30"))
        val pdfUri = Uri.parse("content://com.ddyec.yiclass.test.pdf/fallback_once.pdf")
        val uriOpenCount = AtomicInteger(0)
        Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(pdfUri) {
            uriOpenCount.incrementAndGet()
            ByteArrayInputStream(pdfBytes)
        }

        val capturedRequests = CopyOnWriteArrayList<String>()
        val aiResponse = """{"choices":[{"message":{"content":"{\"message\":\"已识别课表\",\"operations\":[]}"}}]}"""
        val renderCalls = AtomicInteger(0)
        val base64Calls = AtomicInteger(0)

        PdfImporter.resetDocumentLoadCountForTest()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainAll() {
                repeat(4) {
                    val l1 = CountDownLatch(1)
                    val l2 = CountDownLatch(1)
                    val l3 = CountDownLatch(1)
                    scenario.onActivity { a ->
                        a.worker.execute { l1.countDown() }
                        a.storageExecutor.execute { l2.countDown() }
                        a.aiExecutor.execute { l3.countDown() }
                    }
                    l1.await(5, TimeUnit.SECONDS)
                    l2.await(5, TimeUnit.SECONDS)
                    l3.await(5, TimeUnit.SECONDS)
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                }
            }
            drainAll()

            scenario.onActivity { a ->
                a.settings.put("ai_fallback_to_ai", "1")
                a.settings.put("ai_prefer_raw_file", "0")
                a.assistantClientFactory = { makeScriptedClient(capturedRequests) { _ -> 200 to aiResponse } }
                a.pdfPageRenderer = { _, _ ->
                    renderCalls.incrementAndGet()
                    listOf(AssistantClient.ChatImage("image/jpeg", "PAGE1_B64"))
                }
                a.pdfBase64Encoder = { data ->
                    base64Calls.incrementAndGet()
                    Base64.encodeToString(data, Base64.NO_WRAP)
                }
                a.importPdf(pdfUri)
            }
            drainAll()

            assertEquals("URI stream must be opened once during importPdf", 1, uriOpenCount.get())
            assertEquals("PDDocument.load must run once during importPdf", 1, PdfImporter.getDocumentLoadCountForTest())

            scenario.onActivity { a ->
                val prompt = a.reviewPromptState
                assertNotNull("Expected AI fallback confirmation prompt", prompt)
                a.reviewPromptState = null
                prompt!!.onConfirm()
            }

            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                drainAll()
                var done = false
                scenario.onActivity { a ->
                    done = !a.assistantBusyState && capturedRequests.isNotEmpty()
                }
                if (done) break
                Thread.sleep(20)
            }

            assertEquals("URI stream must still be opened only once across confirmed AI fallback", 1, uriOpenCount.get())
            assertEquals("PDDocument.load must still run only once across confirmed AI fallback", 1, PdfImporter.getDocumentLoadCountForTest())
            assertEquals("Page renderer should run once in default mode", 1, renderCalls.get())
            assertEquals("Raw PDF Base64 encoding must be skipped when pageImages is non-empty", 0, base64Calls.get())
            assertEquals(1, capturedRequests.size)
            val parts = JsonParser.parseString(capturedRequests[0]).asJsonObject
                .getAsJsonArray("messages").last().asJsonObject
                .getAsJsonArray("content")
            assertEquals("text", parts[0].asJsonObject.get("type").asString)
            assertTrue(parts[0].asJsonObject.get("text").asString.contains("Math Mon 08:30"))
            assertEquals("image_url", parts[1].asJsonObject.get("type").asString)
        }
    }

    @Test
    fun handleAssistantFileDefaultAndRawFileModesGateBase64AndRendering() {
        val pdfBytes = createSimpleNonTimetablePdfBytes(listOf("Direct assistant PDF upload"))
        val pdfUri = Uri.parse("content://com.ddyec.yiclass.test.pdf/direct_upload.pdf")
        Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(pdfUri) {
            ByteArrayInputStream(pdfBytes)
        }

        val okReply = """{"choices":[{"message":{"content":"{\"message\":\"ok\",\"operations\":[]}"}}]}"""
        val errReply = """{"error":{"message":"file part unsupported"}}"""

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainAll() {
                repeat(4) {
                    val l1 = CountDownLatch(1)
                    val l2 = CountDownLatch(1)
                    val l3 = CountDownLatch(1)
                    scenario.onActivity { a ->
                        a.worker.execute { l1.countDown() }
                        a.storageExecutor.execute { l2.countDown() }
                        a.aiExecutor.execute { l3.countDown() }
                    }
                    l1.await(5, TimeUnit.SECONDS)
                    l2.await(5, TimeUnit.SECONDS)
                    l3.await(5, TimeUnit.SECONDS)
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                }
            }
            fun waitUntilIdle(expectedRequests: CopyOnWriteArrayList<String>, minCount: Int) {
                val deadline = System.currentTimeMillis() + 5000
                while (System.currentTimeMillis() < deadline) {
                    drainAll()
                    var done = false
                    scenario.onActivity { a ->
                        done = !a.assistantBusyState && expectedRequests.size >= minCount
                    }
                    if (done) break
                    Thread.sleep(20)
                }
            }
            drainAll()

            // Case 1: Default mode (preferRawFile == false) with non-empty pageImages -> 0 Base64 calls
            val capturedDefault = CopyOnWriteArrayList<String>()
            val renderDefault = AtomicInteger(0)
            val base64Default = AtomicInteger(0)
            PdfImporter.resetDocumentLoadCountForTest()
            scenario.onActivity { a ->
                a.settings.put("ai_fallback_to_ai", "1")
                a.settings.put("ai_prefer_raw_file", "0")
                a.assistantClientFactory = { makeScriptedClient(capturedDefault) { _ -> 200 to okReply } }
                a.pdfPageRenderer = { _, _ ->
                    renderDefault.incrementAndGet()
                    listOf(AssistantClient.ChatImage("image/jpeg", "RENDERED_IMG"))
                }
                a.pdfBase64Encoder = { data ->
                    base64Default.incrementAndGet()
                    Base64.encodeToString(data, Base64.NO_WRAP)
                }
                a.showAssistantState = true
                a.handleAssistantFile(pdfUri)
            }
            waitUntilIdle(capturedDefault, 1)
            assertEquals(1, PdfImporter.getDocumentLoadCountForTest())
            assertEquals(1, renderDefault.get())
            assertEquals("Default mode must skip raw PDF Base64 when pageImages is non-empty", 0, base64Default.get())

            // Case 1b: Default mode (preferRawFile == false) with empty pageImages -> falls back to raw PDF Base64
            val capturedDefaultEmpty = CopyOnWriteArrayList<String>()
            val renderDefaultEmpty = AtomicInteger(0)
            val base64DefaultEmpty = AtomicInteger(0)
            PdfImporter.resetDocumentLoadCountForTest()
            scenario.onActivity { a ->
                a.settings.put("ai_fallback_to_ai", "1")
                a.settings.put("ai_prefer_raw_file", "0")
                a.assistantClientFactory = { makeScriptedClient(capturedDefaultEmpty) { _ -> 200 to okReply } }
                a.pdfPageRenderer = { _, _ ->
                    renderDefaultEmpty.incrementAndGet()
                    emptyList()
                }
                a.pdfBase64Encoder = { data ->
                    base64DefaultEmpty.incrementAndGet()
                    Base64.encodeToString(data, Base64.NO_WRAP)
                }
                a.handleAssistantFile(pdfUri)
            }
            waitUntilIdle(capturedDefaultEmpty, 1)
            assertEquals(1, PdfImporter.getDocumentLoadCountForTest())
            assertEquals(1, renderDefaultEmpty.get())
            assertEquals("Default mode must encode raw PDF Base64 when pageImages is empty", 1, base64DefaultEmpty.get())

            // Case 2: Raw-file mode (preferRawFile == true) with HTTP 200 -> 0 render calls
            val capturedRaw200 = CopyOnWriteArrayList<String>()
            val renderRaw200 = AtomicInteger(0)
            val base64Raw200 = AtomicInteger(0)
            PdfImporter.resetDocumentLoadCountForTest()
            scenario.onActivity { a ->
                a.settings.put("ai_fallback_to_ai", "1")
                a.settings.put("ai_prefer_raw_file", "1")
                a.assistantClientFactory = { makeScriptedClient(capturedRaw200) { _ -> 200 to okReply } }
                a.pdfPageRenderer = { _, _ ->
                    renderRaw200.incrementAndGet()
                    listOf(AssistantClient.ChatImage("image/jpeg", "SHOULD_NOT_RENDER"))
                }
                a.pdfBase64Encoder = { data ->
                    base64Raw200.incrementAndGet()
                    Base64.encodeToString(data, Base64.NO_WRAP)
                }
                a.handleAssistantFile(pdfUri)
            }
            waitUntilIdle(capturedRaw200, 1)
            assertEquals(1, PdfImporter.getDocumentLoadCountForTest())
            assertEquals(1, base64Raw200.get())
            assertEquals("Raw-file mode must perform zero page renders on HTTP 200", 0, renderRaw200.get())

            // Case 3: Raw-file mode (preferRawFile == true) with HTTP 400 -> lazy render once on retry
            val capturedRaw400 = CopyOnWriteArrayList<String>()
            val renderRaw400 = AtomicInteger(0)
            val base64Raw400 = AtomicInteger(0)
            PdfImporter.resetDocumentLoadCountForTest()
            scenario.onActivity { a ->
                a.settings.put("ai_fallback_to_ai", "1")
                a.settings.put("ai_prefer_raw_file", "1")
                a.assistantClientFactory = {
                    makeScriptedClient(capturedRaw400) { attempt ->
                        if (attempt == 1) 400 to errReply else 200 to okReply
                    }
                }
                a.pdfPageRenderer = { _, _ ->
                    renderRaw400.incrementAndGet()
                    listOf(AssistantClient.ChatImage("image/jpeg", "LAZY_IMG"))
                }
                a.pdfBase64Encoder = { data ->
                    base64Raw400.incrementAndGet()
                    Base64.encodeToString(data, Base64.NO_WRAP)
                }
                a.handleAssistantFile(pdfUri)
            }
            waitUntilIdle(capturedRaw400, 2)
            assertEquals(1, PdfImporter.getDocumentLoadCountForTest())
            assertEquals(1, base64Raw400.get())
            assertEquals("Raw-file mode must lazily render once on HTTP 400 retry", 1, renderRaw400.get())
            assertEquals(2, capturedRaw400.size)
            val retryParts = JsonParser.parseString(capturedRaw400[1]).asJsonObject
                .getAsJsonArray("messages").last().asJsonObject
                .getAsJsonArray("content")
            assertEquals("image_url", retryParts[1].asJsonObject.get("type").asString)
        }
    }

    @Test
    fun oversizedSpreadsheetHits12000CharPreviewAndRawFileFallback() {
        val html = StringBuilder("<html><body><table>")
        for (i in 1..600) {
            html.append("<tr><td>第").append(i)
                .append("节</td><td>高等数学(1-16周/致明楼501)</td><td>大学英语(1-16周/启真楼201)</td></tr>")
        }
        html.append("</table></body></html>")
        val htmlBytes = html.toString().toByteArray(StandardCharsets.UTF_8)
        val htmlUri = Uri.parse("content://com.ddyec.yiclass.test.spreadsheet/oversized.xls")
        Shadows.shadowOf(context.contentResolver)
            .registerInputStream(htmlUri, ByteArrayInputStream(htmlBytes))

        val capturedRequests = CopyOnWriteArrayList<String>()
        val aiResponse = """
            {"choices":[{"message":{"content":"{\"message\":\"已识别大型课表\",\"operations\":[]}"}}]}
        """.trimIndent()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun drainAll() {
                repeat(4) {
                    val l1 = CountDownLatch(1)
                    val l2 = CountDownLatch(1)
                    val l3 = CountDownLatch(1)
                    scenario.onActivity { a ->
                        a.worker.execute { l1.countDown() }
                        a.storageExecutor.execute { l2.countDown() }
                        a.aiExecutor.execute { l3.countDown() }
                    }
                    l1.await(5, TimeUnit.SECONDS)
                    l2.await(5, TimeUnit.SECONDS)
                    l3.await(5, TimeUnit.SECONDS)
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                }
            }
            drainAll()

            scenario.onActivity { a ->
                a.assistantClientFactory = { makeScriptedClient(capturedRequests) { _ -> 200 to aiResponse } }
                a.showAssistantState = true
                a.handleAssistantFile(htmlUri)
            }

            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                drainAll()
                var done = false
                scenario.onActivity { a ->
                    done = !a.assistantBusyState && capturedRequests.isNotEmpty()
                }
                if (done) break
                Thread.sleep(20)
            }

            assertEquals("Expected oversized spreadsheet to deliver to AI via raw-file fallback", 1, capturedRequests.size)
            val userMsg = JsonParser.parseString(capturedRequests[0]).asJsonObject
                .getAsJsonArray("messages").last().asJsonObject
            assertTrue("Oversized spreadsheet must send multipart content array", userMsg.get("content").isJsonArray)
            val parts = userMsg.getAsJsonArray("content")
            assertEquals(2, parts.size())

            val textPart = parts[0].asJsonObject
            assertEquals("text", textPart.get("type").asString)
            val textBody = textPart.get("text").asString
            assertTrue("Preview must contain formatted spreadsheet row 1", textBody.contains("行1: A=第1节 | B=高等数学(1-16周/致明楼501)"))
            assertFalse("Preview must be truncated at 12,000 chars and omit tail rows", textBody.contains("行550:"))

            val filePart = parts[1].asJsonObject
            assertEquals("file", filePart.get("type").asString)
            val fileObj = filePart.getAsJsonObject("file")
            assertTrue(fileObj.get("file_data").asString.contains(";base64,"))
        }
    }
}
