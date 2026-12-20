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

  private final ScheduledExecutorService historyExecutor = createHistoryExecutor();

  private static ScheduledExecutorService createHistoryExecutor() {
    return Executors.newSingleThreadScheduledExecutor(
        r -> {
          Thread t = new Thread(r, "yiclass-history");
          t.setDaemon(true);
          return t;
        });
  }

  public ScheduledExecutorService historyExecutor() {
    return historyExecutor;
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
          exec = createHistoryExecutor();
          fallbackHistoryExecutor = exec;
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
