package com.ddyec.yiclass.ui

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.StrictMode
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.data.AssistantHistoryStore
import com.ddyec.yiclass.data.SecretStore
import com.ddyec.yiclass.data.Settings
import com.ddyec.yiclass.data.Store
import com.ddyec.yiclass.importer.PdfImporter
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
class BackgroundIoRegressionTest {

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
    }

    @After
    fun tearDown() {
        StrictMode.setThreadPolicy(previousPolicy)
        // Reset SecretStore test loader if set
        val method = SecretStore::class.java.declaredMethods.firstOrNull { it.name == "setKeyLoaderForTest" }
        method?.isAccessible = true
        method?.invoke(null, null)
    }

    @Test
    fun applicationOnCreateSkipsPdfBoxAndPdfImporterInitializesLazily() {
        // Reset static PDFBox state so this test is isolated from earlier tests (e.g. PdfImporterTest)
        // running in the same JVM fork, then re-verify YIApplication.onCreate() skips eager init.
        val assetManagerField = PDFBoxResourceLoader::class.java.getDeclaredField("ASSET_MANAGER")
        assetManagerField.isAccessible = true
        assetManagerField.set(null, null)
        val pdfBoxInitField = PdfImporter::class.java.getDeclaredField("pdfBoxInitialized")
        pdfBoxInitField.isAccessible = true
        pdfBoxInitField.setBoolean(null, false)

        RuntimeEnvironment.getApplication().onCreate()

        assertFalse(
            "YIApplication.onCreate() must not eagerly initialize PDFBoxResourceLoader",
            PDFBoxResourceLoader.isReady()
        )

        // Create a valid 1-page PDF file without touching PDFBox before PdfImporter runs.
        val pdfFile = File(context.cacheDir, "lazy-init-test.pdf")
        pdfFile.writeBytes(buildMinimalPdf("YIClass Lazy PDFBox"))

        try {
            assertFalse(
                "PDFBoxResourceLoader must still be uninitialized before PdfImporter is invoked",
                PDFBoxResourceLoader.isReady()
            )
            val extracted = PdfImporter().extractText(context, Uri.fromFile(pdfFile), 200)
            assertTrue("PDFBoxResourceLoader should be initialized after PdfImporter use", PDFBoxResourceLoader.isReady())
            assertTrue("Extracted text should contain PDF content, got: $extracted", extracted.contains("YIClass Lazy PDFBox"))

            // PdfImporter.read() also initializes/uses PDFBox cleanly and hands extracted glyphs to PdfTableParser.
            try {
                PdfImporter().read(context, Uri.fromFile(pdfFile))
            } catch (e: IllegalArgumentException) {
                assertTrue(
                    "Expected PdfTableParser header validation after successful PDFBox load, got: ${e.message}",
                    e.message?.contains("星期表头") == true
                )
            }
        } finally {
            pdfFile.delete()
        }
    }

    private fun buildMinimalPdf(text: String): ByteArray {
        val stream = "BT /F1 12 Tf 50 700 Td ($text) Tj ET\n"
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n",
            "4 0 obj\n<< /Length ${stream.length} >>\nstream\n${stream}endstream\nendobj\n",
            "5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n"
        )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        for (obj in objects) {
            offsets.add(sb.length)
            sb.append(obj)
        }
        val xrefPos = sb.length
        sb.append("xref\n0 ${objects.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        for (off in offsets) {
            sb.append(String.format(java.util.Locale.US, "%010d 00000 n \n", off))
        }
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        sb.append("startxref\n$xrefPos\n%%EOF\n")
        return sb.toString().toByteArray(Charsets.US_ASCII)
    }

    @Test
    fun mainActivityLifecycleAndHandlersReportZeroStrictModeDiskViolations() {
        val settings = Settings(context)
        settings.put("term", "2026-08-31")
        val course = Item().apply {
            title = "高等数学"
            day = 1
            weeks = "1-16"
            start = 510
            end = 610
            location = "致明楼_201"
            teacher = "赵老师"
            color = 0
        }
        Store(context).use { db -> db.replace(0, listOf(course)) }

        val kg = KeyGenerator.getInstance("AES").apply { init(256) }
        val testKey = kg.generateKey()
        val secretLoadedOnMain = AtomicBoolean(false)
        val loaderInterface = SecretStore::class.java.declaredClasses.first { it.simpleName == "KeyLoader" }
        val proxyLoader = java.lang.reflect.Proxy.newProxyInstance(
            loaderInterface.classLoader,
            arrayOf(loaderInterface)
        ) { _, _, _ ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                secretLoadedOnMain.set(true)
            }
            testKey
        }
        val setLoader = SecretStore::class.java.getDeclaredMethod("setKeyLoaderForTest", loaderInterface)
        setLoader.isAccessible = true
        setLoader.invoke(null, proxyLoader)

        val violations = CopyOnWriteArrayList<String>()
        val listenerExecutor = Executors.newSingleThreadExecutor()
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .penaltyListener(listenerExecutor) { v ->
                    violations.add(v.toString())
                }
                .build()
        )

        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fun drainStorageAndUi() {
                    val latch = CountDownLatch(1)
                    scenario.onActivity { a ->
                        a.storageExecutor.execute { latch.countDown() }
                    }
                    assertTrue("storageExecutor timed out", latch.await(5, TimeUnit.SECONDS))
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeRule.waitForIdle()
                }

                // 1. Launch & resume loaded items asynchronously
                drainStorageAndUi()
                scenario.onActivity { a ->
                    assertEquals(1, a.itemsState.size)
                    assertEquals("高等数学", a.itemsState[0].title)
                }

                // 2. Open AiConfig sheet -> SecretStore.read() must run off main thread
                scenario.onActivity { a ->
                    a.activeSheetState = ActiveSheet.AiConfig
                }
                composeRule.waitForIdle()
                drainStorageAndUi()
                assertFalse("SecretStore key load must not run on main thread", secretLoadedOnMain.get())

                // 3. Open Assistant and persist conversation asynchronously
                scenario.onActivity { a ->
                    a.activeSheetState = ActiveSheet.None
                    a.showAssistantState = true
                    a.conversationState.messages.add(AssistantHistoryStore.Message("user", "查看明日课表"))
                }
                composeRule.waitForIdle()
                drainStorageAndUi()

                // 4. Trigger refreshAll() and syncFromStorage()
                scenario.onActivity { a ->
                    a.syncFromStorage()
                    a.refreshAll()
                }
                drainStorageAndUi()
            }
        } finally {
            listenerExecutor.shutdown()
            listenerExecutor.awaitTermination(5, TimeUnit.SECONDS)
        }

        assertTrue(
            "Expected zero StrictMode disk violations on main thread, found: $violations",
            violations.isEmpty()
        )
    }
}
