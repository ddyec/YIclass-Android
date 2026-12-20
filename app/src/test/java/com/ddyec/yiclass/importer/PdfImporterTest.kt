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

    private fun toUtf16BeHex(text: String): String {
        val sb = StringBuilder(text.length * 4)
        for (ch in text) {
            sb.append(String.format("%04X", ch.code))
        }
        return sb.toString()
    }

    private fun buildAmplifiedPdf(charsPerGlyph: Int, glyphRepeats: Int): File {
        val file = tempFolder.newFile("amplified-${System.nanoTime()}.pdf")
        val bfChars = listOf(
            "41" to "A".repeat(charsPerGlyph),
            "42" to "星期一",
            "43" to "星期二",
            "44" to "星期三",
            "45" to "星期四",
            "46" to "星期五",
            "47" to "星期六",
            "48" to "星期日",
            "49" to "高等数学",
            "4A" to "(1-2节)第1-16周",
            "4B" to "教师:张老师/场地:A101/"
        )
        val cmap = buildString {
            append("/CIDInit /ProcSet findresource begin\n")
            append("12 dict begin\n")
            append("begincmap\n")
            append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
            append("/CMapName /Adobe-Identity-UCS def\n")
            append("/CMapType 2 def\n")
            append("1 begincodespacerange\n")
            append("<00> <FF>\n")
            append("endcodespacerange\n")
            append("${bfChars.size} beginbfchar\n")
            for ((code, unicode) in bfChars) {
                append("<$code> <${toUtf16BeHex(unicode)}>\n")
            }
            append("endbfchar\n")
            append("endcmap\n")
            append("CMapName currentdict /CMap defineresource pop\n")
            append("end\n")
            append("end\n")
        }

        val content = buildString {
            append("BT\n")
            append("/F1 10 Tf\n")
            val days = listOf("B", "C", "D", "E", "F", "G", "H")
            for ((index, dayCode) in days.withIndex()) {
                val x = 80 + index * 70
                append("1 0 0 1 $x 700 Tm ($dayCode) Tj\n")
            }
            append("1 0 0 1 80 650 Tm (I) Tj\n")
            append("1 0 0 1 80 635 Tm (J) Tj\n")
            append("1 0 0 1 80 620 Tm (K) Tj\n")
            if (glyphRepeats > 0) {
                var remaining = glyphRepeats
                var y = 580
                while (remaining > 0) {
                    val chunk = minOf(remaining, 100)
                    append("1 0 0 1 80 $y Tm (${"A".repeat(chunk)}) Tj\n")
                    remaining -= chunk
                    y -= 12
                }
            }
            append("ET\n")
        }

        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 6 0 R >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /ToUnicode 5 0 R >>",
            "<< /Length ${cmap.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${cmap}endstream",
            "<< /Length ${content.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${content}endstream"
        )

        val out = java.io.ByteArrayOutputStream()
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        writeAscii("%PDF-1.4\n")
        val offsets = IntArray(objects.size + 1)
        for (i in objects.indices) {
            offsets[i + 1] = out.size()
            writeAscii("${i + 1} 0 obj\n${objects[i]}\nendobj\n")
        }
        val xrefOffset = out.size()
        writeAscii("xref\n0 ${objects.size + 1}\n")
        writeAscii("0000000000 65535 f \n")
        for (i in 1..objects.size) {
            writeAscii(String.format("%010d 00000 n \n", offsets[i]))
        }
        writeAscii("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        writeAscii("startxref\n$xrefOffset\n%%EOF\n")
        file.writeBytes(out.toByteArray())
        return file
    }

    @Test
    fun readRejectsToUnicodeAmplifiedPdfExceedingWeightedGlyphBudget() {
        val pdfFile = buildAmplifiedPdf(charsPerGlyph = 200, glyphRepeats = 2000)

        try {
            PdfImporter().read(context, Uri.fromFile(pdfFile))
            fail("Expected IllegalArgumentException when weighted glyph budget is exceeded")
        } catch (expected: IllegalArgumentException) {
            assertEquals("PDF 文字过多", expected.message)
        }
    }

    @Test
    fun extractStructuredPagesEnforcesWeightedGlyphBudgetWhileKeepingBoundedPageTexts() {
        val normalTimetablePdf = buildAmplifiedPdf(charsPerGlyph = 200, glyphRepeats = 1)
        val normalContent = PdfImporter().extractStructuredPages(context, normalTimetablePdf)
        assertTrue(
            "Expected baseline timetable PDF below weighted glyph budget to parse items",
            normalContent.parsedItems().isNotEmpty()
        )

        val amplifiedPdf = buildAmplifiedPdf(charsPerGlyph = 200, glyphRepeats = 2000)
        val amplifiedContent = PdfImporter().extractStructuredPages(context, amplifiedPdf)
        assertTrue(
            "Expected parsedItems to be empty when weighted glyph budget is exceeded",
            amplifiedContent.parsedItems().isEmpty()
        )
        assertEquals(1, amplifiedContent.pageTexts().size)
        val pageText = amplifiedContent.pageTexts()[0]
        assertTrue("Expected bounded page text to remain non-empty", pageText.isNotEmpty())
        assertTrue(
            "Expected bounded page text length <= 18000, was ${pageText.length}",
            pageText.length <= 18_000
        )
    }
}
