package com.mohammed.video;

import android.graphics.*;
import androidx.media3.common.util.Size;
import androidx.media3.effect.BitmapOverlay;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class SubtitleOverlay extends BitmapOverlay {
  private final SubtitleTrack track;
  private final SubtitleStyle style;
  private final SubtitleRenderer renderer = new SubtitleRenderer();
  private Bitmap bitmap;
  private String previous = null;
  private int width, height;

  public SubtitleOverlay(SubtitleTrack track, SubtitleStyle style) {
    this.track = track;
    this.style = style;
  }

  @Override
  public void configure(Size videoSize) {
    width = videoSize.getWidth();
    height = videoSize.getHeight();
    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    previous = null;
  }

  @Override
  public Bitmap getBitmap(long presentationTimeUs) {
    String text = track.at(presentationTimeUs / 1000, style.offsetMs);
    if (!text.equals(previous)) {
      bitmap.eraseColor(Color.TRANSPARENT);
      renderer.draw(new Canvas(bitmap), width, height, text, style);
      previous = text;
    }
    return bitmap;
  }
}
