package com.ddyec.yiclass.core;

import static org.junit.Assert.*;

import java.time.*;
import java.util.*;
import org.junit.Test;

public class ScheduleTest {
  private final LocalDate term = LocalDate.of(2026, 8, 31);

  private Item item(String weeks, int start, int end) {
    Item i = new Item();
    i.title = "测试课程";
    i.weeks = weeks;
    i.start = start;
    i.end = end;
    return i;
  }

  @Test
  public void parsesParityAndDiscontinuousWeeks() {
    assertEquals(Set.of(1, 3, 5, 8, 10), Weeks.parse("1-5(单),8,10"));
    assertEquals(Set.of(2, 4, 6), Weeks.parse("第2-6周（双）"));
    assertEquals("[1, 3, 5, 8, 10]", Weeks.canonical("1-5(单),8,10"));
    assertEquals("[2, 4, 6]", Weeks.canonical("第2-6周（双）"));
  }

  @Test
  public void parsesFullWidthAndNormalizedInputs() {
    assertEquals(Set.of(1, 2, 3, 5, 7, 9), Weeks.parse(" 第 １ ~ ３ 周 、 ５ – ９（单） "));
    assertEquals(Set.of(2, 4, 6, 10), Weeks.parse("第2-6周（双），10周"));
    assertEquals(Weeks.parseMask("1-3,5-9(单)"), Weeks.parseMask(" 第 １ ~ ３ 周 、 ５ – ９（单） "));
  }

  @Test
  public void parsesBoundaryWeeksAndContainsChecksBounds() {
    assertEquals(Set.of(1, 30), Weeks.parse("1,30"));
    assertTrue(Weeks.contains("1,30", 1));
    assertTrue(Weeks.contains("1,30", 30));
    assertFalse(Weeks.contains("1,30", 2));
    assertFalse(Weeks.contains("1-30", 0));
    assertFalse(Weeks.contains("1-30", -1));
    assertFalse(Weeks.contains("1-30", 31));
    assertFalse(Weeks.contains("1-30", 32));
    assertTrue(Weeks.contains("1-5(单),8,10", 3));
    assertFalse(Weeks.contains("1-5(单),8,10", 4));
    assertTrue(Weeks.contains("第2-6周（双）", 4));
    assertFalse(Weeks.contains("第2-6周（双）", 5));
  }

  @Test
  public void rejectsInvalidWeekRangesFormatsAndEmptyParity() {
    IllegalArgumentException outOfRangeLow =
        assertThrows(IllegalArgumentException.class, () -> Weeks.parse("0-16"));
    assertEquals("周次必须在1–30周内", outOfRangeLow.getMessage());

    IllegalArgumentException outOfRangeHigh =
        assertThrows(IllegalArgumentException.class, () -> Weeks.parse("1-31"));
    assertEquals("周次必须在1–30周内", outOfRangeHigh.getMessage());

    IllegalArgumentException reversed =
        assertThrows(IllegalArgumentException.class, () -> Weeks.parse("5-3"));
    assertEquals("周次必须在1–30周内", reversed.getMessage());

    IllegalArgumentException emptyParityOdd =
        assertThrows(IllegalArgumentException.class, () -> Weeks.parse("2-2(单)"));
    assertEquals("周次不能为空", emptyParityOdd.getMessage());

    IllegalArgumentException emptyParityEven =
        assertThrows(IllegalArgumentException.class, () -> Weeks.parse("3-3(双)"));
    assertEquals("周次不能为空", emptyParityEven.getMessage());

    IllegalArgumentException malformed =
        assertThrows(IllegalArgumentException.class, () -> Weeks.parse("1-16,"));
    assertEquals("周次格式示例：1-16、1-15(单)、2,4,6", malformed.getMessage());
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsInvalidWeek() {
    Weeks.parse("0-16");
  }

  @Test
  public void semesterBoundariesAndExceptions() {
    Item i = item("1-16", 510, 555);
    assertFalse(i.on(term.minusWeeks(1), term));
    assertTrue(i.on(term, term));
    i.excludedDates.add(term.toString());
    assertFalse(i.on(term, term));
    assertEquals(0, Schedule.week(term.minusDays(1), term));
  }

  @Test
  public void conflictsRespectParityBoundariesAndDates() {
    Item a = item("1-15(单)", 510, 555), b = item("2-16(双)", 520, 570);
    assertTrue(Schedule.conflicts(List.of(a, b), term).isEmpty());
    b.weeks = "1-16";
    assertEquals(1, Schedule.conflicts(List.of(a, b), term).size());
    b.start = 555;
    assertTrue(Schedule.conflicts(List.of(a, b), term).isEmpty());
    b.date = "2027-06-01";
    b.start = 510;
    assertTrue(Schedule.conflicts(List.of(a, b), term).isEmpty());
  }

  @Test
  public void reminderUsesExplicitTimezoneAndPriorDay() {
    Item i = item("1", 10, 50);
    i.reminder = 30;
    assertEquals(
        Instant.parse("2026-08-30T15:40:00Z"),
        Schedule.reminder(i, term, ZoneId.of("Asia/Shanghai")));
  }

  @Test
  public void reminderKeepsWallClockTimeAcrossDaylightSavingsChange() {
    Item i = item("1", 510, 555);
    i.reminder = 15;
    assertEquals(
        Instant.parse("2026-03-08T12:15:00Z"),
        Schedule.reminder(i, LocalDate.of(2026, 3, 8), ZoneId.of("America/New_York")));
    assertEquals(1440, Schedule.minute("24:00"));
  }

  @Test
  public void aiMovePreservesOtherOccurrencesAndDoesNotMutateSnapshot() {
    Item base = item("1-16", 510, 555);
    Plan p = new Plan();
    Plan.Operation op = new Plan.Operation();
    op.action = "update";
    op.id = base.id;
    op.scopeDate = "2026-08-31";
    op.item = item("1-16", 600, 645);
    op.item.date = "2026-09-01";
    p.operations.add(op);
    var next = p.preview(List.of(base), term);
    assertEquals(2, next.size());
    assertTrue(base.excludedDates.isEmpty());
    assertTrue(Schedule.on(next, term, term).isEmpty());
    assertEquals(1, Schedule.on(next, term.plusDays(1), term).size());
    assertEquals(1, Schedule.on(next, term.plusWeeks(1), term).size());
  }

  @Test(expected = IllegalArgumentException.class)
  public void rejectsHallucinatedAiIds() {
    Plan p = new Plan();
    Plan.Operation o = new Plan.Operation();
    o.action = "delete";
    o.id = "missing";
    p.operations.add(o);
    p.preview(List.of(), term);
  }

  @Test
  public void itemSanitizeAndValidateRejectsSymbolOnlyTitlesAndPreservesMixedText() {
    for (String bad : List.of("\u2605", "\uFEFF", " \u2605\u25C6\uFEFF ")) {
      Item i = item("1-16", 510, 555);
      i.title = bad;
      assertThrows(IllegalArgumentException.class, i::validate);
    }

    Item mixed = item("1-16", 510, 555);
    mixed.title = " \u2605 高等数学 ";
    mixed.location = " \u25C6 致明楼_501 ";
    mixed.teacher = "\uFEFF 张老师 ";
    mixed.notes = " \u2606 带教材 ";
    mixed.validate();
    assertEquals("高等数学", mixed.title);
    assertEquals("致明楼_501", mixed.location);
    assertEquals("张老师", mixed.teacher);
    assertEquals("带教材", mixed.notes);
  }

  @Test
  public void planPreviewRejectsSymbolOnlyTitlesAcrossDirectAddAndUpdate() {
    // Direct items payload with U+2605
    Plan directStar = new Plan();
    Item starItem = item("1-16", 510, 555);
    starItem.title = "\u2605";
    directStar.items = List.of(starItem);
    assertThrows(IllegalArgumentException.class, () -> directStar.preview(List.of(), term));

    // Direct items payload with U+FEFF
    Plan directBom = new Plan();
    Item bomItem = item("1-16", 510, 555);
    bomItem.title = "\uFEFF";
    directBom.items = List.of(bomItem);
    assertThrows(IllegalArgumentException.class, () -> directBom.preview(List.of(), term));

    // Add operation with symbol-only title
    Plan addPlan = new Plan();
    Plan.Operation addOp = new Plan.Operation();
    addOp.action = "add";
    addOp.item = item("1-16", 510, 555);
    addOp.item.title = "\u2605";
    addPlan.operations.add(addOp);
    assertThrows(IllegalArgumentException.class, () -> addPlan.preview(List.of(), term));

    // Update operation with symbol-only title
    Item base = item("1-16", 510, 555);
    Plan updatePlan = new Plan();
    Plan.Operation updateOp = new Plan.Operation();
    updateOp.action = "update";
    updateOp.id = base.id;
    updateOp.item = item("1-16", 510, 555);
    updateOp.item.title = "\uFEFF";
    updatePlan.operations.add(updateOp);
    assertThrows(IllegalArgumentException.class, () -> updatePlan.preview(List.of(base), term));

    // Mixed decorative symbol + normal text is normalized cleanly
    Plan mixedPlan = new Plan();
    Plan.Operation mixedOp = new Plan.Operation();
    mixedOp.action = "add";
    mixedOp.item = item("1-16", 510, 555);
    mixedOp.item.title = "★ 高等数学";
    mixedOp.item.location = "◆ 致明楼_201";
    mixedPlan.operations.add(mixedOp);
    List<Item> result = mixedPlan.preview(List.of(), term);
    assertEquals(1, result.size());
    assertEquals("高等数学", result.get(0).title);
    assertEquals("致明楼_201", result.get(0).location);
  }
}
