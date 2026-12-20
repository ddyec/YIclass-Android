package com.ddyec.yiclass.ui.sheets

import android.content.Context
import android.graphics.Bitmap
import com.ddyec.yiclass.importer.PdfImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfReaderSessionConcurrencyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
    }

    @Test
    fun renderPageCompletesWhileLoadStructuredContentIsBlockedInExtraction() = runBlocking {
        val temp = tempFolder.newFile("render-concurrent.pdf")
        val extractionStarted = CountDownLatch(1)
        val allowExtractionToFinish = CountDownLatch(1)
        val renderCalls = AtomicInteger(0)

        val session = PdfReaderSession(
            pageCount = 5,
            temp = temp,
            renderPageBlock = { _ ->
                renderCalls.incrementAndGet()
                Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
            },
            closeRendererBlock = {},
            extractStructuredBlock = { _, _, _ ->
                extractionStarted.countDown()
                assertTrue(
                    "Extraction latch timed out",
                    allowExtractionToFinish.await(5, TimeUnit.SECONDS)
                )
                PdfImporter.PageContent(listOf("Page 1"), emptyList())
            }
        )

        val extractJob = async(Dispatchers.Default) {
            session.loadStructuredContent(context)
        }

        assertTrue(
            "Expected extraction to start",
            extractionStarted.await(5, TimeUnit.SECONDS)
        )

        val rendered = withTimeout(2_000L) {
            session.renderPage(0)
        }
        assertNotNull("renderPage should complete without waiting for extraction", rendered)
        assertEquals(1, renderCalls.get())
        rendered?.recycle()

        allowExtractionToFinish.countDown()
        val content = withTimeout(2_000L) { extractJob.await() }
        assertNotNull(content)
        assertEquals(listOf("Page 1"), content?.pageTexts())

        session.close()
        assertFalse("Temp file should be deleted on close", temp.exists())
    }

    @Test
    fun closeReleasesRendererImmediatelyAndDeletesTempAfterCancelledExtractionExits() = runBlocking {
        val temp = tempFolder.newFile("close-concurrent.pdf")
        temp.writeText("synthetic pdf bytes")
        val extractionStarted = CountDownLatch(1)
        val allowExtractionExitAfterCancel = CountDownLatch(1)
        val cancellationObserved = AtomicBoolean(false)
        val tempExistedDuringExtraction = AtomicBoolean(false)
        val rendererClosed = AtomicBoolean(false)

        val session = PdfReaderSession(
            pageCount = 3,
            temp = temp,
            renderPageBlock = { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) },
            closeRendererBlock = { rendererClosed.set(true) },
            extractStructuredBlock = { _, file, isCancelled ->
                extractionStarted.countDown()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!isCancelled() && System.nanoTime() < deadline) {
                    Thread.sleep(5)
                }
                cancellationObserved.set(isCancelled())
                tempExistedDuringExtraction.set(file.exists())
                assertTrue(
                    "Allow-exit latch timed out",
                    allowExtractionExitAfterCancel.await(5, TimeUnit.SECONDS)
                )
                throw CancellationException("Cancelled by close()")
            }
        )

        val extractJob = async(Dispatchers.Default) {
            session.loadStructuredContent(context)
        }

        assertTrue(
            "Expected extraction to start",
            extractionStarted.await(5, TimeUnit.SECONDS)
        )

        // close() must complete immediately without waiting for extraction to exit.
        withTimeout(2_000L) {
            session.close()
        }
        assertTrue("Renderer and fd should be closed immediately", rendererClosed.get())
        assertTrue(
            "Temp file must stay alive while extraction is still running",
            temp.exists()
        )

        allowExtractionExitAfterCancel.countDown()
        val result = withTimeout(2_000L) { extractJob.await() }
        assertNull("loadStructuredContent should return null after close()", result)
        assertTrue("Extraction should observe cancellation predicate", cancellationObserved.get())
        assertTrue(
            "Temp file should still exist while extraction was active",
            tempExistedDuringExtraction.get()
        )
        assertFalse(
            "Temp file must be deleted once active extraction finishes",
            temp.exists()
        )
    }

    @Test
    fun closeDeletesTempImmediatelyWhenNoExtractionIsActive() = runBlocking {
        val temp = tempFolder.newFile("close-idle.pdf")
        temp.writeText("synthetic pdf bytes")
        val rendererClosed = AtomicBoolean(false)

        val session = PdfReaderSession(
            pageCount = 1,
            temp = temp,
            renderPageBlock = { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) },
            closeRendererBlock = { rendererClosed.set(true) },
            extractStructuredBlock = { _, _, _ ->
                PdfImporter.PageContent(emptyList(), emptyList())
            }
        )

        session.close()
        assertTrue(rendererClosed.get())
        assertFalse("Temp file should be deleted immediately on idle close", temp.exists())
    }
}
