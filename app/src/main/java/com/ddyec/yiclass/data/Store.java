package com.ddyec.yiclass.data;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.util.Log;
import com.ddyec.yiclass.core.*;
import com.google.gson.*;
import java.util.*;
import java.util.function.IntConsumer;

public final class Store extends SQLiteOpenHelper {
  private static final String TAG = "Store";
  public static final Gson JSON = new Gson();
  private static final int DB_VERSION = 2;

  static volatile Runnable onSnapshotForTest;
  static volatile Runnable onRevisionForTest;
  static volatile Runnable onReplaceForTest;
  static volatile IntConsumer onRowWritesForTest;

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
        item.sanitize();
        clearLegacyPdfNotes(item);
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

  private static void clearLegacyPdfNotes(Item i) {
    if (i != null
        && i.notes != null
        && (i.notes.startsWith("由本地 PDF 导入") || i.notes.startsWith("由本地PDF导入"))) {
      i.notes = "";
    }
  }

  private static void validateAndNormalize(Item i) {
    i.validate();
    clearLegacyPdfNotes(i);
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
            validateAndNormalize(i);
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

  public List<Item> applyChanges(
      long expected, List<Item> upserts, Collection<String> deleteIds) {
    List<Item> prepared = new ArrayList<>(upserts == null ? 0 : upserts.size());
    Set<String> upsertIds = new HashSet<>();
    if (upserts != null) {
      for (Item raw : upserts) {
        if (raw == null) throw new IllegalArgumentException("课程字段不完整");
        Item i = raw.copy();
        validateAndNormalize(i);
        if (!upsertIds.add(i.id)) throw new IllegalArgumentException("重复课程ID");
        prepared.add(i);
      }
    }
    List<String> deletes = new ArrayList<>(deleteIds == null ? 0 : deleteIds.size());
    if (deleteIds != null) {
      Set<String> seenDeletes = new HashSet<>();
      for (String id : deleteIds) {
        if (id == null || id.trim().isEmpty() || id.length() > Item.MAX_ID_LENGTH) {
          throw new IllegalArgumentException("课程 ID 无效或过长（最多" + Item.MAX_ID_LENGTH + "字）");
        }
        if (!upsertIds.contains(id) && seenDeletes.add(id)) {
          deletes.add(id);
        }
      }
    }
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    int rowWrites = 0;
    try {
      long revision =
          android.database.DatabaseUtils.longForQuery(db, "SELECT revision FROM meta", null);
      if (revision != expected) throw new IllegalStateException("课表已改变，请重新预览后保存");
      if (!deletes.isEmpty()) {
        try (SQLiteStatement deleteStmt = db.compileStatement("DELETE FROM items WHERE id = ?")) {
          for (String id : deletes) {
            deleteStmt.clearBindings();
            deleteStmt.bindString(1, id);
            rowWrites += deleteStmt.executeUpdateDelete();
          }
        }
      }
      if (!prepared.isEmpty()) {
        try (SQLiteStatement updateStmt =
            db.compileStatement("UPDATE items SET payload = ? WHERE id = ?")) {
          SQLiteStatement insertStmt = null;
          try {
            for (Item i : prepared) {
              String payload = JSON.toJson(i);
              updateStmt.clearBindings();
              updateStmt.bindString(1, payload);
              updateStmt.bindString(2, i.id);
              int updated = updateStmt.executeUpdateDelete();
              if (updated == 0) {
                if (insertStmt == null) {
                  insertStmt =
                      db.compileStatement("INSERT INTO items(id, payload) VALUES(?, ?)");
                }
                insertStmt.clearBindings();
                insertStmt.bindString(1, i.id);
                insertStmt.bindString(2, payload);
                insertStmt.executeInsert();
              }
              rowWrites++;
            }
          } finally {
            if (insertStmt != null) insertStmt.close();
          }
        }
      }
      db.execSQL("UPDATE meta SET revision=revision+1");
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    IntConsumer hook = onRowWritesForTest;
    if (hook != null) hook.accept(rowWrites);
    return prepared;
  }

  public Item upsert(long expected, Item item) {
    if (item == null) throw new IllegalArgumentException("课程字段不完整");
    return applyChanges(expected, Collections.singletonList(item), Collections.emptyList()).get(0);
  }

  public void delete(long expected, String id) {
    if (id == null || id.trim().isEmpty() || id.length() > Item.MAX_ID_LENGTH) {
      throw new IllegalArgumentException("课程 ID 无效或过长（最多" + Item.MAX_ID_LENGTH + "字）");
    }
    applyChanges(expected, Collections.emptyList(), Collections.singletonList(id));
  }

  public Item toggleDone(long expected, String id) {
    if (id == null || id.trim().isEmpty() || id.length() > Item.MAX_ID_LENGTH) {
      throw new IllegalArgumentException("课程 ID 无效或过长（最多" + Item.MAX_ID_LENGTH + "字）");
    }
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    Item updatedItem = null;
    try {
      long revision =
          android.database.DatabaseUtils.longForQuery(db, "SELECT revision FROM meta", null);
      if (revision != expected) throw new IllegalStateException("课表已改变，请重新预览后保存");
      String raw = null;
      try (Cursor c = db.rawQuery("SELECT payload FROM items WHERE id = ?", new String[] {id})) {
        if (c.moveToFirst() && !c.isNull(0)) {
          raw = c.getString(0);
        }
      }
      if (raw == null) {
        return null;
      }
      Item item = JSON.fromJson(raw, Item.class);
      if (item == null) throw new IllegalStateException("课程数据损坏");
      if (item.location == null) item.location = "";
      if (item.teacher == null) item.teacher = "";
      if (item.notes == null) item.notes = "";
      if (item.excludedDates == null) item.excludedDates = new HashSet<>();
      item.done = !item.done;
      validateAndNormalize(item);
      String payload = JSON.toJson(item);
      try (SQLiteStatement updateStmt =
          db.compileStatement("UPDATE items SET payload = ? WHERE id = ?")) {
        updateStmt.bindString(1, payload);
        updateStmt.bindString(2, id);
        updateStmt.executeUpdateDelete();
      }
      db.execSQL("UPDATE meta SET revision=revision+1");
      db.setTransactionSuccessful();
      updatedItem = item;
    } finally {
      db.endTransaction();
    }
    IntConsumer hook = onRowWritesForTest;
    if (hook != null) hook.accept(1);
    return updatedItem;
  }

  public void replace(long expected, List<Item> items) {
    if (items == null) throw new IllegalArgumentException("课表内容不能为空");
    List<Item> sanitized = new ArrayList<>(items.size());
    Set<String> ids = new HashSet<>();
    for (Item raw : items) {
      if (raw == null) throw new IllegalArgumentException("课程字段不完整");
      Item i = raw.copy();
      validateAndNormalize(i);
      if (!ids.add(i.id)) throw new IllegalArgumentException("重复课程ID");
      sanitized.add(i);
    }
    Runnable replaceHook = onReplaceForTest;
    if (replaceHook != null) replaceHook.run();
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      long revision =
          android.database.DatabaseUtils.longForQuery(db, "SELECT revision FROM meta", null);
      if (revision != expected) throw new IllegalStateException("课表已改变，请重新预览后保存");
      db.delete("items", null, null);
      if (!sanitized.isEmpty()) {
        try (SQLiteStatement insertStmt =
            db.compileStatement("INSERT INTO items(id, payload) VALUES(?, ?)")) {
          for (Item i : sanitized) {
            insertStmt.clearBindings();
            insertStmt.bindString(1, i.id);
            insertStmt.bindString(2, JSON.toJson(i));
            insertStmt.executeInsert();
          }
        }
      }
      db.execSQL("UPDATE meta SET revision=revision+1");
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    IntConsumer writeHook = onRowWritesForTest;
    if (writeHook != null) writeHook.accept(sanitized.size());
  }
}
