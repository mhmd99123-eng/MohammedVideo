package com.mohammed.video;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** A padlock that breathes while locked, swings open, or turns into a tick when a move is done. */
final class LockArt extends View {
  static final int LOCKED = 0, OPEN = 1, BUSY = 2, DONE = 3;
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path tick = new Path(), part = new Path();
  private final PathMeasure measure = new PathMeasure();
  private int state = LOCKED;
  private long since = SystemClock.uptimeMillis();
  private float progress, shown;

  LockArt(Context c) {
    super(c);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void state(int s) {
    if (s == state) return;
    state = s;
    since = SystemClock.uptimeMillis();
    invalidate();
  }

  void progress(float p) {
    progress = p;
    invalidate();
  }

  @Override
  protected void onDraw(Canvas c) {
    float t = (SystemClock.uptimeMillis() - since) / 1000f;
    float u = Math.min(getWidth(), getHeight()) / 100f;
    c.translate(getWidth() / 2f, getHeight() / 2f);
    c.scale(u, u);
    float breathe = (float) (.5 + .5 * Math.sin(t * 2.4));
    paint.setStyle(Paint.Style.FILL);
    paint.setColor((0x16 + Math.round(0x16 * breathe)) << 24 | (Ui.ACCENT & 0xffffff));
    c.drawCircle(0, 0, 44 + 3 * breathe, paint);
    paint.setColor(0xff15171c);
    c.drawCircle(0, 0, 38, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
    paint.setStrokeWidth(3);
    if (state == BUSY) {
      shown += (progress - shown) * .18f;
      paint.setColor(0x33ffffff);
      c.drawCircle(0, 0, 38, paint);
      paint.setColor(Ui.ACCENT);
      c.drawArc(-38, -38, 38, 38, -90, 360 * shown, false, paint);
    }
    if (state == DONE) {
      float p = Math.min(1, t / .45f);
      paint.setColor(Ui.ACCENT);
      c.drawArc(-38, -38, 38, 38, -90, 360 * Math.min(1, t / .35f), false, paint);
      tick.reset();
      tick.moveTo(-15, 1);
      tick.lineTo(-4, 12);
      tick.lineTo(16, -11);
      measure.setPath(tick, false);
      part.reset();
      measure.getSegment(0, measure.getLength() * (1 - (1 - p) * (1 - p)), part, true);
      paint.setColor(Color.WHITE);
      paint.setStrokeWidth(5);
      c.drawPath(part, paint);
      if (p < 1) postInvalidateOnAnimation();
      else if (isAttachedToWindow()) postInvalidateDelayed(40);
      return;
    }
    float open = state == OPEN ? new android.view.animation.OvershootInterpolator(2.4f)
        .getInterpolation(Math.min(1, t / .38f)) : 0;
    paint.setColor(Color.WHITE);
    paint.setStrokeWidth(4);
    c.save();
    c.translate(0, -7 * open);
    c.rotate(-24 * open, 9, -4);
    part.reset();
    part.moveTo(-9, -3);
    part.lineTo(-9, -9);
    part.arcTo(-9, -18, 9, 0, 180, 180, false);
    part.lineTo(9, -3);
    c.drawPath(part, paint);
    c.restore();
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(Ui.ACCENT);
    c.drawRoundRect(-16, -3, 16, 20, 6, 6, paint);
    paint.setColor(Color.WHITE);
    c.drawCircle(0, 6, 3, paint);
    c.drawRoundRect(-1.3f, 6, 1.3f, 13, 1, 1, paint);
    postInvalidateOnAnimation();
  }
}
