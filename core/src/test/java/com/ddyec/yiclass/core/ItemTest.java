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
}
