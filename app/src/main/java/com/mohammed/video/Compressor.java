package com.mohammed.video;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.transformer.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Finds the smallest size a video can have while still looking the same.
 *
 * <p>A fixed bitrate is wrong for almost every video: too much for a quiet scene, too little for a
 * busy game. So short pieces of this very video, its hardest scenes included, are encoded on this
 * very phone at a few bitrates, each is compared with the original picture by picture, and the
 * bitrate that just reaches the wanted closeness is used for the whole video.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class Compressor {
  static final String TAG = "Compress";

  /** Below this saving a second round of compression is not worth its loss. */
  private static final double WORTH = .88;

  /** The average red, green or blue may differ by this much (of 255) before we call it changed. */
  private static final double COLOR_LIMIT = 6;

  /** The least closeness any single picture of a finished video may have. */
  private static final double WORST = 12.5;

  static final class Source {
    Uri uri;
    MediaInfo info;
    String mime;
    long size, date;
    int transfer;
    float fps;

    /** Bits per second. */
    double videoRate, audioRate;

    boolean hdr() {
      return transfer == MediaFormat.COLOR_TRANSFER_ST2084
          || transfer == MediaFormat.COLOR_TRANSFER_HLG;
    }

    String codec() {
      return switch (mime) {
        case "video/avc" -> "H.264";
        case "video/hevc" -> "H.265";
        case "video/av01" -> "AV1";
        case "video/x-vnd.on2.vp9" -> "VP9";
        default -> mime.replace("video/", "");
      };
    }
  }

  /** How this video will be encoded. */
  static final class Settings {
    String mime;
    int bitrate, width, height, fps, audio;
    long expected;
    boolean resized;
  }

  /** Nothing went wrong; this video is simply better left alone. */
  static final class Skip extends Exception {
    Skip(String why) {
      super(why);
    }
  }

  interface Progress {
    void at(float part);
  }

  private final Context context;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final AtomicBoolean cancelled;
  private final Progress progress;

  Compressor(Context context, AtomicBoolean cancelled, Progress progress) {
    this.context = context.getApplicationContext();
    this.cancelled = cancelled;
    this.progress = progress;
  }

  private void check() {
    if (cancelled.get()) throw new CancellationException();
  }

  // ---- Reading the video ----

  static Source probe(Context c, Uri uri) throws Exception {
    Source s = new Source();
    s.uri = uri;
    s.info = MediaInfo.read(c, uri, false);
    try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(uri, "r")) {
      s.size = fd == null ? 0 : fd.getStatSize();
    }
    if (s.size <= 0) throw new Exception("تعذّرت معرفة حجم الفيديو");
    MediaExtractor e = new MediaExtractor();
    try {
      e.setDataSource(c, uri, null);
      for (int i = 0; i < e.getTrackCount(); i++) {
        MediaFormat f = e.getTrackFormat(i);
        String mime = f.getString(MediaFormat.KEY_MIME);
        if (mime == null) continue;
        if (mime.startsWith("audio/")) s.audioRate += number(f, MediaFormat.KEY_BIT_RATE, 128_000);
        else if (mime.startsWith("video/") && s.mime == null) {
          s.mime = mime;
          s.transfer = (int) number(f, MediaFormat.KEY_COLOR_TRANSFER, 0);
          s.fps = number(f, MediaFormat.KEY_FRAME_RATE, 30);
        }
      }
    } finally {
      e.release();
    }
    double all = s.size * 8000.0 / s.info.duration;
    s.audioRate = Math.min(s.audioRate, all * .5);
    s.videoRate = all - s.audioRate;
    s.date = date(c, uri);
    return s;
  }

  private static float number(MediaFormat f, String key, float fallback) {
    if (!f.containsKey(key)) return fallback;
    try {
      return f.getInteger(key);
    } catch (ClassCastException e) {
      return f.getFloat(key);
    }
  }

  private static long date(Context c, Uri uri) {
    if ("file".equals(uri.getScheme())) {
      Vault.Entry e = Vault.find(c, uri.getLastPathSegment());
      if (e != null && e.taken > 0) return e.taken;
    } else
      try (Cursor q =
          c.getContentResolver()
              .query(uri, new String[] {MediaStore.MediaColumns.DATE_TAKEN}, null, null, null)) {
        if (q != null && q.moveToFirst() && q.getLong(0) > 0) return q.getLong(0);
      } catch (RuntimeException ignored) {
      }
    return 0;
  }

  /** The display times and sizes of the frames in part of a video. */
  private static final class Frames {
    long[] times = new long[0];
    long bytes;

    int near(long us) {
      int best = 0;
      for (int i = 1; i < times.length; i++)
        if (Math.abs(times[i] - us) < Math.abs(times[best] - us)) best = i;
      return best;
    }
  }

  private static Frames frames(Context c, Uri uri, long fromUs, long toUs) throws Exception {
    MediaExtractor e = new MediaExtractor();
    try {
      e.setDataSource(c, uri, null);
      for (int i = 0; i < e.getTrackCount(); i++) {
        String mime = e.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
        if (mime != null && mime.startsWith("video/")) {
          e.selectTrack(i);
          break;
        }
      }
      if (fromUs > 0) e.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
      ArrayList<Long> found = new ArrayList<>();
      Frames out = new Frames();
      // Frames are stored out of display order, so read a little past the end.
      for (long t; (t = e.getSampleTime()) >= 0 && t < toUs + 500_000; e.advance())
        if (t >= fromUs && t < toUs) {
          found.add(t);
          out.bytes += e.getSampleSize();
        }
      Collections.sort(found);
      out.times = new long[found.size()];
      for (int i = 0; i < out.times.length; i++) out.times[i] = found.get(i);
      return out;
    } finally {
      e.release();
    }
  }

  // ---- Encoding ----

  /** Whether this phone can encode this size; Media3 would otherwise quietly shrink the picture. */
  private static boolean canEncode(String mime, int width, int height) {
    for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
      if (i.isEncoder())
        for (String t : i.getSupportedTypes())
          if (t.equalsIgnoreCase(mime)) {
            MediaCodecInfo.VideoCapabilities can = i.getCapabilitiesForType(t).getVideoCapabilities();
            // Media3 encodes upright videos lying down, with a note to turn them back.
            int w = Math.max(width, height) & ~1, h = Math.min(width, height) & ~1;
            if (can != null && can.isSizeSupported(w, h)) return true;
          }
    return false;
  }

  /** The same settings for the test pieces and the real thing, or the tests would mean nothing. */
  private Transformer transformer(Settings o, Transformer.Listener listener) {
    DefaultEncoderFactory.Builder encoder =
        new DefaultEncoderFactory.Builder(context)
            .setEnableFallback(true)
            .setRequestedVideoEncoderSettings(
                new VideoEncoderSettings.Builder()
                    .setBitrate(o.bitrate)
                    // Full pictures are the costly ones; one every two seconds still seeks well.
                    .setiFrameIntervalSeconds(2)
                    .build());
    Transformer.Builder b = new Transformer.Builder(context).setVideoMimeType(o.mime);
    if (o.audio == CompressOptions.AUDIO_LIGHT) {
      b.setAudioMimeType(MimeTypes.AUDIO_AAC);
      encoder.setRequestedAudioEncoderSettings(
          new AudioEncoderSettings.Builder().setBitrate(128_000).build());
    }
    return b.setEncoderFactory(encoder.build()).addListener(listener).build();
  }

  private static EditedMediaItem item(MediaItem video, Settings o, boolean silent) {
    ArrayList<androidx.media3.common.Effect> effects = new ArrayList<>();
    if (o.fps > 0)
      effects.add(androidx.media3.effect.FrameDropEffect.createDefaultFrameDropEffect(o.fps));
    if (o.resized)
      effects.add(
          androidx.media3.effect.Presentation.createForWidthAndHeight(
              o.width, o.height, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT));
    return new EditedMediaItem.Builder(video)
        .setRemoveAudio(silent)
        .setEffects(new Effects(Collections.emptyList(), effects))
        .build();
  }

  /** The phone could not do it; may work with nothing else running. */
  static final class EncodeFailed extends Exception {
    EncodeFailed(String why) {
      super(why);
    }
  }

  /** Encodes and waits. Media3 wants to be driven from the main thread. */
  private void encode(
      List<EditedMediaItem> items, Settings o, File out, long minutes, Progress at)
      throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    AtomicReference<Exception> error = new AtomicReference<>();
    AtomicReference<Transformer> running = new AtomicReference<>();
    AtomicBoolean gaveUp = new AtomicBoolean();
    Composition composition =
        new Composition.Builder(new EditedMediaItemSequence.Builder(items).build())
            .setHdrMode(Composition.HDR_MODE_KEEP_HDR)
            .build();
    main.post(
        () -> {
          if (gaveUp.get()) return;
          try {
            Transformer t =
                transformer(
                    o,
                    new Transformer.Listener() {
                      @Override
                      public void onCompleted(Composition c, ExportResult r) {
                        done.countDown();
                      }

                      @Override
                      public void onError(Composition c, ExportResult r, ExportException e) {
                        error.set(e);
                        done.countDown();
                      }
                    });
            running.set(t);
            t.start(composition, out.getAbsolutePath());
          } catch (Exception e) {
            error.set(e);
            done.countDown();
          }
        });
    long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(minutes);
    ProgressHolder holder = new ProgressHolder();
    for (int turn = 0; !done.await(60, TimeUnit.MILLISECONDS); turn++) {
      if (at != null && turn % 8 == 7)
        main.post(
            () -> {
              Transformer t = running.get();
              if (t != null
                  && done.getCount() > 0
                  && t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE)
                at.at(holder.progress / 100f);
            });
      if (!cancelled.get() && System.nanoTime() < deadline) continue;
      gaveUp.set(true);
      CountDownLatch stopped = new CountDownLatch(1);
      main.post(
          () -> {
            if (running.get() != null) running.get().cancel();
            stopped.countDown();
          });
      stopped.await(10, TimeUnit.SECONDS);
      check();
      throw new Exception("الضغط طوّل أكثر من اللازم على هذا الجوال");
    }
    if (error.get() instanceof ExportException x) {
      Log.w(TAG, "encode", x);
      throw new EncodeFailed("جوالك ما قدر يضغط هذا الفيديو");
    }
    if (error.get() != null) throw error.get();
  }

  /** The whole video. */
  void export(Source s, Settings o, File out) throws Exception {
    encode(
        Collections.singletonList(
            item(MediaItem.fromUri(s.uri), o, o.audio == CompressOptions.AUDIO_NONE)),
        o,
        out,
        330,
        progress);
  }

  // ---- Comparing pictures ----

  private static final class Picture {
    byte[] light;
    int width, height;
    double red, green, blue;
  }

  /** {@code width} and {@code height} shrink the picture first; 0 leaves it as it is. */
  private static Picture picture(MediaMetadataRetriever r, long us, int width, int height)
      throws Exception {
    Bitmap b = r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
    if (b == null) throw new Exception("تعذّرت مقارنة صورة الفيديو");
    if (width > 0) {
      Bitmap small = Bitmap.createScaledBitmap(b, width, height, true);
      if (small != b) b.recycle();
      b = small;
    }
    Picture p = new Picture();
    int w = b.getWidth() & ~1;
    p.width = w / 2;
    p.height = b.getHeight() / 2;
    p.light = new byte[p.width * p.height];
    int[] rows = new int[w * 2];
    long red = 0, green = 0, blue = 0;
    for (int y = 0; y < p.height; y++) {
      b.getPixels(rows, 0, w, 0, y * 2, w, 2);
      for (int x = 0; x < p.width; x++) {
        int rr = 0, gg = 0, bb = 0;
        for (int k = 0; k < 4; k++) {
          int c = rows[(k >> 1) * w + x * 2 + (k & 1)];
          rr += c >> 16 & 255;
          gg += c >> 8 & 255;
          bb += c & 255;
        }
        red += rr;
        green += gg;
        blue += bb;
        p.light[y * p.width + x] = (byte) ((218 * rr + 732 * gg + 74 * bb + 2048) >> 12);
      }
    }
    b.recycle();
    double n = 4.0 * p.width * p.height;
    p.red = red / n;
    p.green = green / n;
    p.blue = blue / n;
    return p;
  }

  /** Pictures of the original, each decoded once however many copies it is held against. */
  private final class Reference implements AutoCloseable {
    final MediaMetadataRetriever r = new MediaMetadataRetriever();
    final Source s;
    final Settings o;
    final LinkedHashMap<Long, Picture> kept = new LinkedHashMap<>();

    Reference(Source s, Settings o) {
      this.s = s;
      this.o = o;
      r.setDataSource(context, s.uri);
    }

    /** The picture {@code shift} frames from the one nearest to this time. */
    Picture at(long us, int shift) throws Exception {
      Frames near = frames(context, s.uri, Math.max(0, us - 300_000), us + 300_000);
      if (near.times.length == 0) throw new Exception("تعذّرت قراءة لقطات الفيديو");
      long t = near.times[bound(near.near(us) + shift, near)];
      Picture p = kept.get(t);
      if (p == null) {
        p = picture(r, t, o.resized ? o.width : 0, o.height);
        kept.put(t, p);
        if (kept.size() > 24) kept.remove(kept.keySet().iterator().next());
      }
      return p;
    }

    @Override
    public void close() {
      try {
        r.release();
      } catch (Exception ignored) {
      }
    }
  }

  /** A moment in the copy; the original shows the same thing {@code later} microseconds later. */
  private record Place(long time, long later, int group) {}

  private static double ssim(Picture a, Picture b) throws Exception {
    if (Math.abs(a.width - b.width) > 8 || Math.abs(a.height - b.height) > 8)
      throw new Exception("جوالك ما قدر يطلع الدقة المطلوبة، فما حفظنا النسخة");
    double shift =
        Math.max(
            Math.abs(a.red - b.red),
            Math.max(Math.abs(a.green - b.green), Math.abs(a.blue - b.blue)));
    if (shift > COLOR_LIMIT) {
      Log.w(TAG, "colour moved by " + shift);
      throw new ColorChanged();
    }
    return a.width != b.width || a.height != b.height
        ? crop(a, b)
        : Quality.ssim(a.light, b.light, a.width, a.height);
  }

  /** Some encoders round the size to a multiple of 16; compare what both pictures have. */
  private static double crop(Picture a, Picture b) {
    int w = Math.min(a.width, b.width), h = Math.min(a.height, b.height);
    byte[] x = new byte[w * h], y = new byte[w * h];
    for (int i = 0; i < h; i++) {
      System.arraycopy(a.light, i * a.width, x, i * w, w);
      System.arraycopy(b.light, i * b.width, y, i * w, w);
    }
    return Quality.ssim(x, y, w, h);
  }

  static final class ColorChanged extends Exception {
    ColorChanged() {
      super("ألوان الفيديو تتغير مع الضغط على هذا الجوال، فما نضغطه");
    }
  }

  /**
   * How close the copy is. The copy can start a frame early or late, so the first call finds the
   * offset of each group and {@code offsets} keeps it.
   */
  private double[] compare(
      Reference original, Uri copy, List<Place> places, Map<Integer, Integer> offsets)
      throws Exception {
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    // The original is decoded beside the copy, not after it.
    ExecutorService beside = Executors.newSingleThreadExecutor();
    try {
      r.setDataSource(context, copy);
      double[] out = new double[places.size()];
      HashMap<Integer, double[][]> trials = new HashMap<>();
      for (int i = 0; i < out.length; i++) {
        check();
        Place p = places.get(i);
        Frames near = frames(context, copy, Math.max(0, p.time - 300_000), p.time + 300_000);
        if (near.times.length == 0) throw new Exception("الفيديو المضغوط ناقص لقطات");
        long t = near.times[near.near(p.time)];
        Integer known = offsets.get(p.group);
        Future<Picture> first =
            beside.submit(() -> original.at(t + p.later, known == null ? 0 : known));
        Picture made = picture(r, t, 0, 0);
        try {
          first.get();
        } catch (ExecutionException e) {
          throw e.getCause() instanceof Exception x ? x : e;
        }
        if (known != null) {
          out[i] = ssim(first.get(), made);
          continue;
        }
        double[] tried = new double[3];
        for (int k = -1; k <= 1; k++) tried[k + 1] = ssim(original.at(t + p.later, k), made);
        trials.computeIfAbsent(p.group, g -> new double[out.length][])[i] = tried;
      }
      for (Map.Entry<Integer, double[][]> g : trials.entrySet()) {
        double[] sum = new double[3];
        for (double[] t : g.getValue()) if (t != null) for (int k = 0; k < 3; k++) sum[k] += t[k];
        int best = 1;
        for (int k = 0; k < 3; k += 2) if (sum[k] > sum[best] + .002) best = k;
        offsets.put(g.getKey(), best - 1);
        for (int i = 0; i < out.length; i++)
          if (g.getValue()[i] != null) out[i] = g.getValue()[i][best];
      }
      return out;
    } finally {
      // The original's decoder must be idle before anyone closes it.
      beside.shutdown();
      beside.awaitTermination(20, TimeUnit.SECONDS);
      r.release();
    }
  }

  private static int bound(int i, Frames f) {
    return Math.max(0, Math.min(f.times.length - 1, i));
  }

  /** The closeness of a finished video, taken at {@code count} places along it. */
  double verify(Source s, Settings o, File file, int count, boolean strict) throws Exception {
    Uri copy = Uri.fromFile(file);
    checkColor(context, s, copy);
    ArrayList<Place> places = new ArrayList<>();
    for (int i = 0; i < count; i++)
      places.add(new Place((long) (s.info.duration * 1000 * (i + .3) / count), 0, 0));
    try (Reference original = new Reference(s, o)) {
      // The first few find the offset; the rest use it.
      HashMap<Integer, Integer> offsets = new HashMap<>();
      double[] a = compare(original, copy, places.subList(0, 2), offsets);
      double[] b = compare(original, copy, places.subList(2, count), offsets);
      double[] all = Arrays.copyOf(a, count);
      System.arraycopy(b, 0, all, 2, b.length);
      double worst = Quality.decibels(Arrays.stream(all).min().getAsDouble());
      Log.i(TAG, "worst picture " + worst + " of " + count);
      if (strict && worst < WORST) throw new Blurred();
      return Quality.score(all);
    }
  }

  /** Part of the copy came out visibly broken up; more bits usually cure it. */
  static final class Blurred extends Exception {
    Blurred() {
      super("طلعت بعض اللقطات مشوّشة على هذا الجوال، فما حفظنا النسخة");
    }
  }

  /** HDR must come out as HDR: a phone that cannot do it would quietly wash the colours out. */
  private static void checkColor(Context c, Source s, Uri copy) throws Exception {
    if (s.hdr() && probe(c, copy).transfer != s.transfer) throw new ColorChanged();
  }

  // ---- Finding the bitrate ----

  /** Short pieces of the video: ordinary, busy, and nearly the hardest; two are enough in a hurry. */
  private List<long[]> parts(Source s, boolean fast) throws Exception {
    long ms = s.info.duration, length = fast ? 1200 : 1500;
    if (ms < 7000) return Collections.singletonList(new long[] {0, Math.min(ms, fast ? 2500 : 4000)});
    int looks = (int) Math.min(fast ? 10 : 24, ms / 1500);
    long step = ms / looks;
    ArrayList<long[]> found = new ArrayList<>();
    for (int i = 0; i < looks; i++) {
      check();
      long at = Math.min(ms - 1600, i * step + (step - 1500) / 2);
      if (at < 0) continue;
      found.add(new long[] {at, frames(context, s.uri, at * 1000, at * 1000 + 1_000_000).bytes});
    }
    found.sort(Comparator.comparingLong(x -> x[1]));
    TreeSet<Long> starts = new TreeSet<>();
    for (double p : fast ? new double[] {.5, .9} : new double[] {.35, .7, .95})
      starts.add(found.get((int) Math.round(p * (found.size() - 1)))[0]);
    ArrayList<long[]> out = new ArrayList<>();
    for (long at : starts) out.add(new long[] {at, at + length});
    return out;
  }

  /** Everything but the bitrate. */
  private Settings settings(Source s, CompressOptions want) throws Exception {
    Settings o = new Settings();
    int side = want.shortSide;
    if (want.quality == CompressOptions.TARGET) {
      // A tiny budget spread over a huge picture is mush; a smaller sharp one looks better.
      double rate = targetRate(s, want), rateFps = want.fps > 0 ? Math.min(want.fps, s.fps) : s.fps;
      for (int smaller : new int[] {1440, 1080, 720, 480}) {
        int[] now = CompressOptions.fit(s.info.width, s.info.height, side);
        if (rate / ((double) now[0] * now[1] * rateFps) >= .025) break;
        if (Math.min(now[0], now[1]) > smaller) side = smaller;
      }
    }
    int[] size = CompressOptions.fit(s.info.width, s.info.height, side);
    o.width = size[0];
    o.height = size[1];
    o.resized = o.width != s.info.width || o.height != s.info.height;
    o.fps = want.fps > 0 && s.fps > want.fps * 1.2 ? want.fps : 0;
    o.audio = want.audio;
    // Sound that is already light would only get worse.
    if (o.audio == CompressOptions.AUDIO_LIGHT && s.audioRate < 165_000)
      o.audio = CompressOptions.AUDIO_SAME;
    if (!s.info.audio) o.audio = CompressOptions.AUDIO_SAME;
    o.mime =
        !want.h264 && canEncode(MimeTypes.VIDEO_H265, o.width, o.height)
            ? MimeTypes.VIDEO_H265
            : MimeTypes.VIDEO_H264;
    if (s.hdr() && o.mime.equals(MimeTypes.VIDEO_H264))
      throw new Skip("فيديو HDR، وضغطه بصيغة H.264 يغيّر ألوانه");
    return o;
  }

  private static double sound(Source s, Settings o) {
    return switch (o.audio) {
      case CompressOptions.AUDIO_NONE -> 0;
      case CompressOptions.AUDIO_LIGHT -> 128_000;
      default -> s.audioRate;
    };
  }

  private static double targetRate(Source s, CompressOptions want) {
    double sound =
        want.audio == CompressOptions.AUDIO_NONE
            ? 0
            : want.audio == CompressOptions.AUDIO_LIGHT ? Math.min(128_000, s.audioRate) : s.audioRate;
    return Math.max(80_000, want.targetMb * 1048576.0 * 8000 / s.info.duration * .94 - sound);
  }

  /** What earlier videos on this phone needed, in bits per pixel. */
  private static String lesson(String mime, int quality) {
    return mime + quality;
  }

  static float bitsPerPixel(Context c, String mime, int quality) {
    float usual = quality == CompressOptions.SMALLER ? .03f : quality == CompressOptions.BALANCED ? .042f : .06f;
    if (mime.equals(MimeTypes.VIDEO_H264)) usual *= 1.4f;
    return c.getSharedPreferences("compress_lessons", 0).getFloat(lesson(mime, quality), usual);
  }

  private void learn(Settings o, double fps, int quality) {
    float used = (float) (o.bitrate / ((double) o.width * o.height * fps));
    float before = bitsPerPixel(context, o.mime, quality);
    context
        .getSharedPreferences("compress_lessons", 0)
        .edit()
        .putFloat(lesson(o.mime, quality), Math.max(.004f, Math.min(.4f, before * .6f + used * .4f)))
        .apply();
  }

  /** A first guess for the screen, before anything has been tried. 0 when it cannot be known. */
  static long guess(
      Context c, long bytes, long duration, int width, int height, CompressOptions want) {
    if (duration <= 0 || width <= 0) return 0;
    if (want.quality == CompressOptions.TARGET) return Math.min(bytes, want.targetMb * 1048576L);
    int[] size = CompressOptions.fit(width, height, want.shortSide);
    double all = bytes * 8000.0 / duration, sound = Math.min(192_000, all * .2);
    double pixels = size[0] * (double) size[1];
    double usual =
        pixels
            * 30
            * bitsPerPixel(c, want.h264 ? MimeTypes.VIDEO_H264 : MimeTypes.VIDEO_H265, want.quality);
    // A video that needed a lot of bits to begin with will need more than the usual.
    double share = want.quality == CompressOptions.SMALLER ? .4 : want.quality == CompressOptions.BALANCED ? .5 : .65;
    double own = (all - sound) * share * Math.pow(pixels / ((double) width * height), .6);
    double video = Math.sqrt(usual * own);
    if (want.audio == CompressOptions.AUDIO_NONE) sound = 0;
    return (long) (Math.min(all * .9, video + sound) * duration / 8000);
  }

  Settings plan(Source s, CompressOptions want) throws Exception {
    progress.at(.02f);
    List<long[]> parts = parts(s, want.fast);
    Frames first = frames(context, s.uri, parts.get(0)[0] * 1000, parts.get(0)[1] * 1000);
    if (first.times.length == 0) throw new Exception("تعذّرت قراءة لقطات الفيديو");
    s.fps = Math.max(1, first.times.length * 1000f / (parts.get(0)[1] - parts.get(0)[0]));
    Settings o = settings(s, want);
    if (want.quality == CompressOptions.TARGET) {
      if (want.targetMb * 1048576L >= s.size * .97)
        throw new Skip("حجمه أصلًا أقل من الحجم المطلوب");
      o.bitrate = (int) Math.min(120e6, targetRate(s, want));
      o.expected = want.targetMb * 1048576L;
      return o;
    }
    ArrayList<Place> places = new ArrayList<>();
    long offset = 0;
    for (int i = 0; i < parts.size(); i++) {
      long[] p = parts.get(i);
      long length = (p[1] - p[0]) * 1000;
      for (double at :
          parts.size() == 1
              ? new double[] {.2, .5, .85}
              : want.fast ? new double[] {.75} : new double[] {.4, .85})
        places.add(new Place(offset + (long) (length * at), p[0] * 1000 - offset, i));
      offset += length;
    }
    double fps = o.fps > 0 ? o.fps : s.fps, pixels = (double) o.width * o.height * fps;
    double high = Math.min(120e6, s.videoRate * .9);
    double low = Math.min(high, Math.max(120_000, pixels * .003));
    // A picture made smaller on purpose is not held to the last detail.
    double target = Math.max(Quality.SMALLER, want.score() - (o.resized ? 1.5 : 0));
    double next =
        Math.max(low, Math.min(high * .75, pixels * bitsPerPixel(context, o.mime, want.quality)));
    ArrayList<Quality.Point> points = new ArrayList<>();
    HashMap<Integer, Integer> offsets = new HashMap<>();
    int tries = want.fast ? 3 : 5;
    try (Reference original = new Reference(s, o)) {
      for (int i = 0; i < tries; i++) {
        points.add(test(s, o, parts, offset / 1000, next, original, places, offsets));
        progress.at((i + 1f) / tries);
        // In a hurry a near miss will do for the second try, but not a wild one.
        double enough = !want.fast ? .3 : i == 0 ? .7 : 2.5;
        if (Math.abs(points.get(i).score - target) < enough) break;
        double wanted = Math.max(low, Math.min(high, Quality.bitrateFor(target, points)));
        if (Math.abs(Quality.log2(wanted / next)) < .08) break;
        next = wanted;
      }
    }
    // Fine grain makes the last bit of closeness very expensive, so step down before giving up.
    for (double aim = target; aim >= Math.min(target, Quality.SMALLER + .3); aim -= .25) {
      if (!choose(s, o, points, aim, low, high)) continue;
      if (aim < target && o.expected > s.size * .7) continue;
      if (aim == target) learn(o, fps, want.quality);
      Log.i(TAG, "aim " + aim + " bitrate " + o.bitrate + " expect " + o.expected);
      return o;
    }
    throw new Skip("مضغوط أصلًا، تركناه مثل ما هو");
  }

  private Quality.Point test(
      Source s,
      Settings o,
      List<long[]> parts,
      long ms,
      double bitrate,
      Reference original,
      List<Place> places,
      Map<Integer, Integer> offsets)
      throws Exception {
    check();
    File out = new File(context.getCacheDir(), "try-" + UUID.randomUUID() + ".mp4");
    try {
      o.bitrate = (int) bitrate;
      ArrayList<EditedMediaItem> items = new ArrayList<>();
      for (long[] p : parts)
        items.add(
            item(
                new MediaItem.Builder()
                    .setUri(s.uri)
                    .setClippingConfiguration(
                        new MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(p[0])
                            .setEndPositionMs(p[1])
                            .build())
                    .build(),
                o,
                true));
      encode(items, o, out, 4, null);
      Uri copy = Uri.fromFile(out);
      checkColor(context, s, copy);
      double actual = frames(context, copy, 0, Long.MAX_VALUE / 2).bytes * 8000.0 / ms;
      double score = Quality.score(compare(original, copy, places, offsets));
      Log.i(
          TAG,
          String.format(
              Locale.US,
              "asked %.0fk got %.0fk score %.2f offsets %s",
              bitrate / 1000,
              actual / 1000,
              score,
              offsets));
      return new Quality.Point(bitrate, actual, score);
    } finally {
      out.delete();
    }
  }

  /** Sets the bitrate for this closeness; false if it cannot be reached or saves too little. */
  private static boolean choose(
      Source s, Settings o, List<Quality.Point> points, double target, double low, double high) {
    double bitrate = Math.max(low, Math.min(high, Quality.bitrateFor(target, points)));
    Quality.Point near = points.get(0);
    for (Quality.Point p : points)
      if (Math.abs(Quality.log2(p.asked / bitrate)) < Math.abs(Quality.log2(near.asked / bitrate)))
        near = p;
    // Even the most we would spend does not look good enough.
    if (bitrate >= high * .99 && near.score < target - .5) return false;
    o.bitrate = (int) bitrate;
    double video = bitrate * near.actual / near.asked;
    o.expected = (long) ((video + sound(s, o)) * s.info.duration / 8000 * 1.005);
    return o.expected <= s.size * WORTH;
  }
}
