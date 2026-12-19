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
  public void rejectsOversizedItemFieldsAndAcceptsBoundaryLengths() {
    Item boundary = item("1-20", 510, 555);
    boundary.id = "i".repeat(Item.MAX_ID_LENGTH);
    boundary.title = "t".repeat(Item.MAX_TITLE_LENGTH);
    boundary.location = "l".repeat(Item.MAX_LOCATION_LENGTH);
    boundary.teacher = "r".repeat(Item.MAX_TEACHER_LENGTH);
    boundary.notes = "n".repeat(Item.MAX_NOTES_LENGTH);
    for (int i = 0; i < Item.MAX_EXCLUDED_DATES; i++) {
      boundary.excludedDates.add(term.plusDays(i).toString());
    }
    boundary.validate();

    Item longId = item("1-20", 510, 555);
    longId.id = "i".repeat(Item.MAX_ID_LENGTH + 1);
    assertThrows(IllegalArgumentException.class, longId::validate);

    Item longLocation = item("1-20", 510, 555);
    longLocation.location = "l".repeat(Item.MAX_LOCATION_LENGTH + 1);
    assertThrows(IllegalArgumentException.class, longLocation::validate);

    Item longTeacher = item("1-20", 510, 555);
    longTeacher.teacher = "r".repeat(Item.MAX_TEACHER_LENGTH + 1);
    assertThrows(IllegalArgumentException.class, longTeacher::validate);

    Item longNotes = item("1-20", 510, 555);
    longNotes.notes = "n".repeat(Item.MAX_NOTES_LENGTH + 1);
    assertThrows(IllegalArgumentException.class, longNotes::validate);

    Item longWeeks = item("1-20", 510, 555);
    longWeeks.weeks = String.join(",", Collections.nCopies(50000, "1"));
    assertThrows(IllegalArgumentException.class, longWeeks::validate);

    Item longWeeksOnDated = item("1-20", 510, 555);
    longWeeksOnDated.date = "2026-09-07";
    longWeeksOnDated.weeks = "1".repeat(Item.MAX_WEEKS_LENGTH + 1);
    assertThrows(IllegalArgumentException.class, longWeeksOnDated::validate);

    Item tooManyExcluded = item("1-20", 510, 555);
    for (int i = 0; i < Item.MAX_EXCLUDED_DATES + 1; i++) {
      tooManyExcluded.excludedDates.add(term.plusDays(i).toString());
    }
    assertThrows(IllegalArgumentException.class, tooManyExcluded::validate);
  }

  @Test
  public void rejectsOversizedWeeksLengthAndTokenCount() {
    String huge = String.join(",", Collections.nCopies(50000, "1"));
    assertThrows(IllegalArgumentException.class, () -> Weeks.parse(huge));
    assertThrows(IllegalArgumentException.class, () -> Weeks.parseMask(huge));

    String tooManyTokens = String.join(",", Collections.nCopies(Weeks.MAX_TOKENS + 1, "1"));
    assertTrue(tooManyTokens.length() <= Weeks.MAX_INPUT_LENGTH);
    assertThrows(IllegalArgumentException.class, () -> Weeks.parseMask(tooManyTokens));

    String maxTokensValid = String.join(",", Collections.nCopies(Weeks.MAX_TOKENS, "1"));
    assertEquals(Set.of(1), Weeks.parse(maxTokensValid));
  }

  @Test
  public void planPreviewRejectsOversizedFields() {
    Plan directPlan = new Plan();
    Item badWeeks = item("1-20", 510, 555);
    badWeeks.weeks = String.join(",", Collections.nCopies(50000, "1"));
    directPlan.items = List.of(badWeeks);
    assertThrows(IllegalArgumentException.class, () -> directPlan.preview(List.of(), term));

    Plan opPlan = new Plan();
    Plan.Operation addOp = new Plan.Operation();
    addOp.action = "add";
    addOp.item = item("1-20", 510, 555);
    addOp.item.notes = "n".repeat(Item.MAX_NOTES_LENGTH + 1);
    opPlan.operations.add(addOp);
    assertThrows(IllegalArgumentException.class, () -> opPlan.preview(List.of(), term));
  }

  @Test
  public void conflictsHandlesDatedRecurringExcludedAndDoneItems() {
    Item recurring = item("1-4", 510, 555);
    recurring.title = "高数";
    recurring.day = 1;

    Item datedHit = item("1-4", 520, 570);
    datedHit.title = "答疑";
    datedHit.date = term.plusWeeks(1).toString(); // week 2 Monday

    List<String> datedConflict = Schedule.conflicts(List.of(recurring, datedHit), term);
    assertEquals(1, datedConflict.size());
    assertTrue(datedConflict.get(0).contains(term.plusWeeks(1).toString()));

    recurring.excludedDates.add(term.plusWeeks(1).toString());
    assertTrue(Schedule.conflicts(List.of(recurring, datedHit), term).isEmpty());

    Item doneItem = item("1-4", 510, 555);
    doneItem.title = "已完成";
    doneItem.done = true;
    assertTrue(Schedule.conflicts(List.of(recurring, doneItem), term).isEmpty());

    Item datedA = item("1-4", 600, 650);
    datedA.title = "会议A";
    datedA.date = "2026-09-07";
    Item datedB = item("1-4", 610, 660);
    datedB.title = "会议B";
    datedB.date = "2026-09-07";
    List<String> sameDate = Schedule.conflicts(List.of(datedA, datedB), term);
    assertEquals(1, sameDate.size());
    assertEquals("2026-09-07：会议A 与 会议B 时间冲突", sameDate.get(0));
  }

  @Test
  public void conflictsCapsAndCompletesQuicklyFor5000OverlappingItems() {
    List<Item> uniqueTitleItems = new ArrayList<>(5000);
    for (int i = 0; i < 5000; i++) {
      Item it = new Item();
      it.title = "课程" + i;
      it.day = 1;
      it.start = 510;
      it.end = 610;
      it.weeks = "1-20";
      uniqueTitleItems.add(it);
    }
    long t0 = System.nanoTime();
    List<String> conflicts = Schedule.conflicts(uniqueTitleItems, LocalDate.of(2026, 9, 7));
    long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
    assertEquals(Schedule.MAX_CONFLICTS, conflicts.size());
    assertTrue("Expected < 200ms, took " + elapsedMs + "ms", elapsedMs < 200);

    List<Item> identicalTitleItems = new ArrayList<>(5000);
    for (int i = 0; i < 5000; i++) {
      Item it = new Item();
      it.title = "同名课程";
      it.day = 1;
      it.start = 510;
      it.end = 610;
      it.weeks = "1-20";
      identicalTitleItems.add(it);
    }
    long t1 = System.nanoTime();
    List<String> dedupConflicts = Schedule.conflicts(identicalTitleItems, LocalDate.of(2026, 9, 7));
    long elapsedMs2 = (System.nanoTime() - t1) / 1_000_000L;
    assertEquals(1, dedupConflicts.size());
    assertTrue("Expected < 200ms for identical titles, took " + elapsedMs2 + "ms", elapsedMs2 < 200);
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

  @Test
  public void rejectsEmptyItemsReplacementUnlessExplicitlyAllowed() {
    Item base = item("1-16", 510, 555);
    Plan p = new Plan();
    p.items = new ArrayList<>();

    assertTrue(p.isDestructiveClear(List.of(base)));
    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> p.preview(List.of(base), term));
    assertTrue(ex.getMessage().contains("空课表"));

    List<Item> allowed = p.preview(List.of(base), term, true);
    assertTrue(allowed.isEmpty());

    assertFalse(p.isDestructiveClear(List.of()));
    assertTrue(p.preview(List.of(), term).isEmpty());
  }
}
