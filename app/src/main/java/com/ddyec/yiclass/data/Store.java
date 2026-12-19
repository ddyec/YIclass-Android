package com.ddyec.yiclass.data;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.util.Log;
import com.ddyec.yiclass.core.*;
import com.google.gson.*;
import java.util.*;

public final class Store extends SQLiteOpenHelper {
  private static final String TAG = "Store";
  public static final Gson JSON = new Gson();

  public record Snapshot(long revision, List<Item> items) {}

  public Store(Context c) {
    super(c.getApplicationContext(), "yiclass.db", null, 1);
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE items(id TEXT PRIMARY KEY, payload TEXT NOT NULL)");
    db.execSQL("CREATE TABLE meta(revision INTEGER NOT NULL)");
    db.execSQL("INSERT INTO meta VALUES(0)");
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int old, int next) {
    throw new IllegalStateException("不支持的数据库迁移");
  }

  public Snapshot snapshot() {
    SQLiteDatabase db = getReadableDatabase();
    db.beginTransaction();
    try {
      long revision =
          android.database.DatabaseUtils.longForQuery(db, "SELECT revision FROM meta", null);
      List<Item> list = new ArrayList<>();
      Set<String> seenIds = new HashSet<>();
      try (Cursor c = db.rawQuery("SELECT payload FROM items ORDER BY rowid", null)) {
        while (c.moveToNext()) {
          try {
            Item i = JSON.fromJson(c.getString(0), Item.class);
            if (i == null) {
              Log.w(TAG, "Skipping null schedule item row");
              continue;
            }
            if (i.location == null) i.location = "";
            if (i.teacher == null) i.teacher = "";
            if (i.notes == null) i.notes = "";
            if (i.excludedDates == null) i.excludedDates = new HashSet<>();
            i.sanitize();
            if (i.notes.startsWith("由本地 PDF 导入") || i.notes.startsWith("由本地PDF导入")) {
              i.notes = "";
            }
            i.validate();
            if (!seenIds.add(i.id)) {
              Log.w(TAG, "Skipping duplicate schedule item row: " + i.id);
              continue;
            }
            list.add(i);
          } catch (RuntimeException e) {
            Log.w(TAG, "Skipping invalid schedule item row", e);
          }
        }
      }
      db.setTransactionSuccessful();
      return new Snapshot(revision, list);
    } finally {
      db.endTransaction();
    }
  }

  public void replace(long expected, List<Item> items) {
    if (items == null) throw new IllegalArgumentException("课表内容不能为空");
    List<Item> sanitized = new ArrayList<>(items.size());
    Set<String> ids = new HashSet<>();
    for (Item raw : items) {
      if (raw == null) throw new IllegalArgumentException("课程字段不完整");
      Item i = JSON.fromJson(JSON.toJson(raw), Item.class);
      i.sanitize();
      i.validate();
      if (!ids.add(i.id)) throw new IllegalArgumentException("重复课程ID");
      sanitized.add(i);
    }
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      long revision =
          android.database.DatabaseUtils.longForQuery(db, "SELECT revision FROM meta", null);
      if (revision != expected) throw new IllegalStateException("课表已改变，请重新预览后保存");
      db.delete("items", null, null);
      for (Item i : sanitized) {
        ContentValues v = new ContentValues();
        v.put("id", i.id);
        v.put("payload", JSON.toJson(i));
        db.insertOrThrow("items", null, v);
      }
      db.execSQL("UPDATE meta SET revision=revision+1");
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }
}
