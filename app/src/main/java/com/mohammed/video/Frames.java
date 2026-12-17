package com.mohammed.video;

import android.content.*;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.*;

/** Takes one frame out of a video at its full size, not the size of the screen. */
final class Frames {
  private Frames() {}

  static Bitmap grab(Context c, Uri video, int ms) throws Exception {
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    try {
      r.setDataSource(c, video);
      Bitmap b = r.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
      if (b == null) throw new IOException("no frame");
      return b;
    } finally {
      r.release();
    }
  }

  /** A frame from the private folder stays in the private folder. */
  static void save(Context c, Bitmap b, String name, boolean secret) throws Exception {
    String file = name.replaceAll("[\\\\/:*?\"<>|]", " ").trim() + ".jpg";
    if (secret) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      if (!b.compress(Bitmap.CompressFormat.JPEG, 97, out)) throw new IOException("encode");
      Vault.store(
          Vault.dir(c),
          new ByteArrayInputStream(out.toByteArray()),
          out.size(),
          file,
          "image/jpeg",
          System.currentTimeMillis(),
          null);
      return;
    }
    ContentResolver r = c.getContentResolver();
    ContentValues v = new ContentValues();
    v.put(MediaStore.MediaColumns.DISPLAY_NAME, file);
    v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
    v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Mohammed");
    v.put(MediaStore.MediaColumns.IS_PENDING, 1);
    Uri target =
        r.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
    if (target == null) throw new IOException("insert");
    try {
      try (OutputStream out = r.openOutputStream(target)) {
        if (out == null || !b.compress(Bitmap.CompressFormat.JPEG, 97, out))
          throw new IOException("encode");
      }
      ContentValues done = new ContentValues();
      done.put(MediaStore.MediaColumns.IS_PENDING, 0);
      r.update(target, done, null, null);
    } catch (Exception e) {
      r.delete(target, null, null);
      throw e;
    }
  }
}
