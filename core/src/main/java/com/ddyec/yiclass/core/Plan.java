package com.ddyec.yiclass.core;

import java.time.LocalDate;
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

  private static void syncDayFromDate(Item item) {
    if (item != null && item.date != null) {
      item.date = item.date.trim();
      if (!item.date.isEmpty()) {
        item.day = LocalDate.parse(item.date).getDayOfWeek().getValue();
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
    for (Operation op : operations) {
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
      if (existing == null) throw new IllegalArgumentException("未找到原课程（id=" + op.id + "），请核对课表中的课程 ID");
      op.id = existing.id;
      if (!"update".equals(op.action) && !"delete".equals(op.action))
        throw new IllegalArgumentException("未知操作：" + op.action);
      op.scopeDate = op.scopeDate.trim();
      boolean scoped = !op.scopeDate.isEmpty();
      if (scoped) {
        LocalDate date = LocalDate.parse(op.scopeDate);
        if (!existing.on(date, term)) throw new IllegalArgumentException("指定日期（" + op.scopeDate + "）没有《" + existing.title + "》这门课");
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
      Map<String, Item> oldByFp = new LinkedHashMap<>();
      for (Item i : before) oldByFp.put(i.fingerprint(), i);
      Map<String, Item> newByFp = new LinkedHashMap<>();
      for (Item i : after) newByFp.put(i.fingerprint(), i);
      for (Item i : after) {
        if (!oldByFp.containsKey(i.fingerprint())) {
          String when =
              i.date.isEmpty() ? days[Math.max(1, Math.min(7, i.day))] + " " + i.weeks : i.date;
          lines.add(
              "＋ 写入："
                  + i.title
                  + " · "
                  + when
                  + " "
                  + Schedule.time(i.start)
                  + "–"
                  + Schedule.time(i.end));
        }
      }
      for (Item i : before) {
        if (!newByFp.containsKey(i.fingerprint())) {
          lines.add("－ 移除：" + i.title + "（" + days[Math.max(1, Math.min(7, i.day))] + "）");
        }
      }
    }
    return lines;
  }
}
