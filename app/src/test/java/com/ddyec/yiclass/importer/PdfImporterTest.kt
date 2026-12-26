package com.ddyec.yiclass.importer

import android.content.Context
import android.net.Uri
import com.ddyec.yiclass.core.Item
import com.ddyec.yiclass.core.PdfTableParser
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.Writer
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.BooleanSupplier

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

    private data class BaselineExtraction(
        val content: PdfImporter.PageContent,
        val pageScanCount: Int
    )

    private class BaselineLimitReached : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    private class BaselineBoundedWriter(private val maxChars: Int) : Writer() {
        private val buffer = StringBuilder(minOf(maxChars, 4096))
        private var started = false
        var limitReached = false
            private set

        override fun write(cbuf: CharArray, off: Int, len: Int) {
            for (i in off until off + len) {
                val c = cbuf[i]
                if (!started) {
                    if (c <= ' ') continue
                    started = true
                }
                if (buffer.length >= maxChars) {
                    limitReached = true
                    throw BaselineLimitReached()
                }
                buffer.append(c)
            }
        }

        override fun flush() {}
        override fun close() {}
        fun getTrimmedText(): String = buffer.toString().trim()
    }

    private fun extractStructuredPagesBaselineDoublePass(pdfFile: File): BaselineExtraction {
        val maxPageTextChars = 18_000
        val maxExtractGlyphs = 300_000
        val pageTexts = ArrayList<String>()
        val glyphs = ArrayList<PdfTableParser.Glyph>()
        var scanCount = 0

        PDDocument.load(pdfFile).use { document ->
            val pageCount = document.numberOfPages
            // Pass 1: per-page text stripping
            for (page in 1..pageCount) {
                val writer = BaselineBoundedWriter(maxPageTextChars)
                var glyphCount = 0
                var glyphLimitReached = false
                val stripper = object : PDFTextStripper() {
                    override fun processTextPosition(text: TextPosition) {
                        val unicode = text.unicode
                        val weight = if (unicode != null && unicode.length > 1) unicode.length else 1
                        glyphCount += weight
                        if (glyphCount > maxExtractGlyphs) {
                            glyphLimitReached = true
                            throw BaselineLimitReached()
                        }
                        super.processTextPosition(text)
                    }

                    override fun startPage(pdPage: PDPage) {
                        scanCount++
                        super.startPage(pdPage)
                    }

                    override fun processPage(pdPage: PDPage) {
                        try {
                            super.processPage(pdPage)
                        } catch (e: BaselineLimitReached) {
                            if (glyphLimitReached && !writer.limitReached) {
                                try {
                                    writePage()
                                } catch (_: BaselineLimitReached) {
                                }
                            }
                            throw e
                        }
                    }
                }
                stripper.startPage = page
                stripper.endPage = page
                try {
                    stripper.writeText(document, writer)
                } catch (_: BaselineLimitReached) {
                }
                pageTexts.add(writer.getTrimmedText())
            }
            // Pass 2: whole-document glyph collection
            try {
                object : PDFTextStripper() {
                    override fun processPage(pdPage: PDPage) {
                        scanCount++
                        super.processPage(pdPage)
                    }

                    override fun processTextPosition(t: TextPosition) {
                        if (glyphs.size > maxExtractGlyphs) {
                            throw BaselineLimitReached()
                        }
                        glyphs.add(
                            PdfTableParser.Glyph(
                                currentPageNo,
                                t.xDirAdj,
                                t.yDirAdj,
                                t.unicode
                            )
                        )
                    }
                }.getText(document)
            } catch (_: BaselineLimitReached) {
                glyphs.clear()
            }
        }

        val parsedItems: List<Item> = if (glyphs.isNotEmpty()) {
            try {
                PdfTableParser().parse(glyphs).items()
            } catch (_: IllegalArgumentException) {
                emptyList()
            }
        } else {
            emptyList()
        }

        return BaselineExtraction(
            content = PdfImporter.PageContent(pageTexts, parsedItems),
            pageScanCount = scanCount
        )
    }

    private fun assertItemsEqual(expected: List<Item>, actual: List<Item>) {
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) {
            val e = expected[i]
            val a = actual[i]
            assertEquals("title[$i]", e.title, a.title)
            assertEquals("day[$i]", e.day, a.day)
            assertEquals("start[$i]", e.start, a.start)
            assertEquals("end[$i]", e.end, a.end)
            assertEquals("weeks[$i]", e.weeks, a.weeks)
            assertEquals("location[$i]", e.location, a.location)
            assertEquals("teacher[$i]", e.teacher, a.teacher)
        }
    }

    private fun createMultiPageTextPdf(pages: List<List<String>>): File {
        val file = tempFolder.newFile("multipage-${System.nanoTime()}.pdf")
        PDDocument().use { doc ->
            for (lines in pages) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                    if (lines.isNotEmpty()) {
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
                }
            }
            doc.save(file)
        }
        return file
    }

    private fun createTimetableGlyphPdf(extraFillerPages: Int = 0, fillerLinesPerPage: Int = 0): File {
        val file = tempFolder.newFile("timetable-${System.nanoTime()}.pdf")
        val headerEntries = listOf(
            "星期一" to 40f,
            "星期二" to 120f,
            "星期三" to 200f,
            "星期四" to 280f,
            "星期五" to 360f,
            "星期六" to 440f,
            "星期日" to 520f
        )
        val mondayLines = listOf(
            "高等数学" to 660f,
            "(1-2节)1-16周" to 645f,
            "场地:A101/教师:张老师" to 630f
        )
        val wednesdayLines = listOf(
            "数据结构" to 660f,
            "(3-4节)1-16周(单)" to 645f,
            "场地:B202/教师:李老师" to 630f
        )

        val allText = buildString {
            headerEntries.forEach { append(it.first) }
            mondayLines.forEach { append(it.first) }
            wednesdayLines.forEach { append(it.first) }
        }
        val charToByte = LinkedHashMap<Char, Int>()
        var nextCode = 0x21
        for (ch in allText) {
            if (!charToByte.containsKey(ch)) {
                charToByte[ch] = nextCode++
            }
        }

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
            append("${charToByte.size} beginbfchar\n")
            for ((ch, code) in charToByte) {
                append(String.format("<%02X> <%04X>\n", code, ch.code))
            }
            append("endbfchar\n")
            append("endcmap\n")
            append("CMapName currentdict /CMap defineresource pop\n")
            append("end\n")
            append("end\n")
        }

        fun encode(s: String): String =
            s.map { ch -> charToByte.getValue(ch).toChar() }.joinToString("")

        PDDocument().use { doc ->
            val fontDict = com.tom_roush.pdfbox.cos.COSDictionary().apply {
                setItem(COSName.TYPE, COSName.FONT)
                setItem(COSName.SUBTYPE, COSName.TYPE1)
                setItem(COSName.BASE_FONT, COSName.getPDFName("Helvetica"))
                setItem(COSName.ENCODING, COSName.WIN_ANSI_ENCODING)
                val toUnicodeStream = COSStream()
                toUnicodeStream.createOutputStream().use { out ->
                    out.write(cmap.toByteArray(StandardCharsets.US_ASCII))
                }
                setItem(COSName.TO_UNICODE, toUnicodeStream)
            }
            val cjkMappedFont = PDType1Font(fontDict)

            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                for ((label, x) in headerEntries) {
                    cs.beginText()
                    cs.setFont(cjkMappedFont, 10f)
                    cs.newLineAtOffset(x, 720f)
                    cs.showText(encode(label))
                    cs.endText()
                }
                for ((line, y) in mondayLines) {
                    cs.beginText()
                    cs.setFont(cjkMappedFont, 6f)
                    cs.newLineAtOffset(20f, y)
                    cs.showText(encode(line))
                    cs.endText()
                }
                for ((line, y) in wednesdayLines) {
                    cs.beginText()
                    cs.setFont(cjkMappedFont, 6f)
                    cs.newLineAtOffset(180f, y)
                    cs.showText(encode(line))
                    cs.endText()
                }
            }

            if (extraFillerPages > 0 && fillerLinesPerPage > 0) {
                val fillerLine = "X".repeat(1000)
                for (p in 0 until extraFillerPages) {
                    val fillerPage = PDPage()
                    doc.addPage(fillerPage)
                    PDPageContentStream(doc, fillerPage, PDPageContentStream.AppendMode.OVERWRITE, true).use { cs ->
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA, 8f)
                        cs.setLeading(9f)
                        cs.newLineAtOffset(20f, 750f)
                        for (l in 0 until fillerLinesPerPage) {
                            cs.showText(fillerLine)
                            cs.newLine()
                        }
                        cs.endText()
                    }
                }
            }
            doc.save(file)
        }
        return file
    }

    @Test
    fun extractStructuredPagesMatchesBaselineOnMultiPageTextPdf() {
        val pdfFile = createMultiPageTextPdf(
            listOf(
                listOf("   ", "Page 1 Header", "Course A 08:30-10:00"),
                listOf("Page 2 Header", "Course B 10:20-11:50", "   "),
                listOf("Page 3 Notes", "Lab Room 302")
            )
        )

        val baseline = extractStructuredPagesBaselineDoublePass(pdfFile)
        val importer = PdfImporter()
        val actual = importer.extractStructuredPages(context, pdfFile)

        assertEquals(baseline.content.pageTexts(), actual.pageTexts())
        assertItemsEqual(baseline.content.parsedItems(), actual.parsedItems())
        assertEquals(6, baseline.pageScanCount)
        assertEquals(3, importer.lastStructuredPageScanCount)
    }

    @Test
    fun extractStructuredPagesMatchesBaselineOnTimetableGlyphPdf() {
        val pdfFile = createTimetableGlyphPdf()

        val baseline = extractStructuredPagesBaselineDoublePass(pdfFile)
        val importer = PdfImporter()
        val actual = importer.extractStructuredPages(context, pdfFile)

        assertTrue(
            "Expected timetable PDF to parse at least 2 courses, got=${actual.parsedItems().size}, text=${actual.pageTexts()}",
            actual.parsedItems().size >= 2
        )
        assertEquals(baseline.content.pageTexts(), actual.pageTexts())
        assertItemsEqual(baseline.content.parsedItems(), actual.parsedItems())
        assertEquals(1, importer.lastStructuredPageScanCount)
    }

    @Test
    fun extractStructuredPagesMatchesBaselineOnScannedEmptyTextPdf() {
        val pdfFile = createMultiPageTextPdf(listOf(emptyList(), emptyList()))

        val baseline = extractStructuredPagesBaselineDoublePass(pdfFile)
        val importer = PdfImporter()
        val actual = importer.extractStructuredPages(context, pdfFile)

        assertEquals(listOf("", ""), actual.pageTexts())
        assertTrue(actual.parsedItems().isEmpty())
        assertEquals(baseline.content.pageTexts(), actual.pageTexts())
        assertItemsEqual(baseline.content.parsedItems(), actual.parsedItems())
        assertEquals(2, importer.lastStructuredPageScanCount)
    }

    @Test
    fun extractStructuredPagesEnforcesDocumentWideGlyphLimitWhilePreservingPageTexts() {
        // Page 1 has a valid timetable; pages 2..5 add 4 * 85,000 = 340,000 glyphs (> 300,000).
        val pdfFile = createTimetableGlyphPdf(extraFillerPages = 4, fillerLinesPerPage = 85)

        val baseline = extractStructuredPagesBaselineDoublePass(pdfFile)
        val importer = PdfImporter()
        val actual = importer.extractStructuredPages(context, pdfFile)

        assertTrue(
            "Expected parsedItems to be empty when document exceeds MAX_EXTRACT_GLYPHS",
            actual.parsedItems().isEmpty()
        )
        assertEquals(5, actual.pageTexts().size)
        assertTrue("Expected page 1 text to be preserved", actual.pageTexts()[0].isNotEmpty())
        assertTrue("Expected page 5 text to be preserved", actual.pageTexts()[4].isNotEmpty())
        assertEquals(baseline.content.pageTexts(), actual.pageTexts())
        assertItemsEqual(baseline.content.parsedItems(), actual.parsedItems())
        assertEquals(5, importer.lastStructuredPageScanCount)
    }

    @Test
    fun extractStructuredPages40PageBenchmarkVerifiesSinglePassAndMatchesBaseline() {
        val pages = (1..40).map { pageNum ->
            (1..25).map { lineNum ->
                "Schedule Page $pageNum Row $lineNum - Computer Science Lab Room ${100 + lineNum}"
            }
        }
        val pdfFile = createMultiPageTextPdf(pages)

        // Warm up JIT / PDFBox caches once.
        val importer = PdfImporter()
        importer.extractStructuredPages(context, pdfFile)

        val baselineStartNs = System.nanoTime()
        val baseline = extractStructuredPagesBaselineDoublePass(pdfFile)
        val baselineMs = (System.nanoTime() - baselineStartNs) / 1_000_000.0

        val singlePassStartNs = System.nanoTime()
        val actual = importer.extractStructuredPages(context, pdfFile)
        val singlePassMs = (System.nanoTime() - singlePassStartNs) / 1_000_000.0

        println(
            String.format(
                "40-page PDF benchmark: baseline_double_pass=%.2f ms (%d page scans), single_pass=%.2f ms (%d page scans), speedup=%.2fx",
                baselineMs,
                baseline.pageScanCount,
                singlePassMs,
                importer.lastStructuredPageScanCount,
                if (singlePassMs > 0.0) baselineMs / singlePassMs else 0.0
            )
        )

        assertEquals(40, actual.pageTexts().size)
        assertEquals(baseline.content.pageTexts(), actual.pageTexts())
        assertItemsEqual(baseline.content.parsedItems(), actual.parsedItems())
        assertEquals("Baseline double-pass should scan each of 40 pages twice", 80, baseline.pageScanCount)
        assertEquals("Single-pass should scan each of 40 pages exactly once", 40, importer.lastStructuredPageScanCount)
    }

    @Test
    fun extractStructuredPagesAbortsEarlyWhenCancelledCooperatively() {
        val pages = (1..15).map { pageNum ->
            (1..20).map { lineNum -> "Page $pageNum Line $lineNum Content" }
        }
        val pdfFile = createMultiPageTextPdf(pages)
        val importer = PdfImporter()

        // Immediate cancellation before any page is scanned.
        try {
            importer.extractStructuredPages(context, pdfFile, BooleanSupplier { true })
            fail("Expected CancellationException when already cancelled")
        } catch (_: CancellationException) {
            assertEquals(0, importer.lastStructuredPageScanCount)
        }

        // Mid-extraction cancellation triggered inside processTextPosition.
        val checks = AtomicInteger(0)
        val cancelled = AtomicBoolean(false)
        try {
            importer.extractStructuredPages(context, pdfFile, BooleanSupplier {
                if (checks.incrementAndGet() >= 50) {
                    cancelled.set(true)
                }
                cancelled.get()
            })
            fail("Expected CancellationException during cooperative cancellation")
        } catch (_: CancellationException) {
            assertTrue("Cancellation predicate should have triggered", cancelled.get())
            assertTrue(
                "Expected extraction to abort early (< 15 pages), scanned=${importer.lastStructuredPageScanCount}",
                importer.lastStructuredPageScanCount in 1 until 15
            )
        }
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

    @Test
    fun extractStructuredPagesEnforcesDocumentWideGlyphBudgetAcross40PageWhitespaceBomb() {
        val spacesLine = " ".repeat(1000)
        val pages = (1..40).map { pageNum ->
            ArrayList<String>(251).apply {
                repeat(250) { add(spacesLine) }
                add("PAGE_MARKER_$pageNum")
            }
        }
        val pdfFile = createMultiPageTextPdf(pages)
        assertTrue(
            "Expected compressed 40-page PDF to be small (< 150 KB), was ${pdfFile.length()} bytes",
            pdfFile.length() < 150 * 1024
        )

        val importer = PdfImporter()
        val content = importer.extractStructuredPages(context, pdfFile)

        assertTrue(
            "Expected parsedItems to be empty once document-wide glyph budget is exceeded",
            content.parsedItems().isEmpty()
        )
        assertEquals(
            "Expected extraction to halt on page 2 once cumulative glyphs exceed 300,000",
            2,
            importer.lastStructuredPageScanCount
        )
        assertEquals(40, content.pageTexts().size)
        assertTrue(
            "Expected page 1 marker to be extracted within the 300,000 glyph budget",
            content.pageTexts()[0].contains("PAGE_MARKER_1")
        )
        for (pageIndex in 1 until 40) {
            assertFalse(
                "Expected page ${pageIndex + 1} marker not to be reached after glyph budget exhaustion",
                content.pageTexts()[pageIndex].contains("PAGE_MARKER_${pageIndex + 1}")
            )
            assertEquals("", content.pageTexts()[pageIndex])
        }
    }

    @Test
    fun extractStructuredPagesSkipsTrailingPagesAfterDocumentGlyphBudgetExceeded() {
        // Page 1 has a valid timetable; pages 2..6 add 5 * 85,000 = 425,000 glyphs (> 300,000).
        // Cumulative glyphs cross 300,000 on page 5, so page 6 must not be scanned.
        val pdfFile = createTimetableGlyphPdf(extraFillerPages = 5, fillerLinesPerPage = 85)
        val importer = PdfImporter()
        val content = importer.extractStructuredPages(context, pdfFile)

        assertTrue(
            "Expected parsedItems to be empty when document exceeds MAX_EXTRACT_GLYPHS",
            content.parsedItems().isEmpty()
        )
        assertEquals(
            "Expected extraction to halt on page 5 without scanning page 6",
            5,
            importer.lastStructuredPageScanCount
        )
        assertEquals(6, content.pageTexts().size)
        for (i in 0 until 5) {
            assertTrue("Expected page ${i + 1} text to be preserved", content.pageTexts()[i].isNotEmpty())
            assertTrue(
                "Expected page ${i + 1} text length <= 18000",
                content.pageTexts()[i].length <= 18_000
            )
        }
        assertEquals(
            "Expected skipped trailing page 6 to have empty text",
            "",
            content.pageTexts()[5]
        )
    }

    @Test
    fun extractFromBytesMatchesSeparateReadAndExtractTextInSingleLoadOnTimetablePdf() {
        val pdfFile = createTimetableGlyphPdf()
        val bytes = pdfFile.readBytes()
        val importer = PdfImporter()

        PdfImporter.resetDocumentLoadCountForTest()
        val singlePass = importer.extractFromBytes(context, bytes, 12_000)
        assertEquals("Single-pass extraction must call PDDocument.load once", 1, PdfImporter.getDocumentLoadCountForTest())
        assertTrue("Expected valid timetable items", singlePass.parsedResult() != null && singlePass.parsedResult().items().isNotEmpty())
        assertFalse(singlePass.glyphLimitReached())

        val baselineResult = importer.readBytes(context, bytes)
        val baselineText = importer.extractTextFromBytes(context, bytes, 12_000)

        assertItemsEqual(baselineResult.items(), singlePass.parsedResult().items())
        assertEquals(baselineResult.warnings(), singlePass.parsedResult().warnings())
        assertEquals(baselineText, singlePass.fallbackText())
    }

    @Test
    fun extractFromBytesMatchesFallbackTextAndContinuesGlyphCollectionAfterCharLimit() {
        val timetableBytes = createTimetableGlyphPdf().readBytes()
        val importer = PdfImporter()

        PdfImporter.resetDocumentLoadCountForTest()
        val tinyFallback = importer.extractFromBytes(context, timetableBytes, 24)
        assertEquals(1, PdfImporter.getDocumentLoadCountForTest())
        assertTrue(
            "Timetable parsing must still succeed when maxFallbackChars is smaller than document text",
            tinyFallback.parsedResult() != null && tinyFallback.parsedResult().items().size >= 2
        )
        assertEquals(importer.extractTextFromBytes(context, timetableBytes, 24), tinyFallback.fallbackText())

        val multiPageNonTimetable = createMultiPageTextPdf(
            listOf(
                listOf("   ", "Notice Page 1", "Line A 1234567890"),
                listOf("Notice Page 2", "Line B 0987654321", "   ")
            )
        ).readBytes()

        PdfImporter.resetDocumentLoadCountForTest()
        val fallbackOnly = importer.extractFromBytes(context, multiPageNonTimetable, 12_000)
        assertEquals(1, PdfImporter.getDocumentLoadCountForTest())
        assertEquals(null, fallbackOnly.parsedResult())
        assertFalse(fallbackOnly.glyphLimitReached())
        assertTrue(fallbackOnly.parseFailureReason().orEmpty().isNotEmpty())
        assertEquals(importer.extractTextFromBytes(context, multiPageNonTimetable, 12_000), fallbackOnly.fallbackText())
    }

    @Test
    fun extractFromBytesEnforcesWeightedGlyphBudgetInSingleLoad() {
        val amplifiedBytes = buildAmplifiedPdf(charsPerGlyph = 200, glyphRepeats = 2000).readBytes()
        val importer = PdfImporter()

        PdfImporter.resetDocumentLoadCountForTest()
        val result = importer.extractFromBytes(context, amplifiedBytes, 12_000)
        assertEquals(1, PdfImporter.getDocumentLoadCountForTest())
        assertEquals(null, result.parsedResult())
        assertTrue(result.glyphLimitReached())
        assertEquals("PDF 文字过多", result.parseFailureReason())
        assertTrue(result.fallbackText().isNotEmpty())
        assertTrue(result.fallbackText().length <= 12_000)
    }

    private fun currentThreadAllocatedBytes(): Long {
        return try {
            val mgmtFactory = Class.forName("java.lang.management.ManagementFactory")
            val threadBean = mgmtFactory.getMethod("getThreadMXBean").invoke(null)
            val sunThreadMxBean = Class.forName("com.sun.management.ThreadMXBean")
            val method = sunThreadMxBean.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
            (method.invoke(threadBean, Thread.currentThread().id) as? Long) ?: -1L
        } catch (_: Throwable) {
            -1L
        }
    }

    @Test
    fun extractFromBytesMultiPageBenchmarkBeatsBaselineMultiPass() {
        val pages = (1..25).map { pageNum ->
            (1..25).map { lineNum ->
                "Timetable Fallback Benchmark Page $pageNum Line $lineNum - Building Room ${100 + lineNum}"
            }
        }
        val bytes = createMultiPageTextPdf(pages).readBytes()
        val importer = PdfImporter()

        // Warm up JIT and PDFBox caches once.
        importer.extractFromBytes(context, bytes, 12_000)

        PdfImporter.resetDocumentLoadCountForTest()
        val baselineAllocBefore = currentThreadAllocatedBytes()
        val baselineStartNs = System.nanoTime()
        runCatching { importer.readBytes(context, bytes) }
        val baselineText = importer.extractTextFromBytes(context, bytes, 12_000)
        val baselineMs = (System.nanoTime() - baselineStartNs) / 1_000_000.0
        val baselineAllocAfter = currentThreadAllocatedBytes()
        val baselineLoads = PdfImporter.getDocumentLoadCountForTest()

        PdfImporter.resetDocumentLoadCountForTest()
        val singleAllocBefore = currentThreadAllocatedBytes()
        val singleStartNs = System.nanoTime()
        val singlePass = importer.extractFromBytes(context, bytes, 12_000)
        val singleMs = (System.nanoTime() - singleStartNs) / 1_000_000.0
        val singleAllocAfter = currentThreadAllocatedBytes()
        val singleLoads = PdfImporter.getDocumentLoadCountForTest()

        val baselineAllocDelta = if (baselineAllocBefore >= 0 && baselineAllocAfter >= 0) baselineAllocAfter - baselineAllocBefore else -1L
        val singleAllocDelta = if (singleAllocBefore >= 0 && singleAllocAfter >= 0) singleAllocAfter - singleAllocBefore else -1L

        println(
            String.format(
                "25-page PDF fallback benchmark: baseline_multi_pass=%.2f ms (loads=%d, alloc=%d B), single_pass=%.2f ms (loads=%d, alloc=%d B), speedup=%.2fx",
                baselineMs,
                baselineLoads,
                baselineAllocDelta,
                singleMs,
                singleLoads,
                singleAllocDelta,
                if (singleMs > 0.0) baselineMs / singleMs else 0.0
            )
        )

        assertEquals(baselineText, singlePass.fallbackText())
        assertEquals("Baseline multi-pass should call PDDocument.load twice", 2, baselineLoads)
        assertEquals("Single-pass should call PDDocument.load once", 1, singleLoads)
        if (baselineAllocDelta > 0 && singleAllocDelta > 0) {
            assertTrue(
                "Expected single-pass allocation ($singleAllocDelta B) < baseline ($baselineAllocDelta B)",
                singleAllocDelta < baselineAllocDelta
            )
        }
    }
}
