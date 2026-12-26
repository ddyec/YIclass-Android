package com.ddyec.yiclass.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
import org.xml.sax.SAXException;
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

  private record Row(int rowNumber, List<Cell> cells) {}

  private record SheetRef(String name, String path) {}

  private static final class BudgetExceededException extends SAXException {
    BudgetExceededException() {
      super("Extraction budget exceeded");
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
    if (data == null || data.length == 0) return null;
    String ext = fileExtension(filename);

    // 1. OOXML .xlsx (ZIP archive)
    if (startsWith(data, 0x50, 0x4B, 0x03, 0x04)) {
      String extracted = extractXlsx(data);
      return extracted == null ? null : truncate(extracted);
    }

    // Reject legacy binary OLE2 .xls (let caller hand raw file to AI)
    if (startsWith(data, 0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)) {
      return null;
    }

    String text = decodeText(data);
    if (text == null) return null;
    String trimmed = text.trim();
    if (trimmed.isEmpty()) return null;

    String loweredPrefix =
        trimmed.substring(0, Math.min(trimmed.length(), 4096)).toLowerCase(Locale.ROOT);

    // 2. Excel 2003 SpreadsheetML XML (.xls / .xml exported by many school portals)
    if (loweredPrefix.contains("<workbook")
        && (loweredPrefix.contains("<worksheet") || loweredPrefix.contains("<row"))) {
      String extracted = extractSpreadsheetML(trimmed.getBytes(StandardCharsets.UTF_8));
      if (extracted != null) return truncate(extracted);
    }

    // 3. HTML table (many Chinese university portal .xls exports are HTML tables)
    if (loweredPrefix.contains("<table")
        || loweredPrefix.contains("<html")
        || loweredPrefix.contains("<tr")) {
      String extracted = extractHtmlTable(trimmed);
      if (extracted != null) return truncate(extracted);
    }

    // 4. CSV / TSV
    if ("csv".equals(ext) || "tsv".equals(ext)) {
      char delimiter = "tsv".equals(ext) ? '\t' : detectDelimiter(trimmed);
      String extracted = extractDelimited(trimmed, delimiter);
      if (extracted != null) return truncate(extracted);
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

  private static String truncate(String text) {
    if (text.length() <= MAX_OUTPUT_CHARACTERS) return text;
    return text.substring(0, MAX_OUTPUT_CHARACTERS);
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

  private static String formatSheet(String name, List<Row> rows, int maxChars) {
    if (maxChars <= 0 || rows == null || rows.isEmpty()) return null;
    StringBuilder out = new StringBuilder();
    boolean hasName = name != null && !name.trim().isEmpty();
    String header = hasName ? "[工作表: " + name.trim() + "]" : null;
    boolean wroteAnyRow = false;

    for (Row row : rows) {
      if (out.length() >= maxChars) break;
      List<Cell> sorted = new ArrayList<>(row.cells());
      sorted.sort(Comparator.comparingInt(Cell::column));

      int prefixOverhead = !wroteAnyRow ? (header != null ? header.length() + 1 : 0) : 1;
      String rowPrefix = "行" + row.rowNumber() + ": ";
      boolean wroteCellInRow = false;

      for (Cell cell : sorted) {
        if (out.length() >= maxChars) break;
        String colLabel = columnLabel(cell.column());
        int overhead =
            !wroteCellInRow
                ? prefixOverhead + rowPrefix.length() + colLabel.length() + 1
                : 3 + colLabel.length() + 1;
        int cellMax = Math.max(1, maxChars - out.length() - overhead);
        String cleaned = cleanCellValue(cell.value(), cellMax);
        if (cleaned.isEmpty()) continue;

        if (!wroteCellInRow) {
          if (!wroteAnyRow) {
            if (header != null) {
              appendBounded(out, header, maxChars);
              appendBounded(out, "\n", maxChars);
            }
            wroteAnyRow = true;
          } else {
            appendBounded(out, "\n", maxChars);
          }
          appendBounded(out, rowPrefix, maxChars);
          wroteCellInRow = true;
        } else {
          appendBounded(out, " | ", maxChars);
        }
        appendBounded(out, colLabel, maxChars);
        appendBounded(out, "=", maxChars);
        appendBounded(out, cleaned, maxChars);
      }
    }
    return wroteAnyRow ? out.toString() : null;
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

  private static String extractXlsx(byte[] data) {
    Map<String, byte[]> entries = readBoundedZipEntries(data);
    if (entries == null || entries.isEmpty()) return null;

    List<String> sharedStrings = new ArrayList<>();
    byte[] sstData = getEntry(entries, "xl/sharedStrings.xml");
    if (sstData != null) {
      sharedStrings = parseSharedStrings(sstData);
    }

    List<SheetRef> sheets = resolveSheetOrder(entries);
    if (sheets.isEmpty()) return null;

    StringBuilder output = new StringBuilder();
    for (SheetRef sheet : sheets) {
      int separatorLen = output.length() > 0 ? 2 : 0;
      int remainingBudget = MAX_OUTPUT_CHARACTERS - output.length() - separatorLen;
      if (remainingBudget <= 0) break;
      byte[] sheetData = getEntry(entries, sheet.path());
      if (sheetData == null) continue;
      List<Row> rows = parseWorksheet(sheetData, sharedStrings, remainingBudget);
      String formatted = formatSheet(sheet.name(), rows, remainingBudget);
      if (formatted != null) {
        if (output.length() > 0) {
          output.append("\n\n");
        }
        output.append(formatted);
      }
    }
    return output.length() == 0 ? null : output.toString();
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
                String uri, String localName, String qName, Attributes attributes)
                throws SAXException {
              if ("sheet".equals(localName(qName))) {
                if (sheets.size() >= MAX_SHEETS) {
                  throw new BudgetExceededException();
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

  private static List<Row> parseWorksheet(
      byte[] data, List<String> sharedStrings, int remainingBudget) {
    List<Row> rows = new ArrayList<>();
    if (remainingBudget <= 0) return rows;
    final int charCap = remainingBudget + PARSE_CHAR_MARGIN;
    try {
      SAXParser parser = createSecureSaxParser();
      parser.parse(
          new ByteArrayInputStream(data),
          new DefaultHandler() {
            int currentRowNumber = 0;
            List<Cell> currentRowCells = new ArrayList<>();
            int nextColumn = 0;
            boolean inCell = false;
            int cellColumn = 0;
            String cellType = "";
            boolean capturingValue = false;
            final StringBuilder valueBuffer = new StringBuilder();
            int totalCells = 0;
            int resolvedChars = 0;

            @Override
            public void startElement(
                String uri, String localName, String qName, Attributes attributes)
                throws SAXException {
              String local = localName(qName);
              switch (local) {
                case "row" -> {
                  if (rows.size() >= MAX_ROWS_PER_SHEET) {
                    throw new BudgetExceededException();
                  }
                  String rAttr = attributes.getValue("r");
                  int parsedRow = parseIntOrDefault(rAttr, currentRowNumber + 1);
                  currentRowNumber = parsedRow;
                  currentRowCells = new ArrayList<>();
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
              if (capturingValue && valueBuffer.length() < charCap) {
                int toAppend = Math.min(length, charCap - valueBuffer.length());
                valueBuffer.append(ch, start, toAppend);
              }
            }

            @Override
            public void endElement(String uri, String localName, String qName)
                throws SAXException {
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
                    resolvedChars += Math.min(resolved.length(), charCap);
                    if (totalCells >= MAX_CELLS_PER_SHEET || resolvedChars >= charCap) {
                      if (!currentRowCells.isEmpty()) {
                        rows.add(new Row(currentRowNumber, currentRowCells));
                        currentRowCells = new ArrayList<>();
                      }
                      throw new BudgetExceededException();
                    }
                  }
                }
                case "row" -> {
                  if (!currentRowCells.isEmpty()) {
                    rows.add(new Row(currentRowNumber, currentRowCells));
                    currentRowCells = new ArrayList<>();
                  }
                  if (rows.size() >= MAX_ROWS_PER_SHEET) {
                    throw new BudgetExceededException();
                  }
                }
                default -> {}
              }
            }
          });
    } catch (BudgetExceededException ignored) {
    } catch (Exception ignored) {
    }
    return rows;
  }

  // MARK: - SpreadsheetML XML (.xls / .xml)

  private static String extractSpreadsheetML(byte[] data) {
    StringBuilder output = new StringBuilder();
    try {
      SAXParser parser = createSecureSaxParser();
      parser.parse(
          new ByteArrayInputStream(data),
          new DefaultHandler() {
            int sheetCount = 0;
            String currentSheetName = null;
            List<Row> currentRows = new ArrayList<>();
            int currentRowNumber = 0;
            List<Cell> currentRowCells = new ArrayList<>();
            int nextColumn = 0;
            int currentColumn = 0;
            boolean inData = false;
            final StringBuilder buffer = new StringBuilder();
            int sheetCells = 0;
            int sheetResolvedChars = 0;

            private int currentSheetBudget() {
              int separatorLen = output.length() > 0 ? 2 : 0;
              return MAX_OUTPUT_CHARACTERS - output.length() - separatorLen;
            }

            private void flushCurrentSheet() {
              if (!currentRowCells.isEmpty()) {
                currentRows.add(new Row(currentRowNumber, currentRowCells));
                currentRowCells = new ArrayList<>();
              }
              int sheetBudget = currentSheetBudget();
              if (sheetBudget > 0 && !currentRows.isEmpty()) {
                String formatted = formatSheet(currentSheetName, currentRows, sheetBudget);
                if (formatted != null) {
                  if (output.length() > 0) {
                    output.append("\n\n");
                  }
                  output.append(formatted);
                }
              }
              currentRows = new ArrayList<>();
            }

            @Override
            public void startElement(
                String uri, String localName, String qName, Attributes attributes)
                throws SAXException {
              String local = localName(qName);
              switch (local) {
                case "Worksheet" -> {
                  if (sheetCount >= MAX_SHEETS || currentSheetBudget() <= 0) {
                    throw new BudgetExceededException();
                  }
                  sheetCount++;
                  String name = attributes.getValue("ss:Name");
                  if (name == null) name = attributes.getValue("Name");
                  currentSheetName = name;
                  currentRows = new ArrayList<>();
                  currentRowNumber = 0;
                  sheetCells = 0;
                  sheetResolvedChars = 0;
                }
                case "Row" -> {
                  if (currentRows.size() >= MAX_ROWS_PER_SHEET) {
                    flushCurrentSheet();
                    throw new BudgetExceededException();
                  }
                  String idxAttr = attributes.getValue("ss:Index");
                  if (idxAttr == null) idxAttr = attributes.getValue("Index");
                  currentRowNumber = parseIntOrDefault(idxAttr, currentRowNumber + 1);
                  currentRowCells = new ArrayList<>();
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
              int charCap = Math.max(0, currentSheetBudget()) + PARSE_CHAR_MARGIN;
              if (inData && buffer.length() < charCap) {
                int toAppend = Math.min(length, charCap - buffer.length());
                buffer.append(ch, start, toAppend);
              }
            }

            @Override
            public void endElement(String uri, String localName, String qName)
                throws SAXException {
              String local = localName(qName);
              switch (local) {
                case "Data" -> {
                  inData = false;
                  String val = buffer.toString();
                  buffer.setLength(0);
                  if (!val.isBlank()) {
                    currentRowCells.add(new Cell(currentColumn, val));
                    sheetCells++;
                    int charCap = Math.max(0, currentSheetBudget()) + PARSE_CHAR_MARGIN;
                    sheetResolvedChars += Math.min(val.length(), charCap);
                    if (sheetCells >= MAX_CELLS_PER_SHEET || sheetResolvedChars >= charCap) {
                      flushCurrentSheet();
                      throw new BudgetExceededException();
                    }
                  }
                }
                case "Row" -> {
                  if (!currentRowCells.isEmpty()) {
                    currentRows.add(new Row(currentRowNumber, currentRowCells));
                    currentRowCells = new ArrayList<>();
                  }
                }
                case "Worksheet" -> {
                  flushCurrentSheet();
                  if (currentSheetBudget() <= 0) {
                    throw new BudgetExceededException();
                  }
                }
                default -> {}
              }
            }
          });
    } catch (BudgetExceededException ignored) {
    } catch (Exception e) {
      return null;
    }
    return output.length() == 0 ? null : output.toString();
  }

  // MARK: - HTML Tables (portal-exported .xls / .html)

  private static String extractHtmlTable(String html) {
    int len = html.length();
    StringBuilder output = new StringBuilder();
    List<String> renderedCells = new ArrayList<>();
    boolean inRow = false;
    boolean inCell = false;
    int rowIdx = 0;
    int colIdx = 0;
    int cellStart = 0;
    int rowCharCount = 0;

    int pos = 0;
    while (pos < len) {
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

      if (t1 == 'r') {
        if (!closing) {
          if (inRow) {
            if (inCell) {
              rowCharCount += appendHtmlCell(html, cellStart, lt, colIdx, renderedCells);
              colIdx++;
              inCell = false;
            }
            appendFormattedRow(output, rowIdx, renderedCells);
            if (output.length() >= MAX_OUTPUT_CHARACTERS) {
              inRow = false;
              break;
            }
          }
          inRow = true;
          inCell = false;
          rowIdx++;
          colIdx = 0;
          renderedCells.clear();
          rowCharCount = 0;
        } else if (inRow) {
          if (inCell) {
            rowCharCount += appendHtmlCell(html, cellStart, lt, colIdx, renderedCells);
            colIdx++;
            inCell = false;
          }
          appendFormattedRow(output, rowIdx, renderedCells);
          renderedCells.clear();
          rowCharCount = 0;
          inRow = false;
          if (output.length() >= MAX_OUTPUT_CHARACTERS) {
            break;
          }
        }
      } else if (inRow) {
        if (!closing) {
          if (inCell) {
            rowCharCount += appendHtmlCell(html, cellStart, lt, colIdx, renderedCells);
            colIdx++;
            if (output.length() + rowCharCount >= MAX_OUTPUT_CHARACTERS) {
              appendFormattedRow(output, rowIdx, renderedCells);
              renderedCells.clear();
              inRow = false;
              inCell = false;
              break;
            }
          }
          inCell = true;
          cellStart = gt + 1;
        } else if (inCell) {
          rowCharCount += appendHtmlCell(html, cellStart, lt, colIdx, renderedCells);
          colIdx++;
          inCell = false;
          if (output.length() + rowCharCount >= MAX_OUTPUT_CHARACTERS) {
            appendFormattedRow(output, rowIdx, renderedCells);
            renderedCells.clear();
            inRow = false;
            break;
          }
        }
      }

      pos = gt + 1;
    }
    if (inRow && output.length() < MAX_OUTPUT_CHARACTERS) {
      if (inCell) {
        appendHtmlCell(html, cellStart, len, colIdx, renderedCells);
      }
      appendFormattedRow(output, rowIdx, renderedCells);
    }

    return output.length() == 0 ? null : output.toString();
  }

  private static int appendHtmlCell(
      String html, int start, int end, int colIdx, List<String> renderedCells) {
    if (start >= end) return 0;
    String raw = stripHtmlTags(html.substring(start, end));
    String decoded = decodeHtmlEntities(raw);
    String cleaned = cleanCellValue(decoded, MAX_OUTPUT_CHARACTERS);
    if (cleaned.isEmpty()) return 0;
    String entry = columnLabel(colIdx) + "=" + cleaned;
    renderedCells.add(entry);
    return entry.length() + 3;
  }

  private static void appendFormattedRow(
      StringBuilder output, int rowIdx, List<String> renderedCells) {
    if (renderedCells.isEmpty()) return;
    if (output.length() > 0) {
      output.append('\n');
    }
    output.append("行").append(rowIdx).append(": ").append(String.join(" | ", renderedCells));
  }

  private static String stripHtmlTags(String raw) {
    int len = raw.length();
    StringBuilder sb = new StringBuilder(len);
    int i = 0;
    while (i < len) {
      int lt = raw.indexOf('<', i);
      if (lt < 0) {
        sb.append(raw, i, len);
        break;
      }
      sb.append(raw, i, lt);
      int gt = raw.indexOf('>', lt + 1);
      if (gt < 0) {
        sb.append(raw, lt, len);
        break;
      }
      if (gt == lt + 1) {
        sb.append("<>");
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

  private static String extractDelimited(String text, char delimiter) {
    List<Row> rows = new ArrayList<>();
    List<String> currentRow = new ArrayList<>();
    StringBuilder currentField = new StringBuilder();
    boolean inQuotes = false;
    int rowNumber = 1;
    int totalCells = 0;
    int totalChars = 0;
    int charCap = MAX_OUTPUT_CHARACTERS + PARSE_CHAR_MARGIN;

    int len = text.length();
    for (int i = 0; i < len; i++) {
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
          currentRow.add(currentField.toString());
          currentField.setLength(0);
        } else if (ch == '\r' || ch == '\n') {
          if (ch == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') {
            i++;
          }
          currentRow.add(currentField.toString());
          currentField.setLength(0);
          List<Cell> indexed = indexRow(currentRow);
          if (!indexed.isEmpty()) {
            rows.add(new Row(rowNumber, indexed));
            totalCells += indexed.size();
            for (Cell cell : indexed) {
              totalChars += Math.min(cell.value().length(), charCap);
            }
            if (rows.size() >= MAX_ROWS_PER_SHEET
                || totalCells >= MAX_CELLS_PER_SHEET
                || totalChars >= charCap) {
              currentRow = new ArrayList<>();
              break;
            }
          }
          rowNumber++;
          currentRow = new ArrayList<>();
        } else {
          if (currentField.length() < charCap) currentField.append(ch);
        }
      }
    }
    if ((currentField.length() > 0 || !currentRow.isEmpty())
        && rows.size() < MAX_ROWS_PER_SHEET
        && totalCells < MAX_CELLS_PER_SHEET
        && totalChars < charCap) {
      currentRow.add(currentField.toString());
      List<Cell> indexed = indexRow(currentRow);
      if (!indexed.isEmpty()) {
        rows.add(new Row(rowNumber, indexed));
      }
    }
    return formatSheet(null, rows, MAX_OUTPUT_CHARACTERS);
  }

  private static List<Cell> indexRow(List<String> fields) {
    List<Cell> indexed = new ArrayList<>();
    for (int i = 0; i < fields.size(); i++) {
      String val = fields.get(i);
      if (!val.trim().isEmpty()) {
        indexed.add(new Cell(i, val));
      }
    }
    return indexed;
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
