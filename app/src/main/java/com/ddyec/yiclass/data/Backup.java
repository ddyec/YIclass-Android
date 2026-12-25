package com.ddyec.yiclass.data;

import com.ddyec.yiclass.core.Item;
import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

public final class Backup {
  private static final int MAX_ITEMS = 5000;

  public static String export(Store.Snapshot snapshot, Settings settings) {
    StringWriter out = new StringWriter();
    try {
      export(snapshot, settings, out);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toString();
  }

  public static void export(Store.Snapshot snapshot, Settings settings, OutputStream out)
      throws IOException {
    BufferedWriter writer =
        new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
    export(snapshot, settings, writer);
    writer.flush();
  }

  public static void export(Store.Snapshot snapshot, Settings settings, Writer out)
      throws IOException {
    JsonWriter writer = Store.JSON.newJsonWriter(out);
    writer.beginObject();
    writer.name("format").value("yiclass-native");
    writer.name("version").value(1);
    writer.name("term").value(settings.term().toString());
    writer.name("zone").value(settings.zone().getId());
    writer.name("starts").value(settings.get("starts", ""));
    writer.name("ends").value(settings.get("ends", ""));
    writer.name("items");
    List<Item> items = snapshot.items();
    if (items == null) {
      boolean serializeNulls = writer.getSerializeNulls();
      writer.setSerializeNulls(true);
      writer.nullValue();
      writer.setSerializeNulls(serializeNulls);
    } else {
      TypeAdapter<Item> itemAdapter = Store.JSON.getAdapter(Item.class);
      writer.beginArray();
      for (Item item : items) {
        itemAdapter.write(writer, item);
      }
      writer.endArray();
    }
    writer.endObject();
    writer.flush();
  }

  public record Decoded(List<Item> items, String term, String zone, String starts, String ends) {}

  public static Decoded decode(String input) {
    if (input == null) throw new IllegalArgumentException("不支持的备份格式");
    String format = null;
    Integer version = null;
    String termRaw = null;
    String zoneRaw = null;
    String starts = "";
    String ends = "";
    List<Item> items = null;

    TypeAdapter<Item> itemAdapter = Store.JSON.getAdapter(Item.class);
    try (JsonReader reader = new JsonReader(new StringReader(input))) {
      if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        throw new IllegalArgumentException("不支持的备份格式");
      }
      reader.beginObject();
      while (reader.hasNext()) {
        String name = reader.nextName();
        switch (name) {
          case "format" -> format = readNullableStringOrSkip(reader);
          case "version" -> {
            JsonToken token = reader.peek();
            if (token == JsonToken.NUMBER || token == JsonToken.STRING) {
              try {
                version = reader.nextInt();
              } catch (NumberFormatException e) {
                version = null;
              }
            } else {
              reader.skipValue();
              version = null;
            }
          }
          case "term" -> termRaw = readNullableString(reader, "缺少学期首周");
          case "zone" -> zoneRaw = readNullableString(reader, "缺少时区");
          case "starts" -> {
            if (reader.peek() == JsonToken.NULL) {
              reader.nextNull();
              starts = "";
            } else {
              starts = reader.nextString();
            }
          }
          case "ends" -> {
            if (reader.peek() == JsonToken.NULL) {
              reader.nextNull();
              ends = "";
            } else {
              ends = reader.nextString();
            }
          }
          case "items" -> items = readBoundedItems(reader, itemAdapter);
          default -> reader.skipValue();
        }
      }
      reader.endObject();
      if (reader.peek() != JsonToken.END_DOCUMENT) {
        throw new JsonSyntaxException("Unexpected trailing token");
      }
    } catch (IOException e) {
      throw new JsonSyntaxException(e);
    }

    if (!"yiclass-native".equals(format) || version == null || version != 1) {
      throw new IllegalArgumentException("不支持的备份格式");
    }
    if (termRaw == null) throw new IllegalArgumentException("缺少学期首周");
    if (zoneRaw == null) throw new IllegalArgumentException("缺少时区");
    LocalDate term =
        com.ddyec.yiclass.core.Schedule.parseTermMonday(termRaw, LocalDate.now().getYear());
    String zone = ZoneId.of(zoneRaw).getId();
    if (items == null) throw new IllegalArgumentException("备份条目过多");
    Set<String> ids = new HashSet<>();
    for (Item i : items) {
      if (i == null) throw new IllegalArgumentException("备份包含无效条目");
      i.sanitize();
      i.validate();
      if (!ids.add(i.id)) throw new IllegalArgumentException("备份包含重复ID");
    }
    validateSlots(starts, ends);
    return new Decoded(items, term.toString(), zone, starts, ends);
  }

  private static String readNullableStringOrSkip(JsonReader reader) throws IOException {
    JsonToken token = reader.peek();
    if (token == JsonToken.STRING || token == JsonToken.NUMBER) {
      return reader.nextString();
    }
    reader.skipValue();
    return null;
  }

  private static String readNullableString(JsonReader reader, String errorMessage)
      throws IOException {
    if (reader.peek() == JsonToken.NULL) {
      reader.nextNull();
      return null;
    }
    if (reader.peek() != JsonToken.STRING && reader.peek() != JsonToken.NUMBER) {
      throw new IllegalArgumentException(errorMessage);
    }
    return reader.nextString();
  }

  private static List<Item> readBoundedItems(JsonReader reader, TypeAdapter<Item> itemAdapter)
      throws IOException {
    if (reader.peek() == JsonToken.NULL) {
      reader.nextNull();
      return null;
    }
    if (reader.peek() != JsonToken.BEGIN_ARRAY) {
      throw new IllegalArgumentException("备份条目格式无效");
    }
    List<Item> list = new ArrayList<>();
    reader.beginArray();
    int count = 0;
    while (reader.hasNext()) {
      if (++count > MAX_ITEMS) {
        throw new IllegalArgumentException("备份条目过多");
      }
      list.add(itemAdapter.read(reader));
    }
    reader.endArray();
    return list;
  }

  public static void validateSlots(String starts, String ends) {
    if (starts.isEmpty() && ends.isEmpty()) return;
    String[] a = starts.split(","), b = ends.split(",");
    if (a.length != 10 || b.length != 10) throw new IllegalArgumentException("需要10节课的作息时间");
    int previous = 0;
    for (int i = 0; i < 10; i++) {
      int start = Integer.parseInt(a[i]), end = Integer.parseInt(b[i]);
      if (start < previous || end <= start || end > 1440)
        throw new IllegalArgumentException("作息时间必须顺序排列且不重叠");
      previous = end;
    }
  }
}
