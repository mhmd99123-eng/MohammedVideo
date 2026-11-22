package com.mohammed.video;

import android.graphics.*;
import androidx.media3.common.util.Size;
import androidx.media3.effect.BitmapOverlay;
import androidx.media3.common.OverlaySettings;
import androidx.media3.effect.StaticOverlaySettings;

/**
 * Burns captions with a small caption-sized bitmap instead of a full-frame one. A new bitmap is
 * produced only when the caption text changes, so the GPU uploads each line once.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class SubtitleOverlay extends BitmapOverlay {
  private final SubtitleTrack track;
  private final SubtitleStyle style;
  private final SubtitleRenderer renderer = new SubtitleRenderer();
  private final Bitmap empty = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
  private Bitmap current;
  private String previous;
  private int width, height;
  private OverlaySettings settings;

  public SubtitleOverlay(SubtitleTrack track, SubtitleStyle style) {
    this.track = track;
    this.style = style;
  }

  @Override
  public void configure(Size videoSize) {
    width = videoSize.getWidth();
    height = videoSize.getHeight();
    previous = null;
    current = empty;
    // Anchor the strip edge `pad` pixels outside the caption edge used by the preview.
    float pad = SubtitleRenderer.stripPad(width, height, style);
    float edgePx = height * SubtitleRenderer.EDGE - pad;
    float ndc = 1 - 2 * edgePx / height;
    settings =
        new StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0, style.top ? ndc : -ndc)
            .setOverlayFrameAnchor(0, style.top ? 1 : -1)
            .build();
  }

  @Override
  public Bitmap getBitmap(long presentationTimeUs) {
    String text = track.at(presentationTimeUs / 1000, style.offsetMs);
    if (!text.equals(previous)) {
      Bitmap next = renderer.strip(width, height, text, style);
      current = next == null ? empty : next;
      previous = text;
    }
    return current;
  }

  @Override
  public OverlaySettings getOverlaySettings(long presentationTimeUs) {
    return settings;
  }
}
