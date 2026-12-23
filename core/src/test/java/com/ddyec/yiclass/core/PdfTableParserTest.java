package com.ddyec.yiclass.core;

import static org.junit.Assert.*;

import java.time.LocalDate;
import java.util.*;
import org.junit.Test;

public class PdfTableParserTest {
  private void line(List<PdfTableParser.Glyph> glyphs, int page, float x, float y, String text) {
    int n = 0;
    for (char c : text.toCharArray())
      glyphs.add(new PdfTableParser.Glyph(page, x + 4 * n++, y, String.valueOf(c)));
  }

  @Test
  public void readsColumnsUnicodeParityAndStripsDiamonds() {
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    String[] names = {"一", "二", "三", "四", "五", "六", "⽇"};
    for (int d = 0; d < 7; d++) line(glyphs, 1, 100 + d * 110, 60, "星期" + names[d]);
    line(glyphs, 1, 320, 90, "⼤学体育（篮球1）\uFFFD◆◇★");
    line(glyphs, 1, 320, 110, "(5-6节)4-15周/校区:本部");
    line(glyphs, 1, 320, 125, "/场地:体育馆\uFFFD/教师:教师甲◇/教学班:甲");
    line(glyphs, 2, 320, 80, "晚间课程◆");
    line(glyphs, 2, 320, 100, "(9-10节)5-11周(单)/场地:教室/教师:乙/");
    var result = new PdfTableParser().parse(glyphs);
    assertEquals(2, result.items().size());
    Item basketball = result.items().get(0);
    assertEquals(3, basketball.day);
    assertEquals("大学体育(篮球1)", basketball.title);
    assertEquals("体育馆", basketball.location);
    assertEquals("教师甲", basketball.teacher);
    assertEquals("", basketball.notes);
    assertEquals(Set.of(5, 7, 9, 11), Weeks.parse(result.items().get(1).weeks));
  }

  @Test
  public void termDateDriftsAutomaticallyToMonday() {
    assertEquals(LocalDate.of(2026, 8, 31), Schedule.parseTermMonday("09-03", 2026));
    assertEquals(LocalDate.of(2026, 8, 31), Schedule.parseTermMonday("2026-09-03", 2026));
    assertEquals(LocalDate.of(2026, 8, 31), Schedule.parseTermMonday("2026/9/6", 2026));
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsImageOrUnrecognizedTableInsteadOfInventingDays() {
    new PdfTableParser().parse(List.of());
  }

  @Test
  public void deduplicatesIdenticalCoursesAcrossPagesAndPreservesColors() {
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    String[] names = {"一", "二", "三", "四", "五", "六", "日"};
    for (int d = 0; d < 7; d++) line(glyphs, 1, 100 + d * 110, 60, "星期" + names[d]);

    // Course A on Monday page 1 (column 1 is [49, 159))
    line(glyphs, 1, 55, 90, "线性代数");
    line(glyphs, 1, 55, 105, "(1-2节)1-16周");
    line(glyphs, 1, 55, 120, "/场地:一教101/教师:王老师/");
    // Exact duplicate of Course A on Monday page 2 (canonical weeks equivalent: 第1-16周)
    line(glyphs, 2, 55, 90, "线性代数");
    line(glyphs, 2, 55, 105, "(1-2节)第1-16周");
    line(glyphs, 2, 55, 120, "/场地:一教101/教师:王老师/");
    // Course B on Tuesday page 1 (column 2 is [159, 269))
    line(glyphs, 1, 165, 90, "概率论");
    line(glyphs, 1, 165, 105, "(3-4节)1-8周");
    line(glyphs, 1, 165, 120, "/场地:二教202/教师:李老师/");

    var result = new PdfTableParser().parse(glyphs);
    assertEquals(2, result.items().size());
    assertEquals("线性代数", result.items().get(0).title);
    assertEquals("一教101", result.items().get(0).location);
    assertEquals("王老师", result.items().get(0).teacher);
    assertEquals(0, result.items().get(0).color);
    assertEquals("概率论", result.items().get(1).title);
    assertEquals("二教202", result.items().get(1).location);
    assertEquals("李老师", result.items().get(1).teacher);
    assertEquals(1, result.items().get(1).color);
  }

  @Test
  public void filtersFirstPageHeaderGlyphsWhileKeepingTopOfSubsequentPages() {
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    String[] names = {"一", "二", "三", "四", "五", "六", "日"};
    for (int d = 0; d < 7; d++) line(glyphs, 1, 100 + d * 110, 60, "星期" + names[d]);

    // Page 1 glyph at y = 62 (== headerY + 2) must be excluded
    line(glyphs, 1, 55, 62, "表头噪声");
    line(glyphs, 1, 55, 90, "数据结构");
    line(glyphs, 1, 55, 105, "(1-2节)1-16周");
    line(glyphs, 1, 55, 120, "/场地:机房1/教师:陈老师/");

    // Page 2 course positioned at y <= headerY + 2 must still be parsed
    line(glyphs, 2, 165, 40, "操作系统");
    line(glyphs, 2, 165, 55, "(3-4节)2-14周(双)");
    line(glyphs, 2, 165, 70, "/场地:机房2/教师:赵老师/");

    var result = new PdfTableParser().parse(glyphs);
    assertEquals(2, result.items().size());
    assertEquals("数据结构", result.items().get(0).title);
    assertEquals(1, result.items().get(0).day);
    assertEquals("操作系统", result.items().get(1).title);
    assertEquals(2, result.items().get(1).day);
  }

  @Test
  public void stripsControlAndDecorativeSymbols() {
    assertEquals("", PdfTableParser.cleanSymbols(null));
    assertEquals("", PdfTableParser.cleanSymbols(""));
    assertEquals(
        "高等数学(上)",
        PdfTableParser.cleanSymbols("\u0000\u001F\uFEFF\uFFFD\uE001高等数学(上)◆◇★☆■□●○▲△▼▽"));
  }

  @Test
  public void assignsGlyphsUsingHalfOpenColumnBoundaries() {
    List<PdfTableParser.Glyph> glyphs = new ArrayList<>();
    String[] names = {"一", "二", "三", "四", "五", "六", "日"};
    // "星期一" starts at x=100, so char '期' (idx+1) is at x=104; step is 110.
    // centers[d] = 104 + d * 110:
    //   centers = [104, 214, 324, 434, 544, 654, 764]
    //   bounds  = [49, 159, 269, 379, 489, 599, 709, 819]
    for (int d = 0; d < 7; d++) line(glyphs, 1, 100 + d * 110, 60, "星期" + names[d]);

    // Left margin noise strictly before bounds[0] (49): excluded
    glyphs.add(new PdfTableParser.Glyph(1, 48.9f, 90, "节"));
    // Right margin noise at bounds[7] (819): excluded (half-open upper bound)
    glyphs.add(new PdfTableParser.Glyph(1, 819.0f, 90, "末"));

    // Course at exact left boundary of Day 1 (x = 49.0 -> Day 1)
    glyphs.add(new PdfTableParser.Glyph(1, 49.0f, 90, "早课"));
    glyphs.add(new PdfTableParser.Glyph(1, 55.0f, 105, "(1-2节)1-8周/场地:A1/教师:甲/"));

    // Course at exact boundary between Day 1 and Day 2 (x = 159.0 -> Day 2, not Day 1)
    glyphs.add(new PdfTableParser.Glyph(1, 159.0f, 90, "边界课"));
    glyphs.add(new PdfTableParser.Glyph(1, 165.0f, 105, "(3-4节)1-8周/场地:B2/教师:乙/"));

    // Course inside Day 7 just below bounds[7] (x = 818.5 -> Day 7)
    glyphs.add(new PdfTableParser.Glyph(1, 750.0f, 90, "周日课"));
    glyphs.add(new PdfTableParser.Glyph(1, 818.5f, 105, "(5-6节)1-8周/场地:C3/教师:丙/"));

    var result = new PdfTableParser().parse(glyphs);
    assertEquals(3, result.items().size());
    assertEquals(1, result.items().get(0).day);
    assertEquals("早课", result.items().get(0).title);
    assertEquals(2, result.items().get(1).day);
    assertEquals("边界课", result.items().get(1).title);
    assertEquals(7, result.items().get(2).day);
    assertEquals("周日课", result.items().get(2).title);
  }

  @Test
  public void cleanSymbolsStripsControlAndGeometricSymbolsAndHandlesNull() {
    assertEquals("", PdfTableParser.cleanSymbols(null));
    assertEquals(
        "高等数学 101",
        PdfTableParser.cleanSymbols("\uFEFF◆高等数学\uFFFD 101◇★■●\u0007"));
  }

  @Test
  public void cleanSymbolsFastPathReturnsOriginalReferenceForCleanText() {
    String[] cleanInputs = {
      "高等数学(上)",
      "致明楼_201",
      "赵老师",
      "Room A-101 / Building 3",
      "携带着色笔记 1234567890 !@#$%^&*()-_=+[]{}|;:',.<>?/`~",
      "中文标点：（）《》、。，！？"
    };
    for (String input : cleanInputs) {
      assertSame(
          "Expected fast path to return same String reference for clean input: " + input,
          input,
          PdfTableParser.cleanSymbols(input));
    }
  }

  @Test
  public void cleanSymbolsFastPathMatchesSymbolsPatternAcrossAllBmpCharacters() {
    java.util.regex.Pattern expected =
        java.util.regex.Pattern.compile(
            "[\\u0000-\\u001F\\u007F-\\u009F\\uFFFD\\uFEFF\\uE000-\\uF8FF\\u25A0-\\u25FF\\u2600-\\u26FF\\u2700-\\u27BF\\u2B00-\\u2BFF◊◆◇◈❖♦♢★☆■□●○▲△▼▽]");
    for (int cp = 0; cp <= 0xFFFF; cp++) {
      char c = (char) cp;
      boolean regexMatches = expected.matcher(String.valueOf(c)).matches();
      assertEquals(
          String.format("Mismatch at U+%04X", cp),
          regexMatches,
          PdfTableParser.isDisallowedSymbol(c));
    }

    // Verify boundary characters and every range in cleanSymbols()
    char[] disallowedBoundaries = {
      0x0000, 0x001F, 0x007F, 0x009F, 0x25A0, 0x25FF, 0x2600, 0x26FF, 0x2700, 0x27BF, 0x2B00,
      0x2BFF, 0xE000, 0xF8FF, 0xFEFF, 0xFFFD, '◊', '◆', '◇', '◈', '❖', '♦', '♢', '★', '☆', '■', '□',
      '●', '○', '▲', '△', '▼', '▽'
    };
    for (char c : disallowedBoundaries) {
      assertEquals(
          String.format("Expected U+%04X to be stripped", (int) c),
          "ab",
          PdfTableParser.cleanSymbols("a" + c + "b"));
    }

    char[] allowedNeighbors = {
      0x0020, 0x007E, 0x00A0, 0x259F, 0x27C0, 0x2AFF, 0x2C00, 0xDFFF, 0xF900, 0xFEFE, 0xFF00,
      0xFFFC, 0xFFFE
    };
    for (char c : allowedNeighbors) {
      String s = "a" + c + "b";
      assertSame(
          String.format("Expected U+%04X to take fast path", (int) c),
          s,
          PdfTableParser.cleanSymbols(s));
    }
  }
}
