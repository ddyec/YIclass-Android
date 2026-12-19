package com.ddyec.yiclass;

import android.app.Application;
import androidx.appcompat.app.AppCompatDelegate;
import com.ddyec.yiclass.data.Settings;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.DynamicColorsOptions;

public class YIApplication extends Application {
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
