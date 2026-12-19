package com.ddyec.yiclass.importer

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfImporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        PDFBoxResourceLoader.init(context)
    }

    private fun createCompressedSinglePagePdf(lines: List<String>): File {
        val file = tempFolder.newFile("test-${System.nanoTime()}.pdf")
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(
                doc,
                page,
                PDPageContentStream.AppendMode.OVERWRITE,
                true
            ).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 10f)
                cs.setLeading(12f)
                cs.newLineAtOffset(20f, 750f)
                for (line in lines) {
                    cs.showText(line)
                    cs.newLine()
                }
                cs.endText()
            }
            doc.save(file)
        }
        return file
    }

    @Test
    fun extractTextHandlesCompressedPdfBombWithoutOom() {
        val repeatedLine = "A".repeat(1000)
        val bombPdf = createCompressedSinglePagePdf(List(4000) { repeatedLine })
        assertTrue(
            "Expected compressed bomb PDF to be small (< 100 KB), was ${bombPdf.length()} bytes",
            bombPdf.length() < 100 * 1024
        )

        val extracted = PdfImporter().extractText(context, Uri.fromFile(bombPdf), 18000)
        assertTrue("Expected non-empty extracted prefix", extracted.isNotEmpty())
        assertTrue("Expected extracted length <= 18000, was ${extracted.length}", extracted.length <= 18000)
        assertTrue("Expected extracted text to contain 'A'", extracted.contains("A"))
    }

    @Test
    fun extractTextRejectsCompressedWhitespaceBombWithIOException() {
        val spacesLine = " ".repeat(1000)
        val bombPdf = createCompressedSinglePagePdf(List(4000) { spacesLine })

        try {
            PdfImporter().extractText(context, Uri.fromFile(bombPdf), 18000)
            fail("Expected IOException when glyph limit is exceeded without non-whitespace text")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().isNotEmpty())
        }
    }

    @Test
    fun extractTextPreservesNormalPdfTrimmedContent() {
        val pdfFile = tempFolder.newFile("normal.pdf")
        PDDocument().use { doc ->
            for (pageText in listOf(listOf("   ", "First line of schedule", "Second line"), listOf("Page 2 content", "   "))) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 12f)
                    cs.setLeading(14f)
                    cs.newLineAtOffset(20f, 750f)
                    for (line in pageText) {
                        cs.showText(line)
                        cs.newLine()
                    }
                    cs.endText()
                }
            }
            doc.save(pdfFile)
        }

        val expected = PDDocument.load(pdfFile).use { doc ->
            PDFTextStripper().getText(doc).trim()
        }
        val actual = PdfImporter().extractText(context, Uri.fromFile(pdfFile), 18000)
        assertEquals(expected, actual)
    }

    @Test
    fun extractTextIgnoresLeadingWhitespaceBeforeCountingMaxChars() {
        val pdfFile = createCompressedSinglePagePdf(
            listOf(" ".repeat(50), " ".repeat(50), "HelloWorld12345")
        )

        val actual = PdfImporter().extractText(context, Uri.fromFile(pdfFile), 10)
        assertEquals("HelloWorld", actual)
    }

    @Test
    fun extractTextReturnsEmptyWhenMaxCharsIsNonPositive() {
        val missingUri = Uri.fromFile(File(tempFolder.root, "does-not-exist.pdf"))
        assertEquals("", PdfImporter().extractText(context, missingUri, 0))
        assertEquals("", PdfImporter().extractText(context, missingUri, -100))
    }
}
