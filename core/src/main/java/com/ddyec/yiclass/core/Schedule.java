package com.ddyec.yiclass.core;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

public final class Schedule {
  public static final int[] STARTS = {510, 565, 650, 705, 840, 895, 960, 1015, 1140, 1195};
  public static final int[] ENDS = {555, 610, 695, 750, 885, 940, 1005, 1060, 1185, 1240};

  private Schedule() {}

  public static int week(LocalDate date, LocalDate start) {
    return (int) Math.floorDiv(ChronoUnit.DAYS.between(start, date), 7) + 1;
  }

  public static LocalDate parseTermMonday(String raw, int defaultYear) {
    if (raw == null || raw.trim().isEmpty()) {
      throw new IllegalArgumentException("请选择或输入首周日期（如 2026-09-03 或 09-03）");
    }
    String s =
        raw.trim()
            .replace('年', '-')
            .replace('月', '-')
            .replace("日", "")
            .replace('/', '-')
            .replace('.', '-')
            .replace('—', '-')
            .replace('–', '-');
    String[] parts = s.split("-");
    LocalDate date;
    if (parts.length == 3) {
      int y = Integer.parseInt(parts[0].trim());
      int m = Integer.parseInt(parts[1].trim());
      int d = Integer.parseInt(parts[2].trim());
      date = LocalDate.of(y, m, d);
    } else if (parts.length == 2) {
      int m = Integer.parseInt(parts[0].trim());
      int d = Integer.parseInt(parts[1].trim());
      date = LocalDate.of(defaultYear, m, d);
    } else {
      date = LocalDate.parse(s);
    }
    return date.with(DayOfWeek.MONDAY);
  }

  public static List<Item> on(Collection<Item> items, LocalDate d, LocalDate start) {
    List<Item> found = new ArrayList<>();
    for (Item i : items) if (i.on(d, start)) found.add(i);
    found.sort(Comparator.comparingInt(i -> i.start));
    return found;
  }

  public static boolean overlaps(Item a, Item b) {
    return a.start < b.end && b.start < a.end;
  }

  private static final class ConflictEntry {
    final Item item;
    final int index;
    final LocalDate date;
    final int weekMask;

    ConflictEntry(Item item, int index, LocalDate date, int weekMask) {
      this.item = item;
      this.index = index;
      this.date = date;
      this.weekMask = weekMask;
    }
  }

  public static List<String> conflicts(Collection<Item> items, LocalDate start) {
    @SuppressWarnings("unchecked")
    List<ConflictEntry>[] buckets = new List[7];
    int index = 0;
    for (Item item : items) {
      int originalIndex = index++;
      if (item.done) continue;
      if (!item.date.isEmpty()) {
        LocalDate parsedDate = LocalDate.parse(item.date);
        if (!item.excludedDates.isEmpty()
            && item.excludedDates.contains(parsedDate.toString())) {
          continue;
        }
        int day = parsedDate.getDayOfWeek().getValue();
        int w = week(parsedDate, start);
        int weekBit = (w >= 1 && w <= 30) ? (1 << w) : 0;
        List<ConflictEntry> bucket = buckets[day - 1];
        if (bucket == null) {
          bucket = new ArrayList<>();
          buckets[day - 1] = bucket;
        }
        bucket.add(new ConflictEntry(item, originalIndex, parsedDate, weekBit));
      } else {
        if (item.day < 1 || item.day > 7) continue;
        int mask = Weeks.parseMask(item.weeks);
        if (!item.excludedDates.isEmpty()) {
          for (String ex : item.excludedDates) {
            try {
              LocalDate exDate = LocalDate.parse(ex);
              if (exDate.getDayOfWeek().getValue() == item.day) {
                int w = week(exDate, start);
                if (w >= 1 && w <= 30) {
                  mask &= ~(1 << w);
                }
              }
            } catch (DateTimeParseException ignored) {
              // Matches Item.on which checks excludedDates.contains(d.toString()).
            }
          }
        }
        if (mask == 0) continue;
        List<ConflictEntry> bucket = buckets[item.day - 1];
        if (bucket == null) {
          bucket = new ArrayList<>();
          buckets[item.day - 1] = bucket;
        }
        bucket.add(new ConflictEntry(item, originalIndex, null, mask));
      }
    }

    boolean startIsMonday = start.getDayOfWeek() == DayOfWeek.MONDAY;
    Set<String> result = new LinkedHashSet<>();
    for (int day = 1; day <= 7; day++) {
      List<ConflictEntry> bucket = buckets[day - 1];
      if (bucket == null || bucket.size() < 2) continue;
      bucket.sort(
          (a, b) -> {
            int cmp = Integer.compare(a.item.start, b.item.start);
            return cmp != 0 ? cmp : Integer.compare(a.index, b.index);
          });
      int size = bucket.size();
      for (int i = 0; i < size; i++) {
        ConflictEntry a = bucket.get(i);
        for (int j = i + 1; j < size; j++) {
          ConflictEntry b = bucket.get(j);
          if (b.item.start >= a.item.end) break;
          if (a.item.start >= b.item.end) continue;
          LocalDate date = null;
          if (a.date != null && b.date != null) {
            if (a.date.equals(b.date)) date = a.date;
          } else if (a.date != null) {
            if ((b.weekMask & a.weekMask) != 0) date = a.date;
          } else if (b.date != null) {
            if ((a.weekMask & b.weekMask) != 0) date = b.date;
          } else if (startIsMonday) {
            int common = a.weekMask & b.weekMask;
            if (common != 0) {
              int w = Integer.numberOfTrailingZeros(common);
              LocalDate d = start.plusWeeks(w - 1).plusDays(day - 1);
              if (d.getDayOfWeek().getValue() == day) date = d;
            }
          }
          if (date != null) {
            Item first = a.index < b.index ? a.item : b.item;
            Item second = a.index < b.index ? b.item : a.item;
            result.add(date + "：" + first.title + " 与 " + second.title + " 时间冲突");
          }
        }
      }
    }
    return new ArrayList<>(result);
  }

  public static String time(int minute) {
    return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
  }

  public static int minute(String text) {
    if ("24:00".equals(text)) return 1440;
    LocalTime t = LocalTime.parse(text);
    return t.getHour() * 60 + t.getMinute();
  }

  public static Instant reminder(Item item, LocalDate date, ZoneId zone) {
    return date.atTime(LocalTime.MIDNIGHT.plusMinutes(item.start))
        .atZone(zone)
        .minusMinutes(item.reminder)
        .toInstant();
  }
}
