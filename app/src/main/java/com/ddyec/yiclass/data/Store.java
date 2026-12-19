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
  private static final int DB_VERSION = 2;

  static volatile Runnable onSnapshotForTest;
  static volatile Runnable onRevisionForTest;

  public record Snapshot(long revision, List<Item> items) {}

  public Store(Context c) {
    super(c.getApplicationContext(), "yiclass.db", null, DB_VERSION);
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE items(id TEXT PRIMARY KEY, payload TEXT NOT NULL)");
    db.execSQL("CREATE TABLE meta(revision INTEGER NOT NULL)");
    db.execSQL("INSERT INTO meta VALUES(0)");
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int old, int next) {
    if (old < 2) {
      cleanLegacyRows(db);
    }
  }

  private static void cleanLegacyRows(SQLiteDatabase db) {
    List<String[]> updates = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id, payload FROM items ORDER BY rowid", null)) {
      while (c.moveToNext()) {
        String id = c.getString(0);
        String raw = c.getString(1);
        Item item = JSON.fromJson(raw, Item.class);
        if (item == null) continue;
        sanitize(item);
        String cleaned = JSON.toJson(item);
        if (!cleaned.equals(raw)) {
          updates.add(new String[] {id, cleaned});
        }
      }
    }
    for (String[] pair : updates) {
      ContentValues v = new ContentValues();
      v.put("payload", pair[1]);
      db.update("items", v, "id = ?", new String[] {pair[0]});
    }
  }

  private static void sanitize(Item i) {
    if (i == null) return;
    if (i.title != null) i.title = PdfTableParser.cleanSymbols(i.title).trim();
    if (i.location != null) i.location = PdfTableParser.cleanSymbols(i.location).trim();
    if (i.teacher != null) i.teacher = PdfTableParser.cleanSymbols(i.teacher).trim();
    if (i.notes != null) {
      i.notes = PdfTableParser.cleanSymbols(i.notes);
      if (i.notes.startsWith("由本地 PDF 导入") || i.notes.startsWith("由本地PDF导入")) {
        i.notes = "";
      }
    }
  }

  public long revision() {
    Runnable hook = onRevisionForTest;
    if (hook != null) hook.run();
    SQLiteDatabase db = getReadableDatabase();
    return android.database.DatabaseUtils.longForQuery(db, "SELECT revision FROM meta", null);
  }

  public Snapshot snapshot() {
    Runnable hook = onSnapshotForTest;
    if (hook != null) hook.run();
    SQLiteDatabase db = getReadableDatabase();
    long revision = 0L;
    List<Item> list = new ArrayList<>();
    Set<String> seenIds = new HashSet<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT m.revision, i.payload FROM meta m LEFT JOIN items i ON 1=1 ORDER BY i.rowid",
            null)) {
      while (c.moveToNext()) {
        revision = c.getLong(0);
        if (!c.isNull(1)) {
          try {
            Item i = JSON.fromJson(c.getString(1), Item.class);
            if (i == null) {
              Log.w(TAG, "Skipping null schedule item row");
              continue;
            }
            if (i.location == null) i.location = "";
            if (i.teacher == null) i.teacher = "";
            if (i.notes == null) i.notes = "";
            if (i.excludedDates == null) i.excludedDates = new HashSet<>();
            sanitize(i);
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
    }
    return new Snapshot(revision, list);
  }

  public void replace(long expected, List<Item> items) {
    if (items == null) throw new IllegalArgumentException("课表内容不能为空");
    List<Item> sanitized = new ArrayList<>(items.size());
    Set<String> ids = new HashSet<>();
    for (Item raw : items) {
      if (raw == null) throw new IllegalArgumentException("课程字段不完整");
      Item i = JSON.fromJson(JSON.toJson(raw), Item.class);
      sanitize(i);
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
