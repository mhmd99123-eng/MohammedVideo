package com.mohammed.video;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.Files;

/** Remembers which SRT file goes with which video, so it only has to be chosen once. */
final class Subtitles {
  static final float[] SIZES = {.038f, .047f, .06f};

  private Subtitles() {}

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("player_subtitles", Context.MODE_PRIVATE);
  }

  static File file(Context c, Uri video) {
    String name = prefs(c).getString(video.toString(), null);
    File f = name == null ? null : new File(c.getFilesDir(), name);
    return f != null && f.isFile() ? f : null;
  }

  static int offset(Context c, Uri video) {
    return prefs(c).getInt(video + "#offset", 0);
  }

  static void offset(Context c, Uri video, int ms) {
    prefs(c).edit().putInt(video + "#offset", ms).apply();
  }

  static int size(Context c) {
    return Math.max(0, Math.min(SIZES.length - 1, prefs(c).getInt("size", 1)));
  }

  static void size(Context c, int index) {
    prefs(c).edit().putInt("size", index).apply();
  }

  static void forget(Context c, Uri video) {
    File f = file(c, video);
    if (f != null) f.delete();
    prefs(c).edit().remove(video.toString()).remove(video + "#offset").apply();
  }

  static SubtitleTrack load(File f) throws IOException {
    return SubtitleTrack.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
  }

  /** Checks the chosen file and keeps our own copy of it. */
  static SubtitleTrack adopt(Context c, Uri video, Uri chosen) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (InputStream in = c.getContentResolver().openInputStream(chosen)) {
      if (in == null) throw new IOException("تعذّر فتح الملف");
      byte[] b = new byte[16384];
      for (int n; (n = in.read(b)) >= 0; ) {
        out.write(b, 0, n);
        if (out.size() > 4_000_000) throw new IOException("حجم الملف كبير جدًا");
      }
    }
    String text = decode(out.toByteArray());
    SubtitleTrack track = SubtitleTrack.parse(text);
    String name = "player-" + java.util.UUID.randomUUID() + ".srt";
    Files.write(new File(c.getFilesDir(), name).toPath(), text.getBytes(StandardCharsets.UTF_8));
    forget(c, video);
    prefs(c).edit().putString(video.toString(), name).apply();
    return track;
  }

  /** UTF-8 or UTF-16, and the old Arabic Windows encoding many SRT files still use. */
  static String decode(byte[] b) {
    boolean wide =
        b.length >= 2
            && ((b[0] & 255) == 255 && (b[1] & 255) == 254
                || (b[0] & 255) == 254 && (b[1] & 255) == 255);
    try {
      return (wide ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8)
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(b))
          .toString();
    } catch (CharacterCodingException e) {
      return new String(b, Charset.forName("windows-1256"));
    }
  }
}
