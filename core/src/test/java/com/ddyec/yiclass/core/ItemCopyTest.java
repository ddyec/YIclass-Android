package com.ddyec.yiclass.core;

import static org.junit.Assert.*;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class ItemCopyTest {

  @Test
  public void copyClonesAllFieldsAndIsolatesExcludedDates() {
    Item src = new Item();
    src.id = "item-42";
    src.title = "高等数学";
    src.location = "致明楼_201";
    src.teacher = "赵老师";
    src.notes = "携带计算器";
    src.type = "EVENT";
    src.weeks = "1-16单";
    src.date = "2026-09-14";
    src.day = 3;
    src.start = 600;
    src.end = 700;
    src.color = 4;
    src.reminder = 30;
    src.done = true;
    src.excludedDates = new HashSet<>(Set.of("2026-09-21", "2026-10-05"));

    Item cloned = src.copy();
    assertNotSame(src, cloned);
    assertEquals(src.id, cloned.id);
    assertEquals(src.title, cloned.title);
    assertEquals(src.location, cloned.location);
    assertEquals(src.teacher, cloned.teacher);
    assertEquals(src.notes, cloned.notes);
    assertEquals(src.type, cloned.type);
    assertEquals(src.weeks, cloned.weeks);
    assertEquals(src.date, cloned.date);
    assertEquals(src.day, cloned.day);
    assertEquals(src.start, cloned.start);
    assertEquals(src.end, cloned.end);
    assertEquals(src.color, cloned.color);
    assertEquals(src.reminder, cloned.reminder);
    assertEquals(src.done, cloned.done);
    assertEquals(src.excludedDates, cloned.excludedDates);
    assertNotSame(src.excludedDates, cloned.excludedDates);

    // Mutating the clone must not affect the source and vice versa
    cloned.title = "线性代数";
    cloned.done = false;
    cloned.excludedDates.add("2026-11-01");
    assertEquals("高等数学", src.title);
    assertTrue(src.done);
    assertFalse(src.excludedDates.contains("2026-11-01"));

    src.excludedDates.clear();
    assertEquals(3, cloned.excludedDates.size());
  }

  @Test
  public void copyHandlesNullExcludedDatesSafely() {
    Item src = new Item();
    src.excludedDates = null;

    Item cloned = src.copy();
    assertNotNull(cloned.excludedDates);
    assertTrue(cloned.excludedDates.isEmpty());
  }
}
