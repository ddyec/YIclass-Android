package com.ddyec.yiclass.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Lossless, dependency-free extractor for common timetable spreadsheets (.xlsx, HTML/XML .xls,
 * .csv, .tsv) so tabular data reaches the AI assistant intact without lossy PDF layout clipping.
 */
public final class SpreadsheetExtractor {
  public static final int MAX_OUTPUT_CHARACTERS = 100_000;
  private static final int MAX_ZIP_ENTRIES = 256;
  private static final int MAX_ZIP_ENTRY_BYTES = 8_000_000;
  private static final int MAX_TOTAL_UNCOMPRESSED_BYTES = 16_000_000;
  private static final int MAX_COLUMN_COUNT = 64;
  private static final int MAX_SHEETS = 32;
  private static final int MAX_ROWS_PER_SHEET = 15_000;
  private static final int MAX_CELLS_PER_SHEET = 25_000;
  private static final int PARSE_CHAR_MARGIN = 4_096;

  private static final Pattern NUMERIC_ENTITY_PATTERN =
      Pattern.compile("&#(?:x([0-9a-fA-F]+)|(\\d+));");
  private static final Pattern SHEET_NUMBER_PATTERN = Pattern.compile("(\\d+)");

  private SpreadsheetExtractor() {}

  private record Cell(int column, String value) {}

  private record SheetRef(String name, String path) {}

  private static final class BudgetExceededException extends RuntimeException {
    static final BudgetExceededException INSTANCE = new BudgetExceededException();

    private BudgetExceededException() {
      super(null, null, false, false);
    }
  }

  private static final class BoundedSheetWriter {
    private final int maxChars;
    private final StringBuilder out;
    private String pendingSheetHeader;
    private boolean hasWrittenAnySheet = false;
    private boolean currentSheetHasRows = false;

    BoundedSheetWriter(int maxChars) {
      this.maxChars = maxChars;
      this.out = new StringBuilder(Math.min(maxChars, 4096));
    }

    void beginSheet(String name) {
      String trimmed = name == null ? "" : name.trim();
      pendingSheetHeader = trimmed.isEmpty() ? null : ("[工作表: " + trimmed + "]");
      currentSheetHasRows = false;
    }

    boolean isFull() {
      return out.length() >= maxChars;
    }

    int remaining() {
      return Math.max(0, maxChars - out.length());
    }

    boolean appendRow(int rowNumber, List<Cell> cells) {
      if (isFull()) return false;
      if (cells == null || cells.isEmpty()) return true;

      List<Cell> ordered = cells;
      boolean sorted = true;
      for (int i = 1; i < cells.size(); i++) {
        if (cells.get(i).column() < cells.get(i - 1).column()) {
          sorted = false;
          break;
        }
      }
      if (!sorted) {
        ordered = new ArrayList<>(cells);
        ordered.sort(Comparator.comparingInt(Cell::column));
      }

      boolean wroteCellInRow = false;
      String rowPrefix = "行" + rowNumber + ": ";
      for (int i = 0; i < ordered.size(); i++) {
        if (isFull()) break;
        Cell cell = ordered.get(i);
        int cellMax = Math.max(1, maxChars - out.length());
        String cleaned = cleanCellValue(cell.value(), cellMax);
        if (cleaned.isEmpty()) continue;

        if (!wroteCellInRow) {
          if (!currentSheetHasRows) {
            if (hasWrittenAnySheet) {
              appendBounded("\n\n");
            }
            if (pendingSheetHeader != null) {
              appendBounded(pendingSheetHeader);
              appendBounded("\n");
              pendingSheetHeader = null;
            }
            hasWrittenAnySheet = true;
            currentSheetHasRows = true;
          } else {
            appendBounded("\n");
          }
          appendBounded(rowPrefix);
          wroteCellInRow = true;
        } else {
          appendBounded(" | ");
        }
        appendBounded(columnLabel(cell.column()));
        appendBounded("=");
        appendBounded(cleaned);
      }
      return !isFull();
    }

    private void appendBounded(CharSequence seq) {
      int rem = maxChars - out.length();
      if (rem <= 0) return;
      if (seq.length() <= rem) {
        out.append(seq);
      } else {
        out.append(seq, 0, rem);
      }
    }

    String finish() {
      return out.length() == 0 ? null : out.toString();
    }
  }

  /** Decodes UTF-8 (with optional BOM), UTF-16, or GB18030/GBK text. Rejects binary blobs. */
  public static String decodeText(byte[] data) {
    if (data == null || data.length == 0) return null;

    if (data.length >= 3
        && (data[0] & 0xFF) == 0xEF
        && (data[1] & 0xFF) == 0xBB
        && (data[2] & 0xFF) == 0xBF) {
      String utf8 = decodeStrict(data, 3, data.length - 3, StandardCharsets.UTF_8);
      if (utf8 != null && !containsNullByte(utf8)) return utf8;
    }

    if (data.length >= 2) {
      int b0 = data[0] & 0xFF;
      int b1 = data[1] & 0xFF;
      if (b0 == 0xFE && b1 == 0xFF) {
        String utf16 = decodeStrict(data, 2, data.length - 2, StandardCharsets.UTF_16BE);
        if (utf16 != null && !containsNullByte(utf16)) return utf16;
      } else if (b0 == 0xFF && b1 == 0xFE) {
        String utf16 = decodeStrict(data, 2, data.length - 2, StandardCharsets.UTF_16LE);
        if (utf16 != null && !containsNullByte(utf16)) return utf16;
      }
    }

    String utf8 = decodeStrict(data, 0, data.length, StandardCharsets.UTF_8);
    if (utf8 != null && !containsNullByte(utf8)) return utf8;

    for (String charsetName : new String[] {"GB18030", "GBK"}) {
      try {
        if (Charset.isSupported(charsetName)) {
          String gbk = decodeStrict(data, 0, data.length, Charset.forName(charsetName));
          if (gbk != null && !containsNullByte(gbk)) return gbk;
        }
      } catch (Exception ignored) {
      }
    }
    return null;
  }

  private static String decodeStrict(byte[] data, int offset, int length, Charset charset) {
    try {
      CharsetDecoder decoder =
          charset
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT);
      CharBuffer out = decoder.decode(ByteBuffer.wrap(data, offset, length));
      return out.toString();
    } catch (CharacterCodingException e) {
      return null;
    }
  }

  private static boolean containsNullByte(String text) {
    return text.indexOf('\0') >= 0;
  }

  /**
   * Attempts to extract structured tabular text from .xlsx, HTML/SpreadsheetML .xls, .csv, or .tsv
   * data. Returns {@code null} when the payload is not a supported spreadsheet format (e.g., legacy
   * binary OLE2 .xls or .numbers).
   */
  public static String extract(byte[] data, String filename) {
    return extract(data, filename, null, MAX_OUTPUT_CHARACTERS);
  }

  /**
   * Budget-aware spreadsheet extraction that stops parsing as soon as {@code maxChars} characters
   * have been emitted, and reuses {@code predecodedText} when provided for text-based formats.
   */
  public static String extract(
      byte[] data, String filename, String predecodedText, int maxChars) {
    if (data == null || data.length == 0) return null;
    int budget = Math.min(maxChars, MAX_OUTPUT_CHARACTERS);
    if (budget <= 0) return null;
    String ext = fileExtension(filename);

    // 1. OOXML .xlsx (ZIP archive)
    if (startsWith(data, 0x50, 0x4B, 0x03, 0x04)) {
      return extractXlsx(data, budget);
    }

    // Reject legacy binary OLE2 .xls (let caller hand raw file to AI)
    if (startsWith(data, 0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)) {
      return null;
    }

    String text = predecodedText != null ? predecodedText : decodeText(data);
    if (text == null) return null;
    int firstNonWs = 0;
    int textLen = text.length();
    while (firstNonWs < textLen && text.charAt(firstNonWs) <= ' ') {
      firstNonWs++;
    }
    if (firstNonWs == textLen) return null;
    String content = firstNonWs == 0 ? text : text.substring(firstNonWs);

    String loweredPrefix =
        content.substring(0, Math.min(content.length(), 4096)).toLowerCase(Locale.ROOT);

    // 2. Excel 2003 SpreadsheetML XML (.xls / .xml exported by many school portals)
    if (loweredPrefix.contains("<workbook")
        && (loweredPrefix.contains("<worksheet") || loweredPrefix.contains("<row"))) {
      String extracted = extractSpreadsheetML(content, budget);
      if (extracted != null) return extracted;
    }

    // 3. HTML table (many Chinese university portal .xls exports are HTML tables)
    if (loweredPrefix.contains("<table")
        || loweredPrefix.contains("<html")
        || loweredPrefix.contains("<tr")) {
      String extracted = extractHtmlTable(content, budget);
      if (extracted != null) return extracted;
    }

    // 4. CSV / TSV
    if ("csv".equals(ext) || "tsv".equals(ext)) {
      char delimiter = "tsv".equals(ext) ? '\t' : detectDelimiter(content);
      String extracted = extractDelimited(content, delimiter, budget);
      if (extracted != null) return extracted;
    }

    return null;
  }

  private static boolean startsWith(byte[] data, int... prefix) {
    if (data.length < prefix.length) return false;
    for (int i = 0; i < prefix.length; i++) {
      if ((data[i] & 0xFF) != prefix[i]) return false;
    }
    return true;
  }

  private static String fileExtension(String filename) {
    if (filename == null) return "";
    int dot = filename.lastIndexOf('.');
    if (dot < 0 || dot == filename.length() - 1) return "";
    return filename.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
  }

  private static String columnLabel(int index) {
    int n = index + 1;
    StringBuilder sb = new StringBuilder();
    while (n > 0) {
      int rem = (n - 1) % 26;
      sb.append((char) ('A' + rem));
      n = (n - 1) / 26;
    }
    return sb.reverse().toString();
  }

  private static int columnIndexFromCellRef(String ref) {
    if (ref == null || ref.isEmpty()) return -1;
    int index = 0;
    boolean sawLetter = false;
    for (int i = 0; i < ref.length(); i++) {
      char c = ref.charAt(i);
      if (c >= 'A' && c <= 'Z') {
        sawLetter = true;
        index = index * 26 + (c - 'A' + 1);
      } else if (c >= 'a' && c <= 'z') {
        sawLetter = true;
        index = index * 26 + (c - 'a' + 1);
      } else {
        break;
      }
      if (index > MAX_COLUMN_COUNT) return -1;
    }
    return sawLetter ? (index - 1) : -1;
  }

  private static void appendBounded(StringBuilder sb, String text, int maxChars) {
    int remaining = maxChars - sb.length();
    if (remaining <= 0 || text == null || text.isEmpty()) return;
    if (text.length() <= remaining) {
      sb.append(text);
    } else {
      sb.append(text, 0, remaining);
    }
  }

  private static String cleanCellValue(String raw, int maxChars) {
    if (raw == null || raw.isEmpty() || maxChars <= 0) return "";
    StringBuilder sb = new StringBuilder();
    int len = raw.length();
    int lineStart = 0;
    while (lineStart <= len && sb.length() < maxChars) {
      int lineEnd = lineStart;
      while (lineEnd < len) {
        char c = raw.charAt(lineEnd);
        if (c == '\n' || c == '\r') break;
        lineEnd++;
      }
      int trimStart = lineStart;
      int trimEnd = lineEnd;
      while (trimStart < trimEnd && raw.charAt(trimStart) <= ' ') trimStart++;
      while (trimEnd > trimStart && raw.charAt(trimEnd - 1) <= ' ') trimEnd--;
      if (trimStart < trimEnd) {
        if (sb.length() > 0) {
          appendBounded(sb, " / ", maxChars);
          if (sb.length() >= maxChars) break;
        }
        int remaining = maxChars - sb.length();
        int copyLen = Math.min(trimEnd - trimStart, remaining);
        sb.append(raw, trimStart, trimStart + copyLen);
      }
      if (lineEnd >= len) break;
      if (raw.charAt(lineEnd) == '\r' && lineEnd + 1 < len && raw.charAt(lineEnd + 1) == '\n') {
        lineStart = lineEnd + 2;
      } else {
        lineStart = lineEnd + 1;
      }
    }
    return sb.toString();
  }

  private static SAXParser createSecureSaxParser() throws Exception {
    SAXParserFactory factory = SAXParserFactory.newInstance();
    factory.setNamespaceAware(false);
    setFeatureSafe(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
    setFeatureSafe(factory, "http://xml.org/sax/features/external-general-entities", false);
    setFeatureSafe(factory, "http://xml.org/sax/features/external-parameter-entities", false);
    setFeatureSafe(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
    return factory.newSAXParser();
  }

  private static void setFeatureSafe(SAXParserFactory factory, String name, boolean value) {
    try {
      factory.setFeature(name, value);
    } catch (Exception ignored) {
    }
  }

  private static String localName(String qName) {
    if (qName == null) return "";
    int colon = qName.lastIndexOf(':');
    return colon >= 0 ? qName.substring(colon + 1) : qName;
  }

  // MARK: - XLSX (ZIP + OOXML)

  private static String extractXlsx(byte[] data, int maxChars) {
    Map<String, byte[]> entries = readBoundedZipEntries(data);
    if (entries == null || entries.isEmpty()) return null;

    List<String> sharedStrings = new ArrayList<>();
    byte[] sstData = getEntry(entries, "xl/sharedStrings.xml");
    if (sstData != null) {
      sharedStrings = parseSharedStrings(sstData);
    }

    List<SheetRef> sheets = resolveSheetOrder(entries);
    if (sheets.isEmpty()) return null;

    BoundedSheetWriter writer = new BoundedSheetWriter(maxChars);
    for (SheetRef sheet : sheets) {
      if (writer.isFull()) break;
      byte[] sheetData = getEntry(entries, sheet.path());
      if (sheetData == null) continue;
      writer.beginSheet(sheet.name());
      parseWorksheet(sheetData, sharedStrings, writer);
    }
    return writer.finish();
  }

  private static byte[] getEntry(Map<String, byte[]> entries, String name) {
    byte[] exact = entries.get(name);
    if (exact != null) return exact;
    return entries.get(name.toLowerCase(Locale.ROOT));
  }

  private static Map<String, byte[]> readBoundedZipEntries(byte[] data) {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    int entryCount = 0;
    long totalBytes = 0;
    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data))) {
      ZipEntry entry;
      byte[] buffer = new byte[8192];
      while ((entry = zis.getNextEntry()) != null) {
        if (++entryCount > MAX_ZIP_ENTRIES) {
          return null;
        }
        long declaredSize = entry.getSize();
        if (declaredSize >= 0
            && (declaredSize > MAX_ZIP_ENTRY_BYTES
                || declaredSize > MAX_TOTAL_UNCOMPRESSED_BYTES - totalBytes)) {
          return null;
        }
        String name = entry.getName();
        if (entry.isDirectory() || name == null || name.isEmpty()) {
          totalBytes = drainBoundedEntry(zis, buffer, totalBytes, null);
          if (totalBytes < 0) {
            return null;
          }
          zis.closeEntry();
          continue;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        boolean needed =
            lower.equals("xl/workbook.xml")
                || lower.equals("xl/_rels/workbook.xml.rels")
                || lower.equals("xl/sharedstrings.xml")
                || (lower.startsWith("xl/worksheets/") && lower.endsWith(".xml"));
        if (!needed) {
          totalBytes = drainBoundedEntry(zis, buffer, totalBytes, null);
          if (totalBytes < 0) {
            return null;
          }
          zis.closeEntry();
          continue;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        totalBytes = drainBoundedEntry(zis, buffer, totalBytes, out);
        if (totalBytes < 0) {
          return null;
        }
        byte[] content = out.toByteArray();
        entries.put(name, content);
        entries.put(lower, content);
        zis.closeEntry();
      }
    } catch (IOException e) {
      return null;
    }
    return entries;
  }

  private static long drainBoundedEntry(
      ZipInputStream zis, byte[] buffer, long totalBytes, ByteArrayOutputStream out)
      throws IOException {
    long entryBytes = 0;
    int n;
    while ((n = zis.read(buffer)) != -1) {
      entryBytes += n;
      if (entryBytes > MAX_ZIP_ENTRY_BYTES) {
        return -1;
      }
      totalBytes += n;
      if (totalBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
        return -1;
      }
      if (out != null) {
        out.write(buffer, 0, n);
      }
    }
    return totalBytes;
  }

  private static List<SheetRef> resolveSheetOrder(Map<String, byte[]> entries) {
    byte[] workbookData = getEntry(entries, "xl/workbook.xml");
    byte[] relsData = getEntry(entries, "xl/_rels/workbook.xml.rels");
    if (workbookData != null && relsData != null) {
      Map<String, String> relMap = parseWorkbookRelationships(relsData);
      List<SheetRef> workbookSheets = parseWorkbookSheets(workbookData);
      List<SheetRef> resolved = new ArrayList<>();
      Set<String> seenPaths = new HashSet<>();
      for (SheetRef sheet : workbookSheets) {
        if (resolved.size() >= MAX_SHEETS) break;
        String target = relMap.get(sheet.path());
        if (target == null) continue;
        String normalized;
        if (target.startsWith("/")) {
          normalized = target.substring(1);
        } else if (target.startsWith("xl/")) {
          normalized = target;
        } else {
          normalized = "xl/" + target;
        }
        if (seenPaths.add(normalized.toLowerCase(Locale.ROOT))) {
          resolved.add(new SheetRef(sheet.name(), normalized));
        }
      }
      if (!resolved.isEmpty()) return resolved;
    }

    Set<String> seenLower = new HashSet<>();
    List<String> sheetPaths = new ArrayList<>();
    for (String key : entries.keySet()) {
      String lower = key.toLowerCase(Locale.ROOT);
      if (lower.startsWith("xl/worksheets/sheet")
          && lower.endsWith(".xml")
          && seenLower.add(lower)) {
        sheetPaths.add(key);
      }
    }
    sheetPaths.sort(
        Comparator.comparingInt(SpreadsheetExtractor::extractLeadingNumber)
            .thenComparing(String::compareToIgnoreCase));
    int limit = Math.min(sheetPaths.size(), MAX_SHEETS);
    List<SheetRef> fallback = new ArrayList<>(limit);
    for (int i = 0; i < limit; i++) {
      fallback.add(new SheetRef("Sheet" + (i + 1), sheetPaths.get(i)));
    }
    return fallback;
  }

  private static int extractLeadingNumber(String path) {
    Matcher m = SHEET_NUMBER_PATTERN.matcher(path);
    if (m.find()) {
      try {
        return Integer.parseInt(m.group(1));
      } catch (NumberFormatException ignored) {
      }
    }
    return Integer.MAX_VALUE;
  }

  private static List<String> parseSharedStrings(byte[] data) {
    List<String> strings = new ArrayList<>();
    try {
      SAXParser parser = createSecureSaxParser();
      parser.parse(
          new ByteArrayInputStream(data),
          new DefaultHandler() {
            boolean inSi = false;
            boolean inText = false;
            final StringBuilder current = new StringBuilder();

            @Override
            public void startElement(
                String uri, String localName, String qName, Attributes attributes) {
              String local = localName(qName);
              if ("si".equals(local)) {
                inSi = true;
                current.setLength(0);
              } else if (inSi && "t".equals(local)) {
                inText = true;
              }
            }

            @Override
            public void characters(char[] ch, int start, int length) {
              if (inText) current.append(ch, start, length);
            }

            @Override
            public void endElement(String uri, String localName, String qName) {
              String local = localName(qName);
              if ("t".equals(local)) {
                inText = false;
              } else if ("si".equals(local)) {
                strings.add(current.toString());
                inSi = false;
              }
            }
          });
    } catch (Exception ignored) {
    }
    return strings;
  }

  private static Map<String, String> parseWorkbookRelationships(byte[] data) {
    Map<String, String> map = new HashMap<>();
    try {
      SAXParser parser = createSecureSaxParser();
      parser.parse(
          new ByteArrayInputStream(data),
          new DefaultHandler() {
            @Override
            public void startElement(
                String uri, String localName, String qName, Attributes attributes) {
              if ("Relationship".equals(localName(qName))) {
                String id = attributes.getValue("Id");
                String target = attributes.getValue("Target");
                if (id != null && target != null) {
                  map.put(id, target);
                }
              }
            }
          });
    } catch (Exception ignored) {
    }
    return map;
  }

  private static List<SheetRef> parseWorkbookSheets(byte[] data) {
    List<SheetRef> sheets = new ArrayList<>();
    try {
      SAXParser parser = createSecureSaxParser();
      parser.parse(
          new ByteArrayInputStream(data),
          new DefaultHandler() {
            @Override
            public void startElement(
                String uri, String localName, String qName, Attributes attributes) {
              if ("sheet".equals(localName(qName))) {
                if (sheets.size() >= MAX_SHEETS) {
                  throw BudgetExceededException.INSTANCE;
                }
                String name = attributes.getValue("name");
                String relId = attributes.getValue("r:id");
                if (relId == null) relId = attributes.getValue("id");
                if (name != null && relId != null) {
                  sheets.add(new SheetRef(name, relId));
                }
              }
            }
          });
    } catch (BudgetExceededException ignored) {
    } catch (Exception ignored) {
    }
    return sheets;
  }

  private static void parseWorksheet(
      byte[] data, List<String> sharedStrings, BoundedSheetWriter writer) {
    if (writer.isFull()) return;
    try {
      SAXParser parser = createSecureSaxParser();
      parser.parse(
          new ByteArrayInputStream(data),
          new DefaultHandler() {
            int currentRowNumber = 0;
            final List<Cell> currentRowCells = new ArrayList<>();
            int nextColumn = 0;
            boolean inCell = false;
            int cellColumn = 0;
            String cellType = "";
            boolean capturingValue = false;
            final StringBuilder valueBuffer = new StringBuilder();
            int rowsSeen = 0;
            int totalCells = 0;
            int rowResolvedChars = 0;

            private int currentCharCap() {
              return writer.remaining() + PARSE_CHAR_MARGIN;
            }

            @Override
            public void startElement(
                String uri, String localName, String qName, Attributes attributes) {
              String local = localName(qName);
              switch (local) {
                case "row" -> {
                  if (rowsSeen >= MAX_ROWS_PER_SHEET) {
                    throw BudgetExceededException.INSTANCE;
                  }
                  String rAttr = attributes.getValue("r");
                  int parsedRow = parseIntOrDefault(rAttr, currentRowNumber + 1);
                  currentRowNumber = parsedRow;
                  currentRowCells.clear();
                  rowResolvedChars = 0;
                  nextColumn = 0;
                }
                case "c" -> {
                  inCell = true;
                  String tAttr = attributes.getValue("t");
                  cellType = tAttr == null ? "" : tAttr;
                  String ref = attributes.getValue("r");
                  int col = columnIndexFromCellRef(ref);
                  if (col >= 0) {
                    cellColumn = col;
                    nextColumn = col + 1;
                  } else {
                    cellColumn = nextColumn;
                    nextColumn++;
                  }
                  valueBuffer.setLength(0);
                }
                case "v", "t" -> {
                  if (inCell) capturingValue = true;
                }
                default -> {}
              }
            }

            @Override
            public void characters(char[] ch, int start, int length) {
              int charCap = currentCharCap();
              if (capturingValue && valueBuffer.length() < charCap) {
                int toAppend = Math.min(length, charCap - valueBuffer.length());
                valueBuffer.append(ch, start, toAppend);
              }
            }

            @Override
            public void endElement(String uri, String localName, String qName) {
              String local = localName(qName);
              switch (local) {
                case "v", "t" -> capturingValue = false;
                case "c" -> {
                  inCell = false;
                  String raw = valueBuffer.toString();
                  String resolved;
                  if ("s".equals(cellType)) {
                    int idx = parseIntOrDefault(raw.trim(), -1);
                    resolved =
                        (idx >= 0 && idx < sharedStrings.size()) ? sharedStrings.get(idx) : "";
                  } else if ("b".equals(cellType)) {
                    resolved = "1".equals(raw.trim()) ? "TRUE" : "FALSE";
                  } else {
                    resolved = raw;
                  }
                  valueBuffer.setLength(0);
                  if (!resolved.isBlank()) {
                    currentRowCells.add(new Cell(cellColumn, resolved));
                    totalCells++;
                    int charCap = currentCharCap();
                    rowResolvedChars += Math.min(resolved.length(), charCap);
                    if (totalCells >= MAX_CELLS_PER_SHEET || rowResolvedChars >= charCap) {
                      writer.appendRow(currentRowNumber, currentRowCells);
                      currentRowCells.clear();
                      throw BudgetExceededException.INSTANCE;
                    }
                  }
                }
                case "row" -> {
                  if (!currentRowCells.isEmpty()) {
                    boolean keepGoing = writer.appendRow(currentRowNumber, currentRowCells);
                    currentRowCells.clear();
                    rowsSeen++;
                    if (!keepGoing || rowsSeen >= MAX_ROWS_PER_SHEET) {
                      throw BudgetExceededException.INSTANCE;
                    }
                  }
                }
                default -> {}
              }
            }
          });
    } catch (BudgetExceededException ignored) {
      // Character or sheet resource budget reached; buffered output in writer is complete.
    } catch (Exception ignored) {
    }
  }

  // MARK: - SpreadsheetML XML (.xls / .xml)

  private static String extractSpreadsheetML(String xml, int maxChars) {
    BoundedSheetWriter writer = new BoundedSheetWriter(maxChars);
    try {
      SAXParser parser = createSecureSaxParser();
      parser.parse(
          new InputSource(new StringReader(xml)),
          new DefaultHandler() {
            int sheetCount = 0;
            int currentRowNumber = 0;
            final List<Cell> currentRowCells = new ArrayList<>();
            int nextColumn = 0;
            int currentColumn = 0;
            boolean inData = false;
            final StringBuilder buffer = new StringBuilder();
            int sheetRows = 0;
            int sheetCells = 0;
            int rowResolvedChars = 0;

            private int currentCharCap() {
              return writer.remaining() + PARSE_CHAR_MARGIN;
            }

            @Override
            public void startElement(
                String uri, String localName, String qName, Attributes attributes) {
              String local = localName(qName);
              switch (local) {
                case "Worksheet" -> {
                  if (sheetCount >= MAX_SHEETS || writer.isFull()) {
                    throw BudgetExceededException.INSTANCE;
                  }
                  sheetCount++;
                  String name = attributes.getValue("ss:Name");
                  if (name == null) name = attributes.getValue("Name");
                  writer.beginSheet(name);
                  currentRowNumber = 0;
                  sheetRows = 0;
                  sheetCells = 0;
                  rowResolvedChars = 0;
                }
                case "Row" -> {
                  if (sheetRows >= MAX_ROWS_PER_SHEET) {
                    throw BudgetExceededException.INSTANCE;
                  }
                  String idxAttr = attributes.getValue("ss:Index");
                  if (idxAttr == null) idxAttr = attributes.getValue("Index");
                  currentRowNumber = parseIntOrDefault(idxAttr, currentRowNumber + 1);
                  currentRowCells.clear();
                  rowResolvedChars = 0;
                  nextColumn = 0;
                }
                case "Cell" -> {
                  String idxAttr = attributes.getValue("ss:Index");
                  if (idxAttr == null) idxAttr = attributes.getValue("Index");
                  int idx = parseIntOrDefault(idxAttr, -1);
                  if (idx >= 1) {
                    currentColumn = idx - 1;
                    nextColumn = idx;
                  } else {
                    currentColumn = nextColumn;
                    nextColumn++;
                  }
                  buffer.setLength(0);
                }
                case "Data" -> {
                  inData = true;
                  buffer.setLength(0);
                }
                default -> {}
              }
            }

            @Override
            public void characters(char[] ch, int start, int length) {
              int charCap = currentCharCap();
              if (inData && buffer.length() < charCap) {
                int toAppend = Math.min(length, charCap - buffer.length());
                buffer.append(ch, start, toAppend);
              }
            }

            @Override
            public void endElement(String uri, String localName, String qName) {
              String local = localName(qName);
              switch (local) {
                case "Data" -> {
                  inData = false;
                  String val = buffer.toString();
                  buffer.setLength(0);
                  if (!val.isBlank()) {
                    currentRowCells.add(new Cell(currentColumn, val));
                    sheetCells++;
                    int charCap = currentCharCap();
                    rowResolvedChars += Math.min(val.length(), charCap);
                    if (sheetCells >= MAX_CELLS_PER_SHEET || rowResolvedChars >= charCap) {
                      writer.appendRow(currentRowNumber, currentRowCells);
                      currentRowCells.clear();
                      throw BudgetExceededException.INSTANCE;
                    }
                  }
                }
                case "Row" -> {
                  if (!currentRowCells.isEmpty()) {
                    boolean keepGoing = writer.appendRow(currentRowNumber, currentRowCells);
                    currentRowCells.clear();
                    sheetRows++;
                    if (!keepGoing || sheetRows >= MAX_ROWS_PER_SHEET) {
                      throw BudgetExceededException.INSTANCE;
                    }
                  }
                }
                case "Worksheet" -> {
                  if (writer.isFull()) {
                    throw BudgetExceededException.INSTANCE;
                  }
                }
                default -> {}
              }
            }
          });
    } catch (BudgetExceededException ignored) {
      // Character or sheet resource budget reached; return buffered output.
    } catch (Exception e) {
      return null;
    }
    return writer.finish();
  }

  // MARK: - HTML Tables (portal-exported .xls / .html)

  private static String extractHtmlTable(String html, int maxChars) {
    BoundedSheetWriter writer = new BoundedSheetWriter(maxChars);
    writer.beginSheet(null);

    int len = html.length();
    List<Cell> cells = new ArrayList<>();
    boolean inRow = false;
    boolean inCell = false;
    int rowIdx = 0;
    int rowsWritten = 0;
    int totalCells = 0;
    int colIdx = 0;
    int cellStart = 0;
    int rowCharCount = 0;

    int pos = 0;
    while (pos < len && !writer.isFull() && rowsWritten < MAX_ROWS_PER_SHEET && totalCells < MAX_CELLS_PER_SHEET) {
      int lt = html.indexOf('<', pos);
      if (lt < 0 || lt + 3 >= len) {
        break;
      }

      boolean closing = html.charAt(lt + 1) == '/';
      int nameStart = closing ? lt + 2 : lt + 1;
      if (nameStart + 2 >= len) {
        pos = lt + 1;
        continue;
      }

      char t0 = toAsciiLower(html.charAt(nameStart));
      char t1 = toAsciiLower(html.charAt(nameStart + 1));
      if (t0 != 't' || (t1 != 'r' && t1 != 'd' && t1 != 'h')) {
        pos = lt + 1;
        continue;
      }

      char afterName = html.charAt(nameStart + 2);
      if (isWordChar(afterName)) {
        pos = lt + 1;
        continue;
      }

      int gt;
      if (closing) {
        int p = nameStart + 2;
        while (p < len && isAsciiWhitespace(html.charAt(p))) {
          p++;
        }
        if (p >= len) {
          break;
        }
        if (html.charAt(p) != '>') {
          pos = p;
          continue;
        }
        gt = p;
      } else {
        gt = html.indexOf('>', nameStart + 2);
        if (gt < 0) {
          break;
        }
      }

      int charCap = writer.remaining() + PARSE_CHAR_MARGIN;

      if (t1 == 'r') {
        if (!closing) {
          if (inRow) {
            if (inCell) {
              int added = appendHtmlCell(html, cellStart, lt, colIdx, cells, charCap);
              if (added > 0) {
                totalCells++;
                rowCharCount += added;
              }
              colIdx++;
              inCell = false;
            }
            if (!cells.isEmpty()) {
              boolean keepGoing = writer.appendRow(rowIdx, cells);
              rowsWritten++;
              cells.clear();
              if (!keepGoing || rowsWritten >= MAX_ROWS_PER_SHEET) {
                inRow = false;
                break;
              }
            }
          }
          inRow = true;
          inCell = false;
          rowIdx++;
          colIdx = 0;
          cells.clear();
          rowCharCount = 0;
        } else if (inRow) {
          if (inCell) {
            int added = appendHtmlCell(html, cellStart, lt, colIdx, cells, charCap);
            if (added > 0) {
              totalCells++;
              rowCharCount += added;
            }
            colIdx++;
            inCell = false;
          }
          if (!cells.isEmpty()) {
            boolean keepGoing = writer.appendRow(rowIdx, cells);
            rowsWritten++;
            cells.clear();
            if (!keepGoing || rowsWritten >= MAX_ROWS_PER_SHEET) {
              inRow = false;
              break;
            }
          }
          rowCharCount = 0;
          inRow = false;
        }
      } else if (inRow) {
        if (!closing) {
          if (inCell) {
            int added = appendHtmlCell(html, cellStart, lt, colIdx, cells, charCap);
            if (added > 0) {
              totalCells++;
              rowCharCount += added;
            }
            colIdx++;
            if (totalCells >= MAX_CELLS_PER_SHEET || rowCharCount >= charCap) {
              writer.appendRow(rowIdx, cells);
              cells.clear();
              inRow = false;
              inCell = false;
              break;
            }
          }
          if (gt > nameStart + 2 && html.charAt(gt - 1) == '/') {
            // Self-closing <td/> or <th/>
            colIdx++;
            inCell = false;
          } else {
            inCell = true;
            cellStart = gt + 1;
          }
        } else if (inCell) {
          int added = appendHtmlCell(html, cellStart, lt, colIdx, cells, charCap);
          if (added > 0) {
            totalCells++;
            rowCharCount += added;
          }
          colIdx++;
          inCell = false;
          if (totalCells >= MAX_CELLS_PER_SHEET || rowCharCount >= charCap) {
            writer.appendRow(rowIdx, cells);
            cells.clear();
            inRow = false;
            break;
          }
        }
      }

      pos = gt + 1;
    }

    if (inRow && !writer.isFull() && rowsWritten < MAX_ROWS_PER_SHEET && totalCells < MAX_CELLS_PER_SHEET) {
      if (inCell) {
        appendHtmlCell(html, cellStart, len, colIdx, cells, writer.remaining() + PARSE_CHAR_MARGIN);
      }
      if (!cells.isEmpty()) {
        writer.appendRow(rowIdx, cells);
      }
    }

    return writer.finish();
  }

  private static int appendHtmlCell(
      String html, int start, int end, int colIdx, List<Cell> cells, int maxChars) {
    if (start >= end || maxChars <= 0) return 0;
    String raw = stripHtmlTags(html, start, end, maxChars);
    String decoded = decodeHtmlEntities(raw);
    if (decoded.isBlank()) return 0;
    cells.add(new Cell(colIdx, decoded));
    return Math.min(decoded.length(), maxChars) + 4;
  }

  private static String stripHtmlTags(String raw, int start, int end, int maxChars) {
    int cap = Math.min(end - start, maxChars);
    StringBuilder sb = new StringBuilder(Math.min(cap, 256));
    int i = start;
    while (i < end && sb.length() < maxChars) {
      int lt = raw.indexOf('<', i);
      if (lt < 0 || lt >= end) {
        int copyLen = Math.min(end - i, maxChars - sb.length());
        sb.append(raw, i, i + copyLen);
        break;
      }
      if (lt > i) {
        int copyLen = Math.min(lt - i, maxChars - sb.length());
        sb.append(raw, i, i + copyLen);
        if (sb.length() >= maxChars) break;
      }
      int gt = raw.indexOf('>', lt + 1);
      if (gt < 0 || gt >= end) {
        int copyLen = Math.min(end - lt, maxChars - sb.length());
        sb.append(raw, lt, lt + copyLen);
        break;
      }
      if (gt == lt + 1) {
        appendBounded(sb, "<>", maxChars);
      } else if (isBrTag(raw, lt, gt)) {
        sb.append('\n');
      }
      i = gt + 1;
    }
    return sb.toString();
  }

  private static boolean isBrTag(String raw, int lt, int gt) {
    if (gt - lt < 3) return false;
    if (toAsciiLower(raw.charAt(lt + 1)) != 'b' || toAsciiLower(raw.charAt(lt + 2)) != 'r') {
      return false;
    }
    int p = lt + 3;
    while (p < gt && isAsciiWhitespace(raw.charAt(p))) {
      p++;
    }
    if (p < gt && raw.charAt(p) == '/') {
      p++;
    }
    return p == gt;
  }

  private static char toAsciiLower(char c) {
    return (c >= 'A' && c <= 'Z') ? (char) (c + ('a' - 'A')) : c;
  }

  private static boolean isWordChar(char c) {
    return (c >= 'a' && c <= 'z')
        || (c >= 'A' && c <= 'Z')
        || (c >= '0' && c <= '9')
        || c == '_';
  }

  private static boolean isAsciiWhitespace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\u000B';
  }

  private static String decodeHtmlEntities(String text) {
    String result =
        text.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'");
    if (!result.contains("&#")) return result;
    Matcher m = NUMERIC_ENTITY_PATTERN.matcher(result);
    StringBuilder sb = new StringBuilder(result.length());
    int lastEnd = 0;
    while (m.find()) {
      sb.append(result, lastEnd, m.start());
      String hex = m.group(1);
      String dec = m.group(2);
      try {
        int cp = hex != null ? Integer.parseInt(hex, 16) : Integer.parseInt(dec, 10);
        if (Character.isValidCodePoint(cp)) {
          sb.appendCodePoint(cp);
        } else {
          sb.append(m.group(0));
        }
      } catch (NumberFormatException e) {
        sb.append(m.group(0));
      }
      lastEnd = m.end();
    }
    sb.append(result, lastEnd, result.length());
    return sb.toString();
  }

  // MARK: - CSV / TSV

  private static char detectDelimiter(String text) {
    int limit = Math.min(text.length(), 2048);
    int tabs = 0;
    int commas = 0;
    for (int i = 0; i < limit; i++) {
      char c = text.charAt(i);
      if (c == '\t') tabs++;
      else if (c == ',') commas++;
    }
    return tabs > commas ? '\t' : ',';
  }

  private static String extractDelimited(String text, char delimiter, int maxChars) {
    BoundedSheetWriter writer = new BoundedSheetWriter(maxChars);
    writer.beginSheet(null);

    List<Cell> currentRowCells = new ArrayList<>();
    StringBuilder currentField = new StringBuilder();
    boolean inQuotes = false;
    boolean hasFieldsInRow = false;
    int colIndex = 0;
    int rowNumber = 1;
    int rowsWritten = 0;
    int totalCells = 0;
    int rowChars = 0;

    int len = text.length();
    for (int i = 0; i < len && !writer.isFull(); i++) {
      int charCap = writer.remaining() + PARSE_CHAR_MARGIN;
      char ch = text.charAt(i);
      if (inQuotes) {
        if (ch == '"') {
          if (i + 1 < len && text.charAt(i + 1) == '"') {
            if (currentField.length() < charCap) currentField.append('"');
            i++;
          } else {
            inQuotes = false;
          }
        } else {
          if (currentField.length() < charCap) currentField.append(ch);
        }
      } else {
        if (ch == '"' && currentField.length() == 0) {
          inQuotes = true;
        } else if (ch == delimiter) {
          String val = currentField.toString();
          currentField.setLength(0);
          if (!val.isBlank()) {
            currentRowCells.add(new Cell(colIndex, val));
            totalCells++;
            rowChars += Math.min(val.length(), charCap);
          }
          colIndex++;
          hasFieldsInRow = true;
          if (totalCells >= MAX_CELLS_PER_SHEET || rowChars >= charCap) {
            writer.appendRow(rowNumber, currentRowCells);
            currentRowCells.clear();
            return writer.finish();
          }
        } else if (ch == '\r' || ch == '\n') {
          if (ch == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') {
            i++;
          }
          String val = currentField.toString();
          currentField.setLength(0);
          if (!val.isBlank()) {
            currentRowCells.add(new Cell(colIndex, val));
            totalCells++;
          }
          if (!currentRowCells.isEmpty()) {
            boolean keepGoing = writer.appendRow(rowNumber, currentRowCells);
            currentRowCells.clear();
            rowsWritten++;
            if (!keepGoing || rowsWritten >= MAX_ROWS_PER_SHEET || totalCells >= MAX_CELLS_PER_SHEET) {
              return writer.finish();
            }
          }
          rowNumber++;
          colIndex = 0;
          rowChars = 0;
          hasFieldsInRow = false;
        } else {
          if (currentField.length() < charCap) currentField.append(ch);
        }
      }
    }
    if ((currentField.length() > 0 || hasFieldsInRow)
        && !writer.isFull()
        && rowsWritten < MAX_ROWS_PER_SHEET
        && totalCells < MAX_CELLS_PER_SHEET) {
      String val = currentField.toString();
      if (!val.isBlank()) {
        currentRowCells.add(new Cell(colIndex, val));
      }
      if (!currentRowCells.isEmpty()) {
        writer.appendRow(rowNumber, currentRowCells);
      }
    }
    return writer.finish();
  }

  private static int parseIntOrDefault(String raw, int fallback) {
    if (raw == null || raw.isEmpty()) return fallback;
    try {
      return Integer.parseInt(raw.trim());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }
}
