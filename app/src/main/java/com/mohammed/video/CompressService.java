package com.mohammed.video;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;
import androidx.media3.common.MediaItem;
import androidx.media3.transformer.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Compresses one video at a time and saves it next to the original: in the gallery, or inside the
 * private folder if it came from there. The original is NEVER touched here.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class CompressService extends Service {
  private static final int WORKING = 81, FINISHED = 82;
  public static volatile CompressService active;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private PowerManager.WakeLock awake;
  private Transformer transformer;
  private File temp;
  private Uri source;
  private String name;
  private boolean vault, busy, encoding;
  private volatile String stage = "";
  private volatile int progress;
  private long startedAt;
  private boolean retried;

  static SharedPreferences state(Context c) {
    return c.getSharedPreferences("compress_result", 0);
  }

  String stage() {
    return stage;
  }

  int progress() {
    return progress;
  }

  boolean working(Uri uri) {
    return busy && uri.equals(source);
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    active = this;
    String orphan = state(this).getString("pending", null);
    if (orphan != null) {
      try {
        getContentResolver().delete(Uri.parse(orphan), null, null);
      } catch (Exception ignored) {
      }
      state(this).edit().remove("pending").commit();
    }
    getSystemService(NotificationManager.class)
        .createNotificationChannel(
            new NotificationChannel(
                "compress", "ضغط الفيديو", NotificationManager.IMPORTANCE_LOW));
  }

  private void post(int id, Notification n) {
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
    getSystemService(NotificationManager.class).notify(id, n);
  }

  private Notification notification(String text, int value) {
    // A private video is reached through the folder's lock, never straight from a notification.
    Intent open =
        vault
            ? new Intent(this, VaultActivity.class)
            : new Intent(this, CompressActivity.class).setData(source).putExtra("name", name);
    open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    Notification.Builder b =
        new Notification.Builder(this, "compress")
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle("ضغط الفيديو")
        .setContentText(text)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                WORKING,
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

  private void update(String text, int value) {
    stage = text;
    progress = value;
    main.post(
        () -> {
          if (busy) post(WORKING, notification(text, value));
        });
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent == null) {
      stopSelf();
      return START_NOT_STICKY;
    }
    if ("cancel".equals(intent.getAction())) {
      cancelWork();
      return START_NOT_STICKY;
    }
    if (busy) return START_NOT_STICKY;
    source = intent.getData();
    if (source == null) {
      stopSelf();
      return START_NOT_STICKY;
    }
    name = intent.getStringExtra("name");
    vault = intent.getBooleanExtra("vault", false);
    String mime = intent.getStringExtra("mime");
    int bitrate = intent.getIntExtra("bitrate", 0);
    long expected = intent.getLongExtra("expected", 0);
    active = this;
    busy = true;
    cancelled.set(false);
    retried = false;
    stage = "جارٍ تجهيز الفيديو…";
    startForeground(
        WORKING,
        notification(stage, -1),
        Build.VERSION.SDK_INT >= 35
            ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
    // Keeps going with the screen off.
    awake =
        getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MohammedVideo:compress");
    awake.acquire(6 * 60 * 60 * 1000L);
    state(this)
        .edit()
        .clear()
        .putString("status", "working")
        .putString("source", source.toString())
        .commit();
    worker.execute(() -> prepare(mime, bitrate, expected));
    return START_NOT_STICKY;
  }

  private void prepare(String mime, int bitrate, long expected) {
    try {
      Compressor.Source s = Compressor.probe(this, source);
      // Written once to the app's own space, checked, then copied to its final place.
      if (getCacheDir().getUsableSpace() < expected * 2 + 200_000_000L)
        throw new Exception(
            "المساحة ما تكفي. فضّي حوالي " + CompressActivity.size(expected * 2 + 200_000_000L) + " وجرّب مرة ثانية");
      for (File old : Objects.requireNonNull(getCacheDir().listFiles()))
        if (old.getName().startsWith("compress-")) old.delete();
      temp = new File(getCacheDir(), "compress-" + UUID.randomUUID() + ".mp4");
      main.post(
          () -> {
            if (cancelled.get()) cancelledWork();
            if (!busy) return;
            try {
              transformer =
                  Compressor.transformer(
                      this,
                      mime,
                      bitrate,
                      new Transformer.Listener() {
                        @Override
                        public void onCompleted(Composition c, ExportResult r) {
                          encoding = false;
                          if (busy && !cancelled.get()) worker.execute(() -> publish(s, mime, bitrate, expected));
                        }

                        @Override
                        public void onError(Composition c, ExportResult r, ExportException e) {
                          encoding = false;
                          Log.w(Compressor.TAG, "export", e);
                          fail("جوالك ما قدر يكمل الضغط (" + e.getErrorCodeName() + ")");
                        }
                      });
              startedAt = SystemClock.elapsedRealtime();
              encoding = true;
              transformer.start(
                  Compressor.composition(
                      Collections.singletonList(
                          new EditedMediaItem.Builder(MediaItem.fromUri(source)).build())),
                  temp.getAbsolutePath());
              update("جارٍ الضغط…", 0);
              main.post(poll);
            } catch (Exception e) {
              fail(e.getMessage());
            }
          });
    } catch (Exception e) {
      main.post(() -> fail(e.getMessage()));
    }
  }

  private final Runnable poll =
      new Runnable() {
        @Override
        public void run() {
          if (!encoding || transformer == null) return;
          ProgressHolder h = new ProgressHolder();
          if (transformer.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE)
            update("جارٍ الضغط" + remaining(h.progress), Math.min(95, h.progress * 95 / 100));
          main.postDelayed(this, 600);
        }
      };

  private String remaining(int percent) {
    if (percent < 3) return "…";
    long passed = SystemClock.elapsedRealtime() - startedAt;
    long left = passed * (100 - percent) / percent / 1000;
    return left < 60 ? " · باقي " + Math.max(1, left) + " ث" : " · باقي " + (left / 60 + 1) + " د";
  }

  private void check() {
    if (cancelled.get()) throw new CancellationException();
  }

  private void publish(Compressor.Source s, String mime, int bitrate, long expected) {
    try {
      check();
      update("نقارن الصورة بالأصل…", 96);
      if (temp.length() >= s.size * .97)
        throw new Exception("ما صغر حجمه، فما حفظنا النسخة. الأصل مثل ما هو");
      MediaInfo made = MediaInfo.read(this, Uri.fromFile(temp), true);
      MediaInfo.verify(s.info, made);
      if (Math.abs(made.width - s.info.width) > 16 || Math.abs(made.height - s.info.height) > 16)
        throw new Exception("طلعت الدقة أقل من الأصل، فما حفظنا النسخة");
      double score = Compressor.verify(this, s, temp, cancelled);
      Log.i(Compressor.TAG, "finished " + s.size + " -> " + temp.length() + " score " + score);
      if (score < 13) throw new Exception("طلعت الجودة أقل من المطلوب، فما حفظنا النسخة");
      Mp4Date.set(temp, s.date);
      check();
      update("جارٍ الحفظ…", 98);
      String clean =
          (name == null ? "Video" : name)
              .replaceAll("\\.[^.]+$", "")
              .replaceAll("[^\\p{L}\\p{N}._ -]", "_");
      if (clean.length() > 70) clean = clean.substring(0, 70);
      String outputName = clean + "_compressed.mp4";
      Uri output = vault ? keepPrivate(s, outputName) : keepInGallery(s, outputName);
      state(this)
          .edit()
          .putString("status", "done")
          .remove("pending")
          .putString("output", output.toString())
          .putString("outputName", outputName)
          .putLong("before", s.size)
          .putLong("after", temp.length())
          .putFloat("alike", (float) Quality.alike(score))
          .commit();
      String saved = CompressActivity.size(s.size) + " ← " + CompressActivity.size(temp.length());
      main.post(
          () -> {
            finishWork();
            post(FINISHED, notification("تم الضغط: " + saved, 0));
          });
    } catch (Compressor.Blurred e) {
      long more = (long) (expected * 1.5);
      if (retried || cancelled.get() || more > s.size * .9) {
        main.post(() -> fail(e.getMessage()));
        return;
      }
      retried = true;
      temp.delete();
      update("نعيده بجودة أعلى عشان لقطات صعبة…", 0);
      prepare(mime, (int) Math.min(120_000_000L, bitrate * 3L / 2), more);
    } catch (Exception e) {
      Log.w(Compressor.TAG, "publish", e);
      main.post(
          () -> {
            if (cancelled.get()) cancelledWork();
            else fail(e.getMessage());
          });
    }
  }

  private Uri keepPrivate(Compressor.Source s, String outputName) throws Exception {
    // Stops the folder's clean-up from removing the copy while it is being written.
    Vault.importing = true;
    try (InputStream in = new FileInputStream(temp)) {
      Vault.Entry e =
          Vault.store(
              Vault.dir(this), in, temp.length(), outputName, "video/mp4", s.date, n -> check());
      Vault.setDuration(e, s.info.duration);
      return Uri.fromFile(e.file);
    } finally {
      Vault.importing = false;
    }
  }

  private Uri keepInGallery(Compressor.Source s, String outputName) throws Exception {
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
      state(this).edit().putString("pending", output.toString()).commit();
      try (InputStream in = new FileInputStream(temp);
          ParcelFileDescriptor fd = r.openFileDescriptor(output, "w");
          FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
        byte[] bytes = new byte[1 << 20];
        for (int n; (n = in.read(bytes)) != -1; ) {
          check();
          out.write(bytes, 0, n);
        }
        out.getFD().sync();
      }
      try (ParcelFileDescriptor fd = r.openFileDescriptor(output, "r")) {
        if (fd == null || fd.getStatSize() != temp.length())
          throw new IOException("ما اكتمل الحفظ. الأصل محفوظ");
      }
      MediaInfo.verify(s.info, MediaInfo.read(this, output, false));
      check();
      ContentValues ready = new ContentValues();
      ready.put(MediaStore.Video.Media.IS_PENDING, 0);
      if (r.update(output, ready, null, null) != 1) throw new IOException("تعذّر إتمام الحفظ");
      return output;
    } catch (Exception e) {
      try {
        r.delete(output, null, null);
      } catch (Exception ignored) {
      }
      throw e;
    }
  }

  private void finishWork() {
    busy = false;
    encoding = false;
    main.removeCallbacks(poll);
    if (temp != null) temp.delete();
    if (awake != null && awake.isHeld()) awake.release();
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
    // The screen looks at this to know the work is over; onDestroy can come much later.
    if (active == this) active = null;
  }

  private void fail(String message) {
    if (!busy) return;
    state(this)
        .edit()
        .putString("status", "error")
        .putString("error", message == null ? "ما اكتمل الضغط. الأصل محفوظ" : message)
        .commit();
    finishWork();
  }

  private void cancelWork() {
    if (!busy) return;
    cancelled.set(true);
    if (encoding) {
      transformer.cancel();
      cancelledWork();
    } else update("جارٍ الإلغاء…", -1);
  }

  private void cancelledWork() {
    if (!busy) return;
    state(this).edit().putString("status", "cancelled").commit();
    finishWork();
  }

  @Override
  public void onTimeout(int startId, int fgsType) {
    cancelWork();
    fail("النظام أوقف الضغط لأنه طوّل. الأصل محفوظ");
  }

  @Override
  public void onDestroy() {
    if (busy) {
      cancelled.set(true);
      if (encoding) transformer.cancel();
      cancelledWork();
    }
    if (active == this) active = null;
    main.removeCallbacksAndMessages(null);
    worker.shutdown();
    super.onDestroy();
  }
}
