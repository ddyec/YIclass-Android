package com.ddyec.yiclass.core;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;

public class SpreadsheetExtractorTest {

  private static byte[] makeZip(Map<String, byte[]> entries) throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      for (Map.Entry<String, byte[]> e : entries.entrySet()) {
        zos.putNextEntry(new ZipEntry(e.getKey()));
        zos.write(e.getValue());
        zos.closeEntry();
      }
    }
    return baos.toByteArray();
  }

  @Test
  public void readsDeflatedXlsxPreservingColumnsAndRichText() throws Exception {
    String workbook =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets><sheet name="2班课表" sheetId="1" r:id="rId1"/></sheets>
        </workbook>
        """;
    String rels =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
        </Relationships>
        """;
    String sharedStrings =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <si><t>节次</t></si>
          <si><t>星期一</t></si>
          <si><t>星期五</t></si>
          <si><r><t>分析化学Ⅱ</t></r><r><t>
        1-16周/致明楼_513/袁慕华</t></r></si>
        </sst>
        """;
    String sheet1 =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <sheetData>
            <row r="1">
              <c r="A1" t="s"><v>0</v></c>
              <c r="B1" t="s"><v>1</v></c>
              <c r="F1" t="s"><v>2</v></c>
            </row>
            <row r="2">
              <c r="A2" t="inlineStr"><is><t>一</t></is></c>
              <c r="F2" t="s"><v>3</v></c>
            </row>
          </sheetData>
        </worksheet>
        """;

    Map<String, byte[]> files = new LinkedHashMap<>();
    files.put("xl/workbook.xml", workbook.getBytes(StandardCharsets.UTF_8));
    files.put("xl/_rels/workbook.xml.rels", rels.getBytes(StandardCharsets.UTF_8));
    files.put("xl/sharedStrings.xml", sharedStrings.getBytes(StandardCharsets.UTF_8));
    files.put("xl/worksheets/sheet1.xml", sheet1.getBytes(StandardCharsets.UTF_8));

    byte[] xlsx = makeZip(files);
    String extracted = SpreadsheetExtractor.extract(xlsx, "2026级动物医学2班课表.xlsx");
    assertNotNull(extracted);
    assertTrue(extracted.contains("[工作表: 2班课表]"));
    assertTrue(extracted.contains("行1: A=节次 | B=星期一 | F=星期五"));
    assertTrue(extracted.contains("行2: A=一 | F=分析化学Ⅱ / 1-16周/致明楼_513/袁慕华"));
  }

  @Test
  public void readsHtmlSpreadsheetMlAndGbkCsvAndRejectsOle2() {
    String htmlXls =
        """
        <html><body><table>
          <tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
          <tr><td>一</td><td>高等数学<br/>1-16周&nbsp;致明楼_501</td><td>大学英语</td></tr>
        </table></body></html>
        """;
    String fromHtml =
        SpreadsheetExtractor.extract(htmlXls.getBytes(StandardCharsets.UTF_8), "教务导出.xls");
    assertNotNull(fromHtml);
    assertTrue(fromHtml.contains("行1: A=节次 | B=星期一 | C=星期二"));
    assertTrue(fromHtml.contains("行2: A=一 | B=高等数学 / 1-16周 致明楼_501 | C=大学英语"));

    String xmlXls =
        """
        <?xml version="1.0"?>
        <Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet" xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
          <Worksheet ss:Name="春季">
            <Table>
              <Row><Cell><Data ss:Type="String">节次</Data></Cell><Cell ss:Index="4"><Data ss:Type="String">星期三</Data></Cell></Row>
              <Row><Cell><Data ss:Type="String">二</Data></Cell><Cell ss:Index="4"><Data ss:Type="String">大学物理</Data></Cell></Row>
            </Table>
          </Worksheet>
        </Workbook>
        """;
    String fromXml =
        SpreadsheetExtractor.extract(xmlXls.getBytes(StandardCharsets.UTF_8), "课表.xls");
    assertNotNull(fromXml);
    assertTrue(fromXml.contains("[工作表: 春季]"));
    assertTrue(fromXml.contains("行1: A=节次 | D=星期三"));
    assertTrue(fromXml.contains("行2: A=二 | D=大学物理"));

    String csvText = "节次,星期一,星期二\n一,\"实验动物学\n8-15周,王晓姗\",大学英语\n";
    byte[] csvUtf8 = csvText.getBytes(StandardCharsets.UTF_8);
    byte[] bomCsv = new byte[3 + csvUtf8.length];
    bomCsv[0] = (byte) 0xEF;
    bomCsv[1] = (byte) 0xBB;
    bomCsv[2] = (byte) 0xBF;
    System.arraycopy(csvUtf8, 0, bomCsv, 3, csvUtf8.length);

    String fromCsv = SpreadsheetExtractor.extract(bomCsv, "timetable.csv");
    assertNotNull(fromCsv);
    assertTrue(fromCsv.contains("行2: A=一 | B=实验动物学 / 8-15周,王晓姗 | C=大学英语"));

    if (Charset.isSupported("GB18030")) {
      byte[] gbkBytes = csvText.getBytes(Charset.forName("GB18030"));
      String fromGbk = SpreadsheetExtractor.extract(gbkBytes, "gbk.csv");
      assertNotNull(fromGbk);
      assertTrue(fromGbk.contains("实验动物学"));
    }

    // Legacy binary OLE2 .xls must return null so the caller falls back to raw ChatFile delivery
    byte[] ole2 =
        new byte[] {
          (byte) 0xD0,
          (byte) 0xCF,
          0x11,
          (byte) 0xE0,
          (byte) 0xA1,
          (byte) 0xB1,
          0x1A,
          (byte) 0xE1,
          0x00,
          0x00
        };
    assertNull(SpreadsheetExtractor.extract(ole2, "legacy.xls"));
  }

  @Test
  public void rejectsOversizedZipBombAndExcessiveEntryCount() throws Exception {
    Map<String, byte[]> tooMany = new LinkedHashMap<>();
    for (int i = 0; i < 260; i++) {
      tooMany.put("xl/worksheets/sheet" + i + ".xml", "<worksheet/>".getBytes(StandardCharsets.UTF_8));
    }
    assertNull(SpreadsheetExtractor.extract(makeZip(tooMany), "bomb.xlsx"));
  }

  private static final String MINIMAL_SHEET_XML =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
        <sheetData>
          <row r="1">
            <c r="A1" t="inlineStr"><is><t>高等数学</t></is></c>
          </row>
        </sheetData>
      </worksheet>
      """;

  private static void writeZeroEntry(ZipOutputStream zos, String name, int uncompressedBytes)
      throws Exception {
    zos.putNextEntry(new ZipEntry(name));
    byte[] chunk = new byte[65536];
    int remaining = uncompressedBytes;
    while (remaining > 0) {
      int len = Math.min(chunk.length, remaining);
      zos.write(chunk, 0, len);
      remaining -= len;
    }
    zos.closeEntry();
  }

  private static void writeMinimalSheet(ZipOutputStream zos) throws Exception {
    zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
    zos.write(MINIMAL_SHEET_XML.getBytes(StandardCharsets.UTF_8));
    zos.closeEntry();
  }

  @Test
  public void rejectsOversizedSkippedEntry() throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      zos.setLevel(Deflater.BEST_COMPRESSION);
      writeZeroEntry(zos, "xl/media/zeros.bin", 20 * 1024 * 1024);
      writeMinimalSheet(zos);
    }
    assertNull(SpreadsheetExtractor.extract(baos.toByteArray(), "skipped-bomb.xlsx"));
  }

  @Test
  public void rejectsOversizedDirectoryEntryWithPayload() throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      zos.setLevel(Deflater.BEST_COMPRESSION);
      writeZeroEntry(zos, "xl/media/", 9 * 1024 * 1024);
      writeMinimalSheet(zos);
    }
    assertNull(SpreadsheetExtractor.extract(baos.toByteArray(), "dir-bomb.xlsx"));
  }

  @Test
  public void rejectsMultipleSkippedEntriesExceedingTotalLimit() throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      zos.setLevel(Deflater.BEST_COMPRESSION);
      writeZeroEntry(zos, "xl/media/part1.bin", 6 * 1024 * 1024);
      writeZeroEntry(zos, "xl/media/part2.bin", 6 * 1024 * 1024);
      writeZeroEntry(zos, "xl/media/part3.bin", 6 * 1024 * 1024);
      writeMinimalSheet(zos);
    }
    assertNull(SpreadsheetExtractor.extract(baos.toByteArray(), "cumulative-bomb.xlsx"));
  }

  @Test
  public void allowsSmallSkippedAndDirectoryEntries() throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      writeZeroEntry(zos, "xl/media/", 0);
      writeZeroEntry(zos, "xl/media/thumb.bin", 1024);
      writeMinimalSheet(zos);
    }
    String extracted = SpreadsheetExtractor.extract(baos.toByteArray(), "normal.xlsx");
    assertNotNull(extracted);
    assertTrue(extracted.contains("A=高等数学"));
  }
}
