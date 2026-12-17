package com.mohammed.video;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** Live subtitles over the video. Each line rises in and fades out instead of blinking. */
final class CaptionView extends View {
  private final SubtitleRenderer renderer = new SubtitleRenderer();
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final float d;
  private SubtitleTrack track;
  private int offset;
  private float size = Subtitles.SIZES[1];
  private String text = "";
  private Bitmap now, old;
  private float in, out, lift, liftTarget, bottom;
  private long last;

  CaptionView(Context c) {
    super(c);
    d = c.getResources().getDisplayMetrics().density;
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void track(SubtitleTrack t, int offsetMs) {
    track = t;
    offset = offsetMs;
    text = "";
    now = old = null;
    invalidate();
  }

  boolean active() {
    return track != null;
  }

  void offset(int ms) {
    offset = ms;
  }

  void size(float value) {
    size = value;
    redo();
  }

  /** Bottom edge of the picture, so captions sit on it in portrait too. */
  void picture(float pictureBottom) {
    bottom = pictureBottom;
    redo();
  }

  /** Space taken by the controls; captions move above them. */
  void lift(int px) {
    liftTarget = px;
    invalidate();
  }

  void show(long position) {
    String next = track == null ? "" : track.at(position, offset);
    if (next.equals(text)) return;
    old = now;
    out = old == null ? 0 : 1;
    text = next;
    now = render();
    in = 0;
    invalidate();
  }

  private void redo() {
    now = render();
    invalidate();
  }

  private Bitmap render() {
    if (text.isEmpty() || getWidth() == 0) return null;
    return renderer.strip(
        getWidth(), getHeight(), text, new SubtitleStyle(size, Color.WHITE, true, false, 0));
  }

  @Override
  protected void onSizeChanged(int w, int h, int ow, int oh) {
    redo();
  }

  @Override
  protected void onDraw(Canvas c) {
    long t = SystemClock.uptimeMillis();
    float dt = Math.min(48, Math.max(1, t - last));
    last = t;
    lift += (liftTarget - lift) * (1 - (float) Math.exp(-dt / 70f));
    if (Math.abs(liftTarget - lift) < .5f) lift = liftTarget;
    in = Math.min(1, in + dt / 150f);
    out = Math.max(0, out - dt / 110f);
    float base = Math.min(bottom > 0 ? bottom - 10 * d : getHeight(), getHeight() - lift - 8 * d);
    // Upright, there is empty space under the picture: there the text covers nothing at all.
    Bitmap any = now != null ? now : old;
    if (any != null && bottom > 0 && getHeight() - bottom > 260 * d)
      base = bottom + 12 * d + any.getHeight();
    if (old != null && out > 0) {
      paint.setAlpha(Math.round(255 * out));
      c.drawBitmap(old, 0, base - old.getHeight() - (1 - out) * 6 * d, paint);
    } else old = null;
    if (now != null) {
      float e = 1 - (1 - in) * (1 - in);
      paint.setAlpha(Math.round(255 * e));
      c.drawBitmap(now, 0, base - now.getHeight() + (1 - e) * 10 * d, paint);
    }
    if (in < 1 && now != null || old != null || lift != liftTarget) postInvalidateOnAnimation();
  }
}
