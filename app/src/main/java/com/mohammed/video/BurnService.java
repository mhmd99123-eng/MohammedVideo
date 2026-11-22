package com.mohammed.video;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import androidx.media3.common.*;
import androidx.media3.effect.*;
import androidx.media3.effect.Presentation;
import androidx.media3.transformer.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One export at a time. Original deletion is NEVER performed by this service. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class BurnService extends Service {
  public static volatile BurnService active;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private Transformer transformer;
  private File temp;
  private Uri source;
  private MediaInfo original;
  private String name;
  private boolean deleteOriginal;
  private boolean busy = false;
  private volatile String stage = "";
  private volatile int progress = 0;
  private long startedAt;

  public static android.content.SharedPreferences state(Context c) {
    return c.getSharedPreferences("burn_result", 0);
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  public String stage() {
    return stage;
  }

  public int progress() {
    return progress;
  }

  private void update(String text, int value) {
    stage = text;
    progress = value;
    main.post(
        () -> {
          if (busy) {
            NotificationManager n = getSystemService(NotificationManager.class);
            postNotification(71, notification(text, value));
          }
        });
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
            new NotificationChannel("burn", "حرق الترجمة", NotificationManager.IMPORTANCE_LOW));
  }

  private void postNotification(int id, Notification notification) {
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
    getSystemService(NotificationManager.class).notify(id, notification);
  }

  private Notification notification(String text, int value) {
    Intent open =
        new Intent(this, BurnActivity.class)
            .setData(source)
            .putExtra("name", name)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    PendingIntent p =
        PendingIntent.getActivity(
            this, 71, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Builder(this, "burn")
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle("حرق الترجمة")
        .setContentText(text)
        .setContentIntent(p)
        .setOngoing(busy)
        .setOnlyAlertOnce(true)
        .setProgress(100, Math.max(0, value), value < 0)
        .build();
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent == null) {
      stopSelf();
      return START_NOT_STICKY;
    }
    if ("cancel".equals(intent.getAction())) {
      cancelExport();
      return START_NOT_STICKY;
    }
    if (busy) return START_NOT_STICKY;
    source = intent.getData();
    name = intent.getStringExtra("name");
    if (source == null) {
      stopSelf();
      return START_NOT_STICKY;
    }
    busy = true;
    deleteOriginal = intent.getBooleanExtra("delete", true);
    cancelled.set(false);
    if (Build.VERSION.SDK_INT >= 35)
      startForeground(
          71,
          notification("جارٍ تجهيز الفيديو…", -1),
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
    else
      startForeground(
          71,
          notification("جارٍ تجهيز الفيديو…", -1),
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
    state(this)
        .edit()
        .clear()
        .putString("status", "working")
        .putString("source", source.toString())
        .putString("name", name)
        .commit();
    String path = intent.getStringExtra("srt");
    SubtitleStyle style =
        new SubtitleStyle(
            intent.getFloatExtra("size", .047f),
            intent.getIntExtra("color", -1),
            intent.getBooleanExtra("background", true),
            intent.getBooleanExtra("top", false),
            intent.getLongExtra("offset", 0));
    int quality = intent.getIntExtra("quality", 1);
    update("جارٍ فحص الفيديو والترجمة…", -1);
    worker.execute(
        () -> {
          try {
            SubtitleTrack track =
                SubtitleTrack.parse(
                    new String(
                        java.nio.file.Files.readAllBytes(new File(path).toPath()),
                        StandardCharsets.UTF_8));
            original = MediaInfo.read(this, source, false);
            if (!track.intersects(original.duration, style.offsetMs))
              throw new Exception("توقيت الترجمة خارج مدة الفيديو. راجع الإزاحة.");
            int cap = quality == 0 ? 1280 : quality == 1 ? 1920 : 3840;
            double scale = Math.min(1, cap / (double) Math.max(original.width, original.height));
            boolean resize = scale < 1;
            int w = Math.max(2, ((int) (original.width * scale) / 2) * 2),
                h = Math.max(2, ((int) (original.height * scale) / 2) * 2);
            long estimate = Math.max(32_000_000L, original.duration * 16_000L / 8);
            if (getCacheDir().getUsableSpace() < Math.min(estimate, 2_000_000_000L))
              throw new Exception("مساحة التخزين غير كافية للتصدير");
            temp = new File(getCacheDir(), "burn-" + UUID.randomUUID() + ".mp4");
            main.post(
                () -> {
                  if (cancelled.get()) {
                    finishCancelled();
                    return;
                  }
                  try {
                    VideoEncoderSettings settings =
                        new VideoEncoderSettings.Builder()
                            .setBitrate(
                                (int)
                                    Math.min(
                                        35_000_000L,
                                        Math.max(2_000_000L, (long) w * h * (quality == 2 ? 7 : 4))))
                            .build();
                    transformer =
                        new Transformer.Builder(this)
                            .setVideoMimeType(MimeTypes.VIDEO_H264)
                            .setAudioMimeType(MimeTypes.AUDIO_AAC)
                            .setEncoderFactory(
                                new DefaultEncoderFactory.Builder(this)
                                    .setEnableFallback(true)
                                    .setRequestedVideoEncoderSettings(settings)
                                    .build())
                            .addListener(
                                new Transformer.Listener() {
                                  @Override
                                  public void onCompleted(Composition c, ExportResult r) {
                                    if (cancelled.get()) {
                                      finishCancelled();
                                      return;
                                    }
                                    if (r.videoFrameCount <= 0) {
                                      fail("لم ينتج التصدير إطارات فيديو صالحة");
                                      return;
                                    }
                                    worker.execute(() -> publish());
                                  }

                                  @Override
                                  public void onError(
                                      Composition c, ExportResult r, ExportException e) {
                                    fail(
                                        "فشل الحرق على هذا الجهاز: "
                                            + e.getErrorCodeName()
                                            + ". الفيديو الأصلي محفوظ.");
                                  }
                                })
                            .build();
                    // Skip the resize pass entirely when the source already fits: one less GPU
                    // pass per frame.
                    List<Effect> video = new ArrayList<>();
                    if (resize)
                      video.add(
                          Presentation.createForWidthAndHeight(
                              w, h, Presentation.LAYOUT_SCALE_TO_FIT));
                    video.add(
                        new OverlayEffect(
                            Collections.singletonList(new SubtitleOverlay(track, style))));
                    Effects effects = new Effects(Collections.emptyList(), video);
                    EditedMediaItem edited =
                        new EditedMediaItem.Builder(MediaItem.fromUri(source))
                            .setEffects(effects)
                            .build();
                    EditedMediaItemSequence sequence =
                        new EditedMediaItemSequence.Builder(Collections.singletonList(edited))
                            .build();
                    Composition composition =
                        new Composition.Builder(sequence)
                            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                            .build();
                    startedAt = android.os.SystemClock.elapsedRealtime();
                    transformer.start(composition, temp.getAbsolutePath());
                    update("جارٍ حرق الترجمة…", 0);
                    main.post(poll);
                  } catch (Exception e) {
                    fail(e.getMessage());
                  }
                });
          } catch (Exception e) {
            main.post(() -> fail(e.getMessage()));
          }
        });
    return START_NOT_STICKY;
  }

  private final Runnable poll =
      new Runnable() {
        public void run() {
          if (!busy || transformer == null || cancelled.get()) return;
          ProgressHolder h = new ProgressHolder();
          if (transformer.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE && progress < 95)
            update(
                "جارٍ حرق الترجمة… " + h.progress + "٪" + remaining(h.progress),
                Math.min(94, h.progress * 94 / 100));
          main.postDelayed(this, 600);
        }
      };

  private String remaining(int percent) {
    if (percent < 3 || startedAt == 0) return "";
    long elapsed = android.os.SystemClock.elapsedRealtime() - startedAt;
    long left = elapsed * (100 - percent) / percent / 1000;
    return left < 60 ? " · باقي " + Math.max(1, left) + " ث" : " · باقي " + (left / 60 + 1) + " د";
  }

  private void publish() {
    Uri output = null;
    try {
      main.removeCallbacks(poll);
      if (cancelled.get()) throw new CancellationException();
      update("جارٍ فحص الصورة والصوت والتوقيت…", 95);
      MediaInfo.verify(original, MediaInfo.read(this, Uri.fromFile(temp), true));
      if (cancelled.get()) throw new CancellationException();
      String clean =
          (name == null ? "Video" : name)
              .replaceAll("\\.[^.]+$", "")
              .replaceAll("[^\\p{L}\\p{N}._ -]", "_");
      if (clean.length() > 70) clean = clean.substring(0, 70);
      String outputName =
          clean
              + "_subtitled_"
              + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date())
              + ".mp4";
      ContentValues values = new ContentValues();
      values.put(MediaStore.Video.Media.DISPLAY_NAME, outputName);
      values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
      values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MohammedVideo");
      values.put(MediaStore.Video.Media.IS_PENDING, 1);
      output = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
      if (output == null) throw new IOException("تعذّر إنشاء الفيديو الجديد");
      state(this).edit().putString("pending", output.toString()).commit();
      update("جارٍ حفظ النسخة الجديدة…", 97);
      try (InputStream in = new FileInputStream(temp);
          ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(output, "w");
          FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
        byte[] bytes = new byte[1024 * 1024];
        int n;
        while ((n = in.read(bytes)) != -1) {
          if (cancelled.get()) throw new CancellationException();
          out.write(bytes, 0, n);
        }
        out.flush();
        out.getFD().sync();
      }
      try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(output, "r")) {
        if (fd == null || fd.getStatSize() != temp.length())
          throw new IOException("لم يكتمل حفظ الفيديو؛ الأصل محفوظ");
      }
      MediaInfo.verify(original, MediaInfo.read(this, output, false));
      if (cancelled.get()) throw new CancellationException();
      ContentValues ready = new ContentValues();
      ready.put(MediaStore.Video.Media.IS_PENDING, 0);
      if (getContentResolver().update(output, ready, null, null) != 1)
        throw new IOException("تعذّر إتمام حفظ الفيديو");
      boolean persisted =
          state(this)
              .edit()
              .putString("status", "done")
              .remove("pending")
              .putString("output", output.toString())
              .putString("outputName", outputName)
              .putBoolean("delete", deleteOriginal)
              .putBoolean("deleteRequested", false)
              .putLong("completed", System.currentTimeMillis())
              .commit();
      if (!persisted) throw new IOException("تعذّر حفظ حالة التصدير؛ لن نحذف الأصل");
      Uri finalOutput = output;
      main.post(
          () -> {
            busy = false;
            stage = "تم حفظ الفيديو والتحقق منه";
            progress = 100;
            cleanup();
            stopForeground(STOP_FOREGROUND_REMOVE);
            postNotification(
                72,
                notification(
                    deleteOriginal
                        ? "اكتمل الحرق؛ افتح التطبيق لإتمام حذف الأصل"
                        : "تم حفظ الفيديو الجديد",
                    100));
            stopSelf();
          });
    } catch (Exception e) {
      if (output != null)
        try {
          getContentResolver().delete(output, null, null);
        } catch (Exception ignored) {
        }
      main.post(
          () -> {
            if (cancelled.get()) finishCancelled();
            else fail("لم يكتمل حفظ نسخة سليمة. الأصل محفوظ. " + e.getMessage());
          });
    }
  }

  private void cleanup() {
    main.removeCallbacks(poll);
    if (temp != null) temp.delete();
  }

  private void fail(String message) {
    if (!busy) return;
    busy = false;
    stage = message == null ? "فشل التصدير؛ الأصل محفوظ" : message;
    state(this).edit().putString("status", "error").putString("error", stage).commit();
    cleanup();
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
  }

  private void cancelExport() {
    if (!busy) return;
    cancelled.set(true);
    main.removeCallbacks(poll);
    if (transformer != null) transformer.cancel();
    if (progress < 95) finishCancelled();
    else update("جارٍ إلغاء العملية…", -1);
  }

  private void finishCancelled() {
    if (!busy) return;
    busy = false;
    state(this).edit().putString("status", "cancelled").commit();
    cleanup();
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
  }

  @Override
  public void onTimeout(int startId, int fgsType) {
    cancelExport();
    stopSelf();
  }

  @Override
  public void onDestroy() {
    if (active == this) active = null;
    main.removeCallbacksAndMessages(null);
    if (busy) {
      cancelled.set(true);
      if (transformer != null) transformer.cancel();
      state(this).edit().putString("status", "cancelled").commit();
    }
    worker.shutdown();
    super.onDestroy();
  }
}
