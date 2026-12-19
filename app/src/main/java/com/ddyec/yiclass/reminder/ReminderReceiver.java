package com.ddyec.yiclass.reminder;

import android.content.*;
import com.ddyec.yiclass.core.Item;
import com.ddyec.yiclass.data.Store;
import java.util.List;

public class ReminderReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context c, Intent intent) {
    PendingResult pending = goAsync();
    long scheduledAt = intent != null ? intent.getLongExtra("at", 0) : 0;
    new Thread(
            () -> {
              try {
                List<Item> items;
                try (Store store = new Store(c)) {
                  items = store.snapshot().items();
                }
                Reminders.deliver(c, scheduledAt, items);
                Reminders.refresh(c, items);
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
