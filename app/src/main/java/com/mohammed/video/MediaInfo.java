package com.mohammed.video;

import android.content.*;
import android.graphics.Bitmap;
import android.media.*;
import android.net.Uri;

public final class MediaInfo {
  public long duration;
  public int width, height;
  public boolean audio;

  public static MediaInfo read(Context context, Uri uri, boolean decode) throws Exception {
    MediaInfo info = new MediaInfo();
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    try {
      r.setDataSource(context, uri);
      info.duration = number(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
      int w = (int) number(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)),
          h = (int) number(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
      int rotate =
          (int) number(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
      info.width = rotate % 180 == 0 ? w : h;
      info.height = rotate % 180 == 0 ? h : w;
      if (info.duration <= 0 || w <= 0 || h <= 0) throw new Exception("تعذرت قراءة الفيديو");
      if (decode) {
        long[] times = {
          Math.min(100, info.duration / 4), info.duration / 2, Math.max(0, info.duration - 250)
        };
        for (long ms : times) {
          Bitmap b =
              r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160);
          if (b == null) throw new Exception("لم ينجح فحص صورة الفيديو الناتج");
          b.recycle();
        }
      }
    } finally {
      r.release();
    }
    MediaExtractor e = new MediaExtractor();
    try {
      e.setDataSource(context, uri, null);
      boolean video = false;
      for (int i = 0; i < e.getTrackCount(); i++) {
        String mime = e.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
        if (mime != null && mime.startsWith("audio/")) info.audio = true;
        if (mime != null && mime.startsWith("video/")) video = true;
      }
      if (!video) throw new Exception("لا يوجد مسار فيديو صالح");
    } finally {
      e.release();
    }
    return info;
  }

  static long number(String s) {
    try {
      return Long.parseLong(s);
    } catch (Exception e) {
      return 0;
    }
  }

  public static void verify(MediaInfo before, MediaInfo after) throws Exception {
    if (before.duration <= 0
        || after.duration <= 0
        || before.width <= 0
        || before.height <= 0
        || after.width <= 0
        || after.height <= 0) throw new Exception("بيانات الفيديو غير صالحة");
    if (Math.abs(before.duration - after.duration)
        > Math.max(250, Math.min(1000, before.duration / 500)))
      throw new Exception("مدة الفيديو الناتج تختلف عن الأصل؛ لن نحذف الأصل");
    if (before.audio && !after.audio)
      throw new Exception("الفيديو الناتج يفتقد الصوت؛ لن نحذف الأصل");
    double a = before.width / (double) before.height, b = after.width / (double) after.height;
    if (Math.abs(a - b) > 0.03)
      throw new Exception("أبعاد الفيديو الناتج غير متوقعة؛ لن نحذف الأصل");
  }
}
