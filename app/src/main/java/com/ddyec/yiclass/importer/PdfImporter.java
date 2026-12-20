package com.ddyec.yiclass.importer;

import android.content.Context;
import android.net.Uri;
import com.ddyec.yiclass.core.Item;
import com.ddyec.yiclass.core.PdfTableParser;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.text.*;
import java.io.*;
import java.util.*;

public final class PdfImporter {
  private static final int MAX_EXTRACT_GLYPHS = 300_000;
  private static final int MIN_EXTRACT_GLYPHS = 16_384;
  private static final Object PDFBOX_LOCK = new Object();
  private static volatile boolean pdfBoxInitialized = false;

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
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    ensurePdfBoxInitialized(context);
    try (PDDocument document = PDDocument.load(data)) {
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
    try (PDDocument document = PDDocument.load(data)) {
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
    if (pdfFile == null || !pdfFile.isFile()) throw new IOException("无法打开文件");
    if (pdfFile.length() > 20L * 1024L * 1024L) throw new IOException("PDF 超过20MB，请精简后重试");
    ensurePdfBoxInitialized(context);
    List<String> pageTexts = new ArrayList<>();
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    try (PDDocument document = PDDocument.load(pdfFile)) {
      int pageCount = document.getNumberOfPages();
      if (pageCount > 40) throw new IOException("最多支持40页 PDF");
      for (int page = 1; page <= pageCount; page++) {
        BoundedTrimWriter writer = new BoundedTrimWriter(MAX_PAGE_TEXT_CHARS);
        BoundedPdfTextStripper stripper =
            new BoundedPdfTextStripper(MAX_EXTRACT_GLYPHS, writer);
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        try {
          stripper.writeText(document, writer);
        } catch (ExtractionLimitReachedException ignored) {
          // Stop cleanly if a single page hits character or glyph bounds.
        }
        pageTexts.add(writer.getTrimmedText());
      }
      try {
        new PDFTextStripper() {
          private long weightedGlyphCount;

          @Override
          protected void processTextPosition(TextPosition t) {
            String unicode = t.getUnicode();
            weightedGlyphCount += glyphWeight(unicode);
            if (weightedGlyphCount > MAX_EXTRACT_GLYPHS) {
              throw new ExtractionLimitReachedException();
            }
            glyphs.add(
                new PdfTableParser.Glyph(
                    getCurrentPageNo(), t.getXDirAdj(), t.getYDirAdj(), unicode));
          }
        }.getText(document);
      } catch (ExtractionLimitReachedException ignored) {
        // Skip structured table parsing if document exceeds glyph safety bound.
        glyphs.clear();
      }
    }
    List<Item> parsedItems = Collections.emptyList();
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

  private static final class ExtractionLimitReachedException extends RuntimeException {
    @Override
    public synchronized Throwable fillInStackTrace() {
      return this;
    }
  }

  private static final class BoundedTrimWriter extends Writer {
    private final int maxChars;
    private final StringBuilder buffer;
    private boolean started;
    private boolean limitReached;

    BoundedTrimWriter(int maxChars) {
      this.maxChars = maxChars;
      this.buffer = new StringBuilder(Math.min(maxChars, 4096));
    }

    @Override
    public void write(char[] cbuf, int off, int len) {
      for (int i = off, end = off + len; i < end; i++) {
        char c = cbuf[i];
        if (!started) {
          if (c <= ' ') continue;
          started = true;
        }
        if (buffer.length() >= maxChars) {
          limitReached = true;
          throw new ExtractionLimitReachedException();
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
}
