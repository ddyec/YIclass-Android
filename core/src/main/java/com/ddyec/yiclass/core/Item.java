package com.ddyec.yiclass.core;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

public final class Item {
  public static final int MAX_ID_LENGTH = 128;
  public static final int MAX_TITLE_LENGTH = 160;
  public static final int MAX_LOCATION_LENGTH = 200;
  public static final int MAX_TEACHER_LENGTH = 120;
  public static final int MAX_NOTES_LENGTH = 2000;
  public static final int MAX_WEEKS_LENGTH = 128;
  public static final int MAX_EXCLUDED_DATES = 200;
  public static final int MIN_SUPPORTED_YEAR = Schedule.MIN_SUPPORTED_YEAR;
  public static final int MAX_SUPPORTED_YEAR = Schedule.MAX_SUPPORTED_YEAR;

  public String id;
  public String title = "", location = "", teacher = "", notes = "";
  public String type = "COURSE", weeks = "1-20", date = "";
  public int day = 1, start = 510, end = 555, color = 0, reminder = 15;
  public boolean done = false;
  public Set<String> excludedDates;
  private transient volatile String cachedWeeks;
  private transient int cachedWeekMask;

  public Item() {
    this.id = UUID.randomUUID().toString();
    this.excludedDates = new HashSet<>();
  }

  private Item(Item source) {
    this.id = source.id;
    this.title = source.title;
    this.location = source.location;
    this.teacher = source.teacher;
    this.notes = source.notes;
    this.type = source.type;
    this.weeks = source.weeks;
    this.date = source.date;
    this.day = source.day;
    this.start = source.start;
    this.end = source.end;
    this.color = source.color;
    this.reminder = source.reminder;
    this.done = source.done;
    this.excludedDates =
        source.excludedDates == null ? null : new HashSet<>(source.excludedDates);
    String srcCachedWeeks = source.cachedWeeks;
    if (srcCachedWeeks != null && srcCachedWeeks.equals(source.weeks)) {
      this.cachedWeekMask = source.cachedWeekMask;
      this.cachedWeeks = srcCachedWeeks;
    }
  }

  public Item copy() {
    return new Item(this);
  }

  public boolean contentEquals(Item other) {
    if (this == other) return true;
    if (other == null) return false;
    return day == other.day
        && start == other.start
        && end == other.end
        && color == other.color
        && reminder == other.reminder
        && done == other.done
        && Objects.equals(id, other.id)
        && Objects.equals(title, other.title)
        && Objects.equals(location, other.location)
        && Objects.equals(teacher, other.teacher)
        && Objects.equals(notes, other.notes)
        && Objects.equals(type, other.type)
        && Objects.equals(weeks, other.weeks)
        && Objects.equals(date, other.date)
        && Objects.equals(excludedDates, other.excludedDates);
  }

  public void sanitize() {
    title = cleanField(title);
    location = cleanField(location);
    teacher = cleanField(teacher);
    notes = cleanField(notes);
  }

  private static String cleanField(String value) {
    if (value == null || value.isEmpty()) return value;
    String cleaned = PdfTableParser.cleanSymbols(value);
    int len = cleaned.length();
    if (len == 0 || (cleaned.charAt(0) > ' ' && cleaned.charAt(len - 1) > ' ')) {
      return cleaned;
    }
    return cleaned.trim();
  }

  public static boolean isValidId(String id) {
    if (id == null || id.isEmpty() || id.length() > MAX_ID_LENGTH) return false;
    for (int i = 0; i < id.length(); i++) {
      char c = id.charAt(i);
      if (Character.isISOControl(c)
          || Character.isWhitespace(c)
          || c == '['
          || c == ']'
          || c == '<'
          || c == '>') {
        return false;
      }
    }
    return true;
  }

  public void validate() {
    sanitize();
    if (!isValidId(id))
      throw new IllegalArgumentException("课程 ID 无效或过长（最多" + MAX_ID_LENGTH + "字）");
    if (title == null || title.isEmpty() || title.length() > MAX_TITLE_LENGTH)
      throw new IllegalArgumentException("请填写课程或日程名称（最多" + MAX_TITLE_LENGTH + "字）");
    if (location == null || teacher == null || notes == null || excludedDates == null)
      throw new IllegalArgumentException("课程字段不完整");
    if (location.length() > MAX_LOCATION_LENGTH)
      throw new IllegalArgumentException("地点过长（最多" + MAX_LOCATION_LENGTH + "字）");
    if (teacher.length() > MAX_TEACHER_LENGTH)
      throw new IllegalArgumentException("教师名称过长（最多" + MAX_TEACHER_LENGTH + "字）");
    if (notes.length() > MAX_NOTES_LENGTH)
      throw new IllegalArgumentException("备注过长（最多" + MAX_NOTES_LENGTH + "字）");
    if (excludedDates.size() > MAX_EXCLUDED_DATES)
      throw new IllegalArgumentException("例外日期数量过多（最多" + MAX_EXCLUDED_DATES + "个）");
    if (!"COURSE".equals(type) && !"EVENT".equals(type))
      throw new IllegalArgumentException("未知日程类型");
    if (day < 1 || day > 7 || start < 0 || end > 1440 || start >= end)
      throw new IllegalArgumentException("请检查星期和起止时间");
    if (reminder < -1 || reminder > 1440)
      throw new IllegalArgumentException("提醒提前量应为0–1440分钟，-1为关闭");
    if (date == null || weeks == null) throw new IllegalArgumentException("日期或周次缺失");
    if (weeks.length() > MAX_WEEKS_LENGTH)
      throw new IllegalArgumentException("周次描述过长（最多" + MAX_WEEKS_LENGTH + "字）");
    if (!date.isEmpty()) validateIsoDate(date);
    else weekMask();
    if (!excludedDates.isEmpty()) {
      for (String d : excludedDates) {
        if (d == null) throw new IllegalArgumentException("例外日期不能为空");
        validateIsoDate(d);
      }
    }
  }

  public static boolean isSupportedYear(int year) {
    return Schedule.isSupportedYear(year);
  }

  private static void validateIsoDate(String value) {
    if (!isFastValidIsoDate(value)) {
      LocalDate parsed;
      try {
        parsed = LocalDate.parse(value);
      } catch (DateTimeParseException e) {
        throw new IllegalArgumentException("日期格式无效，请使用 YYYY-MM-DD");
      }
      if (!isSupportedYear(parsed.getYear())) {
        throw new IllegalArgumentException(
            "日期年份需在 " + MIN_SUPPORTED_YEAR + "–" + MAX_SUPPORTED_YEAR + " 年之间");
      }
    }
  }

  static boolean isFastValidIsoDate(String value) {
    if (value == null
        || value.length() != 10
        || value.charAt(4) != '-'
        || value.charAt(7) != '-') {
      return false;
    }
    int y0 = value.charAt(0) - '0';
    int y1 = value.charAt(1) - '0';
    int y2 = value.charAt(2) - '0';
    int y3 = value.charAt(3) - '0';
    int m0 = value.charAt(5) - '0';
    int m1 = value.charAt(6) - '0';
    int d0 = value.charAt(8) - '0';
    int d1 = value.charAt(9) - '0';
    if ((y0 | y1 | y2 | y3 | m0 | m1 | d0 | d1) < 0
        || y0 > 9
        || y1 > 9
        || y2 > 9
        || y3 > 9
        || m0 > 9
        || m1 > 9
        || d0 > 9
        || d1 > 9) {
      return false;
    }
    int year = y0 * 1000 + y1 * 100 + y2 * 10 + y3;
    if (!isSupportedYear(year)) {
      return false;
    }
    int month = m0 * 10 + m1;
    int dayOfMonth = d0 * 10 + d1;
    if (month < 1 || month > 12 || dayOfMonth < 1) {
      return false;
    }
    if (dayOfMonth <= 28) {
      return true;
    }
    if (month == 2) {
      return dayOfMonth == 29 && (year & 3) == 0 && (year % 100 != 0 || year % 400 == 0);
    }
    if (month == 4 || month == 6 || month == 9 || month == 11) {
      return dayOfMonth <= 30;
    }
    return dayOfMonth <= 31;
  }

  int weekMask() {
    String current = this.weeks;
    String cached = this.cachedWeeks;
    if (cached != null && (cached == current || cached.equals(current))) {
      return this.cachedWeekMask;
    }
    int mask = Weeks.parseMask(current);
    this.cachedWeekMask = mask;
    this.cachedWeeks = current;
    return mask;
  }

  public boolean on(LocalDate d, LocalDate termStart) {
    if (!excludedDates.isEmpty() && excludedDates.contains(d.toString())) return false;
    if (!date.isEmpty()) return date.equals(d.toString());
    if (d.getDayOfWeek().getValue() != day) return false;
    int week = Schedule.week(d, termStart);
    return week >= 1 && week <= 30 && (weekMask() & (1 << week)) != 0;
  }

  public String fingerprint() {
    return title
        + "|"
        + location
        + "|"
        + teacher
        + "|"
        + type
        + "|"
        + day
        + "|"
        + start
        + "|"
        + end
        + "|"
        + (date.isEmpty() ? Weeks.canonical(weeks) : "")
        + "|"
        + date;
  }
}
