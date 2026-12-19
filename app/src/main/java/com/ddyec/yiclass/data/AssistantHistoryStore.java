package com.ddyec.yiclass.data;

import android.content.Context;
import com.ddyec.yiclass.ai.AssistantClient;
import com.ddyec.yiclass.core.Item;
import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class AssistantHistoryStore {
  private static final Gson JSON = Store.JSON;
  private static final int MAX_CONVERSATIONS = 30;
  private static final int MAX_REVISIONS = 20;

  public static final class Message {
    public String role = "";
    public String content = "";
    public String attachmentLabel = "";
    public List<String> summaryLines = new ArrayList<>();
    public List<String> conflicts = new ArrayList<>();

    public Message() {}

    public Message(String role, String content) {
      this.role = role;
      this.content = content;
    }
  }

  public static final class Conversation {
    public String id = UUID.randomUUID().toString();
    public String title = "新对话";
    public long updatedAt = System.currentTimeMillis();
    public List<Message> messages = new ArrayList<>();
    public List<AssistantClient.Turn> modelHistory = new ArrayList<>();
  }

  public static final class Revision {
    public String id = UUID.randomUUID().toString();
    public String title = "";
    public long createdAt = System.currentTimeMillis();
    public List<Item> items = new ArrayList<>();
  }

  public static final class Archive {
    public List<Conversation> conversations = new ArrayList<>();
    public List<Revision> revisions = new ArrayList<>();
  }

  static volatile Runnable onLoadForTest;

  private final Context appContext;
  private File file;
  private long writeGeneration = 0L;

  public AssistantHistoryStore(Context context) {
    this.appContext = context.getApplicationContext();
  }

  private File historyFile() {
    if (file == null) {
      file = new File(appContext.getFilesDir(), "assistant-history.json");
    }
    return file;
  }

  public synchronized long stamp() {
    File target = historyFile();
    if (!target.exists()) return (writeGeneration << 32) ^ -1L;
    return (writeGeneration << 32) ^ (target.lastModified() * 31L + target.length());
  }

  public synchronized Archive load() {
    Runnable hook = onLoadForTest;
    if (hook != null) hook.run();
    File target = historyFile();
    if (!target.exists()) return new Archive();
    try {
      String raw = readUtf8(target);
      Archive parsed = JSON.fromJson(raw, Archive.class);
      if (parsed == null) return new Archive();
      if (parsed.conversations == null) parsed.conversations = new ArrayList<>();
      if (parsed.revisions == null) parsed.revisions = new ArrayList<>();
      return parsed;
    } catch (Exception ignored) {
      return new Archive();
    }
  }

  public synchronized void saveConversation(Conversation conversation) {
    if (conversation == null || conversation.messages == null || conversation.messages.isEmpty()) {
      return;
    }
    Archive archive = load();
    archive.conversations.removeIf(c -> c == null || Objects.equals(c.id, conversation.id));
    conversation.updatedAt = System.currentTimeMillis();
    if (conversation.title == null || conversation.title.trim().isEmpty()) {
      conversation.title = deriveTitle(conversation.messages);
    }
    for (Message m : conversation.messages) {
      if (m != null
          && m.conflicts != null
          && m.conflicts.size() > com.ddyec.yiclass.core.Schedule.MAX_CONFLICTS) {
        m.conflicts =
            new ArrayList<>(m.conflicts.subList(0, com.ddyec.yiclass.core.Schedule.MAX_CONFLICTS));
      }
    }
    archive.conversations.add(0, conversation);
    if (archive.conversations.size() > MAX_CONVERSATIONS) {
      archive.conversations =
          new ArrayList<>(archive.conversations.subList(0, MAX_CONVERSATIONS));
    }
    write(archive);
  }

  public synchronized void deleteConversation(String id) {
    Archive archive = load();
    if (archive.conversations.removeIf(c -> c != null && Objects.equals(c.id, id))) {
      write(archive);
    }
  }

  public synchronized void recordRevision(String title, List<Item> beforeItems) {
    Archive archive = load();
    Revision rev = new Revision();
    rev.id = UUID.randomUUID().toString();
    rev.title = title == null || title.trim().isEmpty() ? "课表修改" : title.trim();
    rev.createdAt = System.currentTimeMillis();
    rev.items = new ArrayList<>();
    for (Item item : beforeItems) {
      rev.items.add(JSON.fromJson(JSON.toJson(item), Item.class));
    }
    archive.revisions.add(0, rev);
    if (archive.revisions.size() > MAX_REVISIONS) {
      archive.revisions = new ArrayList<>(archive.revisions.subList(0, MAX_REVISIONS));
    }
    write(archive);
  }

  public static String deriveTitle(List<Message> messages) {
    for (Message m : messages) {
      if ("user".equals(m.role) && m.content != null && !m.content.trim().isEmpty()) {
        String clean = m.content.trim().replaceAll("\\s+", " ");
        return clean.length() > 26 ? clean.substring(0, 26) + "…" : clean;
      }
    }
    return "新对话";
  }

  private void write(Archive archive) {
    try {
      File target = historyFile();
      byte[] payload = JSON.toJson(archive).getBytes(StandardCharsets.UTF_8);
      File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        out.write(payload);
        out.getFD().sync();
      }
      if (!tmp.renameTo(target)) {
        try (FileOutputStream out = new FileOutputStream(target)) {
          out.write(payload);
        }
        tmp.delete();
      }
      writeGeneration++;
    } catch (Exception ignored) {
    }
  }

  private static String readUtf8(File target) throws IOException {
    try (FileInputStream in = new FileInputStream(target);
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) != -1) {
        out.write(buf, 0, n);
      }
      return out.toString(StandardCharsets.UTF_8.name());
    }
  }
}
