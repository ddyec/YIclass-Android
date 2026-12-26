package com.ddyec.yiclass;

import android.app.Application;
import android.content.Context;
import androidx.appcompat.app.AppCompatDelegate;
import com.ddyec.yiclass.data.Settings;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.DynamicColorsOptions;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

public class YIApplication extends Application {
  private static volatile ScheduledExecutorService fallbackHistoryExecutor;
  private static volatile ScheduledExecutorService fallbackHistoryFlushExecutor;
  private static volatile ScheduledExecutorService fallbackReminderExecutor;

  private final ScheduledExecutorService historyExecutor =
      createSingleThreadDaemonScheduler("yiclass-history");
  private final ScheduledExecutorService historyFlushExecutor =
      createSingleThreadDaemonScheduler("yiclass-history-flush");
  private final ScheduledExecutorService reminderExecutor =
      createSingleThreadDaemonScheduler("yiclass-reminder");

  private static ScheduledExecutorService createSingleThreadDaemonScheduler(String threadName) {
    return Executors.newSingleThreadScheduledExecutor(
        r -> {
          Thread t = new Thread(r, threadName);
          t.setDaemon(true);
          return t;
        });
  }

  public ScheduledExecutorService historyExecutor() {
    return historyExecutor;
  }

  public ScheduledExecutorService historyFlushExecutor() {
    return historyFlushExecutor;
  }

  public ScheduledExecutorService reminderExecutor() {
    return reminderExecutor;
  }

  public static ScheduledExecutorService historyExecutor(Context context) {
    if (context != null) {
      Context app = context.getApplicationContext();
      if (app instanceof YIApplication) {
        return ((YIApplication) app).historyExecutor();
      }
    }
    ScheduledExecutorService exec = fallbackHistoryExecutor;
    if (exec == null) {
      synchronized (YIApplication.class) {
        exec = fallbackHistoryExecutor;
        if (exec == null) {
          exec = createSingleThreadDaemonScheduler("yiclass-history");
          fallbackHistoryExecutor = exec;
        }
      }
    }
    return exec;
  }

  public static ScheduledExecutorService historyFlushExecutor(Context context) {
    if (context != null) {
      Context app = context.getApplicationContext();
      if (app instanceof YIApplication) {
        return ((YIApplication) app).historyFlushExecutor();
      }
    }
    ScheduledExecutorService exec = fallbackHistoryFlushExecutor;
    if (exec == null) {
      synchronized (YIApplication.class) {
        exec = fallbackHistoryFlushExecutor;
        if (exec == null) {
          exec = createSingleThreadDaemonScheduler("yiclass-history-flush");
          fallbackHistoryFlushExecutor = exec;
        }
      }
    }
    return exec;
  }

  public static ScheduledExecutorService reminderExecutor(Context context) {
    if (context != null) {
      Context app = context.getApplicationContext();
      if (app instanceof YIApplication) {
        return ((YIApplication) app).reminderExecutor();
      }
    }
    ScheduledExecutorService exec = fallbackReminderExecutor;
    if (exec == null) {
      synchronized (YIApplication.class) {
        exec = fallbackReminderExecutor;
        if (exec == null) {
          exec = createSingleThreadDaemonScheduler("yiclass-reminder");
          fallbackReminderExecutor = exec;
        }
      }
    }
    return exec;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    AppCompatDelegate.setDefaultNightMode(new Settings(this).theme());
    // Material 3 Expressive dynamic color (Android 12+), opt-in from Settings.
    DynamicColors.applyToActivitiesIfAvailable(
        this,
        new DynamicColorsOptions.Builder()
            .setPrecondition((activity, theme) -> new Settings(activity).dynamicColor())
            .build());
  }
}
