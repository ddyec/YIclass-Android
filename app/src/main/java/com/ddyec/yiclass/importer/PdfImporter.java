package com.ddyec.yiclass.importer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import com.ddyec.yiclass.ai.AssistantClient;
import com.ddyec.yiclass.core.Item;
import com.ddyec.yiclass.core.PdfTableParser;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.text.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class PdfImporter {
  private static final int MAX_EXTRACT_GLYPHS = 300_000;
  private static final int MIN_EXTRACT_GLYPHS = 16_384;
  private static final int MAX_DIRECT_PDF_PAGES = 10;
  private static final int MAX_DIRECT_PDF_IMAGE_TOTAL_BYTES = 18_000_000;
  private static final Object PDFBOX_LOCK = new Object();
  private static volatile boolean pdfBoxInitialized = false;
  private static final AtomicInteger DOCUMENT_LOAD_COUNT = new AtomicInteger(0);
  private int lastStructuredPageScanCount = 0;

  public record ExtractionResult(
      PdfTableParser.Result parsedResult,
      String fallbackText,
      String parseFailureReason,
      boolean glyphLimitReached) {}

  public static int getDocumentLoadCountForTest() {
    return DOCUMENT_LOAD_COUNT.get();
  }

  public static void resetDocumentLoadCountForTest() {
    DOCUMENT_LOAD_COUNT.set(0);
  }

  private static PDDocument loadDocument(byte[] data) throws IOException {
    DOCUMENT_LOAD_COUNT.incrementAndGet();
    return PDDocument.load(data);
  }

  private static PDDocument loadDocument(File file) throws IOException {
    DOCUMENT_LOAD_COUNT.incrementAndGet();
    return PDDocument.load(file);
  }

  private static void ensurePdfBoxInitialized(Context context) {
    if (pdfBoxInitialized) return;
    synchronized (PDFBOX_LOCK) {
      if (!pdfBoxInitialized) {
        PDFBoxResourceLoader.init(context.getApplicationContext());
        pdfBoxInitialized = true;
      }
    }
  }

  private static int glyphWeight(String unicode) {
    return (unicode != null && unicode.length() > 1) ? unicode.length() : 1;
  }

  public PdfTableParser.Result read(Context context, Uri uri) throws IOException {
    byte[] data;
    try (InputStream in = context.getContentResolver().openInputStream(uri)) {
      if (in == null) throw new IOException("无法打开文件");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int n;
      while ((n = in.read(buffer)) != -1) {
        if (out.size() + n > 20 * 1024 * 1024) throw new IOException("PDF 超过20MB");
        out.write(buffer, 0, n);
      }
      data = out.toByteArray();
    }
    if (data.length > 20 * 1024 * 1024) throw new IOException("PDF 超过20MB，请精简后重试");
    return readBytes(context, data);
  }

  public ExtractionResult extractFromBytes(Context context, byte[] data, int maxFallbackChars)
      throws IOException {
    if (data == null || data.length == 0) throw new IOException("无法打开文件");
    if (data.length > 20 * 1024 * 1024) throw new IOException("PDF 超过20MB，请精简后重试");
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    BoundedTrimWriter writer =
        maxFallbackChars > 0 ? new BoundedTrimWriter(maxFallbackChars, false) : null;
    Writer outputWriter = writer != null ? writer : NOOP_WRITER;
    boolean glyphLimitReached;
    ensurePdfBoxInitialized(context);
    try (PDDocument document = loadDocument(data)) {
      if (document.getNumberOfPages() > 40) throw new IOException("最多支持40页 PDF");
      SinglePassPdfTextStripper stripper = new SinglePassPdfTextStripper(glyphs, writer);
      try {
        stripper.writeText(document, outputWriter);
      } catch (ExtractionLimitReachedException ignored) {
        // Early stop triggered once MAX_EXTRACT_GLYPHS was exceeded.
      }
      glyphLimitReached = stripper.isGlyphLimitReached();
    }
    String fallbackText = writer != null ? writer.getTrimmedText() : "";
    if (glyphLimitReached) {
      return new ExtractionResult(null, fallbackText, "PDF 文字过多", true);
    }
    try {
      PdfTableParser.Result parsed = new PdfTableParser().parse(glyphs);
      return new ExtractionResult(parsed, fallbackText, null, false);
    } catch (IllegalArgumentException parseError) {
      return new ExtractionResult(null, fallbackText, parseError.getMessage(), false);
    }
  }

  public PdfTableParser.Result readBytes(Context context, byte[] data) throws IOException {
    if (data == null || data.length == 0) throw new IOException("无法打开文件");
    if (data.length > 20 * 1024 * 1024) throw new IOException("PDF 超过20MB，请精简后重试");
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    ensurePdfBoxInitialized(context);
    try (PDDocument document = loadDocument(data)) {
      if (document.getNumberOfPages() > 40) throw new IOException("最多支持40页 PDF");
      new PDFTextStripper() {
        private long weightedGlyphCount;

        @Override
        protected void processTextPosition(TextPosition t) {
          String unicode = t.getUnicode();
          weightedGlyphCount += glyphWeight(unicode);
          if (weightedGlyphCount > MAX_EXTRACT_GLYPHS) {
            throw new IllegalArgumentException("PDF 文字过多");
          }
          glyphs.add(
              new PdfTableParser.Glyph(
                  getCurrentPageNo(), t.getXDirAdj(), t.getYDirAdj(), unicode));
        }
      }.getText(document);
    }
    return new PdfTableParser().parse(glyphs);
  }

  public String extractTextFromBytes(Context context, byte[] data, int maxChars)
      throws IOException {
    if (maxChars <= 0 || data == null || data.length == 0) return "";
    if (data.length > 20 * 1024 * 1024) throw new IOException("PDF 超过20MB");
    int maxGlyphs =
        (int) Math.min(MAX_EXTRACT_GLYPHS, Math.max((long) maxChars * 4L, MIN_EXTRACT_GLYPHS));
    BoundedTrimWriter writer = new BoundedTrimWriter(maxChars);
    ensurePdfBoxInitialized(context);
    try (PDDocument document = loadDocument(data)) {
      if (document.getNumberOfPages() > 40) throw new IOException("最多支持40页 PDF");
      BoundedPdfTextStripper stripper = new BoundedPdfTextStripper(maxGlyphs, writer);
      try {
        stripper.writeText(document, writer);
      } catch (ExtractionLimitReachedException ignored) {
      }
      String text = writer.getTrimmedText();
      if (text.isEmpty() && stripper.isGlyphLimitReached()) {
        throw new IOException("PDF 文字过多，请精简后重试");
      }
      return text;
    }
  }

  /**
   * Renders up to {@value #MAX_DIRECT_PDF_PAGES} PDF pages into crisp JPEG {@link
   * AssistantClient.ChatImage} payloads for direct-to-AI recognition when local structured parsing
   * cannot decode the layout.
   */
  public List<AssistantClient.ChatImage> renderPagesToImages(Context context, byte[] data) {
    if (context == null || data == null || data.length == 0) return Collections.emptyList();
    File temp = null;
    ParcelFileDescriptor fd = null;
    PdfRenderer renderer = null;
    try {
      temp = File.createTempFile("ai-pdf-", ".pdf", context.getCacheDir());
      try (FileOutputStream out = new FileOutputStream(temp)) {
        out.write(data);
      }
      fd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY);
      renderer = new PdfRenderer(fd);
      int totalPages = renderer.getPageCount();
      if (totalPages <= 0) return Collections.emptyList();
      int pageCount = Math.min(totalPages, MAX_DIRECT_PDF_PAGES);
      float maxLongEdge = pageCount <= 4 ? 2200f : 1700f;
      int quality = pageCount <= 4 ? 88 : 78;

      List<AssistantClient.ChatImage> images = new ArrayList<>(pageCount);
      int totalBytes = 0;
      for (int i = 0; i < pageCount; i++) {
        if (Thread.currentThread().isInterrupted()) break;
        Bitmap bmp = null;
        try (PdfRenderer.Page page = renderer.openPage(i)) {
          float w = Math.max(page.getWidth(), 1);
          float h = Math.max(page.getHeight(), 1);
          float scale = maxLongEdge / Math.max(w, h);
          int targetW = Math.max(1, Math.round(w * scale));
          int targetH = Math.max(1, Math.round(h * scale));
          bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
          bmp.eraseColor(Color.WHITE);
          page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
          ByteArrayOutputStream jpegOut = new ByteArrayOutputStream();
          if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, jpegOut)) {
            jpegOut.reset();
            bmp.compress(Bitmap.CompressFormat.JPEG, 70, jpegOut);
          }
          byte[] bytes = jpegOut.toByteArray();
          if (bytes.length == 0) continue;
          if (totalBytes + bytes.length > MAX_DIRECT_PDF_IMAGE_TOTAL_BYTES) break;
          totalBytes += bytes.length;
          String b64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
          images.add(new AssistantClient.ChatImage("image/jpeg", b64));
        } finally {
          if (bmp != null && !bmp.isRecycled()) {
            bmp.recycle();
          }
        }
      }
      return images;
    } catch (Exception ignored) {
      return Collections.emptyList();
    } finally {
      if (renderer != null) {
        try {
          renderer.close();
        } catch (Exception ignored) {
        }
      }
      if (fd != null) {
        try {
          fd.close();
        } catch (Exception ignored) {
        }
      }
      if (temp != null) {
        //noinspection ResultOfMethodCallIgnored
        temp.delete();
      }
    }
  }

  public String extractText(Context context, Uri uri, int maxChars) throws IOException {
    if (maxChars <= 0) return "";
    byte[] data;
    try (InputStream in = context.getContentResolver().openInputStream(uri)) {
      if (in == null) throw new IOException("无法打开文件");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int n;
      while ((n = in.read(buffer)) != -1) {
        if (out.size() + n > 20 * 1024 * 1024) throw new IOException("PDF 超过20MB");
        out.write(buffer, 0, n);
      }
      data = out.toByteArray();
    }
    int maxGlyphs =
        (int) Math.min(MAX_EXTRACT_GLYPHS, Math.max((long) maxChars * 4L, MIN_EXTRACT_GLYPHS));
    BoundedTrimWriter writer = new BoundedTrimWriter(maxChars);
    ensurePdfBoxInitialized(context);
    try (PDDocument document = loadDocument(data)) {
      if (document.getNumberOfPages() > 40) throw new IOException("最多支持40页 PDF");
      BoundedPdfTextStripper stripper = new BoundedPdfTextStripper(maxGlyphs, writer);
      try {
        stripper.writeText(document, writer);
      } catch (ExtractionLimitReachedException ignored) {
        // Early stop triggered once character or glyph limit was reached.
      }
      String text = writer.getTrimmedText();
      if (text.isEmpty() && stripper.isGlyphLimitReached()) {
        throw new IOException("PDF 文字过多，请精简后重试");
      }
      return text;
    }
  }

  public record PageContent(List<String> pageTexts, List<Item> parsedItems) {}

  private static final int MAX_PAGE_TEXT_CHARS = 18_000;

  public PageContent extractStructuredPages(Context context, File pdfFile) throws IOException {
    return extractStructuredPages(context, pdfFile, () -> false);
  }

  public PageContent extractStructuredPages(
      Context context, File pdfFile, BooleanSupplier isCancelled) throws IOException {
    BooleanSupplier cancelCheck = isCancelled != null ? isCancelled : () -> false;
    lastStructuredPageScanCount = 0;
    if (cancelCheck.getAsBoolean()) {
      throw new CancellationException("PDF extraction cancelled");
    }
    if (pdfFile == null || !pdfFile.isFile()) throw new IOException("无法打开文件");
    if (pdfFile.length() > 20L * 1024L * 1024L) throw new IOException("PDF 超过20MB，请精简后重试");
    ensurePdfBoxInitialized(context);
    List<String> pageTexts = new ArrayList<>();
    GlyphCollector glyphCollector = new GlyphCollector(MAX_EXTRACT_GLYPHS);
    int[] pageScans = new int[] {0};
    try (PDDocument document = loadDocument(pdfFile)) {
      if (cancelCheck.getAsBoolean()) {
        throw new CancellationException("PDF extraction cancelled");
      }
      int pageCount = document.getNumberOfPages();
      if (pageCount > 40) throw new IOException("最多支持40页 PDF");
      StructuredPdfTextStripper stripper =
          new StructuredPdfTextStripper(
              MAX_EXTRACT_GLYPHS, MAX_PAGE_TEXT_CHARS, pageTexts, glyphCollector, cancelCheck, pageScans);
      stripper.setStartPage(1);
      stripper.setEndPage(pageCount);
      try {
        stripper.writeText(document, NOOP_WRITER);
      } catch (ExtractionLimitReachedException ignored) {
        // Document-wide glyph budget reached; abort remaining pages.
      }
      while (pageTexts.size() < pageCount) {
        pageTexts.add("");
      }
    } finally {
      lastStructuredPageScanCount = pageScans[0];
    }
    if (cancelCheck.getAsBoolean()) {
      throw new CancellationException("PDF extraction cancelled");
    }
    List<Item> parsedItems = Collections.emptyList();
    List<PdfTableParser.Glyph> glyphs = glyphCollector.getGlyphs();
    if (!glyphs.isEmpty()) {
      try {
        parsedItems = new PdfTableParser().parse(glyphs).items();
      } catch (IllegalArgumentException ignored) {
        // Non-timetable or image-only PDFs gracefully fall back to raw per-page text.
      }
    }
    return new PageContent(
        Collections.unmodifiableList(pageTexts), Collections.unmodifiableList(parsedItems));
  }

  int getLastStructuredPageScanCount() {
    return lastStructuredPageScanCount;
  }

  private static final class GlyphCollector {
    private final int maxGlyphs;
    private final List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    private long weightedGlyphCount;
    private boolean limitExceeded;

    GlyphCollector(int maxGlyphs) {
      this.maxGlyphs = maxGlyphs;
    }

    void onTextPosition(int pageNo, TextPosition text) {
      if (limitExceeded) return;
      String unicode = text.getUnicode();
      weightedGlyphCount += glyphWeight(unicode);
      if (weightedGlyphCount > maxGlyphs) {
        markLimitExceeded();
        return;
      }
      glyphs.add(
          new PdfTableParser.Glyph(
              pageNo, text.getXDirAdj(), text.getYDirAdj(), unicode));
    }

    void markLimitExceeded() {
      if (!limitExceeded) {
        limitExceeded = true;
        glyphs.clear();
      }
    }

    List<PdfTableParser.Glyph> getGlyphs() {
      return glyphs;
    }
  }

  private static final class ExtractionLimitReachedException extends RuntimeException {
    @Override
    public synchronized Throwable fillInStackTrace() {
      return this;
    }
  }

  private static final class BoundedTrimWriter extends Writer {
    private final int maxChars;
    private final boolean throwOnLimit;
    private final StringBuilder buffer;
    private boolean started;
    private boolean limitReached;

    BoundedTrimWriter(int maxChars) {
      this(maxChars, true);
    }

    BoundedTrimWriter(int maxChars, boolean throwOnLimit) {
      this.maxChars = maxChars;
      this.throwOnLimit = throwOnLimit;
      this.buffer = new StringBuilder(Math.min(maxChars, 4096));
    }

    @Override
    public void write(char[] cbuf, int off, int len) {
      if (limitReached) return;
      for (int i = off, end = off + len; i < end; i++) {
        char c = cbuf[i];
        if (!started) {
          if (c <= ' ') continue;
          started = true;
        }
        if (buffer.length() >= maxChars) {
          limitReached = true;
          if (throwOnLimit) {
            throw new ExtractionLimitReachedException();
          }
          return;
        }
        buffer.append(c);
      }
    }

    @Override
    public void flush() {}

    @Override
    public void close() {}

    boolean isLimitReached() {
      return limitReached;
    }

    String getTrimmedText() {
      return buffer.toString().trim();
    }
  }

  private static final Writer NOOP_WRITER =
      new Writer() {
        @Override
        public void write(char[] cbuf, int off, int len) {}

        @Override
        public void flush() {}

        @Override
        public void close() {}
      };

  private static final class StructuredPdfTextStripper extends PDFTextStripper {
    private final int maxDocumentGlyphs;
    private final int maxPageTextChars;
    private final List<String> pageTexts;
    private final GlyphCollector glyphCollector;
    private final BooleanSupplier isCancelled;
    private final int[] pageScanCounter;
    private long totalGlyphCount;
    private boolean documentGlyphLimitReached;

    StructuredPdfTextStripper(
        int maxDocumentGlyphs,
        int maxPageTextChars,
        List<String> pageTexts,
        GlyphCollector glyphCollector,
        BooleanSupplier isCancelled,
        int[] pageScanCounter)
        throws IOException {
      this.maxDocumentGlyphs = maxDocumentGlyphs;
      this.maxPageTextChars = maxPageTextChars;
      this.pageTexts = pageTexts;
      this.glyphCollector = glyphCollector;
      this.isCancelled = isCancelled;
      this.pageScanCounter = pageScanCounter;
    }

    @Override
    protected void processTextPosition(TextPosition text) {
      if (isCancelled.getAsBoolean()) {
        throw new CancellationException("PDF extraction cancelled");
      }
      glyphCollector.onTextPosition(getCurrentPageNo(), text);
      totalGlyphCount += glyphWeight(text.getUnicode());
      if (totalGlyphCount > maxDocumentGlyphs) {
        documentGlyphLimitReached = true;
        throw new ExtractionLimitReachedException();
      }
      super.processTextPosition(text);
    }

    @Override
    public void processPage(PDPage page) throws IOException {
      if (isCancelled.getAsBoolean()) {
        throw new CancellationException("PDF extraction cancelled");
      }
      if (documentGlyphLimitReached) {
        throw new ExtractionLimitReachedException();
      }
      pageScanCounter[0]++;
      BoundedTrimWriter pageWriter = new BoundedTrimWriter(maxPageTextChars);
      this.output = pageWriter;
      try {
        super.processPage(page);
      } catch (ExtractionLimitReachedException e) {
        if (documentGlyphLimitReached && !pageWriter.isLimitReached()) {
          try {
            writePage();
          } catch (ExtractionLimitReachedException ignoredFlush) {
            // Bounded writer reached maxChars while flushing collected glyphs.
          }
        }
        if (documentGlyphLimitReached) {
          glyphCollector.markLimitExceeded();
          pageTexts.add(pageWriter.getTrimmedText());
          throw e;
        }
      } finally {
        this.output = NOOP_WRITER;
      }
      pageTexts.add(pageWriter.getTrimmedText());
    }
  }

  private static final class BoundedPdfTextStripper extends PDFTextStripper {
    private final int maxGlyphs;
    private final BoundedTrimWriter writer;
    private long glyphCount;
    private boolean glyphLimitReached;

    BoundedPdfTextStripper(int maxGlyphs, BoundedTrimWriter writer) throws IOException {
      this.maxGlyphs = maxGlyphs;
      this.writer = writer;
    }

    @Override
    protected void processTextPosition(TextPosition text) {
      glyphCount += glyphWeight(text.getUnicode());
      if (glyphCount > maxGlyphs) {
        glyphLimitReached = true;
        throw new ExtractionLimitReachedException();
      }
      super.processTextPosition(text);
    }

    @Override
    public void processPage(PDPage page) throws IOException {
      try {
        super.processPage(page);
      } catch (ExtractionLimitReachedException e) {
        if (glyphLimitReached && !writer.isLimitReached()) {
          try {
            writePage();
          } catch (ExtractionLimitReachedException ignored) {
            // Bounded writer reached maxChars while flushing collected glyphs.
          }
        }
        throw e;
      }
    }

    boolean isGlyphLimitReached() {
      return glyphLimitReached;
    }
  }

  private static final class SinglePassPdfTextStripper extends PDFTextStripper {
    private final List<PdfTableParser.Glyph> glyphs;
    private final BoundedTrimWriter writer;
    private long weightedGlyphCount;
    private boolean glyphLimitReached;

    SinglePassPdfTextStripper(List<PdfTableParser.Glyph> glyphs, BoundedTrimWriter writer)
        throws IOException {
      this.glyphs = glyphs;
      this.writer = writer;
    }

    @Override
    protected void processTextPosition(TextPosition text) {
      String unicode = text.getUnicode();
      weightedGlyphCount += glyphWeight(unicode);
      if (weightedGlyphCount > MAX_EXTRACT_GLYPHS) {
        glyphLimitReached = true;
        glyphs.clear();
        throw new ExtractionLimitReachedException();
      }
      glyphs.add(
          new PdfTableParser.Glyph(
              getCurrentPageNo(), text.getXDirAdj(), text.getYDirAdj(), unicode));
      if (writer != null && !writer.isLimitReached()) {
        super.processTextPosition(text);
      }
    }

    @Override
    public void processPage(PDPage page) throws IOException {
      try {
        super.processPage(page);
      } catch (ExtractionLimitReachedException e) {
        if (glyphLimitReached && writer != null && !writer.isLimitReached()) {
          try {
            writePage();
          } catch (ExtractionLimitReachedException ignored) {
            // Bounded writer reached maxChars while flushing collected glyphs.
          }
        }
        throw e;
      }
    }

    boolean isGlyphLimitReached() {
      return glyphLimitReached;
    }
  }
}
