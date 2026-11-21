package com.mohammed.video;

import android.graphics.Color;

public final class SubtitleStyle {
  public final float size;
  public final int color;
  public final boolean background, top;
  public final long offsetMs;

  public SubtitleStyle(float size, int color, boolean background, boolean top, long offset) {
    this.size = size;
    this.color = color;
    this.background = background;
    this.top = top;
    offsetMs = offset;
  }

  public static SubtitleStyle defaults() {
    return new SubtitleStyle(.047f, Color.WHITE, true, false, 0);
  }
}
