package com.mohammed.video;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * The private folder. Files live in the app's internal storage, so no other app (including the
 * gallery) can see them. Each item is "<uuid>" plus a "<uuid>.json" description next to it.
 *
 * <p>Originals are deleted only after a copy has been flushed to disk and read back with the same
 * SHA-256, so every step here must fail loudly rather than return a partial file.
 */
final class Vault {
  static final String AUTHORITY = "com.mohammed.video.vault";
  private static final Pattern ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
  private static final String PART = ".part", META = ".json";

  /** Open after the fingerprint or screen lock; closed again when the app leaves the screen. */
  static volatile boolean unlocked;

  /** True while files are being copied in, so the cleanup never removes a live temp file. */
  static volatile boolean importing;

  private Vault() {}

  static final class Entry {
    String id, name, mime, sha;
    long size, added, taken, duration;
    File file;

    boolean video() {
      return mime.startsWith("video/");
    }

    Uri shareUri() {
      return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(id).build();
    }
  }

  static File dir(Context c) {
    File dir = new File(c.getFilesDir(), "vault");
    if (!dir.isDirectory()) dir.mkdirs();
    return dir;
  }

  static boolean validId(String id) {
    return id != null && ID.matcher(id).matches();
  }

  static Entry find(Context c, String id) {
    return validId(id) ? read(new File(dir(c), id)) : null;
  }

  static ArrayList<Entry> list(Context c) {
    return list(dir(c));
  }

  static ArrayList<Entry> list(File dir) {
    ArrayList<Entry> out = new ArrayList<>();
    File[] files = dir.listFiles();
    if (files != null)
      for (File f : files)
        if (validId(f.getName())) {
          Entry e = read(f);
          if (e != null) out.add(e);
        }
    out.sort((a, b) -> Long.compare(b.added, a.added));
    return out;
  }

  /** A media file whose description is missing or damaged is still listed, never hidden. */
  private static Entry read(File file) {
    if (!file.isFile()) return null;
    Entry e = new Entry();
    e.id = file.getName();
    e.file = file;
    e.size = file.length();
    e.name = "ملف";
    e.mime = "video/mp4";
    e.sha = "";
    e.added = file.lastModified();
    try {
      JSONObject o =
          new JSONObject(
              new String(
                  Files.readAllBytes(new File(file.getPath() + META).toPath()),
                  StandardCharsets.UTF_8));
      e.name = o.optString("name", e.name);
      e.mime = o.optString("mime", e.mime);
      e.sha = o.optString("sha", "");
      e.added = o.optLong("added", e.added);
      e.taken = o.optLong("taken", 0);
      e.duration = o.optLong("duration", 0);
    } catch (Exception ignored) {
    }
    return e;
  }

  /** Removes temp files left by a copy that was interrupted. Never touches finished items. */
  static void cleanUp(File dir) {
    if (importing) return;
    File[] files = dir.listFiles();
    if (files == null) return;
    for (File f : files) {
      String n = f.getName();
      if (n.endsWith(PART)) f.delete();
      else if (n.endsWith(META)
          && !new File(dir, n.substring(0, n.length() - META.length())).exists()) f.delete();
    }
  }

  /**
   * Stores one verified copy. If the same content is already in the folder that item is returned
   * instead, so sharing a file twice does not duplicate it.
   */
  static Entry store(
      File dir, InputStream in, long expected, String name, String mime, long taken, LongConsumer copied)
      throws Exception {
    String id = UUID.randomUUID().toString();
    File part = new File(dir, id + PART), done = new File(dir, id), meta = new File(dir, id + META);
    try {
      String sha = copy(in, part, copied);
      if (part.length() == 0) throw new IOException("الملف فاضي");
      if (expected > 0 && part.length() != expected)
        throw new IOException("حجم النسخة يختلف عن الأصل");
      if (!sha.equals(sha(part))) throw new IOException("النسخة ما طابقت الأصل");
      for (Entry old : list(dir))
        if (sha.equals(old.sha) && old.size == part.length() && sha.equals(sha(old.file))) {
          part.delete();
          return old;
        }
      JSONObject o =
          new JSONObject()
              .put("name", name)
              .put("mime", mime)
              .put("sha", sha)
              .put("added", System.currentTimeMillis())
              .put("taken", taken);
      write(meta, o);
      Files.move(part.toPath(), done.toPath(), StandardCopyOption.ATOMIC_MOVE);
      sync(dir);
      Entry e = read(done);
      if (e == null) throw new IOException("تعذّر حفظ الملف");
      return e;
    } catch (Exception e) {
      part.delete();
      if (!done.exists()) meta.delete();
      throw e;
    }
  }

  static void setDuration(Entry e, long duration) {
    try {
      File meta = new File(e.file.getPath() + META);
      JSONObject o =
          new JSONObject(new String(Files.readAllBytes(meta.toPath()), StandardCharsets.UTF_8));
      write(meta, o.put("duration", duration));
      e.duration = duration;
    } catch (Exception ignored) {
    }
  }

  static boolean delete(Context c, Entry e) {
    boolean gone = e.file.delete() || !e.file.exists();
    if (gone) {
      new File(e.file.getPath() + META).delete();
      c.getSharedPreferences("playback", 0).edit().remove(Uri.fromFile(e.file).toString()).apply();
    }
    return gone;
  }

  /** Puts an item back in the gallery, and removes it from the folder only once that is verified. */
  static void restore(Context c, Entry e) throws Exception {
    ContentResolver r = c.getContentResolver();
    boolean video = e.video();
    ContentValues v = new ContentValues();
    v.put(MediaStore.MediaColumns.DISPLAY_NAME, e.name);
    v.put(MediaStore.MediaColumns.MIME_TYPE, e.mime);
    v.put(
        MediaStore.MediaColumns.RELATIVE_PATH,
        (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/Mohammed");
    if (e.taken > 0) v.put(MediaStore.MediaColumns.DATE_TAKEN, e.taken);
    v.put(MediaStore.MediaColumns.IS_PENDING, 1);
    Uri target =
        r.insert(
            video
                ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            v);
    if (target == null) throw new IOException("تعذّر الحفظ في الاستديو");
    try {
      String sha;
      try (InputStream in = new FileInputStream(e.file);
          android.os.ParcelFileDescriptor fd = r.openFileDescriptor(target, "w");
          FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
        sha = pump(in, out, null);
        out.getFD().sync();
      }
      try (InputStream in = r.openInputStream(target)) {
        if (!sha.equals(pump(in, null, null))) throw new IOException("النسخة ما طابقت الأصل");
      }
      ContentValues publish = new ContentValues();
      publish.put(MediaStore.MediaColumns.IS_PENDING, 0);
      if (r.update(target, publish, null, null) != 1)
        throw new IOException("تعذّر إظهار الملف في الاستديو");
    } catch (Exception x) {
      r.delete(target, null, null);
      throw x;
    }
    delete(c, e);
  }

  private static String copy(InputStream in, File to, LongConsumer copied) throws Exception {
    try (FileOutputStream out = new FileOutputStream(to)) {
      String sha = pump(in, out, copied);
      out.getFD().sync();
      return sha;
    }
  }

  static String sha(File f) throws Exception {
    try (InputStream in = new FileInputStream(f)) {
      return pump(in, null, null);
    }
  }

  private static String pump(InputStream in, OutputStream out, LongConsumer copied)
      throws Exception {
    if (in == null) throw new IOException("تعذّر فتح الملف");
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    byte[] buffer = new byte[1 << 20];
    for (int n; (n = in.read(buffer)) >= 0; ) {
      if (n == 0) continue;
      digest.update(buffer, 0, n);
      if (out != null) out.write(buffer, 0, n);
      if (copied != null) copied.accept(n);
    }
    StringBuilder hex = new StringBuilder();
    for (byte b : digest.digest()) hex.append(String.format(Locale.US, "%02x", b));
    return hex.toString();
  }

  private static void write(File meta, JSONObject o) throws Exception {
    File tmp = new File(meta.getPath() + PART);
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(o.toString().getBytes(StandardCharsets.UTF_8));
      out.getFD().sync();
    }
    Files.move(
        tmp.toPath(),
        meta.toPath(),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING);
  }

  /** Flushes the rename itself, so a power cut after deleting the original cannot lose the copy. */
  private static void sync(File dir) {
    try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(dir.toPath())) {
      ch.force(true);
    } catch (IOException ignored) {
    }
  }

  static String size(long bytes) {
    return bytes >= 1L << 30
        ? String.format(Locale.US, "%.1f GB", bytes / (double) (1L << 30))
        : String.format(Locale.US, "%.0f MB", Math.max(1, bytes / (double) (1L << 20)));
  }
}
