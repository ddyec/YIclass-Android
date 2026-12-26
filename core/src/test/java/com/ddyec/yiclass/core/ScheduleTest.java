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

  @Test
  public void itemCopyDeepCopiesAllFieldsAndPreservesNullExcludedDates() {
    Item original = new Item();
    original.id = "course-1";
    original.title = "数据结构";
    original.location = "信息楼 305";
    original.teacher = "王老师";
    original.notes = "带笔记本";
    original.type = "EVENT";
    original.weeks = "1-16(单)";
    original.date = "2026-09-07";
    original.day = 3;
    original.start = 600;
    original.end = 690;
    original.color = 4;
    original.reminder = 30;
    original.done = true;
    original.excludedDates.add("2026-09-14");

    Item copy = original.copy();
    assertNotSame(original, copy);
    assertEquals(original.id, copy.id);
    assertEquals(original.title, copy.title);
    assertEquals(original.location, copy.location);
    assertEquals(original.teacher, copy.teacher);
    assertEquals(original.notes, copy.notes);
    assertEquals(original.type, copy.type);
    assertEquals(original.weeks, copy.weeks);
    assertEquals(original.date, copy.date);
    assertEquals(original.day, copy.day);
    assertEquals(original.start, copy.start);
    assertEquals(original.end, copy.end);
    assertEquals(original.color, copy.color);
    assertEquals(original.reminder, copy.reminder);
    assertEquals(original.done, copy.done);
    assertEquals(original.excludedDates, copy.excludedDates);
    assertNotSame(original.excludedDates, copy.excludedDates);

    // Mutating copy must not affect original
    copy.title = "已修改";
    copy.excludedDates.add("2026-09-21");
    assertEquals("数据结构", original.title);
    assertEquals(Set.of("2026-09-14"), original.excludedDates);

    // Preserving null excludedDates ensures Item.validate() still catches malformed current items
    Item malformed = item("1-16", 510, 555);
    malformed.excludedDates = null;
    Item malformedCopy = malformed.copy();
    assertNull(malformedCopy.excludedDates);
    Plan noopPlan = new Plan();
    assertThrows(IllegalArgumentException.class, () -> noopPlan.preview(List.of(malformed), term));
  }

  @Test
  public void planPreviewPreservesOrderAcrossUpdatesDeletesAndScopedOperations() {
    Item a = item("1-16", 510, 555);
    a.id = "id-a";
    a.title = "课程A";
    a.excludedDates.add("2026-09-07");

    Item b = item("1-16", 600, 645);
    b.id = "id-b";
    b.title = "课程B";

    Item c = item("1-16", 700, 745);
    c.id = "id-c";
    c.title = "课程C";

    Item d = item("1-16", 800, 845);
    d.id = "id-d";
    d.title = "课程D";

    Plan plan = new Plan();

    // Non-single update on id-a: removes from front, re-inserts at end, preserves excludedDates
    Plan.Operation updateA = new Plan.Operation();
    updateA.action = "update";
    updateA.id = "id-a";
    updateA.item = item("1-16", 520, 565);
    updateA.item.title = "课程A-改";
    plan.operations.add(updateA);

    // Single-date scoped update on id-b: keeps id-b in place with excludedDate, appends override
    Plan.Operation scopedUpdateB = new Plan.Operation();
    scopedUpdateB.action = "update";
    scopedUpdateB.id = "id-b";
    scopedUpdateB.scopeDate = "2026-08-31";
    scopedUpdateB.item = item("1-16", 610, 655);
    scopedUpdateB.item.title = "课程B-调课";
    plan.operations.add(scopedUpdateB);

    // Single-date scoped delete on id-c: keeps id-c in place with excludedDate
    Plan.Operation scopedDeleteC = new Plan.Operation();
    scopedDeleteC.action = "delete";
    scopedDeleteC.id = "id-c";
    scopedDeleteC.scopeDate = "2026-08-31";
    plan.operations.add(scopedDeleteC);

    // Non-scoped delete on id-d: removes id-d
    Plan.Operation deleteD = new Plan.Operation();
    deleteD.action = "delete";
    deleteD.id = "id-d";
    plan.operations.add(deleteD);

    // Add new item: appends at end
    Plan.Operation addE = new Plan.Operation();
    addE.action = "add";
    addE.item = item("1-16", 900, 945);
    addE.item.title = "课程E";
    plan.operations.add(addE);

    List<Item> result = plan.preview(List.of(a, b, c, d), term);
    assertEquals(5, result.size());

    // Expected order: id-b (kept in place), id-c (kept in place), id-a (moved to end), override-b, added-e
    assertEquals("id-b", result.get(0).id);
    assertEquals(Set.of("2026-08-31"), result.get(0).excludedDates);

    assertEquals("id-c", result.get(1).id);
    assertEquals(Set.of("2026-08-31"), result.get(1).excludedDates);

    assertEquals("id-a", result.get(2).id);
    assertEquals("课程A-改", result.get(2).title);
    assertEquals(Set.of("2026-09-07"), result.get(2).excludedDates);

    assertEquals("课程B-调课", result.get(3).title);
    assertEquals("2026-08-31", result.get(3).date);
    assertNotEquals("id-b", result.get(3).id);

    assertEquals("课程E", result.get(4).title);

    // Original snapshot items remain untouched
    assertTrue(b.excludedDates.isEmpty());
    assertTrue(c.excludedDates.isEmpty());
  }

  @Test
  public void planPreviewRejectsDuplicateIdsInCurrent() {
    Item first = item("1-16", 510, 555);
    first.id = "dup-id";
    Item second = item("1-16", 600, 645);
    second.id = "dup-id";

    Plan plan = new Plan();
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> plan.preview(List.of(first, second), term));
    assertEquals("重复课程 ID", ex.getMessage());
  }

  @Test
  public void planSummarizeParityForOperationsAndDuplicateBeforeIds() {
    Item firstDup = item("1-16", 510, 555);
    firstDup.id = "dup-1";
    firstDup.title = "第一门课";
    Item secondDup = item("1-16", 600, 645);
    secondDup.id = "dup-1";
    secondDup.title = "第二门课";

    Plan plan = new Plan();

    Plan.Operation addOp = new Plan.Operation();
    addOp.action = "add";
    addOp.item = item("1-16", 510, 555);
    addOp.item.title = "新增课";
    addOp.item.location = "教学楼101";
    plan.operations.add(addOp);

    Plan.Operation updateOp = new Plan.Operation();
    updateOp.action = "update";
    updateOp.id = "dup-1";
    updateOp.scopeDate = "2026-08-31";
    updateOp.item = item("1-16", 600, 645);
    updateOp.item.title = "修改课";
    updateOp.item.date = "2026-09-01";
    plan.operations.add(updateOp);

    Plan.Operation deleteDupOp = new Plan.Operation();
    deleteDupOp.action = "delete";
    deleteDupOp.id = "dup-1";
    deleteDupOp.scopeDate = "2026-08-31";
    plan.operations.add(deleteDupOp);

    Plan.Operation deleteMissingOp = new Plan.Operation();
    deleteMissingOp.action = "delete";
    deleteMissingOp.id = "missing-id";
    plan.operations.add(deleteMissingOp);

    List<String> lines = plan.summarize(List.of(firstDup, secondDup), List.of());
    assertEquals(4, lines.size());
    assertEquals("＋ 新增：新增课 · 周一 1-16 08:30–09:15 · 教学楼101", lines.get(0));
    assertEquals("✎ 修改：修改课（仅 2026-08-31） → 2026-09-01 10:00–10:45", lines.get(1));
    assertEquals("－ 删除：第一门课（仅 2026-08-31）", lines.get(2));
    assertEquals("－ 删除：missing-id", lines.get(3));

    // Plan with no delete operations still summarizes add/update cleanly
    Plan noDeletePlan = new Plan();
    noDeletePlan.operations.add(addOp);
    List<String> noDeleteLines = noDeletePlan.summarize(List.of(firstDup), List.of());
    assertEquals(List.of("＋ 新增：新增课 · 周一 1-16 08:30–09:15 · 教学楼101"), noDeleteLines);
  }

  @Test
  public void planUpdatePreservesUnmodifiedMetadataResolvesIndexAliasAndSyncsDayFromDate() {
    Item math = item("1-16", 510, 605);
    math.id = "course-math-uuid";
    math.title = "高等数学";
    math.location = "致明楼 501";
    math.teacher = "张老师";
    math.notes = "带计算器";
    math.color = 3;

    // 1. Partial update via #1 alias omits location/teacher/notes/color/title
    Plan partial = new Plan();
    Plan.Operation op = new Plan.Operation();
    op.action = "update";
    op.id = "#1";
    op.scopeDate = "2026-08-31";
    op.item = new Item();
    op.item.title = "";
    op.item.date = "2026-09-02"; // Wednesday
    op.item.day = 1; // intentionally stale day; should auto-sync to 3 (Wednesday)
    op.item.start = 620;
    op.item.end = 715;
    partial.operations.add(op);

    List<Item> next = partial.preview(List.of(math), term);
    assertEquals(2, next.size());
    assertEquals("course-math-uuid", op.id);

    Item moved =
        next.stream().filter(i -> "2026-09-02".equals(i.date)).findFirst().orElseThrow();
    assertEquals("高等数学", moved.title);
    assertEquals("致明楼 501", moved.location);
    assertEquals("张老师", moved.teacher);
    assertEquals("带计算器", moved.notes);
    assertEquals(3, moved.color);
    assertEquals(3, moved.day); // auto-synced to Wednesday
    assertEquals(620, moved.start);
    assertEquals(715, moved.end);
  }

  @Test
  public void onRangeMatchesScheduleOnElementForElementAcrossEdgeCases() {
    // Empty schedule returns dayCount empty lists; dayCount=0 returns empty; negative throws
    assertTrue(Schedule.onRange(List.of(), term, 0, term).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> Schedule.onRange(List.of(), term, -1, term));
    List<List<Item>> emptyRange = Schedule.onRange(List.of(), term, 7, term);
    assertEquals(7, emptyRange.size());
    for (List<Item> dayList : emptyRange) {
      assertTrue(dayList.isEmpty());
    }

    // Build a mixed schedule: recurring courses (including parity, equal starts, excluded dates),
    // dated EVENTs (including excluded dated event), and boundary weeks 1 and 30.
    Item monEarly = item("1-30", 480, 525);
    monEarly.title = "周一早八";
    monEarly.day = 1;

    Item monSameStartA = item("1-15(单)", 510, 555);
    monSameStartA.title = "单周课A";
    monSameStartA.day = 1;

    Item monSameStartB = item("1,30", 510, 560);
    monSameStartB.title = "首末周课B";
    monSameStartB.day = 1;

    Item wedExcluded = item("1-20", 600, 645);
    wedExcluded.title = "周三例外课";
    wedExcluded.day = 3;
    wedExcluded.excludedDates.add(term.plusDays(2).toString());

    Item sunCourse = item("2-30(双)", 700, 745);
    sunCourse.title = "周日双周课";
    sunCourse.day = 7;

    Item datedEvent = item("1-20", 500, 540);
    datedEvent.type = "EVENT";
    datedEvent.title = "单次活动";
    datedEvent.date = term.plusDays(2).toString();
    datedEvent.day = 5; // intentionally different weekday than date

    Item excludedDatedEvent = item("1-20", 500, 540);
    excludedDatedEvent.type = "EVENT";
    excludedDatedEvent.title = "已取消活动";
    excludedDatedEvent.date = term.plusDays(2).toString();
    excludedDatedEvent.excludedDates.add(term.plusDays(2).toString());

    Item doneItem = item("1-30", 540, 585);
    doneItem.title = "已完成日程";
    doneItem.day = 2;
    doneItem.done = true;

    List<Item> all =
        List.of(
            monSameStartB,
            monEarly,
            monSameStartA,
            wedExcluded,
            sunCourse,
            datedEvent,
            excludedDatedEvent,
            doneItem);

    // Check boundary weeks: week 0 (term.minusWeeks(1)), week 1 (term), week 30, week 31,
    // and multi-week range (14 days) as well as mid-week start dates (dayCount 2, 3, 7).
    LocalDate[] starts = {
      term.minusWeeks(1), // week 0 -> week 1
      term, // week 1
      term.plusDays(5), // Saturday start wrapping across Sunday -> Monday
      term.plusWeeks(29), // week 30 -> week 31
      term.plusWeeks(30) // week 31 (out of range)
    };
    int[] dayCounts = {2, 3, 7, 14};

    for (LocalDate startDate : starts) {
      for (int dayCount : dayCounts) {
        List<List<Item>> range = Schedule.onRange(all, startDate, dayCount, term);
        assertEquals(dayCount, range.size());
        for (int d = 0; d < dayCount; d++) {
          List<Item> expected = Schedule.on(all, startDate.plusDays(d), term);
          assertEquals(
              "Mismatch for start=" + startDate + " dayCount=" + dayCount + " d=" + d,
              expected,
              range.get(d));
        }
      }
    }
  }

  @Test
  public void itemWeekMaskCacheInvalidatesOnMutationAndCopiesSafely() {
    Item i = item("1-4", 510, 555);
    i.day = 1;
    // Populate cache on week 1 Monday
    assertTrue(i.on(term, term));
    assertFalse(i.on(term.plusWeeks(4), term)); // week 5

    // Mutate item.weeks to a different pattern; must immediately reflect new pattern
    i.weeks = "5-8";
    assertFalse(i.on(term, term)); // week 1
    assertTrue(i.on(term.plusWeeks(4), term)); // week 5

    // Copy preserves valid cache and remains isolated from subsequent mutations
    Item copy = i.copy();
    assertTrue(copy.on(term.plusWeeks(4), term));
    i.weeks = "1-2";
    assertTrue(i.on(term, term));
    assertFalse(i.on(term.plusWeeks(4), term));
    assertFalse(copy.on(term, term));
    assertTrue(copy.on(term.plusWeeks(4), term));

    // Mutating to an invalid week string throws and does not corrupt subsequent valid mutations
    i.weeks = "0-99";
    assertThrows(IllegalArgumentException.class, () -> i.on(term, term));
    i.weeks = "2-2";
    assertFalse(i.on(term, term));
    assertTrue(i.on(term.plusWeeks(1), term));

    // Out-of-range weeks (0 and 31) still return false without throwing even on invalid weeks
    i.weeks = "invalid";
    assertFalse(i.on(term.minusWeeks(1), term));
    assertFalse(i.on(term.plusWeeks(30), term));
  }

  @Test
  public void weeksParseMaskCacheIsBoundedAndNeverCachesInvalidInputs() {
    int expected = Weeks.parseMask("1-15(单)");
    assertEquals(expected, Weeks.parseMask("1-15(单)"));

    // Invalid inputs must continue throwing the exact exception messages on repeated calls
    for (int attempt = 0; attempt < 3; attempt++) {
      IllegalArgumentException empty =
          assertThrows(IllegalArgumentException.class, () -> Weeks.parseMask(""));
      assertEquals("周次不能为空", empty.getMessage());

      IllegalArgumentException bad =
          assertThrows(IllegalArgumentException.class, () -> Weeks.parseMask("bad-week"));
      assertEquals("周次格式示例：1-16、1-15(单)、2,4,6", bad.getMessage());

      IllegalArgumentException outOfRange =
          assertThrows(IllegalArgumentException.class, () -> Weeks.parseMask("1-31"));
      assertEquals("周次必须在1–30周内", outOfRange.getMessage());
    }

    // Insert more than MAX_CACHE_SIZE distinct valid week strings and verify cache stays bounded
    for (int k = 0; k < Weeks.MAX_CACHE_SIZE + 100; k++) {
      String expr = (1 + (k % 15)) + "-" + (16 + (k % 15)) + "," + (1 + (k % 30)) + " ".repeat(k % 5);
      int mask = Weeks.parseMask(expr);
      assertTrue(mask != 0);
    }
    assertTrue(
        "Expected Weeks cache size <= " + Weeks.MAX_CACHE_SIZE + ", was " + Weeks.cacheSize(),
        Weeks.cacheSize() <= Weeks.MAX_CACHE_SIZE);
  }

  @Test
  public void fullPlanSummarizeDisclosesAllNonFingerprintMutations() {
    Item existing = item("1-16", 510, 610);
    existing.id = "course-math-1";
    existing.title = "高等数学";
    existing.location = "致明楼_201";
    existing.teacher = "赵老师";
    existing.notes = "期末占70%，带教材和习题集以及计算器以便随堂练习使用";
    existing.reminder = 15;
    existing.done = false;
    existing.color = 0;

    Item mutated = existing.copy();
    mutated.reminder = -1;
    mutated.done = true;
    mutated.notes = "";
    mutated.color = 2;
    mutated.excludedDates = new HashSet<>(List.of("2026-12-21"));

    Item visibleEvent = item("1-16", 720, 780);
    visibleEvent.id = "event-1";
    visibleEvent.type = "EVENT";
    visibleEvent.title = "班会";
    visibleEvent.date = "2026-09-10";

    Plan plan = new Plan();
    plan.operations = new ArrayList<>();
    plan.items = new ArrayList<>(List.of(mutated, visibleEvent));

    List<Item> after = plan.preview(List.of(existing), LocalDate.of(2026, 9, 7), true);
    List<String> summaryLines = plan.summarize(List.of(existing), after);

    assertEquals(2, summaryLines.size());
    String modLine = summaryLines.get(0);
    assertTrue("Expected modification prefix, got: " + modLine, modLine.startsWith("✎ 修改：高等数学"));
    assertTrue("Expected reminder diff, got: " + modLine, modLine.contains("提醒：提前15分钟 → 关闭"));
    assertTrue("Expected done diff, got: " + modLine, modLine.contains("状态：未完成 → 已完成"));
    assertTrue("Expected truncated notes diff, got: " + modLine, modLine.contains("备注：") && modLine.contains("… → 无"));
    assertFalse("Overly long notes should be truncated, got: " + modLine, modLine.contains("随堂练习使用"));
    assertTrue("Expected color diff, got: " + modLine, modLine.contains("颜色：0 → 2"));
    assertTrue("Expected excludedDates diff, got: " + modLine, modLine.contains("例外日期：新增 2026-12-21"));

    String addLine = summaryLines.get(1);
    assertTrue("Expected visible event addition, got: " + addLine, addLine.startsWith("＋ 写入：班会"));
  }

  @Test
  public void fullPlanSummarizeDetectsEachIndividualNonFingerprintFieldMutation() {
    Item base = item("1-16", 510, 555);
    base.id = "course-1";
    base.title = "线性代数";
    base.notes = "原备注";
    base.reminder = 15;
    base.done = false;
    base.color = 1;

    Item rem = base.copy();
    rem.reminder = 0;
    Plan pRem = new Plan();
    pRem.items = List.of(rem);
    List<String> remLines = pRem.summarize(List.of(base), pRem.preview(List.of(base), term, true));
    assertEquals(1, remLines.size());
    assertTrue(remLines.get(0).contains("线性代数") && remLines.get(0).contains("提醒：提前15分钟 → 准时"));

    Item done = base.copy();
    done.done = true;
    Plan pDone = new Plan();
    pDone.items = List.of(done);
    List<String> doneLines = pDone.summarize(List.of(base), pDone.preview(List.of(base), term, true));
    assertEquals(1, doneLines.size());
    assertTrue(doneLines.get(0).contains("线性代数") && doneLines.get(0).contains("状态：未完成 → 已完成"));

    Item longBase = base.copy();
    longBase.notes = "12345678901234567890-old-tail";
    Item longMut = longBase.copy();
    longMut.notes = "12345678901234567890-new-tail";
    Plan pNotes = new Plan();
    pNotes.items = List.of(longMut);
    List<String> notesLines = pNotes.summarize(List.of(longBase), pNotes.preview(List.of(longBase), term, true));
    assertEquals(1, notesLines.size());
    assertTrue(notesLines.get(0).contains("线性代数") && notesLines.get(0).contains("备注：已修改"));

    Item color = base.copy();
    color.color = 5;
    Plan pColor = new Plan();
    pColor.items = List.of(color);
    List<String> colorLines = pColor.summarize(List.of(base), pColor.preview(List.of(base), term, true));
    assertEquals(1, colorLines.size());
    assertTrue(colorLines.get(0).contains("线性代数") && colorLines.get(0).contains("颜色：1 → 5"));

    Item excl = base.copy();
    excl.excludedDates.add("2026-09-07");
    Plan pExcl = new Plan();
    pExcl.items = List.of(excl);
    List<String> exclLines = pExcl.summarize(List.of(base), pExcl.preview(List.of(base), term, true));
    assertEquals(1, exclLines.size());
    assertTrue(exclLines.get(0).contains("线性代数") && exclLines.get(0).contains("2026-09-07"));

    Plan pSame = new Plan();
    pSame.items = List.of(base.copy());
    assertTrue(pSame.summarize(List.of(base), pSame.preview(List.of(base), term, true)).isEmpty());
  }

  @Test
  public void fullPlanSummarizeHandlesDuplicateFingerprintsAndOmittedIds() {
    Item a1 = item("1-16", 510, 555);
    a1.id = "dup-a1";
    a1.title = "大学物理";

    Item a2 = a1.copy();
    a2.id = "dup-a2";
    Plan addDup = new Plan();
    addDup.items = List.of(a1.copy(), a2);
    List<Item> afterAdd = addDup.preview(List.of(a1), term, true);
    List<String> addLines = addDup.summarize(List.of(a1), afterAdd);
    assertEquals(1, addLines.size());
    assertTrue("Expected duplicate addition to be reported, got: " + addLines, addLines.get(0).startsWith("＋ 写入：大学物理"));

    Plan removeDup = new Plan();
    removeDup.items = List.of(a1.copy());
    List<Item> afterRemove = removeDup.preview(List.of(a1, a2), term, true);
    List<String> removeLines = removeDup.summarize(List.of(a1, a2), afterRemove);
    assertEquals(1, removeLines.size());
    assertTrue("Expected duplicate removal to be reported, got: " + removeLines, removeLines.get(0).startsWith("－ 移除：大学物理"));

    Item omittedSame = a1.copy();
    omittedSame.id = "";
    Plan sameOmitted = new Plan();
    sameOmitted.items = List.of(omittedSame);
    List<Item> afterSameOmitted = sameOmitted.preview(List.of(a1), term, true);
    assertNotEquals(a1.id, afterSameOmitted.get(0).id);
    assertTrue(sameOmitted.summarize(List.of(a1), afterSameOmitted).isEmpty());

    Item omittedMutated = a1.copy();
    omittedMutated.id = "";
    omittedMutated.reminder = -1;
    Plan mutOmitted = new Plan();
    mutOmitted.items = List.of(omittedMutated);
    List<Item> afterMutOmitted = mutOmitted.preview(List.of(a1), term, true);
    List<String> mutOmittedLines = mutOmitted.summarize(List.of(a1), afterMutOmitted);
    assertEquals(2, mutOmittedLines.size());
    assertTrue(mutOmittedLines.get(0).startsWith("＋ 写入：大学物理"));
    assertTrue(mutOmittedLines.get(1).startsWith("－ 移除：大学物理"));
  }

  @Test
  public void parseTermMondayEnforcesSupportedYearBounds() {
    assertEquals(LocalDate.of(1970, 1, 5), Schedule.parseTermMonday("1970-01-05", 2026));
    assertEquals(LocalDate.of(2100, 12, 27), Schedule.parseTermMonday("2100-12-27", 2026));
    assertEquals(LocalDate.of(2100, 12, 27), Schedule.parseTermMonday("2100-12-31", 2026));

    String[] rejected = {
      "+999999999-12-27",
      "-999999999-01-01",
      "1969-12-31",
      "1970-01-01", // snaps to 1969-12-29
      "2101-01-01",
      "2101-01-02" // input year is 2101 even though Monday is 2100-12-27
    };
    for (String raw : rejected) {
      assertThrows(
          "Expected IllegalArgumentException for term=" + raw,
          IllegalArgumentException.class,
          () -> Schedule.parseTermMonday(raw, 2026));
    }

    assertThrows(IllegalArgumentException.class, () -> Schedule.parseTermMonday("01-01", 1970));
    assertThrows(IllegalArgumentException.class, () -> Schedule.parseTermMonday("01-05", 1969));
    assertThrows(IllegalArgumentException.class, () -> Schedule.parseTermMonday("01-01", 2101));
  }

  @Test
  public void weekClampsExtremeDateDifferencesWithoutIntOverflow() {
    assertEquals(
        Integer.MIN_VALUE,
        Schedule.week(LocalDate.of(2026, 9, 7), LocalDate.of(999_999_999, 12, 27)));
    assertEquals(
        Integer.MAX_VALUE,
        Schedule.week(LocalDate.of(999_999_999, 12, 27), LocalDate.of(2026, 9, 7)));
    assertEquals(
        Integer.MAX_VALUE,
        Schedule.week(LocalDate.MAX, LocalDate.MIN));
    assertEquals(
        Integer.MIN_VALUE,
        Schedule.week(LocalDate.MIN, LocalDate.MAX));
  }

  @Test
  public void itemValidateEnforcesSupportedYearBoundsForDateAndExcludedDates() {
    Item minBoundary = item("1-16", 510, 555);
    minBoundary.date = "1970-01-05";
    minBoundary.excludedDates.add("2100-12-27");
    minBoundary.validate();

    String[] rejected = {"+999999999-12-27", "-999999999-01-01", "1969-12-31", "2101-01-01"};
    for (String badDate : rejected) {
      Item withBadDate = item("1-16", 510, 555);
      withBadDate.date = badDate;
      assertThrows(
          "Expected IllegalArgumentException for date=" + badDate,
          IllegalArgumentException.class,
          withBadDate::validate);

      Item withBadExcluded = item("1-16", 510, 555);
      withBadExcluded.excludedDates.add(badDate);
      assertThrows(
          "Expected IllegalArgumentException for excludedDate=" + badDate,
          IllegalArgumentException.class,
          withBadExcluded::validate);
    }
  }

  @Test
  public void planPreviewErrorsNeverReflectUntrustedOpFieldsOrDates() {
    String marker = "REPAIR_PROMPT_MARKER";
    Item existing = item("1-16", 510, 555);
    existing.id = "course-1";
    existing.title = "高等数学\n" + marker;

    // 1. Missing course id must not echo raw op.id
    Plan missingIdPlan = new Plan();
    Plan.Operation missingIdOp = new Plan.Operation();
    missingIdOp.action = "delete";
    missingIdOp.id = "nonexistent\n\n" + marker;
    missingIdPlan.operations.add(missingIdOp);
    IllegalArgumentException missingIdEx =
        assertThrows(
            IllegalArgumentException.class, () -> missingIdPlan.preview(List.of(existing), term));
    assertTrue(missingIdEx.getMessage().contains("operations[0]"));
    assertFalse(missingIdEx.getMessage().contains(marker));
    assertFalse(missingIdEx.getMessage().contains("nonexistent"));

    // 2. Unknown action must not echo raw op.action
    Plan badActionPlan = new Plan();
    Plan.Operation badActionOp = new Plan.Operation();
    badActionOp.action = "drop_all\n\n" + marker;
    badActionOp.id = existing.id;
    badActionPlan.operations.add(badActionOp);
    IllegalArgumentException badActionEx =
        assertThrows(
            IllegalArgumentException.class, () -> badActionPlan.preview(List.of(existing), term));
    assertTrue(badActionEx.getMessage().contains("operations[0]"));
    assertFalse(badActionEx.getMessage().contains(marker));
    assertFalse(badActionEx.getMessage().contains("drop_all"));

    // 3. Malformed scopeDate must throw fixed IllegalArgumentException without echoing raw input
    Plan badScopeDatePlan = new Plan();
    Plan.Operation badScopeDateOp = new Plan.Operation();
    badScopeDateOp.action = "delete";
    badScopeDateOp.id = existing.id;
    badScopeDateOp.scopeDate = "2026-99-99\n\n" + marker;
    badScopeDatePlan.operations.add(badScopeDateOp);
    IllegalArgumentException badScopeDateEx =
        assertThrows(
            IllegalArgumentException.class,
            () -> badScopeDatePlan.preview(List.of(existing), term));
    assertEquals("日期格式无效，请使用 YYYY-MM-DD", badScopeDateEx.getMessage());
    assertFalse(badScopeDateEx.getMessage().contains(marker));

    // 4. Scoped date without course must not echo untrusted existing.title
    Plan mismatchScopePlan = new Plan();
    Plan.Operation mismatchScopeOp = new Plan.Operation();
    mismatchScopeOp.action = "delete";
    mismatchScopeOp.id = existing.id;
    mismatchScopeOp.scopeDate = "2026-09-01"; // Tuesday, course is on Monday
    mismatchScopePlan.operations.add(mismatchScopeOp);
    IllegalArgumentException mismatchScopeEx =
        assertThrows(
            IllegalArgumentException.class,
            () -> mismatchScopePlan.preview(List.of(existing), term));
    assertTrue(mismatchScopeEx.getMessage().contains("operations[0]"));
    assertTrue(mismatchScopeEx.getMessage().contains("2026-09-01"));
    assertFalse(mismatchScopeEx.getMessage().contains(marker));

    // 5. Malformed item.date in syncDayFromDate must throw fixed IllegalArgumentException
    Plan badItemDatePlan = new Plan();
    Plan.Operation badItemDateOp = new Plan.Operation();
    badItemDateOp.action = "add";
    badItemDateOp.item = item("1-16", 510, 555);
    badItemDateOp.item.date = "bad-date\n" + marker;
    badItemDatePlan.operations.add(badItemDateOp);
    IllegalArgumentException badItemDateEx =
        assertThrows(
            IllegalArgumentException.class, () -> badItemDatePlan.preview(List.of(), term));
    assertEquals("日期格式无效，请使用 YYYY-MM-DD", badItemDateEx.getMessage());
    assertFalse(badItemDateEx.getMessage().contains(marker));
  }

  @Test
  public void scheduleWeekClampsExtremeDatesAndPreventsFalseConflicts() {
    LocalDate start = LocalDate.of(2026, 9, 7);
    LocalDate overflowPositive = start.plusDays(4294967296L * 7L); // +82316574-01-24
    LocalDate overflowNegative = start.minusDays(4294967296L * 7L);
    LocalDate maxIntOffset = start.plusDays((long) Integer.MAX_VALUE * 7L);

    assertEquals(Integer.MAX_VALUE, Schedule.week(overflowPositive, start));
    assertEquals(Integer.MIN_VALUE, Schedule.week(overflowNegative, start));
    assertEquals(Integer.MAX_VALUE, Schedule.week(maxIntOffset, start));
    assertEquals(Integer.MAX_VALUE, Schedule.week(LocalDate.MAX, LocalDate.MIN));
    assertEquals(Integer.MIN_VALUE, Schedule.week(LocalDate.MIN, LocalDate.MAX));

    Item recurring = item("1-20", 510, 610);
    recurring.title = "高等数学";
    recurring.day = 1;
    assertFalse(recurring.on(overflowPositive, start));
    assertFalse(recurring.on(overflowNegative, start));

    Item overflowDated = item("1-20", 510, 610);
    overflowDated.title = "极远日程";
    overflowDated.date = overflowPositive.toString();
    assertTrue(Schedule.conflicts(List.of(recurring, overflowDated), start).isEmpty());
  }

  @Test
  public void planPreviewRejectsOutOfRangeItemAndExcludedDates() {
    String[] outOfRange = {"+82316574-01-24", "+999999999-01-01", "1969-12-31", "2101-01-01"};
    for (String badDate : outOfRange) {
      Plan directPlan = new Plan();
      Item directItem = item("1-16", 510, 555);
      directItem.date = badDate;
      directPlan.items = List.of(directItem);
      assertThrows(
          "Expected direct plan rejection for date=" + badDate,
          IllegalArgumentException.class,
          () -> directPlan.preview(List.of(), term));

      Plan addPlan = new Plan();
      Plan.Operation addOp = new Plan.Operation();
      addOp.action = "add";
      addOp.item = item("1-16", 510, 555);
      addOp.item.date = badDate;
      addPlan.operations.add(addOp);
      assertThrows(
          "Expected add op rejection for date=" + badDate,
          IllegalArgumentException.class,
          () -> addPlan.preview(List.of(), term));

      Plan excludedPlan = new Plan();
      Item excludedItem = item("1-16", 510, 555);
      excludedItem.excludedDates.add(badDate);
      excludedPlan.items = List.of(excludedItem);
      assertThrows(
          "Expected excludedDates rejection for date=" + badDate,
          IllegalArgumentException.class,
          () -> excludedPlan.preview(List.of(), term));
    }
  }
}
