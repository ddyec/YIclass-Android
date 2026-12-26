package com.ddyec.yiclass.widget;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import com.ddyec.yiclass.R;
import com.ddyec.yiclass.core.*;
import com.ddyec.yiclass.data.*;
import com.ddyec.yiclass.ui.MainActivity;
import java.time.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class AgendaWidget extends AppWidgetProvider {
  private static final Executor DEFAULT_EXECUTOR =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "agenda-widget");
            t.setDaemon(true);
            return t;
          });
  static volatile Executor widgetExecutor = DEFAULT_EXECUTOR;
  static volatile Runnable onAsyncFinallyForTest;
  static volatile Runnable onRefreshAllForTest;

  static void resetExecutorForTest() {
    widgetExecutor = DEFAULT_EXECUTOR;
    onAsyncFinallyForTest = null;
    onRefreshAllForTest = null;
  }

  public static void awaitIdleForTest() {
    CountDownLatch latch = new CountDownLatch(1);
    widgetExecutor.execute(latch::countDown);
    try {
      if (!latch.await(5, TimeUnit.SECONDS)) {
        throw new AssertionError("Timed out waiting for AgendaWidget async updates");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Interrupted waiting for AgendaWidget async updates", e);
    }
  }

  private static void dispatchAsync(PendingResult pending, Runnable work) {
    try {
      widgetExecutor.execute(
          () -> {
            try {
              work.run();
            } finally {
              if (pending != null) {
                pending.finish();
              }
              Runnable hook = onAsyncFinallyForTest;
              if (hook != null) {
                hook.run();
              }
            }
          });
    } catch (RuntimeException e) {
      if (pending != null) {
        pending.finish();
      }
      Runnable hook = onAsyncFinallyForTest;
      if (hook != null) {
        hook.run();
      }
      throw e;
    }
  }
  private static final String[] DAYS = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
  private static final int[] ROW_IDS = {
    R.id.widget_row_0,
    R.id.widget_row_1,
    R.id.widget_row_2,
    R.id.widget_row_3,
    R.id.widget_row_4,
    R.id.widget_row_5
  };
  private static final int[] ROW_TIME_IDS = {
    R.id.widget_row_0_time,
    R.id.widget_row_1_time,
    R.id.widget_row_2_time,
    R.id.widget_row_3_time,
    R.id.widget_row_4_time,
    R.id.widget_row_5_time
  };
  private static final int[] ROW_TITLE_IDS = {
    R.id.widget_row_0_title,
    R.id.widget_row_1_title,
    R.id.widget_row_2_title,
    R.id.widget_row_3_title,
    R.id.widget_row_4_title,
    R.id.widget_row_5_title
  };
  private static final int[] ROW_BAR_IDS = {
    R.id.widget_row_0_bar,
    R.id.widget_row_1_bar,
    R.id.widget_row_2_bar,
    R.id.widget_row_3_bar,
    R.id.widget_row_4_bar,
    R.id.widget_row_5_bar
  };
  private static final int[] BAR_DRAWABLES = {
    R.drawable.widget_bar_0,
    R.drawable.widget_bar_1,
    R.drawable.widget_bar_2,
    R.drawable.widget_bar_3,
    R.drawable.widget_bar_4,
    R.drawable.widget_bar_5
  };
  private static final int[] ROW_LOC_IDS = {
    R.id.widget_row_0_loc,
    R.id.widget_row_1_loc,
    R.id.widget_row_2_loc,
    R.id.widget_row_3_loc,
    R.id.widget_row_4_loc,
    R.id.widget_row_5_loc
  };

  public static void refreshAll(Context c) {
    Runnable hook = onRefreshAllForTest;
    if (hook != null) hook.run();
    AppWidgetManager manager = AppWidgetManager.getInstance(c);
    Class<?>[] providers = {
      AgendaWidget.class, AgendaMediumWidget.class, AgendaLargeWidget.class
    };
    List<int[]> activeIds = new ArrayList<>(providers.length);
    for (Class<?> cls : providers) {
      int[] ids = manager.getAppWidgetIds(new ComponentName(c, cls));
      if (ids != null && ids.length > 0) {
        activeIds.add(ids);
      }
    }
    if (activeIds.isEmpty()) return;
    Settings settings = new Settings(c);
    ZonedDateTime now = ZonedDateTime.now(settings.zone());
    List<Item> items;
    try (Store store = new Store(c)) {
      items = store.snapshot().items();
    }
    List<List<Item>> range = Schedule.onRange(items, now.toLocalDate(), 2, settings.term());
    List<Item> todayItems = range.get(0);
    List<Item> tomorrowItems = range.get(1);
    for (int[] ids : activeIds) {
      updateAt(c, manager, ids, now, items, todayItems, tomorrowItems);
    }
  }

  public static void refreshAll(Context c, List<Item> items) {
    Runnable hook = onRefreshAllForTest;
    if (hook != null) hook.run();
    AppWidgetManager manager = AppWidgetManager.getInstance(c);
    Class<?>[] providers = {
      AgendaWidget.class, AgendaMediumWidget.class, AgendaLargeWidget.class
    };
    List<int[]> activeIds = new ArrayList<>(providers.length);
    for (Class<?> cls : providers) {
      int[] ids = manager.getAppWidgetIds(new ComponentName(c, cls));
      if (ids != null && ids.length > 0) {
        activeIds.add(ids);
      }
    }
    if (activeIds.isEmpty()) return;
    Settings settings = new Settings(c);
    ZonedDateTime now = ZonedDateTime.now(settings.zone());
    List<List<Item>> range = Schedule.onRange(items, now.toLocalDate(), 2, settings.term());
    List<Item> todayItems = range.get(0);
    List<Item> tomorrowItems = range.get(1);
    for (int[] ids : activeIds) {
      updateAt(c, manager, ids, now, items, todayItems, tomorrowItems);
    }
  }

  public static void refreshAll(
      Context c,
      List<Item> all,
      ZonedDateTime now,
      List<Item> todayItems,
      List<Item> tomorrowItems) {
    Runnable hook = onRefreshAllForTest;
    if (hook != null) hook.run();
    AppWidgetManager manager = AppWidgetManager.getInstance(c);
    Class<?>[] providers = {
      AgendaWidget.class, AgendaMediumWidget.class, AgendaLargeWidget.class
    };
    for (Class<?> cls : providers) {
      int[] ids = manager.getAppWidgetIds(new ComponentName(c, cls));
      if (ids != null && ids.length > 0) {
        updateAt(c, manager, ids, now, all, todayItems, tomorrowItems);
      }
    }
  }

  static int[] filterOwnedIds(
      Context appContext, AppWidgetManager manager, Class<?> providerClass, int[] incomingIds) {
    if (incomingIds == null || incomingIds.length == 0) {
      return new int[0];
    }
    int[] registered = manager.getAppWidgetIds(new ComponentName(appContext, providerClass));
    if (registered == null || registered.length == 0) {
      return new int[0];
    }
    Set<Integer> remaining = new HashSet<>(registered.length);
    for (int id : registered) {
      remaining.add(id);
    }
    int[] matched = new int[remaining.size()];
    int count = 0;
    for (int id : incomingIds) {
      if (remaining.remove(id)) {
        matched[count++] = id;
        if (remaining.isEmpty()) {
          break;
        }
      }
    }
    if (count == 0) {
      return new int[0];
    }
    return count == matched.length ? matched : Arrays.copyOf(matched, count);
  }

  static boolean isOwnedId(
      Context appContext, AppWidgetManager manager, Class<?> providerClass, int appWidgetId) {
    int[] registered = manager.getAppWidgetIds(new ComponentName(appContext, providerClass));
    if (registered == null || registered.length == 0) {
      return false;
    }
    for (int id : registered) {
      if (id == appWidgetId) {
        return true;
      }
    }
    return false;
  }

  @Override
  public void onUpdate(Context c, AppWidgetManager manager, int[] ids) {
    Context appContext = c.getApplicationContext();
    PendingResult pending = goAsync();
    dispatchAsync(
        pending,
        () -> {
          int[] ownedIds = filterOwnedIds(appContext, manager, getClass(), ids);
          if (ownedIds.length == 0) {
            return;
          }
          Settings settings = new Settings(appContext);
          updateAt(appContext, manager, ownedIds, ZonedDateTime.now(settings.zone()));
        });
  }

  @Override
  public void onAppWidgetOptionsChanged(
      Context c, AppWidgetManager manager, int appWidgetId, Bundle newOptions) {
    Context appContext = c.getApplicationContext();
    PendingResult pending = goAsync();
    dispatchAsync(
        pending,
        () -> {
          if (!isOwnedId(appContext, manager, getClass(), appWidgetId)) {
            return;
          }
          Settings settings = new Settings(appContext);
          updateAt(appContext, manager, new int[] {appWidgetId}, ZonedDateTime.now(settings.zone()));
        });
  }

  public static void updateAt(Context c, AppWidgetManager manager, int[] ids, ZonedDateTime now) {
    List<Item> all;
    try (Store store = new Store(c)) {
      all = store.snapshot().items();
    }
    updateAt(c, manager, ids, now, all);
  }

  public static void updateAt(
      Context c, AppWidgetManager manager, int[] ids, ZonedDateTime now, List<Item> all) {
    Settings settings = new Settings(c);
    List<List<Item>> range = Schedule.onRange(all, now.toLocalDate(), 2, settings.term());
    updateAt(c, manager, ids, now, all, range.get(0), range.get(1));
  }

  public static void updateAt(
      Context c,
      AppWidgetManager manager,
      int[] ids,
      ZonedDateTime now,
      List<Item> all,
      List<Item> todayItems,
      List<Item> tomorrowItems) {
    Settings settings = new Settings(c);
    LocalDate today = now.toLocalDate();
    int nowMinute = now.getHour() * 60 + now.getMinute();

    List<Item> allToday = new ArrayList<>();
    for (Item item : todayItems) {
      if (!item.done) allToday.add(item);
    }

    Item activeCourse = null;
    List<Item> upcomingToday = new ArrayList<>();
    for (Item item : allToday) {
      if (item.start <= nowMinute && nowMinute < item.end) {
        if (activeCourse == null) activeCourse = item;
      } else if (item.start > nowMinute) {
        upcomingToday.add(item);
      }
    }

    int[] ends = settings.ends();
    int dailyCutoff = ends.length > 0 ? ends[ends.length - 1] : 1240;
    boolean debugTomorrow = settings.widgetDebugTomorrow();
    if (debugTomorrow) {
      activeCourse = null;
    }
    boolean showTomorrow = debugTomorrow || (activeCourse == null && nowMinute >= dailyCutoff);

    LocalDate displayDate = showTomorrow ? today.plusDays(1) : today;
    List<Item> coursesToShow = new ArrayList<>();
    if (activeCourse == null) {
      if (!showTomorrow) {
        coursesToShow.addAll(upcomingToday);
      } else {
        for (Item item : tomorrowItems) {
          if (!item.done) coursesToShow.add(item);
        }
        if (debugTomorrow && coursesToShow.isEmpty()) {
          coursesToShow.addAll(buildDebugTomorrowCourses(all, displayDate));
        }
      }
    }

    String statusText;
    if (activeCourse != null) {
      statusText = "正在上课";
    } else if (!showTomorrow) {
      statusText =
          coursesToShow.isEmpty() ? "今日课程" : "今日待上 · " + coursesToShow.size() + "节";
    } else if (debugTomorrow) {
      statusText = "明日课程 · " + coursesToShow.size() + "节 (调试)";
    } else {
      statusText =
          coursesToShow.isEmpty() ? "明日课程" : "明日课程 · " + coursesToShow.size() + "节";
    }
    int displayWeek = Schedule.week(displayDate, settings.term());
    String dateCore =
        displayDate.getMonthValue()
            + "月"
            + displayDate.getDayOfMonth()
            + "日 "
            + DAYS[displayDate.getDayOfWeek().getValue()];
    String dateText =
        (displayWeek >= 1 && displayWeek <= 30)
            ? "第" + displayWeek + "周 · " + dateCore
            : dateCore;

    for (int id : ids) {
      RemoteViews view = new RemoteViews(c.getPackageName(), R.layout.agenda_widget);
      view.setTextViewText(R.id.widget_title, statusText);
      view.setTextViewText(R.id.widget_date, dateText);

      Bundle opts = manager.getAppWidgetOptions(id);
      int minH = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) : 0;
      if (minH <= 0) {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        if (info != null && info.provider != null) {
          String clsName = info.provider.getShortClassName();
          if (clsName.contains("Large")) minH = 220;
          else if (clsName.contains("Medium")) minH = 150;
          else minH = 150;
        }
      }
      int maxRows;
      if (minH > 0 && minH < 130) {
        maxRows = 2;
      } else if (minH > 0 && minH < 195) {
        maxRows = 3;
      } else if (minH > 0 && minH < 250) {
        maxRows = 4;
      } else {
        maxRows = ROW_IDS.length;
      }

      if (activeCourse != null) {
        view.setViewVisibility(R.id.widget_active_box, View.VISIBLE);
        view.setViewVisibility(R.id.widget_list_box, View.GONE);
        view.setImageViewResource(
            R.id.widget_active_bar, BAR_DRAWABLES[Math.floorMod(activeCourse.color, 6)]);
        view.setTextViewText(R.id.widget_content, activeCourse.title);
        int remainingMin = Math.max(1, activeCourse.end - nowMinute);
        String remainingLabel =
            remainingMin >= 60
                ? (remainingMin / 60) + "小时" + (remainingMin % 60 == 0 ? "" : (remainingMin % 60) + "分")
                : remainingMin + "分钟";
        view.setTextViewText(
            R.id.widget_time,
            Schedule.time(activeCourse.start)
                + "–"
                + Schedule.time(activeCourse.end)
                + " · 剩"
                + remainingLabel);
        view.setViewVisibility(R.id.widget_time, View.VISIBLE);
        String loc = formatSub(activeCourse, "正在上课");
        view.setTextViewText(R.id.widget_location, loc);
        view.setViewVisibility(R.id.widget_location, View.VISIBLE);
        if (!upcomingToday.isEmpty()) {
          Item nextCourse = upcomingToday.get(0);
          view.setTextViewText(
              R.id.widget_active_next,
              "下节 " + Schedule.time(nextCourse.start) + " · " + nextCourse.title);
          view.setViewVisibility(R.id.widget_active_next, View.VISIBLE);
        } else {
          view.setViewVisibility(R.id.widget_active_next, View.GONE);
        }
      } else if (!coursesToShow.isEmpty()) {
        Item first = coursesToShow.get(0);
        view.setTextViewText(R.id.widget_content, first.title);
        view.setTextViewText(
            R.id.widget_time, Schedule.time(first.start) + "–" + Schedule.time(first.end));
        view.setTextViewText(R.id.widget_location, formatSub(first, "地点待定"));
        view.setViewVisibility(R.id.widget_active_next, View.GONE);

        view.setViewVisibility(R.id.widget_active_box, View.GONE);
        view.setViewVisibility(R.id.widget_list_box, View.VISIBLE);
        int visibleLimit = Math.min(coursesToShow.size(), maxRows);
        for (int i = 0; i < ROW_IDS.length; i++) {
          if (i < visibleLimit) {
            Item item = coursesToShow.get(i);
            view.setViewVisibility(ROW_IDS[i], View.VISIBLE);
            view.setImageViewResource(
                ROW_BAR_IDS[i], BAR_DRAWABLES[Math.floorMod(item.color, 6)]);
            view.setTextViewText(
                ROW_TIME_IDS[i], Schedule.time(item.start) + "–" + Schedule.time(item.end));
            view.setTextViewText(ROW_TITLE_IDS[i], item.title);
            view.setTextViewText(ROW_LOC_IDS[i], formatSub(item, "地点待定"));
          } else {
            view.setViewVisibility(ROW_IDS[i], View.GONE);
          }
        }
        int hiddenCount = coursesToShow.size() - visibleLimit;
        if (hiddenCount > 0) {
          view.setTextViewText(R.id.widget_more_hint, "+ 还有 " + hiddenCount + " 节课程");
          view.setViewVisibility(R.id.widget_more_hint, View.VISIBLE);
        } else {
          view.setViewVisibility(R.id.widget_more_hint, View.GONE);
        }
      } else {
        view.setViewVisibility(R.id.widget_active_box, View.VISIBLE);
        view.setViewVisibility(R.id.widget_list_box, View.GONE);
        view.setViewVisibility(R.id.widget_active_next, View.GONE);
        view.setImageViewResource(R.id.widget_active_bar, R.drawable.widget_bar_1);
        view.setTextViewText(
            R.id.widget_content, showTomorrow ? "明日没有课程安排" : "今日没有更多课程");
        view.setViewVisibility(R.id.widget_time, View.GONE);
        if (!showTomorrow) {
          view.setTextViewText(
              R.id.widget_location, Schedule.time(dailyCutoff) + " 晚课结束后展示明日课程");
          view.setViewVisibility(R.id.widget_location, View.VISIBLE);
        } else {
          view.setViewVisibility(R.id.widget_location, View.GONE);
        }
      }

      view.setOnClickPendingIntent(
          R.id.widget_root,
          PendingIntent.getActivity(
              c,
              id,
              new Intent(c, MainActivity.class).putExtra("date", displayDate.toString()),
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
      manager.updateAppWidget(id, view);
    }
  }

  private static List<Item> buildDebugTomorrowCourses(List<Item> all, LocalDate tomorrow) {
    int targetDay = tomorrow.getDayOfWeek().getValue();
    List<Item> sameWeekday = new ArrayList<>();
    for (Item item : all) {
      if (!"EVENT".equals(item.type) && item.day == targetDay) {
        sameWeekday.add(item);
      }
    }
    if (!sameWeekday.isEmpty()) {
      sameWeekday.sort(Comparator.comparingInt(a -> a.start));
      return sameWeekday;
    }
    for (int d = 1; d <= 7; d++) {
      List<Item> dayList = new ArrayList<>();
      for (Item item : all) {
        if (!"EVENT".equals(item.type) && item.day == d) {
          dayList.add(item);
        }
      }
      if (dayList.size() >= 2) {
        dayList.sort(Comparator.comparingInt(a -> a.start));
        return dayList;
      }
    }
    List<Item> mock = new ArrayList<>();
    Object[][] rows = {
      {"大学英语(一)", 510, 610, "致明楼_501", "郭梦莹"},
      {"普通化学实验", 650, 750, "化工学院楼(盐湖大楼)普通化学实验室", "包新颜"},
      {"高等数学", 840, 940, "菌格楼_2号多媒体教室", "梁昌弘"}
    };
    for (Object[] r : rows) {
      Item i = new Item();
      i.title = (String) r[0];
      i.day = targetDay;
      i.start = (int) r[1];
      i.end = (int) r[2];
      i.location = (String) r[3];
      i.teacher = (String) r[4];
      mock.add(i);
    }
    return mock;
  }

  private static String formatSub(Item item, String fallback) {
    String loc =
        item.location == null ? "" : item.location.replace('_', ' ').replaceAll("\\s+", " ").trim();
    String teacher = item.teacher == null ? "" : item.teacher.trim();
    if (!loc.isEmpty() && !teacher.isEmpty()) return loc + " · " + teacher;
    if (!loc.isEmpty()) return loc;
    if (!teacher.isEmpty()) return teacher;
    return fallback;
  }
}
