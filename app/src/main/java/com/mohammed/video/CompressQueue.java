package com.mohammed.video;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;

/** The list of videos being compressed. Saved on disk, so it survives the app being closed. */
final class CompressQueue {
  static final int WAITING = 0, RUNNING = 1, DONE = 2, SKIPPED = 3, FAILED = 4, CANCELLED = 5;
  private static ArrayList<Job> jobs;

  static final class Job {
    String id = UUID.randomUUID().toString();
    Uri uri;
    String name = "Video";
    long size, duration;
    int width, height;
    boolean vault, deleted;
    CompressOptions options;

    volatile int status;
    volatile float progress;
    volatile String text = "";
    String output, outputName, pending;
    long after;
    float alike;

    /** Not saved. */
    AtomicBoolean cancel = new AtomicBoolean();

    volatile boolean encoding;

    boolean heavy() {
      return width <= 0 || (long) width * height > 1920L * 1088;
    }

    boolean over() {
      return status > RUNNING;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("id", id)
          .put("uri", uri.toString())
          .put("name", name)
          .put("size", size)
          .put("duration", duration)
          .put("width", width)
          .put("height", height)
          .put("vault", vault)
          .put("deleted", deleted)
          .put("options", options.json())
          .put("status", status)
          .put("text", text)
          .put("output", output)
          .put("outputName", outputName)
          .put("pending", pending)
          .put("after", after)
          .put("alike", alike);
    }

    static Job from(JSONObject o) {
      Job j = new Job();
      j.id = o.optString("id", j.id);
      j.uri = Uri.parse(o.optString("uri"));
      j.name = o.optString("name", j.name);
      j.size = o.optLong("size");
      j.duration = o.optLong("duration");
      j.width = o.optInt("width");
      j.height = o.optInt("height");
      j.vault = o.optBoolean("vault");
      j.deleted = o.optBoolean("deleted");
      j.options = CompressOptions.from(o.optJSONObject("options"));
      j.status = o.optInt("status");
      j.text = o.optString("text");
      j.output = o.has("output") ? o.optString("output") : null;
      j.outputName = o.has("outputName") ? o.optString("outputName") : null;
      j.pending = o.has("pending") ? o.optString("pending") : null;
      j.after = o.optLong("after");
      j.alike = (float) o.optDouble("alike", 0);
      return j;
    }
  }

  private CompressQueue() {}

  private static File file(Context c) {
    return new File(c.getFilesDir(), "compress_queue.json");
  }

  private static void load(Context c) {
    if (jobs != null) return;
    jobs = new ArrayList<>();
    try {
      JSONArray a =
          new JSONArray(
              new String(Files.readAllBytes(file(c).toPath()), StandardCharsets.UTF_8));
      for (int i = 0; i < a.length(); i++) {
        Job j = Job.from(a.getJSONObject(i));
        // Whatever was going when the app was killed did not finish.
        if (!j.over()) {
          j.status = FAILED;
          j.text = "توقف قبل ما يكتمل";
        }
        if (j.pending != null) {
          try {
            c.getContentResolver().delete(Uri.parse(j.pending), null, null);
          } catch (Exception ignored) {
          }
          j.pending = null;
        }
        jobs.add(j);
      }
    } catch (Exception ignored) {
    }
  }

  static synchronized void save(Context c) {
    load(c);
    try {
      JSONArray a = new JSONArray();
      for (Job j : jobs) a.put(j.json());
      Path tmp = new File(c.getFilesDir(), "compress_queue.tmp").toPath();
      Files.write(tmp, a.toString().getBytes(StandardCharsets.UTF_8));
      Files.move(
          tmp,
          file(c).toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } catch (Exception e) {
      android.util.Log.w("Compress", "queue", e);
    }
  }

  /** The gallery and the private folder never see each other's list. */
  static synchronized ArrayList<Job> list(Context c, boolean vault) {
    load(c);
    ArrayList<Job> out = new ArrayList<>();
    for (Job j : jobs) if (j.vault == vault) out.add(j);
    return out;
  }

  static synchronized ArrayList<Job> all(Context c) {
    load(c);
    return new ArrayList<>(jobs);
  }

  /** Adds videos after whatever is still going, and forgets the ones already finished. */
  static synchronized void add(Context c, List<Job> more, boolean vault) {
    load(c);
    jobs.removeIf(j -> j.vault == vault && j.over());
    HashSet<Uri> present = new HashSet<>();
    for (Job j : jobs) present.add(j.uri);
    for (Job j : more) if (present.add(j.uri)) jobs.add(j);
    save(c);
  }

  static synchronized void clear(Context c, boolean vault) {
    load(c);
    jobs.removeIf(j -> j.vault == vault && j.over());
    save(c);
  }

  /**
   * Forgets finished videos whose original has gone some other way: deleted in the gallery, or
   * moved into the private folder, whose names must not linger out here.
   */
  static void prune(Context c, boolean vault) {
    HashSet<Job> gone = new HashSet<>();
    for (Job j : list(c, vault)) {
      if (!j.over() || j.deleted) continue;
      try (android.os.ParcelFileDescriptor fd =
          c.getContentResolver().openFileDescriptor(j.uri, "r")) {
        if (fd == null) gone.add(j);
      } catch (java.io.FileNotFoundException e) {
        gone.add(j);
      } catch (Exception ignored) {
      }
    }
    if (gone.isEmpty()) return;
    synchronized (CompressQueue.class) {
      jobs.removeAll(gone);
      save(c);
    }
  }

  static synchronized boolean working(Context c, boolean vault) {
    for (Job j : list(c, vault)) if (!j.over()) return true;
    return false;
  }

  static synchronized Job find(Context c, Uri uri) {
    load(c);
    for (Job j : jobs) if (j.uri.equals(uri)) return j;
    return null;
  }

  /** How much of the whole list is behind us, big videos counting for more. */
  static float progress(List<Job> list) {
    double done = 0, all = 0;
    for (Job j : list) {
      double weight = Math.max(1, j.size);
      all += weight;
      done += weight * (j.over() ? 1 : Math.max(0, Math.min(1, j.progress)));
    }
    return all == 0 ? 0 : (float) (done / all);
  }
}
