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
  public void conflictsDetectDatedVsRecurringEvenWithMismatchedDayField() {
    Item recurring = item("1-16", 510, 555);
    recurring.title = "高等数学";
    recurring.day = 3; // Wednesday

    Item dated = item("1-16", 530, 580);
    dated.title = "实验报告";
    dated.type = "EVENT";
    dated.day = 1; // intentionally differs from parsed date's weekday (Wednesday)
    dated.date = term.plusWeeks(1).plusDays(2).toString(); // Week 2 Wednesday: 2026-09-09

    List<String> conflicts = Schedule.conflicts(List.of(recurring, dated), term);
    assertEquals(List.of("2026-09-09：高等数学 与 实验报告 时间冲突"), conflicts);

    // Excluding that date on either item removes the conflict.
    dated.excludedDates.add(dated.date);
    assertTrue(Schedule.conflicts(List.of(recurring, dated), term).isEmpty());

    dated.excludedDates.clear();
    recurring.excludedDates.add(dated.date);
    assertTrue(Schedule.conflicts(List.of(recurring, dated), term).isEmpty());
  }

  @Test
  public void conflictsSkipExcludedEarliestWeekAndReportNextActiveWeek() {
    Item a = item("1-4", 600, 660);
    a.title = "线性代数";
    a.day = 2; // Tuesday

    Item b = item("2-5", 630, 690);
    b.title = "大学物理";
    b.day = 2; // Tuesday

    // Earliest overlapping week is week 2 (2026-09-08).
    String week2Tuesday = term.plusWeeks(1).plusDays(1).toString();
    String week3Tuesday = term.plusWeeks(2).plusDays(1).toString();
    String week4Tuesday = term.plusWeeks(3).plusDays(1).toString();

    assertEquals(
        List.of(week2Tuesday + "：线性代数 与 大学物理 时间冲突"),
        Schedule.conflicts(List.of(a, b), term));

    // Exclude week 2 on a -> should report week 3.
    a.excludedDates.add(week2Tuesday);
    assertEquals(
        List.of(week3Tuesday + "：线性代数 与 大学物理 时间冲突"),
        Schedule.conflicts(List.of(a, b), term));

    // Exclude week 3 on b -> should report week 4.
    b.excludedDates.add(week3Tuesday);
    assertEquals(
        List.of(week4Tuesday + "：线性代数 与 大学物理 时间冲突"),
        Schedule.conflicts(List.of(a, b), term));

    // Exclude week 4 on a -> no remaining overlapping week.
    a.excludedDates.add(week4Tuesday);
    assertTrue(Schedule.conflicts(List.of(a, b), term).isEmpty());
  }

  @Test
  public void conflictsIgnoreDoneItemsAndPreserveOriginalPairTitleOrder() {
    // First item in input starts LATER than second item, yet still overlaps.
    Item firstInInput = item("1-16", 540, 600);
    firstInInput.title = "先出现的课";
    firstInInput.day = 4;

    Item secondInInput = item("1-16", 510, 560);
    secondInInput.title = "后出现但更早开始的课";
    secondInInput.day = 4;

    String week1Thursday = term.plusDays(3).toString();
    assertEquals(
        List.of(week1Thursday + "：先出现的课 与 后出现但更早开始的课 时间冲突"),
        Schedule.conflicts(List.of(firstInInput, secondInInput), term));

    // Marking either item done suppresses the conflict.
    firstInInput.done = true;
    assertTrue(Schedule.conflicts(List.of(firstInInput, secondInInput), term).isEmpty());
    firstInInput.done = false;
    secondInInput.done = true;
    assertTrue(Schedule.conflicts(List.of(firstInInput, secondInInput), term).isEmpty());
  }

  @Test
  public void conflictsWithNonMondayStartMatchItemOnBehavior() {
    LocalDate wednesdayStart = LocalDate.of(2026, 9, 2);
    Item a = item("1-10", 510, 555);
    a.title = "课程A";
    a.day = 1;
    Item b = item("1-10", 520, 570);
    b.title = "课程B";
    b.day = 1;

    // For non-Monday start, start.plusWeeks(w - 1).plusDays(day - 1) does not land on item.day,
    // so Item.on returns false for recurring-vs-recurring.
    assertTrue(Schedule.conflicts(List.of(a, b), wednesdayStart).isEmpty());

    // Dated-vs-recurring on Monday 2026-09-07 (week 1 relative to 2026-09-02) still conflicts.
    Item dated = item("1-10", 530, 580);
    dated.title = "临时会议";
    dated.type = "EVENT";
    dated.date = "2026-09-07";
    assertEquals(
        Set.of(
            "2026-09-07：课程A 与 临时会议 时间冲突",
            "2026-09-07：课程B 与 临时会议 时间冲突"),
        new HashSet<>(Schedule.conflicts(List.of(a, b, dated), wednesdayStart)));
  }

  @Test
  public void conflictsMatchReferenceAllPairsOnLargeMixedSchedule() {
    Random rng = new Random(20260831L);
    String[] weekSpecs = {
      "1-16", "1-15(单)", "2-16(双)", "1-8,12-16", "3,5,7,9,11", "1-30", "10-20(双)", "5-15(单)"
    };
    List<Item> items = new ArrayList<>();
    for (int i = 0; i < 200; i++) {
      Item c = new Item();
      c.title = "课程" + i;
      c.type = "COURSE";
      c.day = 1 + rng.nextInt(7);
      int slot = rng.nextInt(Schedule.STARTS.length);
      c.start = Schedule.STARTS[slot] + (rng.nextInt(3) - 1) * 10;
      c.end = Schedule.ENDS[slot] + (rng.nextInt(3) - 1) * 10;
      c.weeks = weekSpecs[rng.nextInt(weekSpecs.length)];
      c.done = rng.nextInt(15) == 0;
      if (rng.nextInt(4) == 0) {
        int exWeek = 1 + rng.nextInt(16);
        c.excludedDates.add(term.plusWeeks(exWeek - 1).plusDays(c.day - 1).toString());
      }
      items.add(c);
    }
    for (int i = 0; i < 50; i++) {
      Item e = new Item();
      e.title = "日程" + i;
      e.type = "EVENT";
      e.day = 1 + rng.nextInt(7); // intentionally decoupled from date's weekday
      LocalDate d = term.plusDays(rng.nextInt(180));
      e.date = d.toString();
      int slot = rng.nextInt(Schedule.STARTS.length);
      e.start = Schedule.STARTS[slot];
      e.end = Schedule.ENDS[slot] + 15;
      e.done = rng.nextInt(10) == 0;
      if (rng.nextInt(8) == 0) {
        e.excludedDates.add(e.date);
      }
      items.add(e);
    }

    Set<String> expected = new LinkedHashSet<>();
    for (int i = 0; i < items.size(); i++) {
      for (int j = i + 1; j < items.size(); j++) {
        Item a = items.get(i), b = items.get(j);
        if (a.done || b.done || !Schedule.overlaps(a, b)) continue;
        LocalDate date = null;
        if (!a.date.isEmpty()) {
          LocalDate d = LocalDate.parse(a.date);
          if (a.on(d, term) && b.on(d, term)) date = d;
        } else if (!b.date.isEmpty()) {
          LocalDate d = LocalDate.parse(b.date);
          if (a.on(d, term) && b.on(d, term)) date = d;
        } else if (a.day == b.day) {
          for (int w : Weeks.parse(a.weeks)) {
            LocalDate d = term.plusWeeks(w - 1).plusDays(a.day - 1);
            if (a.on(d, term) && b.on(d, term)) {
              date = d;
              break;
            }
          }
        }
        if (date != null) expected.add(date + "：" + a.title + " 与 " + b.title + " 时间冲突");
      }
    }

    List<String> actual = Schedule.conflicts(items, term);
    assertEquals(expected.size(), actual.size());
    assertEquals(expected, new LinkedHashSet<>(actual));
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
}
