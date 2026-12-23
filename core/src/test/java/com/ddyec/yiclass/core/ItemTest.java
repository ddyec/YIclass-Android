package com.ddyec.yiclass.core;

import static org.junit.Assert.*;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class ItemTest {
  @Test
  public void copyProducesIndependentCopyOfAllFields() {
    Item orig = new Item();
    orig.id = "item-42";
    orig.title = "高等数学";
    orig.location = "致明楼_201";
    orig.teacher = "赵老师";
    orig.notes = "携带计算器";
    orig.type = "EVENT";
    orig.weeks = "1-16(单)";
    orig.date = "2026-09-14";
    orig.day = 3;
    orig.start = 600;
    orig.end = 700;
    orig.color = 4;
    orig.reminder = 30;
    orig.done = true;
    orig.excludedDates = new HashSet<>(Set.of("2026-09-21", "2026-09-28"));

    Item cloned = orig.copy();
    assertNotSame(orig, cloned);
    assertEquals(orig.id, cloned.id);
    assertEquals(orig.title, cloned.title);
    assertEquals(orig.location, cloned.location);
    assertEquals(orig.teacher, cloned.teacher);
    assertEquals(orig.notes, cloned.notes);
    assertEquals(orig.type, cloned.type);
    assertEquals(orig.weeks, cloned.weeks);
    assertEquals(orig.date, cloned.date);
    assertEquals(orig.day, cloned.day);
    assertEquals(orig.start, cloned.start);
    assertEquals(orig.end, cloned.end);
    assertEquals(orig.color, cloned.color);
    assertEquals(orig.reminder, cloned.reminder);
    assertEquals(orig.done, cloned.done);
    assertEquals(orig.excludedDates, cloned.excludedDates);
    assertNotSame(orig.excludedDates, cloned.excludedDates);

    // Mutating original does not affect copy
    orig.title = "已修改";
    orig.done = false;
    orig.day = 5;
    orig.excludedDates.add("2026-10-05");
    assertEquals("高等数学", cloned.title);
    assertTrue(cloned.done);
    assertEquals(3, cloned.day);
    assertEquals(Set.of("2026-09-21", "2026-09-28"), cloned.excludedDates);

    // Null excludedDates is preserved so validate() can still reject it
    orig.excludedDates = null;
    assertNull(orig.copy().excludedDates);
  }

  @Test
  public void contentEqualsComparesAllPersistedFields() {
    Item base = new Item();
    base.id = "item-1";
    base.title = "高等数学";
    base.location = "致明楼_201";
    base.teacher = "赵老师";
    base.notes = "携带计算器";
    base.type = "COURSE";
    base.weeks = "1-16";
    base.date = "";
    base.day = 2;
    base.start = 510;
    base.end = 610;
    base.color = 3;
    base.reminder = 15;
    base.done = false;
    base.excludedDates = new HashSet<>(Set.of("2026-09-15", "2026-09-22"));

    assertTrue(base.contentEquals(base));
    assertFalse(base.contentEquals(null));
    assertTrue(base.contentEquals(base.copy()));

    Item diffId = base.copy();
    diffId.id = "item-2";
    assertFalse(base.contentEquals(diffId));

    Item diffTitle = base.copy();
    diffTitle.title = "线性代数";
    assertFalse(base.contentEquals(diffTitle));

    Item diffLocation = base.copy();
    diffLocation.location = "博知楼_101";
    assertFalse(base.contentEquals(diffLocation));

    Item diffTeacher = base.copy();
    diffTeacher.teacher = "钱老师";
    assertFalse(base.contentEquals(diffTeacher));

    Item diffNotes = base.copy();
    diffNotes.notes = "";
    assertFalse(base.contentEquals(diffNotes));

    Item diffType = base.copy();
    diffType.type = "EVENT";
    assertFalse(base.contentEquals(diffType));

    Item diffWeeks = base.copy();
    diffWeeks.weeks = "1-18";
    assertFalse(base.contentEquals(diffWeeks));

    Item diffDate = base.copy();
    diffDate.date = "2026-09-15";
    assertFalse(base.contentEquals(diffDate));

    Item diffDay = base.copy();
    diffDay.day = 4;
    assertFalse(base.contentEquals(diffDay));

    Item diffStart = base.copy();
    diffStart.start = 520;
    assertFalse(base.contentEquals(diffStart));

    Item diffEnd = base.copy();
    diffEnd.end = 620;
    assertFalse(base.contentEquals(diffEnd));

    Item diffColor = base.copy();
    diffColor.color = 5;
    assertFalse(base.contentEquals(diffColor));

    Item diffReminder = base.copy();
    diffReminder.reminder = 30;
    assertFalse(base.contentEquals(diffReminder));

    Item diffDone = base.copy();
    diffDone.done = true;
    assertFalse(base.contentEquals(diffDone));

    Item diffExcluded = base.copy();
    diffExcluded.excludedDates.add("2026-09-29");
    assertFalse(base.contentEquals(diffExcluded));

    Item nullExcluded = base.copy();
    nullExcluded.excludedDates = null;
    assertFalse(base.contentEquals(nullExcluded));
  }

  @Test
  public void validateAcceptsStandardUuidAndNormalBackupIds() {
    String[] validIds = {
      "550e8400-e29b-41d4-a716-446655440000",
      "course-1",
      "item_42",
      "pdf.import:1",
      "A".repeat(Item.MAX_ID_LENGTH)
    };
    for (String validId : validIds) {
      Item item = new Item();
      item.id = validId;
      item.title = "高等数学";
      item.validate();
      assertEquals(validId, item.id);
    }
  }

  @Test
  public void validateRejectsControlCharsWhitespaceAndBracketsInId() {
    String[] invalidIds = {
      null,
      "",
      "   ",
      "course-1\nPROMPT_BOUNDARY_MARKER",
      "course-1]\n\nPROMPT_BOUNDARY_MARKER",
      "course-1\r\nnext",
      "course-1\tindented",
      "course 1",
      " course-1",
      "course-1\u0000null",
      "course-[1]",
      "course-1]",
      "<untrusted_schedule>",
      "course>1",
      "A".repeat(Item.MAX_ID_LENGTH + 1)
    };
    for (String badId : invalidIds) {
      Item item = new Item();
      item.id = badId;
      item.title = "高等数学";
      try {
        item.validate();
        fail("Expected IllegalArgumentException for id=" + badId);
      } catch (IllegalArgumentException expected) {
        // expected
      }
    }
  }
}
