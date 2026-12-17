package com.mohammed.video;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.widget.SeekBar;

/**
 * The time bar. It is still a SeekBar (touch, keyboard and screen readers work as before) but draws
 * itself: it glides to the new time, grows under the finger and lights up the part being skipped.
 */
final class TimeBar extends SeekBar {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float d;
  private float shown = -1, grown;
  private long last;
  private int from = -1, loopA = -1, loopB = -1;
  private boolean active;

  TimeBar(Context c) {
    super(c);
    d = c.getResources().getDisplayMetrics().density;
    setBackground(null);
    setSplitTrack(false);
  }

  /** Marks where a swipe or drag started; -1 removes the mark. */
  void mark(int start) {
    from = start;
    active = start >= 0;
    invalidate();
  }

  /** The repeated part: everything outside it is dimmed. -1 for an end that is not set. */
  void loop(int a, int b) {
    loopA = a;
    loopB = b;
    invalidate();
  }

  @Override
  protected synchronized void onDraw(Canvas c) {
    long now = SystemClock.uptimeMillis();
    float dt = Math.min(48, Math.max(1, now - last));
    last = now;
    float max = Math.max(1, getMax()), target = getProgress() / max;
    if (shown < 0) shown = target;
    // The finger is followed closely; a skip or a tap glides.
    shown += (target - shown) * (1 - (float) Math.exp(-dt / (active ? 22f : 70f)));
    boolean on = active || isPressed() || isFocused();
    grown += ((on ? 1 : 0) - grown) * (1 - (float) Math.exp(-dt / 60f));
    float l = getPaddingLeft(), w = getWidth() - l - getPaddingRight();
    if (w <= 0) return;
    if (Math.abs(target - shown) * w < .3f) shown = target;
    if (Math.abs((on ? 1 : 0) - grown) < .01f) grown = on ? 1 : 0;

    float y = getHeight() / 2f, half = (1.6f + 1.9f * grown) * d, x = l + w * shown;
    paint.setColor(0x55ffffff);
    c.drawRoundRect(l, y - half, l + w, y + half, half, half, paint);
    paint.setColor(Ui.ACCENT);
    c.drawRoundRect(l, y - half, Math.max(l + half * 2, x), y + half, half, half, paint);
    if (from >= 0) {
      float m = l + w * from / max;
      paint.setColor(Ui.ACCENT_SOFT);
      c.drawRect(Math.min(m, x), y - half, Math.max(m, x), y + half, paint);
      paint.setColor(0xffffffff);
      c.drawRoundRect(m - d, y - half - 4 * d, m + d, y + half + 4 * d, d, d, paint);
    }
    if (loopA >= 0) {
      float a = l + w * loopA / max, b = loopB < 0 ? a : l + w * loopB / max;
      paint.setColor(0xa6000000);
      if (loopB >= 0) {
        c.drawRect(l, y - half, a, y + half, paint);
        c.drawRect(b, y - half, l + w, y + half, paint);
      }
      paint.setColor(Ui.ACCENT_SOFT);
      for (float m : new float[] {a, b})
        c.drawRoundRect(m - 1.5f * d, y - 8 * d, m + 1.5f * d, y + 8 * d, d, d, paint);
    }
    if (grown > 0) {
      paint.setColor(Math.round(0x40 * grown) << 24 | (Ui.ACCENT & 0xffffff));
      c.drawCircle(x, y, 15 * d * grown, paint);
    }
    paint.setColor(0xffffffff);
    c.drawCircle(x, y, (5.5f + 3 * grown) * d, paint);
    if (shown != target || grown != (on ? 1 : 0)) postInvalidateOnAnimation();
  }
}
