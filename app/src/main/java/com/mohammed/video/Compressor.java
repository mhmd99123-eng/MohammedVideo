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

  /** How many places of the finished video are compared, and the least any of them may reach. */
  private static final int PLACES = 16;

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

  static final class Choice {
    int bitrate;
    long bytes;
    double score;
  }

  /** Either may be null: this video would not get noticeably smaller that way. */
  static final class Plan {
    /** True when {@link #same} is only very close, because fully the same would save nothing. */
    boolean close;

    Source source;
    String mime;
    Choice same, smaller;
  }

  interface Progress {
    void at(float part);
  }

  private final Context context;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private final Progress progress;

  Compressor(Context context, Progress progress) {
    this.context = context.getApplicationContext();
    this.progress = progress;
  }

  void cancel() {
    cancelled.set(true);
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
  private static boolean canEncode(String mime, MediaInfo v) {
    for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
      if (i.isEncoder())
        for (String t : i.getSupportedTypes())
          if (t.equalsIgnoreCase(mime)) {
            MediaCodecInfo.VideoCapabilities can = i.getCapabilitiesForType(t).getVideoCapabilities();
            // Media3 encodes upright videos lying down, with a note to turn them back.
            int w = Math.max(v.width, v.height) & ~1, h = Math.min(v.width, v.height) & ~1;
            if (can != null && can.isSizeSupported(w, h)) return true;
          }
    return false;
  }

  /** The same settings for the test pieces and the real thing, or the tests would mean nothing. */
  static Transformer transformer(
      Context c, String mime, int bitrate, Transformer.Listener listener) {
    return new Transformer.Builder(c)
        .setVideoMimeType(mime)
        .setEncoderFactory(
            new DefaultEncoderFactory.Builder(c)
                .setEnableFallback(true)
                .setRequestedVideoEncoderSettings(
                    new VideoEncoderSettings.Builder()
                        .setBitrate(bitrate)
                        // Full pictures are the costly ones; one every two seconds still seeks well.
                        .setiFrameIntervalSeconds(2)
                        .build())
                .build())
        .addListener(listener)
        .build();
  }

  static Composition composition(List<EditedMediaItem> items) {
    return new Composition.Builder(new EditedMediaItemSequence.Builder(items).build())
        .setHdrMode(Composition.HDR_MODE_KEEP_HDR)
        .build();
  }

  private void encode(Source s, List<long[]> parts, String mime, int bitrate, File out)
      throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    AtomicReference<Exception> error = new AtomicReference<>();
    AtomicReference<Transformer> running = new AtomicReference<>();
    ArrayList<EditedMediaItem> items = new ArrayList<>();
    for (long[] p : parts)
      items.add(
          new EditedMediaItem.Builder(
                  new MediaItem.Builder()
                      .setUri(s.uri)
                      .setClippingConfiguration(
                          new MediaItem.ClippingConfiguration.Builder()
                              .setStartPositionMs(p[0])
                              .setEndPositionMs(p[1])
                              .build())
                      .build())
              .setRemoveAudio(true)
              .build());
    main.post(
        () -> {
          try {
            Transformer t =
                transformer(
                    context,
                    mime,
                    bitrate,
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
            t.start(composition(items), out.getAbsolutePath());
          } catch (Exception e) {
            error.set(e);
            done.countDown();
          }
        });
    long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
    while (!done.await(100, TimeUnit.MILLISECONDS))
      if (cancelled.get() || System.nanoTime() > deadline) {
        main.post(
            () -> {
              if (running.get() != null) running.get().cancel();
            });
        check();
        throw new Exception("تجربة الضغط طوّلت أكثر من اللازم على هذا الجوال");
      }
    if (error.get() instanceof ExportException x) {
      Log.w(TAG, "test encode", x);
      throw new Exception("جوالك ما قدر يضغط هذا الفيديو (" + x.getErrorCodeName() + ")");
    }
    if (error.get() != null) throw error.get();
  }

  // ---- Comparing pictures ----

  private static final class Picture {
    byte[] light;
    int width, height;
    double red, green, blue;
  }

  private static Picture picture(MediaMetadataRetriever r, long us) throws Exception {
    Bitmap b = r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
    if (b == null) throw new Exception("تعذّرت مقارنة صورة الفيديو");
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

  /** A picture of the original and the moment in the copy where it should appear. */
  private static final class Pair {
    final Picture original;
    final long expected;
    final int group;

    Pair(Picture original, long expected, int group) {
      this.original = original;
      this.expected = expected;
      this.group = group;
    }
  }

  private static double ssim(Picture a, MediaMetadataRetriever copy, long us) throws Exception {
    Picture b = picture(copy, us);
    if (Math.abs(a.width - b.width) > 8 || Math.abs(a.height - b.height) > 8)
      throw new Exception("جوالك ما قدر يضغط بنفس الدقة، فوقّفنا عشان ما تنقص");
    if (a.width != b.width || a.height != b.height) return crop(a, b);
    double shift =
        Math.max(
            Math.abs(a.red - b.red),
            Math.max(Math.abs(a.green - b.green), Math.abs(a.blue - b.blue)));
    if (shift > COLOR_LIMIT) {
      Log.w(TAG, "colour moved by " + shift);
      throw new ColorChanged();
    }
    return Quality.ssim(a.light, b.light, a.width, a.height);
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
  private static double[] compare(
      Context c, Uri copy, List<Pair> pairs, Map<Integer, Integer> offsets, AtomicBoolean stop)
      throws Exception {
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    try {
      r.setDataSource(c, copy);
      double[] out = new double[pairs.size()];
      HashMap<Integer, double[][]> trials = new HashMap<>();
      for (int i = 0; i < out.length; i++) {
        if (stop.get()) throw new CancellationException();
        Pair p = pairs.get(i);
        Frames near = frames(c, copy, Math.max(0, p.expected - 300_000), p.expected + 300_000);
        if (near.times.length == 0) throw new Exception("الفيديو المضغوط ناقص لقطات");
        int at = near.near(p.expected);
        Integer known = offsets.get(p.group);
        if (known != null) {
          out[i] = ssim(p.original, r, near.times[bound(at + known, near)]);
          continue;
        }
        double[] t = new double[3];
        for (int k = -1; k <= 1; k++) t[k + 1] = ssim(p.original, r, near.times[bound(at + k, near)]);
        trials.computeIfAbsent(p.group, g -> new double[out.length][])[i] = t;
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
      r.release();
    }
  }

  private static int bound(int i, Frames f) {
    return Math.max(0, Math.min(f.times.length - 1, i));
  }

  /** The closeness of a finished video, taken at several places along it. */
  static double verify(Context c, Source s, File copy, AtomicBoolean stop) throws Exception {
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    ArrayList<Pair> pairs = new ArrayList<>();
    try {
      r.setDataSource(c, s.uri);
      for (int i = 0; i < PLACES; i++) {
        if (stop.get()) throw new CancellationException();
        long at = (long) (s.info.duration * 1000 * (i + .3) / PLACES);
        Frames near = frames(c, s.uri, Math.max(0, at - 200_000), at + 200_000);
        if (near.times.length == 0) continue;
        long t = near.times[near.near(at)];
        pairs.add(new Pair(picture(r, t), t, 0));
      }
    } finally {
      r.release();
    }
    if (pairs.isEmpty()) throw new Exception("تعذّر فحص الصورة");
    checkColor(c, s, Uri.fromFile(copy));
    // The first few find the offset; the rest use it.
    HashMap<Integer, Integer> offsets = new HashMap<>();
    int first = Math.min(3, pairs.size());
    double[] a = compare(c, Uri.fromFile(copy), pairs.subList(0, first), offsets, stop);
    double[] b =
        first == pairs.size()
            ? new double[0]
            : compare(c, Uri.fromFile(copy), pairs.subList(first, pairs.size()), offsets, stop);
    double[] all = Arrays.copyOf(a, a.length + b.length);
    System.arraycopy(b, 0, all, a.length, b.length);
    double worst = Quality.decibels(Arrays.stream(all).min().getAsDouble());
    Log.i(TAG, "worst picture " + worst + " of " + all.length);
    if (worst < WORST) throw new Blurred();
    return Quality.score(all);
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

  /** Three short pieces: an ordinary scene, a busy one, and nearly the hardest. */
  private List<long[]> parts(Source s) throws Exception {
    long ms = s.info.duration;
    if (ms < 7000) return Collections.singletonList(new long[] {0, Math.min(ms, 4000)});
    int looks = (int) Math.min(24, ms / 1500);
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
    for (double p : new double[] {.35, .7, .95})
      starts.add(found.get((int) Math.round(p * (found.size() - 1)))[0]);
    ArrayList<long[]> out = new ArrayList<>();
    for (long at : starts) out.add(new long[] {at, at + 1500});
    return out;
  }

  Plan plan(Uri uri) throws Exception {
    Plan plan = new Plan();
    Source s = plan.source = probe(context, uri);
    progress.at(.05f);
    plan.mime =
        canEncode(MimeTypes.VIDEO_H265, s.info) ? MimeTypes.VIDEO_H265 : MimeTypes.VIDEO_H264;
    if (s.hdr() && plan.mime.equals(MimeTypes.VIDEO_H264)) throw new ColorChanged();
    List<long[]> parts = parts(s);
    progress.at(.15f);
    ArrayList<Pair> pairs = new ArrayList<>();
    long offset = 0, seconds = 0;
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    try {
      r.setDataSource(context, uri);
      for (int i = 0; i < parts.size(); i++) {
        long[] p = parts.get(i);
        Frames f = frames(context, uri, p[0] * 1000, p[1] * 1000);
        if (f.times.length == 0) throw new Exception("تعذّرت قراءة لقطات الفيديو");
        if (i == 0) s.fps = Math.max(1, f.times.length * 1000f / (p[1] - p[0]));
        for (double place : parts.size() == 1 ? new double[] {.2, .45, .7, .9} : new double[] {.4, .85}) {
          check();
          long t = f.times[(int) (place * (f.times.length - 1))];
          pairs.add(new Pair(picture(r, t), offset + t - p[0] * 1000, i));
        }
        offset += (p[1] - p[0]) * 1000;
        seconds += p[1] - p[0];
      }
    } finally {
      r.release();
    }
    progress.at(.25f);

    double pixels = (double) s.info.width * s.info.height * s.fps;
    double high = Math.min(120e6, s.videoRate * .9), low = Math.min(high, Math.max(120_000, pixels * .003));
    double next = Math.max(low, Math.min(high * .75, pixels * .05));
    ArrayList<Quality.Point> points = new ArrayList<>();
    HashMap<Integer, Integer> offsets = new HashMap<>();
    for (int i = 0; i < 4; i++) {
      Quality.Point p = test(plan, parts, seconds, next, pairs, offsets);
      points.add(p);
      progress.at(.25f + .15f * (i + 1));
      if (Math.abs(p.score - Quality.SAME) < .35) break;
      double wanted = Math.max(low, Math.min(high, Quality.bitrateFor(Quality.SAME, points)));
      if (Math.abs(Quality.log2(wanted / next)) < .08) break;
      next = wanted;
    }
    plan.same = choice(s, points, Quality.SAME, low, high);
    progress.at(.85f);
    double lower = Math.max(low, Math.min(high, Quality.bitrateFor(Quality.SMALLER, points)));
    points.add(test(plan, parts, seconds, lower, pairs, offsets));
    plan.smaller = choice(s, points, Quality.SMALLER, low, high);
    if (plan.same == null) plan.close = (plan.same = close(s, points, low, high)) != null;
    if (plan.same != null && plan.smaller != null && plan.smaller.bytes > plan.same.bytes * .92)
      plan.smaller = null;
    progress.at(1);
    return plan;
  }

  private Quality.Point test(
      Plan plan,
      List<long[]> parts,
      long ms,
      double bitrate,
      List<Pair> pairs,
      Map<Integer, Integer> offsets)
      throws Exception {
    check();
    File out = new File(context.getCacheDir(), "try-" + UUID.randomUUID() + ".mp4");
    try {
      encode(plan.source, parts, plan.mime, (int) bitrate, out);
      Uri copy = Uri.fromFile(out);
      checkColor(context, plan.source, copy);
      double actual = frames(context, copy, 0, Long.MAX_VALUE / 2).bytes * 8000.0 / ms;
      double score = Quality.score(compare(context, copy, pairs, offsets, cancelled));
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

  /**
   * Fine grain makes the last bit of closeness very expensive. Then a third off the size, if that
   * still looks clearly better than the small choice, is what is worth offering.
   */
  private static Choice close(Source s, List<Quality.Point> points, double low, double high) {
    for (double target = Quality.SAME - .4; target >= Quality.SMALLER + .8; target -= .2) {
      Choice c = choice(s, points, target, low, high);
      if (c != null && c.bytes <= s.size * .68) return c;
    }
    return null;
  }

  private static Choice choice(
      Source s, List<Quality.Point> points, double target, double low, double high) {
    double bitrate = Math.max(low, Math.min(high, Quality.bitrateFor(target, points)));
    Quality.Point near = points.get(0);
    for (Quality.Point p : points)
      if (Math.abs(Quality.log2(p.asked / bitrate)) < Math.abs(Quality.log2(near.asked / bitrate)))
        near = p;
    // Even the most we would spend does not look good enough.
    if (bitrate >= high * .99 && near.score < target - .5) return null;
    Choice c = new Choice();
    c.bitrate = (int) bitrate;
    c.score = target;
    double video = bitrate * near.actual / near.asked;
    c.bytes = (long) ((video + s.audioRate) * s.info.duration / 8000 * 1.005);
    return c.bytes > s.size * WORTH ? null : c;
  }
}
