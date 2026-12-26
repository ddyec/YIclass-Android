package com.ddyec.yiclass.core;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

public final class Plan {
  public String message = "";
  public List<Operation> operations = new ArrayList<>();
  public List<Item> items = null;

  public static final class Operation {
    public String action = "", id = "", scopeDate = "";
    public Item item;
  }

  public boolean isDestructiveClear(List<Item> current) {
    if (items == null || (operations != null && !operations.isEmpty())) return false;
    if (current == null || current.isEmpty()) return false;
    for (Item raw : items) {
      if (raw != null) return false;
    }
    return true;
  }

  public List<Item> preview(List<Item> current, LocalDate term) {
    return preview(current, term, false);
  }

  private static LocalDate parseIsoDate(String value) {
    try {
      return LocalDate.parse(value);
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException("日期格式无效，请使用 YYYY-MM-DD");
    }
  }

  private static void syncDayFromDate(Item item) {
    if (item != null && item.date != null) {
      item.date = item.date.trim();
      if (!item.date.isEmpty()) {
        item.day = parseIsoDate(item.date).getDayOfWeek().getValue();
      }
    }
  }

  private static Item resolveExisting(
      String rawId, List<Item> originalOrder, Map<String, Item> byId) {
    if (rawId == null) return null;
    Item direct = byId.get(rawId);
    if (direct != null) return direct;
    String trimmed = rawId.trim();
    if (trimmed.isEmpty()) return null;
    Item byTrimmed = byId.get(trimmed);
    if (byTrimmed != null) return byTrimmed;
    if (trimmed.startsWith("#") && trimmed.length() > 1 && originalOrder != null) {
      try {
        int idx = Integer.parseInt(trimmed.substring(1)) - 1;
        if (idx >= 0 && idx < originalOrder.size()) {
          Item orig = originalOrder.get(idx);
          if (orig != null && orig.id != null) {
            return byId.get(orig.id);
          }
        }
      } catch (NumberFormatException ignored) {
      }
    }
    return null;
  }

  public List<Item> preview(List<Item> current, LocalDate term, boolean allowClear) {
    if (items != null && (operations == null || operations.isEmpty())) {
      if (items.size() > 5000) throw new IllegalArgumentException("课程数量超过上限");
      List<Item> direct = new ArrayList<>(items.size());
      Set<String> ids = new HashSet<>(Math.max(16, items.size() * 4 / 3 + 1));
      for (Item raw : items) {
        if (raw == null) continue;
        Item copy = raw.copy();
        if (copy.id == null || copy.id.trim().isEmpty() || !ids.add(copy.id)) {
          copy.id = UUID.randomUUID().toString();
          ids.add(copy.id);
        }
        if (copy.excludedDates == null) copy.excludedDates = new HashSet<>();
        if (copy.location == null) copy.location = "";
        if (copy.teacher == null) copy.teacher = "";
        if (copy.notes == null) copy.notes = "";
        if (copy.type == null || copy.type.isEmpty()) copy.type = "COURSE";
        if (copy.weeks == null || copy.weeks.isEmpty()) copy.weeks = "1-16";
        if (copy.date == null) copy.date = "";
        syncDayFromDate(copy);
        copy.validate();
        direct.add(copy);
      }
      if (!allowClear && direct.isEmpty() && current != null && !current.isEmpty()) {
        throw new IllegalArgumentException("AI 返回了空课表，已阻止自动清空现有安排");
      }
      return direct;
    }

    if (operations == null) operations = new ArrayList<>();
    if (operations.size() > 100) throw new IllegalArgumentException("一次最多修改100项");
    LinkedHashMap<String, Item> byId =
        new LinkedHashMap<>(Math.max(16, current.size() * 4 / 3 + 1));
    for (Item i : current) {
      Item copy = i.copy();
      if (copy.id == null || copy.id.trim().isEmpty()) {
        copy.validate();
      }
      if (byId.putIfAbsent(copy.id, copy) != null) {
        throw new IllegalArgumentException("重复课程 ID");
      }
    }
    for (int opIndex = 0; opIndex < operations.size(); opIndex++) {
      Operation op = operations.get(opIndex);
      if (op == null) continue;
      if (op.scopeDate == null) op.scopeDate = "";
      if ("add".equals(op.action)) {
        if (op.item == null) throw new IllegalArgumentException("缺少课程内容");
        Item copy = op.item.copy();
        copy.id = UUID.randomUUID().toString();
        if (copy.excludedDates == null) copy.excludedDates = new HashSet<>();
        if (copy.location == null) copy.location = "";
        if (copy.teacher == null) copy.teacher = "";
        if (copy.notes == null) copy.notes = "";
        if (copy.type == null || copy.type.isEmpty()) copy.type = "COURSE";
        if (copy.weeks == null || copy.weeks.isEmpty()) copy.weeks = "1-16";
        if (copy.date == null) copy.date = "";
        syncDayFromDate(copy);
        copy.validate();
        if (byId.put(copy.id, copy) != null) throw new IllegalArgumentException("重复课程 ID");
        continue;
      }
      Item existing = resolveExisting(op.id, current, byId);
      if (existing == null)
        throw new IllegalArgumentException(
            "operations[" + opIndex + "] 未找到原课程，请核对课表中的精确 id 或 #序号");
      op.id = existing.id;
      if (!"update".equals(op.action) && !"delete".equals(op.action))
        throw new IllegalArgumentException(
            "operations[" + opIndex + "] 的 action 无效，仅支持 add、update、delete");
      op.scopeDate = op.scopeDate.trim();
      boolean scoped = !op.scopeDate.isEmpty();
      if (scoped) {
        LocalDate date = parseIsoDate(op.scopeDate);
        if (!existing.on(date, term))
          throw new IllegalArgumentException(
              "operations[" + opIndex + "] 指定的日期（" + date + "）没有该课程");
      }
      boolean single = scoped && existing.date.isEmpty();
      if (single) existing.excludedDates.add(op.scopeDate);
      else byId.remove(existing.id);
      if ("update".equals(op.action)) {
        if (op.item == null) throw new IllegalArgumentException("缺少修改内容");
        Item copy = op.item.copy();
        copy.id = single ? UUID.randomUUID().toString() : existing.id;
        if (copy.excludedDates == null) copy.excludedDates = new HashSet<>();
        if (copy.title == null || copy.title.isEmpty()) copy.title = existing.title;
        if (copy.location == null || copy.location.isEmpty()) copy.location = existing.location;
        if (copy.teacher == null || copy.teacher.isEmpty()) copy.teacher = existing.teacher;
        if (copy.notes == null || copy.notes.isEmpty()) copy.notes = existing.notes;
        if (copy.type == null || copy.type.isEmpty()) copy.type = existing.type;
        if (copy.weeks == null || copy.weeks.isEmpty()) copy.weeks = existing.weeks;
        if (copy.date == null) copy.date = "";
        if (copy.color == 0 && existing.color != 0) copy.color = existing.color;
        if (single && copy.date.isEmpty()) copy.date = op.scopeDate;
        if (single) copy.excludedDates = new HashSet<>();
        if (!single) copy.excludedDates.addAll(existing.excludedDates);
        syncDayFromDate(copy);
        copy.validate();
        if (byId.put(copy.id, copy) != null) throw new IllegalArgumentException("重复课程 ID");
      }
    }
    List<Item> next = new ArrayList<>(byId.size());
    for (Item i : byId.values()) {
      i.validate();
      next.add(i);
    }
    return next;
  }

  public List<String> summarize(List<Item> before, List<Item> after) {
    List<String> lines = new ArrayList<>();
    String[] days = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    if (operations != null && !operations.isEmpty()) {
      Map<String, Item> beforeById = null;
      for (Operation op : operations) {
        if (op == null) continue;
        String scope = op.scopeDate == null || op.scopeDate.isEmpty() ? "" : "（仅 " + op.scopeDate + "）";
        if ("add".equals(op.action) && op.item != null) {
          String when =
              op.item.date != null && !op.item.date.isEmpty()
                  ? op.item.date
                  : days[Math.max(1, Math.min(7, op.item.day))] + " " + op.item.weeks;
          lines.add(
              "＋ 新增："
                  + op.item.title
                  + " · "
                  + when
                  + " "
                  + Schedule.time(op.item.start)
                  + "–"
                  + Schedule.time(op.item.end)
                  + (op.item.location == null || op.item.location.isEmpty()
                      ? ""
                      : " · " + op.item.location));
        } else if ("delete".equals(op.action)) {
          if (beforeById == null) {
            beforeById =
                new HashMap<>(before == null ? 16 : Math.max(16, before.size() * 4 / 3 + 1));
            if (before != null) {
              for (Item i : before) {
                if (i != null && i.id != null) beforeById.putIfAbsent(i.id, i);
              }
            }
          }
          Item old = op.id == null ? null : beforeById.get(op.id);
          String name = old != null ? old.title : (op.item != null ? op.item.title : op.id);
          lines.add("－ 删除：" + name + scope);
        } else if ("update".equals(op.action) && op.item != null) {
          String when =
              op.item.date != null && !op.item.date.isEmpty()
                  ? op.item.date
                  : days[Math.max(1, Math.min(7, op.item.day))] + " " + op.item.weeks;
          lines.add(
              "✎ 修改："
                  + op.item.title
                  + scope
                  + " → "
                  + when
                  + " "
                  + Schedule.time(op.item.start)
                  + "–"
                  + Schedule.time(op.item.end)
                  + (op.item.location == null || op.item.location.isEmpty()
                      ? ""
                      : " · " + op.item.location));
        }
      }
      return lines;
    }

    if (items != null) {
      return summarizeContentDiff(before, after);
    }
    return lines;
  }

  public static List<String> summarizeContentDiff(List<Item> before, List<Item> after) {
    List<String> lines = new ArrayList<>();
    String[] days = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    List<Item> beforeList = before == null ? Collections.emptyList() : before;
    List<Item> afterList = after == null ? Collections.emptyList() : after;

    Map<String, Item> beforeById =
        new LinkedHashMap<>(Math.max(16, beforeList.size() * 4 / 3 + 1));
    List<Item> unmatchedBefore = new ArrayList<>();
    for (Item item : beforeList) {
      if (item == null) continue;
      if (item.id != null && !item.id.trim().isEmpty() && !beforeById.containsKey(item.id)) {
        beforeById.put(item.id, item);
      } else {
        unmatchedBefore.add(item);
      }
    }

    List<Item> unmatchedAfter = new ArrayList<>();
    for (Item item : afterList) {
      if (item == null) continue;
      if (item.id != null && !item.id.trim().isEmpty()) {
        Item oldItem = beforeById.remove(item.id);
        if (oldItem != null) {
          if (!oldItem.contentEquals(item)) {
            lines.add(formatModifiedLine(oldItem, item, days));
          }
          continue;
        }
      }
      unmatchedAfter.add(item);
    }
    unmatchedBefore.addAll(beforeById.values());

    if (unmatchedBefore.isEmpty() && unmatchedAfter.isEmpty()) {
      return lines;
    }

    Map<ContentKey, Integer> beforeCounts =
        new HashMap<>(Math.max(16, unmatchedBefore.size() * 4 / 3 + 1));
    for (Item item : unmatchedBefore) {
      ContentKey key = new ContentKey(item);
      beforeCounts.put(key, beforeCounts.getOrDefault(key, 0) + 1);
    }

    Map<ContentKey, Integer> afterCounts =
        new HashMap<>(Math.max(16, unmatchedAfter.size() * 4 / 3 + 1));
    for (Item item : unmatchedAfter) {
      ContentKey key = new ContentKey(item);
      afterCounts.put(key, afterCounts.getOrDefault(key, 0) + 1);
      int remainingBefore = beforeCounts.getOrDefault(key, 0);
      if (remainingBefore > 0) {
        beforeCounts.put(key, remainingBefore - 1);
      } else {
        String date = item.date == null ? "" : item.date;
        String weeks = item.weeks == null ? "" : item.weeks;
        String when =
            date.isEmpty() ? days[Math.max(1, Math.min(7, item.day))] + " " + weeks : date;
        lines.add(
            "＋ 写入："
                + safeText(item.title)
                + " · "
                + when
                + " "
                + Schedule.time(item.start)
                + "–"
                + Schedule.time(item.end));
      }
    }

    for (Item item : unmatchedBefore) {
      ContentKey key = new ContentKey(item);
      int remainingAfter = afterCounts.getOrDefault(key, 0);
      if (remainingAfter > 0) {
        afterCounts.put(key, remainingAfter - 1);
      } else {
        lines.add(
            "－ 移除："
                + safeText(item.title)
                + "（"
                + days[Math.max(1, Math.min(7, item.day))]
                + "）");
      }
    }
    return lines;
  }

  private static String formatModifiedLine(Item oldItem, Item newItem, String[] days) {
    List<String> changes = new ArrayList<>();
    if (!Objects.equals(oldItem.title, newItem.title)) {
      changes.add("名称：" + safeText(oldItem.title) + " → " + safeText(newItem.title));
    }
    if (!Objects.equals(oldItem.type, newItem.type)) {
      changes.add("类型：" + formatType(oldItem.type) + " → " + formatType(newItem.type));
    }
    if (!Objects.equals(oldItem.date, newItem.date)) {
      changes.add(
          "日期："
              + formatOptional(oldItem.date, "按周重复")
              + " → "
              + formatOptional(newItem.date, "按周重复"));
    }
    if (oldItem.day != newItem.day) {
      changes.add(
          "星期："
              + days[Math.max(1, Math.min(7, oldItem.day))]
              + " → "
              + days[Math.max(1, Math.min(7, newItem.day))]);
    }
    if (!Objects.equals(oldItem.weeks, newItem.weeks)) {
      changes.add(
          "周次：" + formatOptional(oldItem.weeks, "无") + " → " + formatOptional(newItem.weeks, "无"));
    }
    if (oldItem.start != newItem.start || oldItem.end != newItem.end) {
      changes.add(
          "时间："
              + Schedule.time(oldItem.start)
              + "–"
              + Schedule.time(oldItem.end)
              + " → "
              + Schedule.time(newItem.start)
              + "–"
              + Schedule.time(newItem.end));
    }
    if (!Objects.equals(oldItem.location, newItem.location)) {
      changes.add(
          "地点："
              + formatOptional(oldItem.location, "无")
              + " → "
              + formatOptional(newItem.location, "无"));
    }
    if (!Objects.equals(oldItem.teacher, newItem.teacher)) {
      changes.add(
          "教师："
              + formatOptional(oldItem.teacher, "无")
              + " → "
              + formatOptional(newItem.teacher, "无"));
    }
    if (oldItem.reminder != newItem.reminder) {
      changes.add(
          "提醒：" + formatReminder(oldItem.reminder) + " → " + formatReminder(newItem.reminder));
    }
    if (oldItem.done != newItem.done) {
      changes.add("状态：" + (oldItem.done ? "已完成" : "未完成") + " → " + (newItem.done ? "已完成" : "未完成"));
    }
    if (!Objects.equals(oldItem.notes, newItem.notes)) {
      String oldPreview = formatNotesPreview(oldItem.notes);
      String newPreview = formatNotesPreview(newItem.notes);
      if (oldPreview.equals(newPreview)) {
        changes.add("备注：已修改");
      } else {
        changes.add("备注：" + oldPreview + " → " + newPreview);
      }
    }
    if (oldItem.color != newItem.color) {
      changes.add("颜色：" + oldItem.color + " → " + newItem.color);
    }
    if (!Objects.equals(oldItem.excludedDates, newItem.excludedDates)) {
      changes.add("例外日期：" + formatExcludedDatesDiff(oldItem.excludedDates, newItem.excludedDates));
    }
    if (changes.isEmpty()) {
      changes.add("内容已更新");
    }
    String displayName =
        oldItem.title != null && !oldItem.title.isEmpty() ? oldItem.title : safeText(newItem.title);
    return "✎ 修改：" + displayName + " · " + String.join("，", changes);
  }

  private static String safeText(String value) {
    return value == null ? "" : value;
  }

  private static String formatOptional(String value, String emptyLabel) {
    return value == null || value.isEmpty() ? emptyLabel : value;
  }

  private static String formatType(String type) {
    if ("COURSE".equals(type)) return "课程";
    if ("EVENT".equals(type)) return "日程";
    return formatOptional(type, "未指定");
  }

  private static String formatReminder(int minutes) {
    if (minutes < 0) return "关闭";
    if (minutes == 0) return "准时";
    return "提前" + minutes + "分钟";
  }

  private static String formatNotesPreview(String notes) {
    if (notes == null || notes.isEmpty()) return "无";
    String singleLine = notes.replace('\r', ' ').replace('\n', ' ').trim();
    if (singleLine.isEmpty()) return "空白";
    int maxChars = 20;
    if (singleLine.length() <= maxChars) return singleLine;
    return singleLine.substring(0, maxChars) + "…";
  }

  private static String formatExcludedDatesDiff(Set<String> before, Set<String> after) {
    Set<String> oldSet = before == null ? Collections.emptySet() : before;
    Set<String> newSet = after == null ? Collections.emptySet() : after;
    List<String> added = new ArrayList<>();
    for (String d : newSet) {
      if (!oldSet.contains(d)) added.add(d);
    }
    List<String> removed = new ArrayList<>();
    for (String d : oldSet) {
      if (!newSet.contains(d)) removed.add(d);
    }
    Collections.sort(added);
    Collections.sort(removed);
    List<String> parts = new ArrayList<>(2);
    if (!added.isEmpty()) {
      parts.add("新增 " + formatDateList(added));
    }
    if (!removed.isEmpty()) {
      parts.add("移除 " + formatDateList(removed));
    }
    return parts.isEmpty() ? "已更新" : String.join(" / ", parts);
  }

  private static String formatDateList(List<String> dates) {
    int limit = 3;
    if (dates.size() <= limit) {
      return String.join("、", dates);
    }
    return String.join("、", dates.subList(0, limit)) + " 等" + dates.size() + "天";
  }

  private static final class ContentKey {
    final int day, start, end, color, reminder;
    final boolean done;
    final String title, location, teacher, notes, type, weeks, date;
    final Set<String> excludedDates;

    ContentKey(Item item) {
      this.day = item.day;
      this.start = item.start;
      this.end = item.end;
      this.color = item.color;
      this.reminder = item.reminder;
      this.done = item.done;
      this.title = item.title;
      this.location = item.location;
      this.teacher = item.teacher;
      this.notes = item.notes;
      this.type = item.type;
      this.weeks = item.weeks;
      this.date = item.date;
      this.excludedDates =
          item.excludedDates == null ? null : new HashSet<>(item.excludedDates);
    }

    @Override
    public boolean equals(Object o) {
      if (this == o) return true;
      if (!(o instanceof ContentKey)) return false;
      ContentKey that = (ContentKey) o;
      return day == that.day
          && start == that.start
          && end == that.end
          && color == that.color
          && reminder == that.reminder
          && done == that.done
          && Objects.equals(title, that.title)
          && Objects.equals(location, that.location)
          && Objects.equals(teacher, that.teacher)
          && Objects.equals(notes, that.notes)
          && Objects.equals(type, that.type)
          && Objects.equals(weeks, that.weeks)
          && Objects.equals(date, that.date)
          && Objects.equals(excludedDates, that.excludedDates);
    }

    @Override
    public int hashCode() {
      return Objects.hash(
          day,
          start,
          end,
          color,
          reminder,
          done,
          title,
          location,
          teacher,
          notes,
          type,
          weeks,
          date,
          excludedDates);
    }
  }
}
