package com.ddyec.yiclass.core;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

public final class Schedule {
  public static final int MIN_SUPPORTED_YEAR = 1970;
  public static final int MAX_SUPPORTED_YEAR = 2100;
  public static final int[] STARTS = {510, 565, 650, 705, 840, 895, 960, 1015, 1140, 1195};
  public static final int[] ENDS = {555, 610, 695, 750, 885, 940, 1005, 1060, 1185, 1240};

  private Schedule() {}

  public static boolean isSupportedYear(int year) {
    return year >= MIN_SUPPORTED_YEAR && year <= MAX_SUPPORTED_YEAR;
  }

  public static int week(LocalDate date, LocalDate start) {
    long weeks = Math.floorDiv(ChronoUnit.DAYS.between(start, date), 7) + 1;
    if (weeks > Integer.MAX_VALUE) return Integer.MAX_VALUE;
    if (weeks < Integer.MIN_VALUE) return Integer.MIN_VALUE;
    return (int) weeks;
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
    if (!isSupportedYear(date.getYear())) {
      throw new IllegalArgumentException(
          "首周日期年份需在 " + MIN_SUPPORTED_YEAR + "–" + MAX_SUPPORTED_YEAR + " 年之间");
    }
    LocalDate monday = date.with(DayOfWeek.MONDAY);
    if (!isSupportedYear(monday.getYear())) {
      throw new IllegalArgumentException(
          "首周日期年份需在 " + MIN_SUPPORTED_YEAR + "–" + MAX_SUPPORTED_YEAR + " 年之间");
    }
    return monday;
  }

  public static List<Item> on(Collection<Item> items, LocalDate d, LocalDate start) {
    List<Item> found = new ArrayList<>();
    for (Item i : items) if (i.on(d, start)) found.add(i);
    found.sort(Comparator.comparingInt(i -> i.start));
    return found;
  }

  public static List<List<Item>> onRange(
      Collection<Item> items, LocalDate startDate, int dayCount, LocalDate termStart) {
    if (dayCount < 0) throw new IllegalArgumentException("dayCount must be >= 0");
    if (dayCount == 0) return Collections.emptyList();
    List<List<Item>> result = new ArrayList<>(dayCount);
    for (int d = 0; d < dayCount; d++) {
      result.add(new ArrayList<>());
    }
    if (items == null || items.isEmpty()) return result;

    String[] isoDates = new String[dayCount];
    int[] weekBits = new int[dayCount];
    Map<String, Integer> dateIndex = dayCount > 7 ? new HashMap<>(dayCount * 2) : null;
    int startDow = startDate.getDayOfWeek().getValue();
    for (int d = 0; d < dayCount; d++) {
      LocalDate date = startDate.plusDays(d);
      String iso = date.toString();
      isoDates[d] = iso;
      int w = week(date, termStart);
      weekBits[d] = (w >= 1 && w <= 30) ? (1 << w) : 0;
      if (dateIndex != null) {
        dateIndex.put(iso, d);
      }
    }

    for (Item item : items) {
      String dateStr = item.date;
      if (dateStr != null && !dateStr.isEmpty()) {
        int matchedDay = -1;
        if (dateIndex != null) {
          Integer idx = dateIndex.get(dateStr);
          if (idx != null) matchedDay = idx;
        } else {
          for (int d = 0; d < dayCount; d++) {
            if (dateStr.equals(isoDates[d])) {
              matchedDay = d;
              break;
            }
          }
        }
        if (matchedDay >= 0
            && (item.excludedDates == null
                || item.excludedDates.isEmpty()
                || !item.excludedDates.contains(isoDates[matchedDay]))) {
          result.get(matchedDay).add(item);
        }
        continue;
      }
      int itemDay = item.day;
      if (itemDay < 1 || itemDay > 7) continue;
      int offset = itemDay - startDow;
      if (offset < 0) offset += 7;
      for (int d = offset; d < dayCount; d += 7) {
        int bit = weekBits[d];
        if (bit == 0) continue;
        if (item.excludedDates != null
            && !item.excludedDates.isEmpty()
            && item.excludedDates.contains(isoDates[d])) {
          continue;
        }
        if ((item.weekMask() & bit) != 0) {
          result.get(d).add(item);
        }
      }
    }

    Comparator<Item> byStart = Comparator.comparingInt(i -> i.start);
    for (int d = 0; d < dayCount; d++) {
      List<Item> dayList = result.get(d);
      if (dayList.size() > 1) {
        dayList.sort(byStart);
      }
    }
    return result;
  }

  public static boolean overlaps(Item a, Item b) {
    return a.start < b.end && b.start < a.end;
  }

  public static final int MAX_CONFLICTS = 100;

  private static final class ConflictEntry {
    final Item item;
    final int index;
    final int day;
    final int start;
    final int end;
    final LocalDate exactDate;
    final String dateStr;
    final int exactWeek;
    final int weekMask;
    final Set<String> excludedDates;

    ConflictEntry(
        Item item,
        int index,
        int day,
        LocalDate exactDate,
        String dateStr,
        int exactWeek,
        int weekMask) {
      this.item = item;
      this.index = index;
      this.day = day;
      this.start = item.start;
      this.end = item.end;
      this.exactDate = exactDate;
      this.dateStr = dateStr;
      this.exactWeek = exactWeek;
      this.weekMask = weekMask;
      this.excludedDates = item.excludedDates;
    }

    boolean isExcluded(String d) {
      return excludedDates != null && !excludedDates.isEmpty() && excludedDates.contains(d);
    }
  }

  public static List<String> conflicts(Collection<Item> items, LocalDate start) {
    return conflicts(items, start, MAX_CONFLICTS);
  }

  public static List<String> conflicts(Collection<Item> items, LocalDate start, int maxConflicts) {
    if (items == null || items.isEmpty() || maxConflicts <= 0) return Collections.emptyList();
    @SuppressWarnings("unchecked")
    List<ConflictEntry>[] byDay = new List[8];
    int idx = 0;
    for (Item item : items) {
      int currentIdx = idx++;
      if (item == null || item.done) continue;
      String dateStr = item.date == null ? "" : item.date;
      ConflictEntry entry;
      if (!dateStr.isEmpty()) {
        if (item.excludedDates != null && item.excludedDates.contains(dateStr)) continue;
        LocalDate exactDate = LocalDate.parse(dateStr);
        int day = exactDate.getDayOfWeek().getValue();
        int exactWeek = week(exactDate, start);
        entry = new ConflictEntry(item, currentIdx, day, exactDate, dateStr, exactWeek, 0);
      } else {
        if (item.day < 1 || item.day > 7) continue;
        int weekMask = item.weekMask();
        entry = new ConflictEntry(item, currentIdx, item.day, null, "", 0, weekMask);
      }
      List<ConflictEntry> bucket = byDay[entry.day];
      if (bucket == null) {
        bucket = new ArrayList<>();
        byDay[entry.day] = bucket;
      }
      bucket.add(entry);
    }

    Set<String> result = new LinkedHashSet<>();
    int detectedPairs = 0;
    int maxDetectedPairs = maxConflicts > Integer.MAX_VALUE / 10 ? Integer.MAX_VALUE : maxConflicts * 10;
    Comparator<ConflictEntry> byStartThenIndex =
        (a, b) -> {
          int cmp = Integer.compare(a.start, b.start);
          return cmp != 0 ? cmp : Integer.compare(a.index, b.index);
        };

    for (int d = 1; d <= 7; d++) {
      List<ConflictEntry> bucket = byDay[d];
      if (bucket == null || bucket.size() < 2) continue;
      bucket.sort(byStartThenIndex);
      int size = bucket.size();
      for (int i = 0; i < size; i++) {
        ConflictEntry a = bucket.get(i);
        for (int j = i + 1; j < size; j++) {
          ConflictEntry b = bucket.get(j);
          if (b.start >= a.end) break;
          LocalDate conflictDate = findFirstConflictDate(a, b, start);
          if (conflictDate != null) {
            result.add(conflictDate + "：" + a.item.title + " 与 " + b.item.title + " 时间冲突");
            detectedPairs++;
            if (result.size() >= maxConflicts || detectedPairs >= maxDetectedPairs) {
              return new ArrayList<>(result);
            }
          }
        }
      }
    }
    return new ArrayList<>(result);
  }

  private static LocalDate findFirstConflictDate(
      ConflictEntry a, ConflictEntry b, LocalDate start) {
    if (a.exactDate != null && b.exactDate != null) {
      return a.exactDate.equals(b.exactDate) ? a.exactDate : null;
    }
    if (a.exactDate != null) {
      return a.exactWeek >= 1
              && a.exactWeek <= 30
              && (b.weekMask & (1 << a.exactWeek)) != 0
              && !b.isExcluded(a.dateStr)
          ? a.exactDate
          : null;
    }
    if (b.exactDate != null) {
      return b.exactWeek >= 1
              && b.exactWeek <= 30
              && (a.weekMask & (1 << b.exactWeek)) != 0
              && !a.isExcluded(b.dateStr)
          ? b.exactDate
          : null;
    }
    int commonMask = a.weekMask & b.weekMask;
    while (commonMask != 0) {
      int w = Integer.numberOfTrailingZeros(commonMask);
      commonMask &= commonMask - 1;
      LocalDate date = start.plusWeeks(w - 1).plusDays(a.day - 1);
      if ((a.excludedDates == null || a.excludedDates.isEmpty())
          && (b.excludedDates == null || b.excludedDates.isEmpty())) {
        return date;
      }
      String ds = date.toString();
      if (!a.isExcluded(ds) && !b.isExcluded(ds)) {
        return date;
      }
    }
    return null;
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
