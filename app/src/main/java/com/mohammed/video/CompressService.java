package com.mohammed.video;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Works through {@link CompressQueue}. Ordinary videos go two at a time, because the phone's video
 * chip is rarely kept busy by one; 4K goes alone. Each copy is saved next to its original: in the
 * gallery, or inside the private folder if it came from there. Originals are NEVER touched here.
 */
public final class CompressService extends Service {
  private static final int WORKING = 81, FINISHED = 82;
  static volatile CompressService active;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newCachedThreadPool();
  private final Object saving = new Object();
  private final HashSet<CompressQueue.Job> running = new HashSet<>(),
      again = new HashSet<>(),
      shared = new HashSet<>();
  private PowerManager.WakeLock awake;
  private long startedAt;
  private int latest;
  private float startedFrom;

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    active = this;
    getSystemService(NotificationManager.class)
        .createNotificationChannel(
            new NotificationChannel(
                "compress", "ضغط الفيديو", NotificationManager.IMPORTANCE_LOW));
    for (File old : Objects.requireNonNullElse(getCacheDir().listFiles(), new File[0]))
      if (old.getName().startsWith("compress-") || old.getName().startsWith("try-")) old.delete();
  }

  static void start(Context c) {
    c.startForegroundService(new Intent(c, CompressService.class));
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    active = this;
    latest = startId;
    startedAt = SystemClock.elapsedRealtime();
    startedFrom = CompressQueue.progress(current());
    startForeground(
        WORKING,
        notification("جارٍ تجهيز الفيديوهات…", -1, true),
        Build.VERSION.SDK_INT >= 35
            ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
    if (awake == null) {
      // Keeps going with the screen off.
      awake =
          getSystemService(PowerManager.class)
              .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MohammedVideo:compress");
      awake.setReferenceCounted(false);
    }
    awake.acquire(6 * 60 * 60 * 1000L);
    main.removeCallbacks(tick);
    main.post(tick);
    pump();
    return START_NOT_STICKY;
  }

  // ---- Notifications ----

  private void post(int id, Notification n) {
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
    getSystemService(NotificationManager.class).notify(id, n);
  }

  private Notification notification(String text, int value, boolean busy) {
    // Private videos are reached through the folder's lock, never straight from a notification.
    boolean gallery = sides.contains(false);
    Intent open =
        gallery ? CompressActivity.queue(this, false) : new Intent(this, VaultActivity.class);
    open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    Notification.Builder b =
        new Notification.Builder(this, "compress")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("ضغط الفيديو")
            .setContentText(text)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    gallery ? WORKING : FINISHED,
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(busy)
            .setAutoCancel(!busy)
            .setOnlyAlertOnce(true)
            .setProgress(busy ? 100 : 0, Math.max(0, value), busy && value < 0);
    // Otherwise Android waits ten seconds before showing it.
    if (Build.VERSION.SDK_INT >= 31)
      b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
    return b.build();
  }

  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          ArrayList<CompressQueue.Job> all = current();
          int over = 0;
          for (CompressQueue.Job j : all) if (j.over()) over++;
          float part = CompressQueue.progress(all);
          post(
              WORKING,
              notification(
                  Math.min(over + 1, all.size()) + " من " + all.size() + remaining(), Math.round(part * 100), true));
          main.postDelayed(this, 1500);
        }
      };

  /** For the whole list, from how fast it has gone since this run began. */
  String remaining() {
    float now = CompressQueue.progress(current()), gone = now - startedFrom;
    long passed = SystemClock.elapsedRealtime() - startedAt;
    if (gone < .03f || passed < 5000) return "";
    long left = (long) (passed * (1 - now) / gone / 1000);
    return left < 60 ? " · باقي " + Math.max(1, left) + " ث" : " · باقي " + (left / 60 + 1) + " د";
  }

  // ---- The queue ----

  /** The lists being worked on; an old finished list on the other side of the lock is not news. */
  private final HashSet<Boolean> sides = new HashSet<>();

  private ArrayList<CompressQueue.Job> current() {
    ArrayList<CompressQueue.Job> all = CompressQueue.all(this);
    for (CompressQueue.Job j : all) if (!j.over()) sides.add(j.vault);
    all.removeIf(j -> !sides.contains(j.vault));
    return all;
  }

  /** Starts whatever may start now. Always on the main thread. */
  private void pump() {
    ArrayList<CompressQueue.Job> all = current();
    while (true) {
      int encoding = 0;
      boolean heavy = false;
      for (CompressQueue.Job j : running)
        if (j.encoding) {
          encoding++;
          heavy |= alone(j);
        }
      CompressQueue.Job next = null;
      for (CompressQueue.Job j : all)
        if (j.status == CompressQueue.WAITING) {
          next = j;
          break;
        }
      if (next == null) break;
      if (encoding > 0 && (heavy || alone(next) || encoding >= lanes())) return;
      CompressQueue.Job j = next;
      j.status = CompressQueue.RUNNING;
      j.encoding = true;
      running.add(j);
      if (running.size() > 1) shared.addAll(running);
      worker.execute(() -> work(j));
    }
    if (running.isEmpty()) finishAll(all);
  }

  private boolean alone(CompressQueue.Job j) {
    return j.heavy() || again.contains(j);
  }

  private int lanes = 0;

  private int lanes() {
    if (lanes == 0) {
      lanes = 1;
      for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
        if (i.isEncoder())
          for (String t : i.getSupportedTypes())
            if (t.equalsIgnoreCase("video/hevc") || t.equalsIgnoreCase("video/avc"))
              // One of these runs also needs a decoder, so ask for room to spare.
              if (i.getCapabilitiesForType(t).getMaxSupportedInstances() >= 4) lanes = 2;
    }
    return lanes;
  }

  private void work(CompressQueue.Job j) {
    File temp = new File(getCacheDir(), "compress-" + j.id + ".mp4");
    long began = SystemClock.elapsedRealtime();
    int status;
    String text;
    boolean encoder = false;
    try {
      compress(j, temp);
      status = CompressQueue.DONE;
      text = "";
      Log.i(
          Compressor.TAG,
          String.format(
              Locale.US,
              "job %d -> %d alike %.4f in %.1fs of %.1fs video",
              j.size,
              j.after,
              j.alike,
              (SystemClock.elapsedRealtime() - began) / 1000.0,
              j.duration / 1000.0));
    } catch (CancellationException e) {
      status = CompressQueue.CANCELLED;
      text = "انلغى";
    } catch (Compressor.Skip e) {
      status = CompressQueue.SKIPPED;
      text = e.getMessage();
    } catch (Compressor.EncodeFailed e) {
      encoder = true;
      status = j.cancel.get() ? CompressQueue.CANCELLED : CompressQueue.FAILED;
      text = e.getMessage();
    } catch (Exception | OutOfMemoryError e) {
      Log.w(Compressor.TAG, "job", e);
      status = j.cancel.get() ? CompressQueue.CANCELLED : CompressQueue.FAILED;
      text = "ما اكتمل الضغط";
      if (e.getMessage() != null && e.getMessage().matches("(?s).*[\\u0600-\\u06FF].*"))
        text = e.getMessage();
    } finally {
      temp.delete();
    }
    // Perhaps two at once was too much for the phone: try once more with nothing beside it.
    boolean blameCompany = encoder && status == CompressQueue.FAILED;
    int ended = status;
    String message = text;
    main.post(
        () -> {
          if (active != this) return;
          running.remove(j);
          int result =
              blameCompany && shared.remove(j) && again.add(j) ? CompressQueue.WAITING : ended;
          j.text = message;
          j.progress = 0;
          j.encoding = false;
          j.status = result;
          CompressQueue.save(this);
          pump();
        });
  }

  private void compress(CompressQueue.Job j, File temp) throws Exception {
    j.text = "نجرّب على لقطات منه…";
    float[] base = {0, .15f};
    Compressor c =
        new Compressor(this, j.cancel, part -> j.progress = base[0] + base[1] * part);
    Compressor.Source s = Compressor.probe(this, j.uri);
    j.size = s.size;
    j.duration = s.info.duration;
    Compressor.Settings o;
    try {
      o = c.plan(s, j.options);
    } catch (Compressor.EncodeFailed e) {
      throw s.hdr() ? new Compressor.EncodeFailed("فيديو HDR، وجوالك ما يقدر يضغطه بألوانه") : e;
    }
    boolean target = j.options.quality == CompressOptions.TARGET;
    double score;
    for (int tries = 0; ; tries++) {
      check(j);
      // Written once to the app's own space, checked, then copied to its final place.
      long need = o.expected * 2 + 200_000_000L;
      if (getCacheDir().getUsableSpace() < need)
        throw new Exception("المساحة ما تكفي. فضّي حوالي " + CompressActivity.size(need));
      j.text = tries == 0 ? "جارٍ الضغط" : "نعيده عشان يطلع أفضل";
      base[0] = .15f;
      base[1] = .75f;
      long began = SystemClock.elapsedRealtime();
      c.export(s, o, temp);
      Log.i(
          Compressor.TAG,
          String.format(
              Locale.US,
              "encoded %.1fs of %dx%d@%.0f in %.1fs",
              s.info.duration / 1000.0,
              o.width,
              o.height,
              s.fps,
              (SystemClock.elapsedRealtime() - began) / 1000.0));
      check(j);
      long limit = j.options.targetMb * 1048576L;
      if (target && temp.length() > limit) {
        if (tries >= 2) throw new Exception("ما قدرنا ننزله للحجم المطلوب بدون ما يخرب");
        o.bitrate = (int) Math.max(50_000, o.bitrate * (double) limit / temp.length() * .93);
        continue;
      }
      if (temp.length() >= s.size * .97) throw new Compressor.Skip("مضغوط أصلًا، تركناه مثل ما هو");
      j.text = "نقارنه بالأصل…";
      MediaInfo wanted = new MediaInfo();
      wanted.duration = s.info.duration;
      wanted.width = o.width;
      wanted.height = o.height;
      wanted.audio = s.info.audio && o.audio != CompressOptions.AUDIO_NONE;
      MediaInfo made = MediaInfo.read(this, Uri.fromFile(temp), true);
      MediaInfo.verify(wanted, made);
      if (Math.abs(made.width - o.width) > 16 || Math.abs(made.height - o.height) > 16)
        throw new Exception("طلعت الدقة غير المطلوبة، فما حفظنا النسخة");
      try {
        // Look harder when the original is about to be deleted.
        score = c.verify(s, o, temp, j.options.fast && !j.options.replace ? 8 : 16, !target);
      } catch (Compressor.Blurred e) {
        long more = (long) (o.expected * 1.5);
        if (tries >= 1 || more > s.size * .9) throw e;
        o.bitrate = (int) Math.min(120_000_000L, o.bitrate * 3L / 2);
        o.expected = more;
        continue;
      }
      if (!target && score < 13) throw new Exception("طلعت الجودة أقل من المطلوب، فما حفظنا النسخة");
      break;
    }
    // The video chip is free from here on; the next one can start while this is being saved.
    main.post(
        () -> {
          if (active != this) return;
          j.encoding = false;
          pump();
        });
    j.progress = .95f;
    Mp4Date.set(temp, s.date);
    check(j);
    j.text = "جارٍ الحفظ…";
    String clean = j.name.replaceAll("\\.[^.]+$", "").replaceAll("[^\\p{L}\\p{N}._ -]", "_");
    if (clean.length() > 70) clean = clean.substring(0, 70);
    String outputName = clean + "_compressed.mp4";
    long bytes = temp.length();
    Uri output;
    synchronized (saving) {
      output = j.vault ? keepPrivate(j, s, temp, outputName) : keepInGallery(j, made(s, o), s, temp, outputName);
    }
    j.output = output.toString();
    j.outputName = outputName;
    j.after = bytes;
    j.alike = (float) Quality.alike(score);
    j.pending = null;
  }

  private static MediaInfo made(Compressor.Source s, Compressor.Settings o) {
    MediaInfo i = new MediaInfo();
    i.duration = s.info.duration;
    i.width = o.width;
    i.height = o.height;
    i.audio = s.info.audio && o.audio != CompressOptions.AUDIO_NONE;
    return i;
  }

  private static void check(CompressQueue.Job j) {
    if (j.cancel.get()) throw new CancellationException();
  }

  // ---- Saving ----

  private Uri keepPrivate(
      CompressQueue.Job j, Compressor.Source s, File temp, String outputName) throws Exception {
    // Stops the folder's clean-up from removing the copy while it is being written.
    Vault.importing = true;
    try (InputStream in = new FileInputStream(temp)) {
      Vault.Entry e =
          Vault.store(
              Vault.dir(this), in, temp.length(), outputName, "video/mp4", s.date, n -> check(j));
      Vault.setDuration(e, s.info.duration);
      return Uri.fromFile(e.file);
    } finally {
      Vault.importing = false;
    }
  }

  private Uri keepInGallery(
      CompressQueue.Job j, MediaInfo wanted, Compressor.Source s, File temp, String outputName)
      throws Exception {
    ContentResolver r = getContentResolver();
    ContentValues values = new ContentValues();
    values.put(MediaStore.Video.Media.DISPLAY_NAME, outputName);
    values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
    values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MohammedVideo");
    if (s.date > 0) values.put(MediaStore.Video.Media.DATE_TAKEN, s.date);
    values.put(MediaStore.Video.Media.IS_PENDING, 1);
    Uri output = r.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
    if (output == null) throw new IOException("تعذّر إنشاء الفيديو الجديد");
    try {
      j.pending = output.toString();
      CompressQueue.save(this);
      try (InputStream in = new FileInputStream(temp);
          ParcelFileDescriptor fd = r.openFileDescriptor(output, "w");
          FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
        byte[] bytes = new byte[1 << 20];
        for (int n; (n = in.read(bytes)) != -1; ) {
          check(j);
          out.write(bytes, 0, n);
        }
        out.getFD().sync();
      }
      try (ParcelFileDescriptor fd = r.openFileDescriptor(output, "r")) {
        if (fd == null || fd.getStatSize() != temp.length())
          throw new IOException("ما اكتمل الحفظ");
      }
      MediaInfo.verify(wanted, MediaInfo.read(this, output, false));
      check(j);
      ContentValues ready = new ContentValues();
      ready.put(MediaStore.Video.Media.IS_PENDING, 0);
      if (r.update(output, ready, null, null) != 1) throw new IOException("تعذّر إتمام الحفظ");
      return output;
    } catch (Exception e) {
      try {
        r.delete(output, null, null);
      } catch (Exception ignored) {
      }
      j.pending = null;
      throw e;
    }
  }

  // ---- Ending ----

  private void finishAll(ArrayList<CompressQueue.Job> all) {
    if (active != this) return;
    main.removeCallbacks(tick);
    if (awake != null && awake.isHeld()) awake.release();
    stopForeground(STOP_FOREGROUND_REMOVE);
    int done = 0;
    long saved = 0;
    for (CompressQueue.Job j : all)
      if (j.status == CompressQueue.DONE) {
        done++;
        saved += j.size - j.after;
      }
    if (done > 0)
      post(
          FINISHED,
          notification(
              "خلصنا: " + done + " فيديو، وفّرنا " + CompressActivity.size(saved), 0, false));
    // The screen looks at this to know the work is over; onDestroy can come much later.
    active = null;
    stopSelf(latest);
  }

  /** Null cancels everything on this side of the lock. */
  static void cancel(Context c, CompressQueue.Job only, boolean vault) {
    for (CompressQueue.Job j : CompressQueue.list(c, vault)) {
      if (j.over() || only != null && only != j) continue;
      j.cancel.set(true);
      if (j.status == CompressQueue.WAITING) {
        j.status = CompressQueue.CANCELLED;
        j.text = "انلغى";
      } else j.text = "جارٍ الإلغاء…";
    }
    CompressQueue.save(c);
    CompressService s = active;
    if (s != null) s.pump();
  }

  @Override
  public void onTimeout(int startId, int fgsType) {
    stopEverything("النظام أوقف الضغط لأنه طوّل. اضغط «كمّل الباقي»");
  }

  private void stopEverything(String why) {
    for (CompressQueue.Job j : CompressQueue.all(this))
      if (!j.over()) {
        j.cancel.set(true);
        j.status = CompressQueue.FAILED;
        j.text = why;
      }
    CompressQueue.save(this);
    running.clear();
    finishAll(new ArrayList<>());
  }

  @Override
  public void onDestroy() {
    if (active == this) stopEverything("توقف قبل ما يكتمل");
    main.removeCallbacksAndMessages(null);
    worker.shutdown();
    super.onDestroy();
  }
}
