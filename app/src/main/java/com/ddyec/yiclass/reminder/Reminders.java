package com.ddyec.yiclass.reminder;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.ddyec.yiclass.R;
import com.ddyec.yiclass.YIApplication;
import com.ddyec.yiclass.core.*;
import com.ddyec.yiclass.data.*;
import com.ddyec.yiclass.ui.MainActivity;
import com.ddyec.yiclass.widget.AgendaWidget;
import java.time.*;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public final class Reminders {
  public static final String CHANNEL = "classes";
  public static final String LIVE_CHANNEL = "live_schedule";
  private static final int LIVE_NOTIFICATION_ID = 9001;
  private static final long UNKNOWN_REVISION = Long.MIN_VALUE;

  private static final Object SYNC_LOCK = new Object();
  private static final Object COALESCE_LOCK = new Object();

  private static SyncFingerprint lastSyncedFingerprint;
  private static PendingSync pendingSync;
  private static boolean drainScheduled;

  static volatile Clock clockForTest;
  static volatile Runnable onSyncExecutedForTest;

  private static final class SyncFingerprint {
    final long storeRevision;
    final LocalDate term;
    final ZoneId zone;
    final int[] ends;
    final boolean liveCard;
    final boolean widgetDebugTomorrow;
    final boolean postNotificationsGranted;
    final boolean notificationsEnabled;
    final boolean exactAlarmAllowed;
    final LocalDate today;
    final Instant next;
    final int activeClassMinute;

    SyncFingerprint(
        long storeRevision,
        LocalDate term,
        ZoneId zone,
        int[] ends,
        boolean liveCard,
        boolean widgetDebugTomorrow,
        boolean postNotificationsGranted,
        boolean notificationsEnabled,
        boolean exactAlarmAllowed,
        LocalDate today,
        Instant next,
        int activeClassMinute) {
      this.storeRevision = storeRevision;
      this.term = term;
      this.zone = zone;
      this.ends = ends.clone();
      this.liveCard = liveCard;
      this.widgetDebugTomorrow = widgetDebugTomorrow;
      this.postNotificationsGranted = postNotificationsGranted;
      this.notificationsEnabled = notificationsEnabled;
      this.exactAlarmAllowed = exactAlarmAllowed;
      this.today = today;
      this.next = next;
      this.activeClassMinute = activeClassMinute;
    }

    @Override
    public boolean equals(Object o) {
      if (this == o) return true;
      if (!(o instanceof SyncFingerprint other)) return false;
      return storeRevision == other.storeRevision
          && liveCard == other.liveCard
          && widgetDebugTomorrow == other.widgetDebugTomorrow
          && postNotificationsGranted == other.postNotificationsGranted
          && notificationsEnabled == other.notificationsEnabled
          && exactAlarmAllowed == other.exactAlarmAllowed
          && activeClassMinute == other.activeClassMinute
          && Objects.equals(term, other.term)
          && Objects.equals(zone, other.zone)
          && Arrays.equals(ends, other.ends)
          && Objects.equals(today, other.today)
          && Objects.equals(next, other.next);
    }

    @Override
    public int hashCode() {
      int result =
          Objects.hash(
              storeRevision,
              term,
              zone,
              liveCard,
              widgetDebugTomorrow,
              postNotificationsGranted,
              notificationsEnabled,
              exactAlarmAllowed,
              today,
              next,
              activeClassMinute);
      return 31 * result + Arrays.hashCode(ends);
    }
  }

  private static final class PendingSync {
    final Context appContext;
    final long storeRevision;
    final List<Item> items;
    final Runnable onSuccess;
    final Consumer<Exception> onError;

    PendingSync(
        Context appContext,
        long storeRevision,
        List<Item> items,
        Runnable onSuccess,
        Consumer<Exception> onError) {
      this.appContext = appContext;
      this.storeRevision = storeRevision;
      this.items = items;
      this.onSuccess = onSuccess;
      this.onError = onError;
    }
  }

  private Reminders() {}

  private static ZonedDateTime nowZdt(ZoneId zone) {
    Clock clock = clockForTest;
    return clock != null ? ZonedDateTime.now(clock.withZone(zone)) : ZonedDateTime.now(zone);
  }

  public static void invalidateFingerprint() {
    synchronized (SYNC_LOCK) {
      lastSyncedFingerprint = null;
    }
  }

  static void resetForTest() {
    synchronized (SYNC_LOCK) {
      lastSyncedFingerprint = null;
    }
    synchronized (COALESCE_LOCK) {
      pendingSync = null;
      drainScheduled = false;
    }
    clockForTest = null;
    onSyncExecutedForTest = null;
  }

  public static void refresh(Context c) {
    forceRefresh(c);
  }

  public static void refresh(Context c, List<Item> items) {
    forceRefresh(c, items);
  }

  public static void forceRefresh(Context c) {
    Store.Snapshot snapshot;
    try (Store store = new Store(c)) {
      snapshot = store.snapshot();
    }
    forceRefresh(c, snapshot.revision(), snapshot.items());
  }

  public static void forceRefresh(Context c, List<Item> items) {
    syncInternal(c, UNKNOWN_REVISION, items, true);
  }

  public static void forceRefresh(Context c, long storeRevision, List<Item> items) {
    syncInternal(c, storeRevision, items, true);
  }

  public static boolean refreshIfNeeded(Context c) {
    Store.Snapshot snapshot;
    try (Store store = new Store(c)) {
      snapshot = store.snapshot();
    }
    return refreshIfNeeded(c, snapshot.revision(), snapshot.items());
  }

  public static boolean refreshIfNeeded(Context c, Store.Snapshot snapshot) {
    if (snapshot == null) {
      return refreshIfNeeded(c);
    }
    return refreshIfNeeded(c, snapshot.revision(), snapshot.items());
  }

  public static boolean refreshIfNeeded(Context c, long storeRevision, List<Item> items) {
    return syncInternal(c, storeRevision, items, false);
  }

  public static void enqueueRefresh(Context c, long storeRevision, List<Item> items) {
    enqueueRefresh(c, YIApplication.reminderExecutor(c), storeRevision, items, null, null);
  }

  public static void enqueueRefresh(
      Context c,
      Executor executor,
      long storeRevision,
      List<Item> items,
      Runnable onSuccess,
      Consumer<Exception> onError) {
    Context appContext = c.getApplicationContext();
    List<Item> snapshotItems = items != null ? new ArrayList<>(items) : Collections.emptyList();
    boolean shouldSubmit;
    synchronized (COALESCE_LOCK) {
      Runnable mergedOnSuccess =
          onSuccess != null ? onSuccess : (pendingSync != null ? pendingSync.onSuccess : null);
      Consumer<Exception> mergedOnError =
          onError != null ? onError : (pendingSync != null ? pendingSync.onError : null);
      pendingSync =
          new PendingSync(
              appContext, storeRevision, snapshotItems, mergedOnSuccess, mergedOnError);
      if (!drainScheduled) {
        drainScheduled = true;
        shouldSubmit = true;
      } else {
        shouldSubmit = false;
      }
    }
    if (shouldSubmit) {
      try {
        executor.execute(Reminders::drainPendingSync);
      } catch (RejectedExecutionException e) {
        synchronized (COALESCE_LOCK) {
          drainScheduled = false;
          pendingSync = null;
        }
      }
    }
  }

  private static void drainPendingSync() {
    boolean completedNormally = false;
    try {
      while (true) {
        PendingSync req;
        synchronized (COALESCE_LOCK) {
          req = pendingSync;
          if (req == null) {
            drainScheduled = false;
            completedNormally = true;
            return;
          }
          pendingSync = null;
        }
        try {
          refreshIfNeeded(req.appContext, req.storeRevision, req.items);
          if (req.onSuccess != null) {
            req.onSuccess.run();
          }
        } catch (Exception e) {
          if (req.onError != null) {
            req.onError.accept(e);
          }
        }
      }
    } finally {
      if (!completedNormally) {
        synchronized (COALESCE_LOCK) {
          drainScheduled = false;
        }
      }
    }
  }

  private static boolean syncInternal(
      Context c, long storeRevision, List<Item> items, boolean force) {
    List<Item> safeItems = items != null ? items : Collections.emptyList();
    synchronized (SYNC_LOCK) {
      try {
        Settings s = new Settings(c);
        LocalDate term = s.term();
        ZoneId zone = s.zone();
        int[] ends = s.ends();
        boolean liveCard = s.liveNotificationCard();
        boolean widgetDebugTomorrow = s.widgetDebugTomorrow();
        boolean postNotificationsGranted =
            Build.VERSION.SDK_INT < 33
                || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        boolean notificationsEnabled = NotificationManagerCompat.from(c).areNotificationsEnabled();
        var alarm = c.getSystemService(AlarmManager.class);
        boolean exactAlarmAllowed =
            Build.VERSION.SDK_INT < 31 || (alarm != null && alarm.canScheduleExactAlarms());

        ZonedDateTime nowZdt = nowZdt(zone);
        Instant now = nowZdt.toInstant();
        LocalDate today = nowZdt.toLocalDate();
        Instant next = today.plusDays(1).atStartOfDay(zone).toInstant();
        int dailyCutoff = ends.length > 0 ? ends[ends.length - 1] : 1240;
        Instant cutoffToday =
            today
                .atTime(LocalTime.MIDNIGHT.plusMinutes(Math.min(1439, dailyCutoff)))
                .atZone(zone)
                .toInstant();
        if (cutoffToday.isAfter(now) && cutoffToday.isBefore(next)) next = cutoffToday;

        List<List<Item>> range = Schedule.onRange(safeItems, today, 3, term);
        for (int d = 0; d <= 2; d++) {
          LocalDate date = today.plusDays(d);
          for (Item i : range.get(d)) {
            if (i.done) continue;
            if (i.reminder >= 0) {
              Instant at = Schedule.reminder(i, date, zone);
              if (at.isAfter(now) && at.isBefore(next)) next = at;
            }
            Instant startAt =
                date.atTime(LocalTime.MIDNIGHT.plusMinutes(i.start)).atZone(zone).toInstant();
            if (startAt.isAfter(now) && startAt.isBefore(next)) next = startAt;
            Instant endAt =
                date.atTime(LocalTime.MIDNIGHT.plusMinutes(Math.min(1439, i.end)))
                    .atZone(zone)
                    .toInstant();
            if (endAt.isAfter(now) && endAt.isBefore(next)) next = endAt;
          }
        }

        List<Item> todayItems = range.get(0);
        List<Item> tomorrowItems = range.get(1);
        int nowMin = nowZdt.getHour() * 60 + nowZdt.getMinute();
        int activeClassMinute = -1;
        if (!widgetDebugTomorrow) {
          for (Item item : todayItems) {
            if (!item.done && item.start <= nowMin && nowMin < item.end) {
              activeClassMinute = nowMin;
              break;
            }
          }
        }

        SyncFingerprint fingerprint =
            new SyncFingerprint(
                storeRevision,
                term,
                zone,
                ends,
                liveCard,
                widgetDebugTomorrow,
                postNotificationsGranted,
                notificationsEnabled,
                exactAlarmAllowed,
                today,
                next,
                activeClassMinute);

        if (!force
            && storeRevision != UNKNOWN_REVISION
            && lastSyncedFingerprint != null
            && lastSyncedFingerprint.equals(fingerprint)
            && now.isBefore(lastSyncedFingerprint.next)) {
          return false;
        }

        Runnable hook = onSyncExecutedForTest;
        if (hook != null) {
          hook.run();
        }

        var nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
            new NotificationChannel(CHANNEL, "上课与日程提醒", NotificationManager.IMPORTANCE_HIGH));

        Intent intent = new Intent(c, ReminderReceiver.class).putExtra("at", next.toEpochMilli());
        PendingIntent pending =
            PendingIntent.getBroadcast(
                c, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        alarm.cancel(pending);
        if (exactAlarmAllowed)
          alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), pending);
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), pending);

        AgendaWidget.refreshAll(c, safeItems, nowZdt, todayItems, tomorrowItems);
        updateLiveCardAndShortcuts(c, s, nowZdt, todayItems, tomorrowItems);

        lastSyncedFingerprint = storeRevision != UNKNOWN_REVISION ? fingerprint : null;
        return true;
      } catch (RuntimeException | Error e) {
        lastSyncedFingerprint = null;
        throw e;
      }
    }
  }

  private static void updateLiveCardAndShortcuts(
      Context c,
      Settings s,
      ZonedDateTime zdt,
      List<Item> todaySchedule,
      List<Item> tomorrowSchedule) {
    LocalDate today = zdt.toLocalDate();
    int nowMin = zdt.getHour() * 60 + zdt.getMinute();
    int[] ends = s.ends();
    int dailyCutoff = ends.length > 0 ? ends[ends.length - 1] : 1240;
    List<Item> todayList = new ArrayList<>();
    for (Item item : todaySchedule) {
      if (!item.done) todayList.add(item);
    }
    Item active = null;
    List<Item> upcoming = new ArrayList<>();
    for (Item item : todayList) {
      if (item.start <= nowMin && nowMin < item.end) {
        if (active == null) active = item;
      } else if (item.start > nowMin) {
        upcoming.add(item);
      }
    }
    boolean showTomorrow = active == null && nowMin >= dailyCutoff;
    LocalDate targetDate = showTomorrow ? today.plusDays(1) : today;
    List<Item> displayList = new ArrayList<>();
    if (active == null) {
      if (!showTomorrow) {
        displayList.addAll(upcoming);
      } else {
        for (Item item : tomorrowSchedule) {
          if (!item.done) displayList.add(item);
        }
      }
    }

    try {
      android.content.pm.ShortcutManager sm =
          c.getSystemService(android.content.pm.ShortcutManager.class);
      if (sm != null) {
        List<android.content.pm.ShortcutInfo> shortcuts = new ArrayList<>();
        List<Item> scSource = active != null ? List.of(active) : displayList;
        for (int i = 0; i < Math.min(3, scSource.size()); i++) {
          Item item = scSource.get(i);
          String shortLabel = Schedule.time(item.start) + " " + item.title;
          if (shortLabel.length() > 14) shortLabel = shortLabel.substring(0, 14);
          String longLabel =
              Schedule.time(item.start)
                  + "–"
                  + Schedule.time(item.end)
                  + " "
                  + item.title
                  + (item.location.isEmpty() ? "" : " · " + item.location);
          shortcuts.add(
              new android.content.pm.ShortcutInfo.Builder(c, "course_" + i)
                  .setShortLabel(shortLabel)
                  .setLongLabel(longLabel)
                  .setIcon(
                      android.graphics.drawable.Icon.createWithResource(
                          c, R.drawable.ic_nav_schedule))
                  .setIntent(
                      new Intent(c, MainActivity.class)
                          .setAction(Intent.ACTION_VIEW)
                          .putExtra("date", targetDate.toString()))
                  .build());
        }
        sm.setDynamicShortcuts(shortcuts);
      }
    } catch (Exception ignored) {
    }

    var nm = c.getSystemService(NotificationManager.class);
    if (!s.liveNotificationCard()) {
      nm.cancel(LIVE_NOTIFICATION_ID);
      return;
    }
    if (Build.VERSION.SDK_INT >= 33
        && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
      return;
    }
    nm.createNotificationChannel(
        new NotificationChannel(
            LIVE_CHANNEL, "锁屏与通知栏常驻课表卡片", NotificationManager.IMPORTANCE_LOW));
    String title;
    String body;
    if (active != null) {
      title = "正在上课 · " + active.title;
      body =
          Schedule.time(active.start)
              + "–"
              + Schedule.time(active.end)
              + " · "
              + (active.location.isEmpty() ? "正在上课" : active.location);
    } else if (!displayList.isEmpty()) {
      title = (showTomorrow ? "明日课程 · " : "今日待上 · ") + displayList.size() + "节";
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < Math.min(4, displayList.size()); i++) {
        Item item = displayList.get(i);
        if (i > 0) sb.append('\n');
        sb.append(Schedule.time(item.start))
            .append('–')
            .append(Schedule.time(item.end))
            .append("  ")
            .append(item.title);
        if (!item.location.isEmpty()) sb.append(" · ").append(item.location);
      }
      body = sb.toString();
    } else {
      title = showTomorrow ? "明日课程" : "今日课程";
      body = showTomorrow ? "明日没有课程安排" : "今日没有更多课程";
    }
    PendingIntent open =
        PendingIntent.getActivity(
            c,
            LIVE_NOTIFICATION_ID,
            new Intent(c, MainActivity.class).putExtra("date", targetDate.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    nm.notify(
        LIVE_NOTIFICATION_ID,
        new NotificationCompat.Builder(c, LIVE_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build());
  }

  private static boolean canDeliver(Context c, long scheduledAt) {
    Instant at = Instant.ofEpochMilli(scheduledAt), now = Instant.now();
    if (at.isAfter(now) || Duration.between(at, now).toMinutes() > 60) return false;
    return Build.VERSION.SDK_INT < 33
        || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED;
  }

  public static void deliver(Context c, long scheduledAt) {
    if (!canDeliver(c, scheduledAt)) return;
    List<Item> items;
    try (Store store = new Store(c)) {
      items = store.snapshot().items();
    }
    deliver(c, scheduledAt, items);
  }

  public static void deliver(Context c, long scheduledAt, List<Item> items) {
    if (!canDeliver(c, scheduledAt)) return;
    Settings s = new Settings(c);
    Instant at = Instant.ofEpochMilli(scheduledAt);
    var nm = c.getSystemService(NotificationManager.class);
    LocalDate day = at.atZone(s.zone()).toLocalDate();
    var prefs = c.getSharedPreferences("delivered", 0);
    List<List<Item>> range = Schedule.onRange(items, day, 2, s.term());
    for (int d = 0; d <= 1; d++) {
      LocalDate date = day.plusDays(d);
      for (Item i : range.get(d)) {
        if (i.done
            || i.reminder < 0
            || Schedule.reminder(i, date, s.zone()).toEpochMilli() != scheduledAt) continue;
        String token = i.id + ":" + date + ":" + i.start;
        if (prefs.getBoolean(token, false)) continue;
        if (prefs.getAll().size() > 2000) prefs.edit().clear().apply();
        prefs.edit().putBoolean(token, true).apply();
        PendingIntent open =
            PendingIntent.getActivity(
                c,
                token.hashCode(),
                new Intent(c, MainActivity.class).putExtra("date", date.toString()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        nm.notify(
            token.hashCode(),
            new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(i.title)
                .setContentText(Schedule.time(i.start) + " · " + i.location)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build());
      }
    }
  }
}
