package com.mohammed.video;

import android.content.Context;
import org.json.JSONObject;

/** What the user asked for. Kept with every job, and remembered for next time. */
final class CompressOptions {
  static final int SAME = 0, BALANCED = 1, SMALLER = 2, TARGET = 3;
  static final int AUDIO_SAME = 0, AUDIO_LIGHT = 1, AUDIO_NONE = 2;

  boolean fast = true, replace, h264;
  int quality = SAME, targetMb = 25, shortSide, fps, audio;

  JSONObject json() {
    try {
      return new JSONObject()
          .put("fast", fast)
          .put("replace", replace)
          .put("h264", h264)
          .put("quality", quality)
          .put("targetMb", targetMb)
          .put("shortSide", shortSide)
          .put("fps", fps)
          .put("audio", audio);
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static CompressOptions from(JSONObject o) {
    CompressOptions c = new CompressOptions();
    if (o == null) return c;
    c.fast = o.optBoolean("fast", true);
    c.replace = o.optBoolean("replace");
    c.h264 = o.optBoolean("h264");
    c.quality = o.optInt("quality");
    c.targetMb = Math.max(1, o.optInt("targetMb", 25));
    c.shortSide = o.optInt("shortSide");
    c.fps = o.optInt("fps");
    c.audio = o.optInt("audio");
    return c;
  }

  static CompressOptions last(Context c) {
    try {
      return from(
          new JSONObject(c.getSharedPreferences("compress_options", 0).getString("last", "{}")));
    } catch (org.json.JSONException e) {
      return new CompressOptions();
    }
  }

  void remember(Context c) {
    c.getSharedPreferences("compress_options", 0)
        .edit()
        .putString("last", json().toString())
        .apply();
  }

  /** The closeness to aim for; see {@link Quality}. */
  double score() {
    return quality == SMALLER ? Quality.SMALLER : quality == BALANCED ? Quality.BALANCED : Quality.SAME;
  }

  /** Width and height after shrinking to {@code shortSide}, both even. Never enlarges. */
  static int[] fit(int width, int height, int shortSide) {
    int small = Math.min(width, height);
    if (shortSide <= 0 || small <= shortSide) return new int[] {width, height};
    return new int[] {
      (int) Math.round(width * (double) shortSide / small / 2) * 2,
      (int) Math.round(height * (double) shortSide / small / 2) * 2
    };
  }
}
