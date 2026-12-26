package com.ddyec.yiclass.reminder;

import android.content.*;
import com.ddyec.yiclass.data.Store;

public class ReminderReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context c, Intent intent) {
    PendingResult pending = goAsync();
    long scheduledAt = intent != null ? intent.getLongExtra("at", 0) : 0;
    new Thread(
            () -> {
              try {
                Store.Snapshot snapshot;
                try (Store store = new Store(c)) {
                  snapshot = store.snapshot();
                }
                Reminders.deliver(c, scheduledAt, snapshot.items());
                Reminders.forceRefresh(c, snapshot.revision(), snapshot.items());
              } finally {
                if (pending != null) {
                  pending.finish();
                }
              }
            },
            "reminders")
        .start();
  }
}
