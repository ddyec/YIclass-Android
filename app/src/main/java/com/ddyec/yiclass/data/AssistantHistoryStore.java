package com.ddyec.yiclass.data;

import android.content.Context;
import com.ddyec.yiclass.ai.AssistantClient;
import com.ddyec.yiclass.core.Item;
import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class AssistantHistoryStore {
  private static final Gson JSON = Store.JSON;
  private static final int MAX_CONVERSATIONS = 30;
  private static final int MAX_REVISIONS = 20;
  public static final long DEFAULT_FLUSH_DEBOUNCE_MS = 350L;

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

  public static final class ConversationSummary {
    public final String id;
    public final String title;
    public final long updatedAt;

    public ConversationSummary(String id, String title, long updatedAt) {
      this.id = id == null ? "" : id;
      this.title = title == null ? "" : title;
      this.updatedAt = updatedAt;
    }
  }

  public static final class RevisionSummary {
    public final String id;
    public final String title;
    public final long createdAt;
    public final int itemCount;

    public RevisionSummary(String id, String title, long createdAt, int itemCount) {
      this.id = id == null ? "" : id;
      this.title = title == null ? "" : title;
      this.createdAt = createdAt;
      this.itemCount = Math.max(0, itemCount);
    }
  }

  public static final class ArchiveSummary {
    public final List<ConversationSummary> conversations;
    public final List<RevisionSummary> revisions;

    public ArchiveSummary() {
      this(Collections.emptyList(), Collections.emptyList());
    }

    public ArchiveSummary(
        List<ConversationSummary> conversations, List<RevisionSummary> revisions) {
      this.conversations =
          conversations == null
              ? Collections.emptyList()
              : Collections.unmodifiableList(new ArrayList<>(conversations));
      this.revisions =
          revisions == null
              ? Collections.emptyList()
              : Collections.unmodifiableList(new ArrayList<>(revisions));
    }
  }

  static volatile Runnable onLoadForTest;
  static volatile Runnable onWriteForTest;
  static volatile Runnable onCopyArchiveForTest;

  private final Context appContext;
  private final ScheduledExecutorService flushScheduler;
  private final long flushDebounceMs;
  private File file;
  private Archive cachedArchive;
  private boolean cachedFileExists = false;
  private long cachedLastModified = Long.MIN_VALUE;
  private long cachedLength = Long.MIN_VALUE;
  private boolean dirty = false;
  private ScheduledFuture<?> pendingFlush;
  private long writeGeneration = 0L;

  public AssistantHistoryStore(Context context) {
    this(context, null, 0L);
  }

  public AssistantHistoryStore(Context context, ScheduledExecutorService flushScheduler) {
    this(context, flushScheduler, DEFAULT_FLUSH_DEBOUNCE_MS);
  }

  public AssistantHistoryStore(
      Context context, ScheduledExecutorService flushScheduler, long flushDebounceMs) {
    this.appContext = context.getApplicationContext();
    this.flushScheduler = flushScheduler;
    this.flushDebounceMs = Math.max(0L, flushDebounceMs);
  }

  private File historyFile() {
    if (file == null) {
      file = new File(appContext.getFilesDir(), "assistant-history.json");
    }
    return file;
  }

  private boolean isCacheValid(File target) {
    if (cachedArchive == null) return false;
    if (dirty) return true;
    boolean exists = target.exists();
    if (exists != cachedFileExists) return false;
    if (!exists) return true;
    return target.lastModified() == cachedLastModified && target.length() == cachedLength;
  }

  private void updateCacheMeta(File target, Archive archive) {
    this.cachedArchive = archive;
    this.cachedFileExists = target.exists();
    if (this.cachedFileExists) {
      this.cachedLastModified = target.lastModified();
      this.cachedLength = target.length();
    } else {
      this.cachedLastModified = Long.MIN_VALUE;
      this.cachedLength = Long.MIN_VALUE;
    }
  }

  private void invalidateCache() {
    this.cachedArchive = null;
    this.cachedFileExists = false;
    this.cachedLastModified = Long.MIN_VALUE;
    this.cachedLength = Long.MIN_VALUE;
    this.dirty = false;
    this.writeGeneration++;
  }

  private Archive ensureLoaded() {
    File target = historyFile();
    if (isCacheValid(target)) {
      return cachedArchive;
    }
    return loadFromDisk(target);
  }

  private Archive loadFromDisk(File target) {
    Runnable hook = onLoadForTest;
    if (hook != null) hook.run();
    if (!target.exists()) {
      Archive empty = new Archive();
      this.writeGeneration++;
      updateCacheMeta(target, empty);
      return empty;
    }
    try {
      String raw = readUtf8(target);
      Archive parsed = JSON.fromJson(raw, Archive.class);
      if (parsed == null) parsed = new Archive();
      if (parsed.conversations == null) parsed.conversations = new ArrayList<>();
      if (parsed.revisions == null) parsed.revisions = new ArrayList<>();
      this.writeGeneration++;
      updateCacheMeta(target, parsed);
      return parsed;
    } catch (Exception ignored) {
      Archive empty = new Archive();
      this.writeGeneration++;
      updateCacheMeta(target, empty);
      return empty;
    }
  }

  public synchronized long stamp() {
    File target = historyFile();
    if (cachedArchive != null && isCacheValid(target)) {
      return writeGeneration;
    }
    long diskHash = target.exists() ? (target.lastModified() * 31L + target.length()) : -1L;
    return (writeGeneration << 32) ^ (diskHash & 0xFFFFFFFFL) ^ 0x9E3779B97F4A7C15L;
  }

  public synchronized void flush() {
    flushLocked(true);
  }

  private synchronized void flushFromTimer() {
    flushLocked(false);
  }

  private void flushLocked(boolean cancelPending) {
    ScheduledFuture<?> scheduled = pendingFlush;
    pendingFlush = null;
    if (cancelPending && scheduled != null && !scheduled.isDone()) {
      scheduled.cancel(false);
    }
    if (!dirty || cachedArchive == null) {
      return;
    }
    write(cachedArchive);
  }

  private void markDirtyAndScheduleFlush(Archive archive) {
    this.cachedArchive = archive;
    this.dirty = true;
    this.writeGeneration++;
    if (flushScheduler == null || flushDebounceMs <= 0L) {
      flushLocked(true);
      return;
    }
    if (pendingFlush != null && !pendingFlush.isDone()) {
      pendingFlush.cancel(false);
    }
    try {
      pendingFlush =
          flushScheduler.schedule(this::flushFromTimer, flushDebounceMs, TimeUnit.MILLISECONDS);
    } catch (RejectedExecutionException ignored) {
      pendingFlush = null;
      flushLocked(false);
    }
  }

  public synchronized Archive load() {
    return copyArchive(ensureLoaded());
  }

  public synchronized ArchiveSummary loadSummary() {
    return summarizeArchive(ensureLoaded());
  }

  private Archive saveConversationLocked(Conversation conversation) {
    Archive archive = ensureLoaded();
    if (conversation == null || conversation.messages == null || conversation.messages.isEmpty()) {
      return archive;
    }
    conversation.updatedAt = System.currentTimeMillis();
    if (conversation.title == null || conversation.title.trim().isEmpty()) {
      conversation.title = deriveTitle(conversation.messages);
    }
    Conversation stored = copyConversation(conversation);
    for (Message m : stored.messages) {
      if (m != null
          && m.conflicts != null
          && m.conflicts.size() > com.ddyec.yiclass.core.Schedule.MAX_CONFLICTS) {
        m.conflicts =
            new ArrayList<>(m.conflicts.subList(0, com.ddyec.yiclass.core.Schedule.MAX_CONFLICTS));
      }
    }
    archive.conversations.removeIf(c -> c == null || Objects.equals(c.id, stored.id));
    archive.conversations.add(0, stored);
    if (archive.conversations.size() > MAX_CONVERSATIONS) {
      archive.conversations =
          new ArrayList<>(archive.conversations.subList(0, MAX_CONVERSATIONS));
    }
    markDirtyAndScheduleFlush(archive);
    return archive;
  }

  public synchronized Archive saveConversation(Conversation conversation) {
    return copyArchive(saveConversationLocked(conversation));
  }

  public synchronized ArchiveSummary saveConversationSummary(Conversation conversation) {
    return summarizeArchive(saveConversationLocked(conversation));
  }

  private Archive deleteConversationLocked(String id) {
    Archive archive = ensureLoaded();
    if (archive.conversations.removeIf(c -> c != null && Objects.equals(c.id, id))) {
      markDirtyAndScheduleFlush(archive);
    }
    return archive;
  }

  public synchronized Archive deleteConversation(String id) {
    return copyArchive(deleteConversationLocked(id));
  }

  public synchronized ArchiveSummary deleteConversationSummary(String id) {
    return summarizeArchive(deleteConversationLocked(id));
  }

  private Archive recordRevisionLocked(String title, List<Item> beforeItems) {
    Archive archive = ensureLoaded();
    Revision rev = new Revision();
    rev.id = UUID.randomUUID().toString();
    rev.title = title == null || title.trim().isEmpty() ? "课表修改" : title.trim();
    rev.createdAt = System.currentTimeMillis();
    int count = beforeItems == null ? 0 : beforeItems.size();
    rev.items = new ArrayList<>(count);
    if (beforeItems != null) {
      for (Item item : beforeItems) {
        if (item != null) {
          rev.items.add(item.copy());
        }
      }
    }
    archive.revisions.add(0, rev);
    if (archive.revisions.size() > MAX_REVISIONS) {
      archive.revisions = new ArrayList<>(archive.revisions.subList(0, MAX_REVISIONS));
    }
    markDirtyAndScheduleFlush(archive);
    return archive;
  }

  public synchronized Archive recordRevision(String title, List<Item> beforeItems) {
    return copyArchive(recordRevisionLocked(title, beforeItems));
  }

  public synchronized ArchiveSummary recordRevisionSummary(String title, List<Item> beforeItems) {
    return summarizeArchive(recordRevisionLocked(title, beforeItems));
  }

  public synchronized Conversation getConversation(String id) {
    if (id == null) return null;
    Archive archive = ensureLoaded();
    if (archive.conversations == null) return null;
    for (Conversation c : archive.conversations) {
      if (c != null && Objects.equals(c.id, id)) {
        return copyConversation(c);
      }
    }
    return null;
  }

  public synchronized List<Item> getRevisionItems(String id) {
    if (id == null) return null;
    Archive archive = ensureLoaded();
    if (archive.revisions == null) return null;
    for (Revision r : archive.revisions) {
      if (r != null && Objects.equals(r.id, id)) {
        List<Item> out = new ArrayList<>(r.items == null ? 0 : r.items.size());
        if (r.items != null) {
          for (Item item : r.items) {
            if (item != null) out.add(item.copy());
          }
        }
        return out;
      }
    }
    return null;
  }

  public static ArchiveSummary summarizeArchive(Archive src) {
    if (src == null) return new ArchiveSummary();
    List<ConversationSummary> convs =
        src.conversations == null
            ? Collections.emptyList()
            : new ArrayList<>(src.conversations.size());
    if (src.conversations != null) {
      for (Conversation c : src.conversations) {
        if (c != null) {
          convs.add(new ConversationSummary(c.id, c.title, c.updatedAt));
        }
      }
    }
    List<RevisionSummary> revs =
        src.revisions == null ? Collections.emptyList() : new ArrayList<>(src.revisions.size());
    if (src.revisions != null) {
      for (Revision r : src.revisions) {
        if (r != null) {
          int count = r.items == null ? 0 : r.items.size();
          revs.add(new RevisionSummary(r.id, r.title, r.createdAt, count));
        }
      }
    }
    return new ArchiveSummary(convs, revs);
  }

  public static Archive copyArchive(Archive src) {
    Runnable hook = onCopyArchiveForTest;
    if (hook != null) hook.run();
    Archive out = new Archive();
    if (src == null) return out;
    if (src.conversations != null) {
      out.conversations = new ArrayList<>(src.conversations.size());
      for (Conversation c : src.conversations) {
        if (c != null) out.conversations.add(copyConversation(c));
      }
    }
    if (src.revisions != null) {
      out.revisions = new ArrayList<>(src.revisions.size());
      for (Revision r : src.revisions) {
        if (r != null) out.revisions.add(copyRevision(r));
      }
    }
    return out;
  }

  public static Conversation copyConversation(Conversation src) {
    Conversation out = new Conversation();
    if (src == null) return out;
    out.id = src.id;
    out.title = src.title;
    out.updatedAt = src.updatedAt;
    out.messages = new ArrayList<>(src.messages == null ? 0 : src.messages.size());
    if (src.messages != null) {
      for (Message m : src.messages) {
        if (m != null) out.messages.add(copyMessage(m));
      }
    }
    out.modelHistory =
        src.modelHistory == null ? new ArrayList<>() : new ArrayList<>(src.modelHistory);
    return out;
  }

  public static Message copyMessage(Message src) {
    Message out = new Message();
    if (src == null) return out;
    out.role = src.role;
    out.content = src.content;
    out.attachmentLabel = src.attachmentLabel;
    out.summaryLines =
        src.summaryLines == null ? new ArrayList<>() : new ArrayList<>(src.summaryLines);
    out.conflicts = src.conflicts == null ? new ArrayList<>() : new ArrayList<>(src.conflicts);
    return out;
  }

  public static Revision copyRevision(Revision src) {
    Revision out = new Revision();
    if (src == null) return out;
    out.id = src.id;
    out.title = src.title;
    out.createdAt = src.createdAt;
    out.items = new ArrayList<>(src.items == null ? 0 : src.items.size());
    if (src.items != null) {
      for (Item item : src.items) {
        if (item != null) out.items.add(item.copy());
      }
    }
    return out;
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
    Runnable hook = onWriteForTest;
    if (hook != null) hook.run();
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
      dirty = false;
      updateCacheMeta(target, archive);
    } catch (Exception ignored) {
      invalidateCache();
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
