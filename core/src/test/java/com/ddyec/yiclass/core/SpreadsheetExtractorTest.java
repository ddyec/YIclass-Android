package com.ddyec.yiclass.core;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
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

  @Test
  public void boundsOutputAcrossXlsxSpreadsheetMlHtmlAndCsv() throws Exception {
    StringBuilder sheetXml = new StringBuilder("<worksheet><sheetData>");
    StringBuilder smlXml =
        new StringBuilder(
            "<?xml version=\"1.0\"?><Workbook xmlns=\"urn:schemas-microsoft-com:office:spreadsheet\" xmlns:ss=\"urn:schemas-microsoft-com:office:spreadsheet\"><Worksheet ss:Name=\"课表\"><Table>");
    StringBuilder html = new StringBuilder("<html><body><table>");
    StringBuilder csv = new StringBuilder();
    for (int r = 1; r <= 40; r++) {
      sheetXml
          .append("<row r=\"")
          .append(r)
          .append("\"><c r=\"A")
          .append(r)
          .append("\" t=\"inlineStr\"><is><t>第")
          .append(r)
          .append("节</t></is></c><c r=\"B")
          .append(r)
          .append("\" t=\"inlineStr\"><is><t>高等数学_致明楼501</t></is></c></row>");
      smlXml
          .append("<Row><Cell><Data ss:Type=\"String\">第")
          .append(r)
          .append("节</Data></Cell><Cell><Data ss:Type=\"String\">高等数学_致明楼501</Data></Cell></Row>");
      html.append("<tr><td>第")
          .append(r)
          .append("节</td><td>高等数学_致明楼501</td></tr>");
      csv.append("第").append(r).append("节,高等数学_致明楼501\n");
    }
    sheetXml.append("</sheetData></worksheet>");
    smlXml.append("</Table></Worksheet></Workbook>");
    html.append("</table></body></html>");

    Map<String, byte[]> files = new LinkedHashMap<>();
    files.put(
        "xl/workbook.xml",
        "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"课表\" r:id=\"rId1\"/></sheets></workbook>"
            .getBytes(StandardCharsets.UTF_8));
    files.put(
        "xl/_rels/workbook.xml.rels",
        "<Relationships><Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\"/></Relationships>"
            .getBytes(StandardCharsets.UTF_8));
    files.put("xl/worksheets/sheet1.xml", sheetXml.toString().getBytes(StandardCharsets.UTF_8));
    byte[] xlsxBytes = makeZip(files);

    byte[] smlBytes = smlXml.toString().getBytes(StandardCharsets.UTF_8);
    byte[] htmlBytes = html.toString().getBytes(StandardCharsets.UTF_8);
    byte[] csvBytes = csv.toString().getBytes(StandardCharsets.UTF_8);

    int budget = 75;
    String fullXlsx = SpreadsheetExtractor.extract(xlsxBytes, "t.xlsx");
    String boundedXlsx = SpreadsheetExtractor.extract(xlsxBytes, "t.xlsx", null, budget);
    assertEquals(budget, boundedXlsx.length());
    assertEquals(fullXlsx.substring(0, budget), boundedXlsx);

    String fullSml = SpreadsheetExtractor.extract(smlBytes, "t.xls");
    String boundedSml =
        SpreadsheetExtractor.extract(smlBytes, "t.xls", smlXml.toString(), budget);
    assertEquals(budget, boundedSml.length());
    assertEquals(fullSml.substring(0, budget), boundedSml);

    String fullHtml = SpreadsheetExtractor.extract(htmlBytes, "t.xls");
    String boundedHtml =
        SpreadsheetExtractor.extract(htmlBytes, "t.xls", html.toString(), budget);
    assertEquals(budget, boundedHtml.length());
    assertEquals(fullHtml.substring(0, budget), boundedHtml);

    String fullCsv = SpreadsheetExtractor.extract(csvBytes, "t.csv");
    String boundedCsv = SpreadsheetExtractor.extract(csvBytes, "t.csv", csv.toString(), budget);
    assertEquals(budget, boundedCsv.length());
    assertEquals(fullCsv.substring(0, budget), boundedCsv);

    assertNull(SpreadsheetExtractor.extract(csvBytes, "t.csv", csv.toString(), 0));
  }

  @Test
  public void omitsEmptySheetHeadersWithoutExtraBlankLines() throws Exception {
    Map<String, byte[]> files = new LinkedHashMap<>();
    files.put(
        "xl/workbook.xml",
        """
        <workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets>
            <sheet name="空白1" r:id="rId1"/>
            <sheet name="有效1" r:id="rId2"/>
            <sheet name="空白2" r:id="rId3"/>
            <sheet name="有效2" r:id="rId4"/>
          </sheets>
        </workbook>
        """
            .getBytes(StandardCharsets.UTF_8));
    files.put(
        "xl/_rels/workbook.xml.rels",
        """
        <Relationships>
          <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
          <Relationship Id="rId2" Target="worksheets/sheet2.xml"/>
          <Relationship Id="rId3" Target="worksheets/sheet3.xml"/>
          <Relationship Id="rId4" Target="worksheets/sheet4.xml"/>
        </Relationships>
        """
            .getBytes(StandardCharsets.UTF_8));
    files.put(
        "xl/worksheets/sheet1.xml",
        "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>   </t></is></c></row></sheetData></worksheet>"
            .getBytes(StandardCharsets.UTF_8));
    files.put(
        "xl/worksheets/sheet2.xml",
        "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>高等数学</t></is></c></row></sheetData></worksheet>"
            .getBytes(StandardCharsets.UTF_8));
    files.put(
        "xl/worksheets/sheet3.xml",
        "<worksheet><sheetData/></worksheet>".getBytes(StandardCharsets.UTF_8));
    files.put(
        "xl/worksheets/sheet4.xml",
        "<worksheet><sheetData><row r=\"1\"><c r=\"B1\" t=\"inlineStr\"><is><t>大学英语</t></is></c></row></sheetData></worksheet>"
            .getBytes(StandardCharsets.UTF_8));

    String xlsxOut = SpreadsheetExtractor.extract(makeZip(files), "sheets.xlsx");
    assertEquals("[工作表: 有效1]\n行1: A=高等数学\n\n[工作表: 有效2]\n行1: B=大学英语", xlsxOut);

    String sml =
        """
        <?xml version="1.0"?>
        <Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet" xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
          <Worksheet ss:Name="空白1"><Table><Row><Cell><Data ss:Type="String">  </Data></Cell></Row></Table></Worksheet>
          <Worksheet ss:Name="有效1"><Table><Row><Cell><Data ss:Type="String">高等数学</Data></Cell></Row></Table></Worksheet>
          <Worksheet ss:Name="空白2"><Table></Table></Worksheet>
          <Worksheet ss:Name="有效2"><Table><Row><Cell ss:Index="2"><Data ss:Type="String">大学英语</Data></Cell></Row></Table></Worksheet>
        </Workbook>
        """;
    String smlOut = SpreadsheetExtractor.extract(sml.getBytes(StandardCharsets.UTF_8), "sheets.xls");
    assertEquals("[工作表: 有效1]\n行1: A=高等数学\n\n[工作表: 有效2]\n行1: B=大学英语", smlOut);
  }

  @Test
  public void detectsOverflowAt18001AndRejectsMalformedSpreadsheetMl() {
    StringBuilder csv = new StringBuilder();
    for (int i = 1; i <= 600; i++) {
      csv.append("第")
          .append(i)
          .append("节,高等数学(1-16周/致明楼501),大学英语(1-16周/启真楼201)\n");
    }
    String text = csv.toString();
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);

    String bounded = SpreadsheetExtractor.extract(bytes, "large.csv", text, 18_001);
    assertNotNull(bounded);
    assertEquals(18_001, bounded.length());
    assertTrue("18_001 budget must distinguish oversized tables from <=18_000 inline tables", bounded.length() > 18_000);

    String malformedSml =
        "<?xml version=\"1.0\"?><Workbook><Worksheet ss:Name=\"S1\"><Table><Row><Cell><Data>ok</Data></Cell></Row><Row><Cell><Data>broken";
    assertNull(
        SpreadsheetExtractor.extract(
            malformedSml.getBytes(StandardCharsets.UTF_8), "broken.xls", malformedSml, 18_001));
  }

  @Test
  public void scansMalformedHtmlWith200UnclosedTrTagsLinearly() {
    StringBuilder sb = new StringBuilder(1_050_000);
    sb.append("<html><body><table>");
    for (int i = 0; i < 200; i++) {
      sb.append("<tr>unclosed_row_").append(i);
    }
    while (sb.length() < 1_000_000) {
      sb.append("padding_content_without_closing_tr_tag_0123456789 ");
    }
    sb.append("<tr><td>一</td><td>高等数学</td></tr></table></body></html>");
    String html = sb.toString();
    byte[] bytes = html.getBytes(StandardCharsets.UTF_8);

    long startMs = System.currentTimeMillis();
    String extracted = SpreadsheetExtractor.extract(bytes, "malformed.xls", html, 18_001);
    long elapsedMs = System.currentTimeMillis() - startMs;

    assertNotNull(extracted);
    assertTrue(extracted.contains("A=一 | B=高等数学"));
    assertTrue("Linear HTML scan should finish well under 1s, took " + elapsedMs + "ms", elapsedMs < 1000);
  }
}
